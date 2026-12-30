package com.omni.plugin.vpn.engine

import android.content.Context
import android.net.ConnectivityManager
import android.os.ParcelFileDescriptor
import com.omni.hub.api.OmniLogger
import com.omni.hub.api.VpnServiceHandle
import com.omni.hub.api.VpnTunnelConfig
import com.omni.plugin.vpn.db.VpnDatabase
import com.omni.plugin.vpn.model.AccessLogItem
import com.omni.plugin.vpn.model.DenyMode
import com.omni.plugin.vpn.model.FilterDecision
import com.omni.plugin.vpn.model.NetworkProfile
import com.omni.plugin.vpn.model.VpnRuntimeState
import com.omni.plugin.vpn.policy.AppAttribution
import com.omni.plugin.vpn.policy.UidAppInfo
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.security.SecureRandom
import java.util.Collections
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ProxyEngine(
    private val context: Context,
    private val db: VpnDatabase,
    private val attribution: AppAttribution,
    private val adultFilter: AdultContentFilter,
    private val onStateUpdate: (VpnRuntimeState) -> Unit,
    private val onPendingAdded: (String) -> Unit
) {
    private val rng = SecureRandom()
    private val running = AtomicBoolean(false)
    private var vpnHandle: VpnServiceHandle? = null
    private var tunPfd: ParcelFileDescriptor? = null
    private var selector: Selector? = null
    private var selectorThread: Thread? = null
    private var tunReadThread: Thread? = null
    private var tunWriteThread: Thread? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var isUiActive: Boolean = false
    @Volatile private var stateDirty: Boolean = false
    @Volatile private var cachedHistoryCycles: List<com.omni.plugin.vpn.model.UsageHistoryCycle>? = null
    private val todayBytesCounter = AtomicLong(0L)
    private var prevTickHadSpeed = false

    private val selectorQueue = ConcurrentLinkedQueue<() -> Unit>()
    private val tunWriteQueue = LinkedBlockingQueue<ByteArray>()

    private val tcpSessions = ConcurrentHashMap<FlowKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<FlowKey, UdpSession>()
    private val blockedUdpCooldown = ConcurrentHashMap<FlowKey, Long>()
    private val selectorReadBuf = ByteBuffer.allocate(16384)
    private var lastIdleHousekeepMs = 0L

    private val allowedCounter = AtomicLong(0L)
    private val blockedCounter = AtomicLong(0L)
    private val bytesOutCounter = AtomicLong(0L)
    private val bytesInCounter = AtomicLong(0L)
    private val logIdSeq = AtomicLong(1L)
    val logRevision = AtomicLong(0L)

    private val globalInSec = AtomicLong(0L)
    private val globalOutSec = AtomicLong(0L)
    private var lastSpeedCalcMs = System.currentTimeMillis()
    private var lastDbUsageFlushMs = System.currentTimeMillis()

    @Volatile private var curSpeedDownBps: Long = 0L
    @Volatile private var curSpeedUpBps: Long = 0L

    private val appInSec = ConcurrentHashMap<String, AtomicLong>()
    private val appOutSec = ConcurrentHashMap<String, AtomicLong>()
    private val appLiveDownSpeed = ConcurrentHashMap<String, Long>()
    private val appLiveUpSpeed = ConcurrentHashMap<String, Long>()

    private val appWifiBytes = ConcurrentHashMap<String, AtomicLong>()
    private val appMobileBytes = ConcurrentHashMap<String, AtomicLong>()
    private val appNameCache = ConcurrentHashMap<String, String>()
    private val uncommittedDeltas = ConcurrentHashMap<String, Triple<String, AtomicLong, AtomicLong>>()
    private val mobileCycleCounter = AtomicLong(0L)
    private val wifiCycleCounter = AtomicLong(0L)
    private var lastCycleRolloverCheckMs = 0L
    private val hogDetector = HogDetectorEngine()
    @Volatile private var requeryScheduled = false

        private val focusIpcPrefs = context.applicationContext.getSharedPreferences("omni_focus_shield_ipc", Context.MODE_PRIVATE)
    @Volatile private var telegramBlockedNow: Boolean = false
@Volatile var currentProfile: NetworkProfile = attribution.resolveCurrentProfile()
        private set

    val accessLogs: MutableList<AccessLogItem> = Collections.synchronizedList(ArrayList())

    val dnsSniffer = DnsSniffer { ip, hostname ->
        if (!hostname.isNullOrBlank()) {
            db.updatePendingHostname(ip, hostname)
            updateLogsHostname(ip, hostname)
        }
        val hasPendingTcp = tcpSessions.values.any { it.state == TcpState.PENDING }
        if (hasPendingTcp || db.hasHostnameRules()) {
            scheduleRequeryRules()
        }
    }

    private class RateTokenBucket(
        var rateBps: Long,
        var tokens: Long = minOf(rateBps, 8192L),
        var lastRefillMs: Long = System.currentTimeMillis()
    ) {
        fun refill(nowMs: Long) {
            val deltaMs = (nowMs - lastRefillMs).coerceIn(0L, 5000L)
            lastRefillMs = nowMs
            if (deltaMs > 0L) {
                val added = (rateBps * deltaMs) / 1000L
                tokens = (tokens + added).coerceAtMost(rateBps)
            }
        }
    }

    private val throttleBuckets = ConcurrentHashMap<String, RateTokenBucket>()
    private val throttledTcpSessions = Collections.synchronizedSet(HashSet<TcpSession>())
    @Volatile private var cachedThrottleMap: Map<String, Int> = emptyMap()
    @Volatile private var cachedGlobalThrottleEnabled: Boolean = false
    @Volatile private var cachedGlobalThrottleKbps: Int = 35

    fun syncThrottleConfig() {
        cachedThrottleMap = db.getThrottledApps()
        cachedGlobalThrottleEnabled = db.isGlobalThrottleEnabled()
        cachedGlobalThrottleKbps = db.getGlobalThrottleKbps()
        throttleBuckets.clear()
        try { selector?.wakeup() } catch (_: Exception) {}
    }

    private fun getEffectiveThrottleBps(appInfo: UidAppInfo): Long? {
        val pkgs = appInfo.packages
        for (p in pkgs) {
            val custom = cachedThrottleMap[p]
            if (custom != null) {
                val effectiveKbps = if (custom > 0) custom else cachedGlobalThrottleKbps
                return effectiveKbps.toLong() * 1024L
            }
        }
        if (cachedGlobalThrottleEnabled) {
            return cachedGlobalThrottleKbps.toLong() * 1024L
        }
        return null
    }
    private enum class TcpState { PENDING, CONNECTING, ESTABLISHED, CLOSING }

    private data class UnackedSegment(
        val seqStart: Long,
        val data: ByteArray,
        var lastSentMs: Long,
        var retries: Int = 0
    )

    private inner class TcpSession(
        val key: FlowKey,
        val ipVersion: Int,
        val appIp: ByteArray,
        val appPort: Int,
        val srvIp: ByteArray,
        val srvPort: Int,
        val appInfo: UidAppInfo
    ) {
        var state: TcpState = TcpState.PENDING
        var channel: SocketChannel? = null
        var selKey: SelectionKey? = null

        var rcvNxt: Long = 0L // Next expected seq from app
        var iss: Long = (rng.nextInt() and 0x7FFFFFFF).toLong() + 1L
        var sndUna: Long = iss
        var sndNxt: Long = (iss + 1L) and 0xFFFFFFFFL
        var appWindow: Int = 65535
        var synAckSent: Boolean = false
        var finFromApp: Boolean = false
        var finSentToApp: Boolean = false
        var finSeqToApp: Long = 0L

        val appToSockBuf = ByteArrayOutputStream()
        val unackedSegments = ArrayList<UnackedSegment>()
        var unackedBytes: Int = 0
        var lastActivityMs: Long = System.currentTimeMillis()
        var synAckSentAtMs: Long = 0L
        var sniInspected: Boolean = false
    }

    private inner class UdpSession(
        val key: FlowKey,
        val ipVersion: Int,
        val appIp: ByteArray,
        val appPort: Int,
        val srvIp: ByteArray,
        val srvPort: Int,
        val appInfo: UidAppInfo
    ) {
        var channel: DatagramChannel? = null
        var selKey: SelectionKey? = null
        var lastActivityMs: Long = System.currentTimeMillis()
        var lastAliveCheckMs: Long = System.currentTimeMillis()
    }

    fun start(handle: VpnServiceHandle): Boolean {
        if (running.getAndSet(true)) return true
        vpnHandle = handle

        val blockV6 = db.isBlockIpv6()
        val config = VpnTunnelConfig(
            sessionName = "VPN",
            ipv4Address = "10.0.8.1",
            ipv4Prefix = 32,
            ipv6Address = if (blockV6) "fd00:1:fd00:1:fd00:1:fd00:1" else null,
            ipv6Prefix = 128,
            mtu = 30000,
            routesIpv4 = listOf("0.0.0.0" to 0),
            routesIpv6 = if (blockV6) listOf("::" to 0) else emptyList(),
            dnsServers = listOf("1.1.1.3", "1.0.0.3", "185.228.168.10", "185.228.169.11")
        )

        val pfd = handle.establish(config)
        if (pfd == null) {
            running.set(false)
            OmniLogger.log("VPN_ENGINE_ERR", "handle.establish() returned null")
            emitState()
            return false
        }
        tunPfd = pfd
        currentProfile = attribution.resolveCurrentProfile()

        // Rollover check on startup + load persisted usage totals & names into memory
        try {
            db.checkAndRolloverCycle()
            val historicalNames = db.loadAppUsageNames()
            for ((pkg, name) in historicalNames) {
                if (name.isNotBlank()) appNameCache[pkg] = name
            }
            val historical = db.loadAppUsageTotals()
            for ((pkg, pair) in historical) {
                appWifiBytes.getOrPut(pkg) { AtomicLong() }.set(pair.first)
                appMobileBytes.getOrPut(pkg) { AtomicLong() }.set(pair.second)
            }
            mobileCycleCounter.set(db.getMobileCycleBytes())
            wifiCycleCounter.set(db.getWifiCycleBytes())
            todayBytesCounter.set(db.getTodayTotalBytes())
            cachedHistoryCycles = db.getHistoryCycles()
        } catch (_: Exception) {}

        netCallback = attribution.registerNetworkCallback { newProfile ->
            if (newProfile != currentProfile) {
                currentProfile = newProfile
                hogDetector.onTick(System.currentTimeMillis(), newProfile, emptyMap(), emptyMap())
                OmniLogger.log("VPN_ENGINE", "Network profile switched -> ${newProfile.label}")
                requeryRules()
                stateDirty = true
            }
        }

        val sel = Selector.open()
        selector = sel
        stateDirty = true

        selectorThread = Thread({ runSelectorLoop(sel) }, "vpn-nio-selector").apply { start() }
        tunWriteThread = Thread({ runTunWriteLoop(pfd) }, "vpn-tun-writer").apply { start() }
        tunReadThread = Thread({ runTunReadLoop(pfd) }, "vpn-tun-reader").apply { start() }

        syncThrottleConfig()
        OmniLogger.log("VPN_ENGINE", "Pure-Kotlin VPN engine started (profile=${currentProfile.label})")
        refreshTelegramLockState(forceSweep = false)
        emitState(force = true)
        adultFilter.ensureReadyAndSyncAsync()
        return true
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        OmniLogger.log("VPN_ENGINE", "Stopping VPN engine...")

        netCallback?.let { attribution.unregisterNetworkCallback(it) }
        netCallback = null

        tunWriteQueue.clear()
        tunWriteQueue.offer(ByteArray(0)) // poison pill
        selectorQueue.clear()

        try { selector?.wakeup() } catch (_: Exception) {}
        try { tunPfd?.close() } catch (_: Exception) {}
        tunPfd = null

        try { tunReadThread?.interrupt() } catch (_: Exception) {}
        try { tunWriteThread?.interrupt() } catch (_: Exception) {}
        try { selectorThread?.interrupt() } catch (_: Exception) {}
        selectorThread = null
        tunReadThread = null
        tunWriteThread = null

        blockedUdpCooldown.clear()
        appInSec.clear()
        appOutSec.clear()
        appLiveDownSpeed.clear()
        appLiveUpSpeed.clear()
        curSpeedDownBps = 0L
        curSpeedUpBps = 0L

        vpnHandle = null
        hogDetector.reset()
        flushUsageToDatabase()
        emitState(force = true)
    }

    fun isRunningNow(): Boolean = running.get()

    fun setUiActive(active: Boolean) {
        isUiActive = active
        if (active) {
            stateDirty = true
            emitState(force = true)
        }
    }

    fun requeryRules() {
        scheduleRequeryRules()
    }
    fun notifyTelegramPolicyChanged() {
        if (!running.get()) return
        selectorQueue.offer {
            refreshTelegramLockState(forceSweep = true)
        }
        try { selector?.wakeup() } catch (_: Exception) {}
    }

    private fun computeTelegramBlockedNow(): Boolean {
        return try {
            val netOffset = focusIpcPrefs.getLong("network_offset_ms", 0L)
            val accurateNow = System.currentTimeMillis() + netOffset
            val emergUntil = focusIpcPrefs.getLong("emergency_window_until_ms", 0L)
            if (emergUntil > accurateNow) return false

            val manualUntil = focusIpcPrefs.getLong("manual_lock_until_ms", 0L)
            val cal = Calendar.getInstance().apply { timeInMillis = accurateNow }
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val isNight = hour >= 22 || hour < 6
            (manualUntil > accurateNow) || isNight
        } catch (_: Exception) {
            false
        }
    }

    private fun refreshTelegramLockState(forceSweep: Boolean = false) {
        val next = computeTelegramBlockedNow()
        val flippedOn = next && !telegramBlockedNow
        telegramBlockedNow = next
        if (next && (flippedOn || forceSweep)) {
            killActiveTelegramSessions()
            stateDirty = true
        }
    }

    private fun killActiveTelegramSessions() {
        val tcpIter = tcpSessions.values.iterator()
        while (tcpIter.hasNext()) {
            val s = tcpIter.next()
            val host = dnsSniffer.peek(s.key.dstIpStr)?.hostname
            if (adultFilter.isTelegramIp(s.srvIp) || (!host.isNullOrBlank() && adultFilter.isTelegramDomain(host))) {
                blockedCounter.incrementAndGet()
                sendTcpRst(s)
                closeTcpSession(s)
            }
        }
        val udpIter = udpSessions.values.iterator()
        while (udpIter.hasNext()) {
            val u = udpIter.next()
            val host = dnsSniffer.peek(u.key.dstIpStr)?.hostname
            if (adultFilter.isTelegramIp(u.srvIp) || (!host.isNullOrBlank() && adultFilter.isTelegramDomain(host))) {
                blockedCounter.incrementAndGet()
                closeUdpSession(u)
            }
        }
    }

    private fun scheduleRequeryRules() {
        if (!running.get() || requeryScheduled) return
        requeryScheduled = true
        selectorQueue.offer {
            requeryScheduled = false
            executeRequeryRules()
        }
        try { selector?.wakeup() } catch (_: Exception) {}
    }

    private fun executeRequeryRules() {
        blockedUdpCooldown.clear()
        syncThrottleConfig()
        val profile = currentProfile
        val tcpIter = tcpSessions.values.iterator()
        while (tcpIter.hasNext()) {
            val s = tcpIter.next()
            val decision = db.evaluateRule(profile, s.appInfo.packages, s.key.dstIpStr, s.srvPort, 6, dnsSniffer)
            when (s.state) {
                TcpState.PENDING -> {
                    if (decision == FilterDecision.ALLOW) {
                        connectTcpSession(s)
                    } else if (decision == FilterDecision.DENY) {
                        sendTcpRst(s)
                        closeTcpSession(s)
                    }
                }
                TcpState.CONNECTING, TcpState.ESTABLISHED -> {
                    if (decision == FilterDecision.DENY || decision == FilterDecision.PENDING_NEW || decision == FilterDecision.PENDING_DUP) {
                        sendTcpRst(s)
                        closeTcpSession(s)
                    }
                }
                TcpState.CLOSING -> {}
            }
        }

        if (db.isFilterUdp()) {
            val udpIter = udpSessions.values.iterator()
            while (udpIter.hasNext()) {
                val u = udpIter.next()
                if (u.srvPort == 53 && db.isDnsSniffing()) continue
                val decision = db.evaluateRule(profile, u.appInfo.packages, u.key.dstIpStr, u.srvPort, 17, dnsSniffer)
                if (decision != FilterDecision.ALLOW) {
                    closeUdpSession(u)
                }
            }
        }
        stateDirty = true
    }

    fun muteHog(pkgKey: String) {
        hogDetector.mute(pkgKey)
        emitState(force = true)
    }

    fun unmuteHog(pkgKey: String) {
        hogDetector.unmute(pkgKey)
        emitState(force = true)
    }

    fun unmuteAllHogs() {
        hogDetector.unmuteAll()
        emitState(force = true)
    }

    fun dismissHogForPackages(packages: List<String>) {
        hogDetector.dismissPackages(packages)
        emitState(force = true)
    }

    fun clearAccessLogs() {
        synchronized(accessLogs) {
            accessLogs.clear()
        }
        logRevision.incrementAndGet()
        emitState(force = true)
    }

    fun flushUsageNow() {
        flushUsageToDatabase()
    }

    fun archiveCycleAndReset() {
        flushUsageToDatabase()
        db.archiveAndResetCycle(manual = true)
        mobileCycleCounter.set(0L)
        wifiCycleCounter.set(0L)
        cachedHistoryCycles = db.getHistoryCycles()
        if (running.get()) {
            requeryRules()
        }
        emitState(force = true)
    }

    fun resetUsageStats() {
        appWifiBytes.clear()
        appMobileBytes.clear()
        uncommittedDeltas.clear()
        bytesOutCounter.set(0L)
        bytesInCounter.set(0L)
        mobileCycleCounter.set(0L)
        wifiCycleCounter.set(0L)
        todayBytesCounter.set(0L)
        db.clearAppUsageHistory()
        cachedHistoryCycles = emptyList()
        emitState(force = true)
    }

    fun getMobileCycleBytes(): Long {
        return if (running.get()) mobileCycleCounter.get() else db.getMobileCycleBytes()
    }

    fun setCellularLockdown(enabled: Boolean) {
        db.setCellularLockdown(enabled)
        if (!enabled) {
            db.setAutoLockdownTriggered(false)
        }
        if (running.get()) {
            requeryRules()
        }
        emitState(force = true)
    }

    fun emitState(force: Boolean = false) {
        if (!force && !isUiActive) return
        stateDirty = false
        val snap = buildAppUsageSnapshot()
        val cycles = cachedHistoryCycles ?: db.getHistoryCycles().also { cachedHistoryCycles = it }
        onStateUpdate(
            VpnRuntimeState(
                isRunning = running.get(),
                isStarting = false,
                profile = currentProfile,
                activeFlows = tcpSessions.size + udpSessions.size,
                allowedCount = allowedCounter.get(),
                blockedCount = blockedCounter.get(),
                pendingCount = db.getPendingConnections().size,
                bytesOut = bytesOutCounter.get(),
                bytesIn = bytesInCounter.get(),
                speedDownBps = curSpeedDownBps,
                speedUpBps = curSpeedUpBps,
                appUsageList = snap,
                activeHog = hogDetector.getCurrentTopHog(appNameCache, appWifiBytes, appMobileBytes),
                denyMode = db.getDenyMode(),
                filterUdp = db.isFilterUdp(),
                blockIpv6 = db.isBlockIpv6(),
                dnsSniffing = db.isDnsSniffing(),
                autoStartVpn = db.isAutoStart(),
                wifiAllowByDefault = db.isWifiAllowByDefault(),
                mutedHogs = hogDetector.getMutedPackages(),
                cellularLockdown = db.isCellularLockdown(),
                mobileCapMb = db.getMobileCapMb(),
                mobileCycleBytes = getMobileCycleBytes(),
                autoLockdownOnCap = db.isAutoLockdownOnCap(),
                vipCount = db.getVipCount(),
                cycleMode = db.getBundleCycleMode(),
                historyCycles = cycles,
                todayBytes = todayBytesCounter.get(),
                adultDomainCount = adultFilter.domainCount,
                adultLastSyncMs = adultFilter.lastSyncMs,
                adultSyncing = adultFilter.isSyncing,
                globalThrottleEnabled = db.isGlobalThrottleEnabled(),
                globalThrottleKbps = db.getGlobalThrottleKbps(),
                throttledAppsCount = db.getThrottledApps().size
            )
        )
    }

    // ==================== TUN READ / WRITE LOOPS ====================

    private fun runTunReadLoop(pfd: ParcelFileDescriptor) {
        val fis = FileInputStream(pfd.fileDescriptor)
        val buf = ByteArray(32768)
        while (running.get()) {
            try {
                val n = fis.read(buf)
                if (n < 0) break
                if (n == 0) {
                    Thread.sleep(10)
                    continue
                }
                val copy = buf.copyOf(n)
                val pkt = PacketCodec.parse(copy, n) ?: continue
                val len = pkt.payloadLength.toLong()
                bytesOutCounter.addAndGet(len)
                globalOutSec.addAndGet(len)
                if (running.get()) {
                    selectorQueue.offer { handleIncomingTunPacket(pkt) }
                    selector?.wakeup()
                }
            } catch (e: Exception) {
                if (running.get()) {
                    OmniLogger.log("VPN_READ_ERR", "TUN read ended: ${e.message}")
                }
                break
            }
        }
        if (running.get()) {
            stop()
        }
    }

    private fun runTunWriteLoop(pfd: ParcelFileDescriptor) {
        val fos = FileOutputStream(pfd.fileDescriptor)
        while (running.get()) {
            try {
                val pkt = tunWriteQueue.take()
                if (!running.get() || pkt.isEmpty()) break
                fos.write(pkt)
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                if (running.get()) {
                    OmniLogger.log("VPN_WRITE_ERR", "TUN write failed: ${e.message}")
                }
                break
            }
        }
    }

    private fun writeToTun(packet: ByteArray) {
        if (!running.get() || packet.isEmpty()) return
        tunWriteQueue.offer(packet)
    }

    // ==================== NIO SELECTOR LOOP ====================

    private fun runSelectorLoop(sel: Selector) {
        var lastHousekeepMs = System.currentTimeMillis()
        while (running.get()) {
            try {
                while (true) {
                    val task = selectorQueue.poll() ?: break
                    try { task() } catch (e: Exception) {
                        OmniLogger.log("VPN_SEL_TASK_ERR", "Task error: ${e.message}")
                    }
                }

                val hasUrgentWork = tcpSessions.values.any {
                    it.state == TcpState.CONNECTING || it.unackedSegments.isNotEmpty()
                }
                val hasThrottledWork = throttledTcpSessions.isNotEmpty()
                val liveMeterNeeded = isUiActive && (stateDirty || curSpeedDownBps > 0L || curSpeedUpBps > 0L || prevTickHadSpeed)
                val selectTimeout = when {
                    hasThrottledWork -> 150L
                    hasUrgentWork -> 250L
                    liveMeterNeeded -> 1000L
                    tcpSessions.isNotEmpty() || udpSessions.isNotEmpty() -> 15_000L
                    else -> 60_000L
                }
                val beforeSelect = System.currentTimeMillis()
                val selected = sel.select(selectTimeout)
                val selectElapsed = System.currentTimeMillis() - beforeSelect

                if (selected > 0) {
                    val keys = sel.selectedKeys().iterator()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        keys.remove()
                        if (!key.isValid) continue
                        when (val att = key.attachment()) {
                            is TcpSession -> handleTcpSelection(key, att)
                            is UdpSession -> handleUdpSelection(key, att)
                        }
                    }
                } else if (selectorQueue.isEmpty() && selectElapsed < 5L) {
                    // Guard against tight NIO selector spin
                    Thread.sleep(5)
                }

                val now = System.currentTimeMillis()
                val housekeepInterval = when {
                    hasThrottledWork -> 150L
                    hasUrgentWork -> 250L
                    else -> 1000L
                }
                if (now - lastHousekeepMs >= housekeepInterval) {
                    lastHousekeepMs = now
                    runHousekeeping(now, hasUrgentWork)
                }
            } catch (e: Exception) {
                if (running.get()) {
                    OmniLogger.log("VPN_SEL_ERR", "Selector error: ${e.message}")
                }
            }
        }

        tcpSessions.values.toList().forEach { closeTcpSession(it) }
        udpSessions.values.toList().forEach { closeUdpSession(it) }
        try { sel.close() } catch (_: Exception) {}
    }

    // ==================== PACKET DISPATCH ====================

    private fun handleIncomingTunPacket(pkt: ParsedPacket) {
        val key = FlowKey(pkt.ipVersion, pkt.protocol, pkt.srcIpStr, pkt.srcPort, pkt.dstIpStr, pkt.dstPort)
        if (pkt.protocol == 6) {
            val existing = tcpSessions[key]
            if (existing != null) {
                handleExistingTcpPacket(existing, pkt)
                return
            }
            if (!pkt.isSyn || pkt.isAck) {
                if (!pkt.isRst) {
                    val rst = PacketCodec.buildTcpPacket(
                        ipVersion = pkt.ipVersion,
                        srcIp = pkt.dstIp,
                        srcPort = pkt.dstPort,
                        dstIp = pkt.srcIp,
                        dstPort = pkt.srcPort,
                        seqNum = pkt.ackNum,
                        ackNum = 0L,
                        flags = 0x04, // RST
                        windowSize = 0
                    )
                    writeToTun(rst)
                }
                return
            }
            handleNewTcpSyn(key, pkt)
        } else if (pkt.protocol == 17) {
            val existing = udpSessions[key]
            if (existing != null) {
                existing.lastActivityMs = System.currentTimeMillis()
                sendUdpPayload(existing, pkt)
                return
            }
            handleNewUdpFlow(key, pkt)
        }
    }

    private fun handleNewTcpSyn(key: FlowKey, pkt: ParsedPacket) {
        // Always-on Safe VPN: block DNS-over-TLS (853) and known DoH IPs so browsers stay on Safe DNS
        if (pkt.dstPort == 853 || (pkt.dstPort == 443 && adultFilter.isDohBypassIp(pkt.dstIpStr))) {
            blockedCounter.incrementAndGet()
            if (db.getDenyMode() == DenyMode.RST) {
                val rst = PacketCodec.buildTcpPacket(
                    ipVersion = pkt.ipVersion,
                    srcIp = pkt.dstIp,
                    srcPort = pkt.dstPort,
                    dstIp = pkt.srcIp,
                    dstPort = pkt.srcPort,
                    seqNum = 0L,
                    ackNum = (pkt.seqNum + 1L) and 0xFFFFFFFFL,
                    flags = 0x14,
                    windowSize = 0
                )
                writeToTun(rst)
            }
            return
        }

        val uid = attribution.resolveConnectionOwnerUid(6, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort)
        val appInfo = attribution.resolveAppInfo(uid)
        val knownHost = dnsSniffer.peek(pkt.dstIpStr)?.hostname
        val tgBlocked = telegramBlockedNow
        val tgHit = tgBlocked && (adultFilter.isTelegramIp(pkt.dstIp) || (!knownHost.isNullOrBlank() && adultFilter.isTelegramDomain(knownHost)))
        val adultHit = !knownHost.isNullOrBlank() && adultFilter.isBlockedDomain(knownHost)
        val dohHit = !knownHost.isNullOrBlank() && pkt.dstPort == 443 && adultFilter.isDohBypassDomain(knownHost)
        if (tgHit || adultHit || dohHit) {
            blockedCounter.incrementAndGet()
            if (tgHit || adultHit) {
                recordCustomLog(appInfo, pkt.dstIpStr, knownHost ?: if (tgHit) "Telegram Server" else null, pkt.dstPort, 6, FilterDecision.DENY)
            }
            if (db.getDenyMode() == DenyMode.RST) {
                val rst = PacketCodec.buildTcpPacket(
                    ipVersion = pkt.ipVersion,
                    srcIp = pkt.dstIp,
                    srcPort = pkt.dstPort,
                    dstIp = pkt.srcIp,
                    dstPort = pkt.srcPort,
                    seqNum = 0L,
                    ackNum = (pkt.seqNum + 1L) and 0xFFFFFFFFL,
                    flags = 0x14,
                    windowSize = 0
                )
                writeToTun(rst)
            }
            stateDirty = true
            return
        }

        val decision = db.evaluateRule(currentProfile, appInfo.packages, pkt.dstIpStr, pkt.dstPort, 6, dnsSniffer)

        recordLog(appInfo, pkt, decision)

        when (decision) {
            FilterDecision.ALLOW -> {
                allowedCounter.incrementAndGet()
                val s = TcpSession(key, pkt.ipVersion, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort, appInfo).apply {
                    rcvNxt = (pkt.seqNum + 1L) and 0xFFFFFFFFL
                    appWindow = pkt.windowSize.coerceAtLeast(1024)
                }
                tcpSessions[key] = s
                connectTcpSession(s)
            }
            FilterDecision.DENY -> {
                blockedCounter.incrementAndGet()
                if (db.getDenyMode() == DenyMode.RST) {
                    val rst = PacketCodec.buildTcpPacket(
                        ipVersion = pkt.ipVersion,
                        srcIp = pkt.dstIp,
                        srcPort = pkt.dstPort,
                        dstIp = pkt.srcIp,
                        dstPort = pkt.srcPort,
                        seqNum = 0L,
                        ackNum = (pkt.seqNum + 1L) and 0xFFFFFFFFL,
                        flags = 0x14, // RST + ACK
                        windowSize = 0
                    )
                    writeToTun(rst)
                }
            }
            FilterDecision.PENDING_NEW -> {
                blockedCounter.incrementAndGet()
                val host = dnsSniffer.peek(pkt.dstIpStr)?.hostname
                db.addPending(
                    packages = appInfo.packages,
                    appName = appInfo.leaderAppName,
                    allAppNames = appInfo.allAppNames,
                    uid = uid,
                    serverIp = pkt.dstIpStr,
                    serverHost = host,
                    serverPort = pkt.dstPort,
                    localIp = pkt.srcIpStr,
                    localPort = pkt.srcPort,
                    protocol = 6
                )
                if (host == null && db.isDnsSniffing()) {
                    dnsSniffer.startReverseLookup(pkt.dstIp, pkt.dstIpStr)
                }
                val s = TcpSession(key, pkt.ipVersion, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort, appInfo).apply {
                    rcvNxt = (pkt.seqNum + 1L) and 0xFFFFFFFFL
                    appWindow = pkt.windowSize.coerceAtLeast(1024)
                    state = TcpState.PENDING
                }
                tcpSessions[key] = s
                onPendingAdded(appInfo.leaderAppName)
            }
            FilterDecision.PENDING_DUP -> {
                val s = TcpSession(key, pkt.ipVersion, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort, appInfo).apply {
                    rcvNxt = (pkt.seqNum + 1L) and 0xFFFFFFFFL
                    appWindow = pkt.windowSize.coerceAtLeast(1024)
                    state = TcpState.PENDING
                }
                tcpSessions[key] = s
            }
            FilterDecision.WAIT_DNS -> {
                dnsSniffer.startReverseLookup(pkt.dstIp, pkt.dstIpStr)
                val s = TcpSession(key, pkt.ipVersion, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort, appInfo).apply {
                    rcvNxt = (pkt.seqNum + 1L) and 0xFFFFFFFFL
                    appWindow = pkt.windowSize.coerceAtLeast(1024)
                    state = TcpState.PENDING
                }
                tcpSessions[key] = s
            }
        }
        if (decision != FilterDecision.PENDING_DUP) {
            stateDirty = true
        }
    }

    private fun connectTcpSession(s: TcpSession) {
        val sel = selector ?: return
        val handle = vpnHandle ?: return
        try {
            s.state = TcpState.CONNECTING
            val ch = SocketChannel.open()
            ch.configureBlocking(false)
            if (getEffectiveThrottleBps(s.appInfo) != null) {
                try { ch.socket().receiveBufferSize = 8192 } catch (_: Exception) {}
            }
            if (!handle.protectSocket(ch.socket())) {
                ch.close()
                sendTcpRst(s)
                closeTcpSession(s)
                return
            }
            s.channel = ch
            val remote = InetSocketAddress(InetAddress.getByAddress(s.srvIp), s.srvPort)
            val connectedNow = ch.connect(remote)
            if (connectedNow) {
                s.selKey = ch.register(sel, SelectionKey.OP_READ, s)
                onTcpConnected(s)
            } else {
                s.selKey = ch.register(sel, SelectionKey.OP_CONNECT, s)
            }
        } catch (e: Exception) {
            sendTcpRst(s)
            closeTcpSession(s)
        }
    }

    private fun onTcpConnected(s: TcpSession) {
        s.state = TcpState.ESTABLISHED
        s.synAckSent = true
        s.synAckSentAtMs = System.currentTimeMillis()
        val synAck = PacketCodec.buildTcpPacket(
            ipVersion = s.ipVersion,
            srcIp = s.srvIp,
            srcPort = s.srvPort,
            dstIp = s.appIp,
            dstPort = s.appPort,
            seqNum = s.iss,
            ackNum = s.rcvNxt,
            flags = 0x12, // SYN + ACK
            windowSize = 65535,
            includeSynMssOption = true
        )
        writeToTun(synAck)
        s.selKey?.let { k ->
            if (k.isValid) {
                var ops = SelectionKey.OP_READ
                if (s.appToSockBuf.size() > 0) ops = ops or SelectionKey.OP_WRITE
                k.interestOps(ops)
            }
        }
    }

    private fun handleExistingTcpPacket(s: TcpSession, pkt: ParsedPacket) {
        s.lastActivityMs = System.currentTimeMillis()
        if (pkt.isRst) {
            closeTcpSession(s)
            return
        }
        if (pkt.isSyn && !pkt.isAck) {
            if (s.state == TcpState.ESTABLISHED && s.synAckSent) {
                // Retransmitted SYN -> re-send SYN+ACK
                val synAck = PacketCodec.buildTcpPacket(
                    ipVersion = s.ipVersion,
                    srcIp = s.srvIp,
                    srcPort = s.srvPort,
                    dstIp = s.appIp,
                    dstPort = s.appPort,
                    seqNum = s.iss,
                    ackNum = s.rcvNxt,
                    flags = 0x12,
                    windowSize = 65535,
                    includeSynMssOption = true
                )
                writeToTun(synAck)
            }
            return
        }
        if (s.state != TcpState.ESTABLISHED) return

        s.appWindow = pkt.windowSize.coerceAtLeast(1024)

        if (pkt.payloadLength > 0) {
            recordAppTraffic(s.appInfo, pkt.payloadLength.toLong(), isIncoming = false)
        }

        if (pkt.isAck) {
            val ackDiff = (pkt.ackNum - s.sndUna) and 0xFFFFFFFFL
            if (ackDiff in 1L..0x7FFFFFFFL) {
                s.sndUna = pkt.ackNum
                val iter = s.unackedSegments.iterator()
                while (iter.hasNext()) {
                    val seg = iter.next()
                    val segEnd = (seg.seqStart + seg.data.size.toLong()) and 0xFFFFFFFFL
                    val rem = (segEnd - s.sndUna) and 0xFFFFFFFFL
                    if (rem == 0L || rem > 0x7FFFFFFFL) {
                        s.unackedBytes -= seg.data.size
                        iter.remove()
                    }
                }
                if (s.unackedBytes < 32768) {
                    s.selKey?.let { k ->
                        if (k.isValid) k.interestOps(k.interestOps() or SelectionKey.OP_READ)
                    }
                }
                if (s.finSentToApp && ((s.finSeqToApp - s.sndUna) and 0xFFFFFFFFL) == 0L && s.finFromApp) {
                    closeTcpSession(s)
                    return
                }
            }
        }

        if (pkt.payloadLength > 0 && !s.finFromApp) {
            val seqDiff = (s.rcvNxt - pkt.seqNum) and 0xFFFFFFFFL
            if (seqDiff == 0L) {
                if (!s.sniInspected) {
                    s.sniInspected = true
                    val sni = PacketCodec.extractTlsSni(pkt.raw, pkt.payloadOffset, pkt.payloadLength)
                    if (!sni.isNullOrBlank()) {
                        val tgHit = telegramBlockedNow && adultFilter.isTelegramDomain(sni)
                        val adultHit = adultFilter.isBlockedDomain(sni)
                        val dohHit = s.srvPort == 443 && adultFilter.isDohBypassDomain(sni)
                        if (tgHit || adultHit || dohHit) {
                            blockedCounter.incrementAndGet()
                            if (tgHit || adultHit) {
                                recordCustomLog(s.appInfo, s.key.dstIpStr, sni, s.srvPort, 6, FilterDecision.DENY)
                            }
                            sendTcpRst(s)
                            closeTcpSession(s)
                            stateDirty = true
                            return
                        }
                        if (db.isDnsSniffing()) {
                            dnsSniffer.putForwardMapping(s.key.dstIpStr, sni)
                        }
                    }
                }
                s.appToSockBuf.write(pkt.raw, pkt.payloadOffset, pkt.payloadLength)
                s.rcvNxt = (s.rcvNxt + pkt.payloadLength.toLong()) and 0xFFFFFFFFL
                sendTcpAck(s)
                flushAppToSocket(s)
            } else if (seqDiff in 1L until pkt.payloadLength.toLong()) {
                val skip = seqDiff.toInt()
                val newLen = pkt.payloadLength - skip
                s.appToSockBuf.write(pkt.raw, pkt.payloadOffset + skip, newLen)
                s.rcvNxt = (s.rcvNxt + newLen.toLong()) and 0xFFFFFFFFL
                sendTcpAck(s)
                flushAppToSocket(s)
            } else {
                // Out of order or duplicate -> re-ACK expected rcvNxt
                sendTcpAck(s)
            }
        }

        if (pkt.isFin && !s.finFromApp && pkt.seqNum == s.rcvNxt || (pkt.isFin && !s.finFromApp && ((pkt.seqNum + pkt.payloadLength.toLong()) and 0xFFFFFFFFL) == s.rcvNxt)) {
            s.finFromApp = true
            s.rcvNxt = (s.rcvNxt + 1L) and 0xFFFFFFFFL
            sendTcpAck(s)
            if (s.appToSockBuf.size() == 0) {
                try { s.channel?.shutdownOutput() } catch (_: Exception) {}
                if (s.finSentToApp) {
                    closeTcpSession(s)
                }
            }
        }
    }

    private fun handleTcpSelection(key: SelectionKey, s: TcpSession) {
        val ch = s.channel ?: return
        try {
            if (key.isConnectable) {
                if (ch.finishConnect()) {
                    onTcpConnected(s)
                }
                return
            }
            if (key.isWritable) {
                flushAppToSocket(s)
            }
            if (key.isValid && key.isReadable) {
                readServerToApp(s)
            }
        } catch (_: Exception) {
            sendTcpRst(s)
            closeTcpSession(s)
        }
    }

    private fun flushAppToSocket(s: TcpSession) {
        val ch = s.channel ?: return
        val data = s.appToSockBuf.toByteArray()
        if (data.isEmpty()) {
            s.selKey?.let { k ->
                if (k.isValid) k.interestOps(k.interestOps() and SelectionKey.OP_WRITE.inv())
            }
            if (s.finFromApp) {
                try { ch.shutdownOutput() } catch (_: Exception) {}
            }
            return
        }
        val bb = ByteBuffer.wrap(data)
        val written = ch.write(bb)
        s.appToSockBuf.reset()
        if (bb.hasRemaining()) {
            s.appToSockBuf.write(data, written, bb.remaining())
            s.selKey?.let { k ->
                if (k.isValid) k.interestOps(k.interestOps() or SelectionKey.OP_WRITE)
            }
        } else {
            s.selKey?.let { k ->
                if (k.isValid) k.interestOps(k.interestOps() and SelectionKey.OP_WRITE.inv())
            }
            if (s.finFromApp) {
                try { ch.shutdownOutput() } catch (_: Exception) {}
            }
        }
    }

    private fun readServerToApp(s: TcpSession) {
        val ch = s.channel ?: return
        if (s.unackedBytes >= 32768) {
            s.selKey?.let { k ->
                if (k.isValid) k.interestOps(k.interestOps() and SelectionKey.OP_READ.inv())
            }
            return
        }

        val throttleBps = getEffectiveThrottleBps(s.appInfo)
        if (throttleBps != null) {
            val now = System.currentTimeMillis()
            val bucketKey = s.appInfo.packages.firstOrNull() ?: s.appInfo.leaderAppName
            val bucket = throttleBuckets.getOrPut(bucketKey) {
                RateTokenBucket(throttleBps, minOf(throttleBps, 8192L), now)
            }
            bucket.rateBps = throttleBps
            bucket.refill(now)

            if (bucket.tokens < 512L) {
                s.selKey?.let { k ->
                    if (k.isValid) k.interestOps(k.interestOps() and SelectionKey.OP_READ.inv())
                }
                throttledTcpSessions.add(s)
                return
            }
        }

        selectorReadBuf.clear()
        val maxCap = if (throttleBps != null) {
            val bKey = s.appInfo.packages.firstOrNull() ?: s.appInfo.leaderAppName
            val curTokens = throttleBuckets[bKey]?.tokens ?: minOf(throttleBps, 4096L)
            minOf(4096, curTokens.toInt()).coerceAtLeast(512)
        } else {
            16384
        }
        selectorReadBuf.limit(maxCap)
        val n = ch.read(selectorReadBuf)
        if (n == -1) {
            s.selKey?.let { k ->
                if (k.isValid) k.interestOps(k.interestOps() and SelectionKey.OP_READ.inv())
            }
            if (!s.finSentToApp) {
                s.finSentToApp = true
                val finPkt = PacketCodec.buildTcpPacket(
                    ipVersion = s.ipVersion,
                    srcIp = s.srvIp,
                    srcPort = s.srvPort,
                    dstIp = s.appIp,
                    dstPort = s.appPort,
                    seqNum = s.sndNxt,
                    ackNum = s.rcvNxt,
                    flags = 0x11, // FIN + ACK
                    windowSize = 65535
                )
                s.sndNxt = (s.sndNxt + 1L) and 0xFFFFFFFFL
                s.finSeqToApp = s.sndNxt
                writeToTun(finPkt)
            }
            return
        }
        if (n <= 0) return

        s.lastActivityMs = System.currentTimeMillis()
        val nBytes = n.toLong()
        if (throttleBps != null) {
            val bKey = s.appInfo.packages.firstOrNull() ?: s.appInfo.leaderAppName
            throttleBuckets[bKey]?.let { b ->
                b.tokens = (b.tokens - nBytes).coerceAtLeast(0L)
            }
        }
        bytesInCounter.addAndGet(nBytes)
        globalInSec.addAndGet(nBytes)
        recordAppTraffic(s.appInfo, nBytes, isIncoming = true)
        val raw = selectorReadBuf.array()
        var offset = 0
        val mss = 1400
        while (offset < n) {
            val chunkLen = minOf(mss, n - offset)
            val chunk = raw.copyOfRange(offset, offset + chunkLen)
            val seq = s.sndNxt
            s.sndNxt = (s.sndNxt + chunkLen.toLong()) and 0xFFFFFFFFL
            s.unackedSegments.add(UnackedSegment(seq, chunk, System.currentTimeMillis()))
            s.unackedBytes += chunkLen

            val dataPkt = PacketCodec.buildTcpPacket(
                ipVersion = s.ipVersion,
                srcIp = s.srvIp,
                srcPort = s.srvPort,
                dstIp = s.appIp,
                dstPort = s.appPort,
                seqNum = seq,
                ackNum = s.rcvNxt,
                flags = 0x18, // PSH + ACK
                windowSize = 65535,
                payload = chunk,
                payloadOff = 0,
                payloadLen = chunkLen
            )
            writeToTun(dataPkt)
            offset += chunkLen
        }
    }

    private fun sendTcpAck(s: TcpSession) {
        val ackPkt = PacketCodec.buildTcpPacket(
            ipVersion = s.ipVersion,
            srcIp = s.srvIp,
            srcPort = s.srvPort,
            dstIp = s.appIp,
            dstPort = s.appPort,
            seqNum = s.sndNxt,
            ackNum = s.rcvNxt,
            flags = 0x10,
            windowSize = 65535
        )
        writeToTun(ackPkt)
    }

    private fun sendTcpRst(s: TcpSession) {
        val rstPkt = PacketCodec.buildTcpPacket(
            ipVersion = s.ipVersion,
            srcIp = s.srvIp,
            srcPort = s.srvPort,
            dstIp = s.appIp,
            dstPort = s.appPort,
            seqNum = s.sndNxt,
            ackNum = s.rcvNxt,
            flags = 0x14, // RST + ACK
            windowSize = 0
        )
        writeToTun(rstPkt)
    }

    private fun closeTcpSession(s: TcpSession) {
        s.state = TcpState.CLOSING
        throttledTcpSessions.remove(s)
        tcpSessions.remove(s.key)
        try { s.selKey?.cancel() } catch (_: Exception) {}
        try { s.channel?.close() } catch (_: Exception) {}
        s.selKey = null
        s.channel = null
    }

    // ==================== UDP HANDLING ====================

    private fun handleNewUdpFlow(key: FlowKey, pkt: ParsedPacket) {
        val now = System.currentTimeMillis()
        val cooledUntil = blockedUdpCooldown[key]
        if (cooledUntil != null) {
            if (now < cooledUntil) return
            blockedUdpCooldown.remove(key)
        }
        // Always-on Safe VPN: block DoT (853) and QUIC (UDP 443) so browsers use Safe DNS + TCP TLS SNI
        if (pkt.dstPort == 853 || pkt.dstPort == 443) {
            blockedCounter.incrementAndGet()
            if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
            blockedUdpCooldown[key] = now + 5_000L
            return
        }

        val uid = attribution.resolveConnectionOwnerUid(17, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort)
        val appInfo = attribution.resolveAppInfo(uid)

        val isDnsQuery = pkt.dstPort == 53
        val tgBlocked = telegramBlockedNow
        if (!isDnsQuery && tgBlocked) {
            val knownUdpHost = dnsSniffer.peek(pkt.dstIpStr)?.hostname
            if (adultFilter.isTelegramIp(pkt.dstIp) || (!knownUdpHost.isNullOrBlank() && adultFilter.isTelegramDomain(knownUdpHost))) {
                blockedCounter.incrementAndGet()
                if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
                blockedUdpCooldown[key] = now + 5_000L
                recordCustomLog(appInfo, pkt.dstIpStr, knownUdpHost ?: "Telegram Server", pkt.dstPort, 17, FilterDecision.DENY)
                stateDirty = true
                return
            }
        }
        if (isDnsQuery && pkt.payloadLength >= 13) {
            val qname = adultFilter.extractDnsQueryName(pkt.raw, pkt.payloadOffset, pkt.payloadLength)
            if (!qname.isNullOrBlank()) {
                val tgHit = tgBlocked && adultFilter.isTelegramDomain(qname)
                val adultHit = adultFilter.isBlockedDomain(qname)
                val dohHit = adultFilter.isDohBypassDomain(qname)
                if (tgHit || adultHit || dohHit) {
                    blockedCounter.incrementAndGet()
                    if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
                    blockedUdpCooldown[key] = now + 5_000L
                    if (tgHit || adultHit) {
                        recordCustomLog(appInfo, pkt.dstIpStr, qname, pkt.dstPort, 17, FilterDecision.DENY)
                    }
                    adultFilter.buildNxdomainResponse(pkt.raw, pkt.payloadOffset, pkt.payloadLength)?.let { nx ->
                        val reply = PacketCodec.buildUdpPacket(
                            ipVersion = pkt.ipVersion,
                            srcIp = pkt.dstIp,
                            srcPort = pkt.dstPort,
                            dstIp = pkt.srcIp,
                            dstPort = pkt.srcPort,
                            payload = nx
                        )
                        writeToTun(reply)
                    }
                    stateDirty = true
                    return
                }
            }
        }

        val decision = if (!db.isFilterUdp() || isDnsQuery) {
            // Even for DNS, check if app is explicitly denied; allow system netd DNS under lockdown so VIPs work
            val d = db.evaluateRule(currentProfile, appInfo.packages, pkt.dstIpStr, pkt.dstPort, 17, dnsSniffer)
            val allowSystemDns = isDnsQuery && db.isCellularLockdown() && (appInfo.uid <= 0 || appInfo.isNonPkg)
            if (isDnsQuery && (d != FilterDecision.DENY || allowSystemDns)) FilterDecision.ALLOW
            else if (!db.isFilterUdp()) FilterDecision.ALLOW
            else d
        } else {
            db.evaluateRule(currentProfile, appInfo.packages, pkt.dstIpStr, pkt.dstPort, 17, dnsSniffer)
        }

        if (!isDnsQuery) {
            recordLog(appInfo, pkt, decision)
        }

        when (decision) {
            FilterDecision.ALLOW -> {
                if (!isDnsQuery) allowedCounter.incrementAndGet()
                val sel = selector ?: return
                val handle = vpnHandle ?: return
                try {
                    val ch = DatagramChannel.open()
                    ch.configureBlocking(false)
                    ch.socket().bind(null)
                    if (!handle.protectDatagram(ch.socket())) {
                        ch.close()
                        return
                    }
                    val u = UdpSession(key, pkt.ipVersion, pkt.srcIp, pkt.srcPort, pkt.dstIp, pkt.dstPort, appInfo)
                    u.channel = ch
                    u.selKey = ch.register(sel, SelectionKey.OP_READ, u)
                    udpSessions[key] = u
                    sendUdpPayload(u, pkt)
                } catch (_: Exception) {}
            }
            FilterDecision.DENY -> {
                blockedCounter.incrementAndGet()
                if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
                blockedUdpCooldown[key] = now + 5_000L
            }
            FilterDecision.PENDING_NEW -> {
                blockedCounter.incrementAndGet()
                if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
                blockedUdpCooldown[key] = now + 5_000L
                val host = dnsSniffer.peek(pkt.dstIpStr)?.hostname
                db.addPending(
                    packages = appInfo.packages,
                    appName = appInfo.leaderAppName,
                    allAppNames = appInfo.allAppNames,
                    uid = uid,
                    serverIp = pkt.dstIpStr,
                    serverHost = host,
                    serverPort = pkt.dstPort,
                    localIp = pkt.srcIpStr,
                    localPort = pkt.srcPort,
                    protocol = 17
                )
                if (host == null && db.isDnsSniffing()) {
                    dnsSniffer.startReverseLookup(pkt.dstIp, pkt.dstIpStr)
                }
                onPendingAdded(appInfo.leaderAppName)
            }
            FilterDecision.WAIT_DNS -> {
                if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
                blockedUdpCooldown[key] = now + 5_000L
                dnsSniffer.startReverseLookup(pkt.dstIp, pkt.dstIpStr)
            }
            FilterDecision.PENDING_DUP -> {
                if (blockedUdpCooldown.size >= 512) blockedUdpCooldown.clear()
                blockedUdpCooldown[key] = now + 5_000L
            }
        }
        if (!isDnsQuery && decision != FilterDecision.PENDING_DUP) {
            stateDirty = true
        }
    }

    private fun sendUdpPayload(u: UdpSession, pkt: ParsedPacket) {
        val ch = u.channel ?: return
        try {
            val bb = ByteBuffer.wrap(pkt.raw, pkt.payloadOffset, pkt.payloadLength)
            val dest = InetSocketAddress(InetAddress.getByAddress(u.srvIp), u.srvPort)
            ch.send(bb, dest)
            if (pkt.payloadLength > 0) {
                recordAppTraffic(u.appInfo, pkt.payloadLength.toLong(), isIncoming = false)
            }
        } catch (_: Exception) {
            closeUdpSession(u)
        }
    }

    private fun handleUdpSelection(key: SelectionKey, u: UdpSession) {
        if (!key.isReadable) return
        val ch = u.channel ?: return
        try {
            selectorReadBuf.clear()
            ch.receive(selectorReadBuf) ?: return
            selectorReadBuf.flip()
            val len = selectorReadBuf.remaining()
            if (len <= 0) return

            val now = System.currentTimeMillis()
            val throttleBps = if (u.srvPort != 53) getEffectiveThrottleBps(u.appInfo) else null
            if (throttleBps != null) {
                val bKey = u.appInfo.packages.firstOrNull() ?: u.appInfo.leaderAppName
                val bucket = throttleBuckets.getOrPut(bKey) {
                    RateTokenBucket(throttleBps, minOf(throttleBps, 8192L), now)
                }
                bucket.rateBps = throttleBps
                bucket.refill(now)
                if (bucket.tokens < len.toLong()) {
                    return
                }
                bucket.tokens = (bucket.tokens - len.toLong()).coerceAtLeast(0L)
            }

            u.lastActivityMs = now
            val nBytes = len.toLong()
            bytesInCounter.addAndGet(nBytes)
            globalInSec.addAndGet(nBytes)
            recordAppTraffic(u.appInfo, nBytes, isIncoming = true)

            val payload = ByteArray(len)
            selectorReadBuf.get(payload)

            if (u.srvPort == 53 && db.isDnsSniffing()) {
                dnsSniffer.sniffDnsResponse(payload, 0, len)
            }

            val udpPkt = PacketCodec.buildUdpPacket(
                ipVersion = u.ipVersion,
                srcIp = u.srvIp,
                srcPort = u.srvPort,
                dstIp = u.appIp,
                dstPort = u.appPort,
                payload = payload,
                payloadOff = 0,
                payloadLen = len
            )
            writeToTun(udpPkt)
        } catch (_: Exception) {
            closeUdpSession(u)
        }
    }

    private fun closeUdpSession(u: UdpSession) {
        udpSessions.remove(u.key)
        try { u.selKey?.cancel() } catch (_: Exception) {}
        try { u.channel?.close() } catch (_: Exception) {}
        u.selKey = null
        u.channel = null
    }

    // ==================== HOUSEKEEPING & RETRANSMITS ====================

    private fun recordAppTraffic(appInfo: UidAppInfo, bytes: Long, isIncoming: Boolean) {
        if (bytes <= 0L) return
        val pkg = appInfo.packages.firstOrNull() ?: appInfo.leaderAppName
        appNameCache[pkg] = appInfo.leaderAppName

        if (isIncoming) {
            appInSec.getOrPut(pkg) { AtomicLong() }.addAndGet(bytes)
        } else {
            appOutSec.getOrPut(pkg) { AtomicLong() }.addAndGet(bytes)
        }

        val deltaEntry = uncommittedDeltas.getOrPut(pkg) {
            Triple(appInfo.leaderAppName, AtomicLong(0L), AtomicLong(0L))
        }

        todayBytesCounter.addAndGet(bytes)
        if (currentProfile == NetworkProfile.WIFI) {
            appWifiBytes.getOrPut(pkg) { AtomicLong() }.addAndGet(bytes)
            deltaEntry.second.addAndGet(bytes)
            wifiCycleCounter.addAndGet(bytes)
        } else {
            appMobileBytes.getOrPut(pkg) { AtomicLong() }.addAndGet(bytes)
            deltaEntry.third.addAndGet(bytes)
            mobileCycleCounter.addAndGet(bytes)
        }
        stateDirty = true
    }

    private fun flushUsageToDatabase() {
        if (uncommittedDeltas.isEmpty()) return
        val snapshot = HashMap<String, Triple<String, Long, Long>>()
        for ((pkg, t) in uncommittedDeltas) {
            val wifi = t.second.getAndSet(0L)
            val mob = t.third.getAndSet(0L)
            if (wifi > 0L || mob > 0L) {
                snapshot[pkg] = Triple(t.first, wifi, mob)
            }
        }
        if (snapshot.isNotEmpty()) {
            try {
                db.setMobileCycleBytes(mobileCycleCounter.get())
                db.setWifiCycleBytes(wifiCycleCounter.get())
                db.saveAppUsageTotals(snapshot)
            } catch (_: Exception) {}
        }
    }

    private fun buildAppUsageSnapshot(): List<com.omni.plugin.vpn.model.AppUsageStats> {
        val allPkgs = HashSet<String>().apply {
            addAll(appNameCache.keys)
            addAll(appWifiBytes.keys)
            addAll(appMobileBytes.keys)
            addAll(appLiveDownSpeed.keys)
            addAll(appLiveUpSpeed.keys)
        }

        val list = ArrayList<com.omni.plugin.vpn.model.AppUsageStats>(allPkgs.size)
        for (pkg in allPkgs) {
            val name = appNameCache[pkg] ?: pkg
            val down = appLiveDownSpeed[pkg] ?: 0L
            val up = appLiveUpSpeed[pkg] ?: 0L
            val wifi = appWifiBytes[pkg]?.get() ?: 0L
            val mob = appMobileBytes[pkg]?.get() ?: 0L
            val verdict = hogDetector.getVerdict(pkg)
            list.add(
                com.omni.plugin.vpn.model.AppUsageStats(
                    pkgKey = pkg,
                    appName = name,
                    liveSpeedDownBps = down,
                    liveSpeedUpBps = up,
                    totalWifiBytes = wifi,
                    totalMobileBytes = mob,
                    smoothedSpeedBps = verdict.smoothedSpeedBps,
                    rolling30sBytes = verdict.rolling30sBytes,
                    isHog = verdict.isHog,
                    hogScore = verdict.score,
                    hogReason = verdict.reason
                )
            )
        }
        return list.sortedWith(
            compareByDescending<com.omni.plugin.vpn.model.AppUsageStats> { it.liveSpeedTotalBps }
                .thenByDescending { it.totalBytes }
        )
    }
    private fun runHousekeeping(now: Long, hasUrgentWork: Boolean) {
        if (now - lastSpeedCalcMs >= 1000L) {
            lastSpeedCalcMs = now
            curSpeedDownBps = globalInSec.getAndSet(0L)
            curSpeedUpBps = globalOutSec.getAndSet(0L)

            appLiveDownSpeed.clear()
            if (appInSec.isNotEmpty()) {
                val iter = appInSec.entries.iterator()
                while (iter.hasNext()) {
                    val e = iter.next()
                    val speed = e.value.getAndSet(0L)
                    if (speed > 0L) appLiveDownSpeed[e.key] = speed else iter.remove()
                }
            }

            appLiveUpSpeed.clear()
            if (appOutSec.isNotEmpty()) {
                val iter = appOutSec.entries.iterator()
                while (iter.hasNext()) {
                    val e = iter.next()
                    val speed = e.value.getAndSet(0L)
                    if (speed > 0L) appLiveUpSpeed[e.key] = speed else iter.remove()
                }
            }

            if ((currentProfile == NetworkProfile.MOBILE && (appLiveDownSpeed.isNotEmpty() || appLiveUpSpeed.isNotEmpty())) || hogDetector.hasActiveState()) {
                hogDetector.onTick(now, currentProfile, appLiveDownSpeed, appLiveUpSpeed)
            }

            refreshTelegramLockState()
            val capMb = db.getMobileCapMb()
            if (capMb > 0 && currentProfile == NetworkProfile.MOBILE && db.isAutoLockdownOnCap() && !db.isCellularLockdown()) {
                val capBytes = capMb.toLong() * 1024L * 1024L
                if (mobileCycleCounter.get() >= capBytes) {
                    db.setCellularLockdown(true)
                    db.setAutoLockdownTriggered(true)
                    executeRequeryRules()
                }
            }

            if (now - lastCycleRolloverCheckMs >= 60_000L) {
                lastCycleRolloverCheckMs = now
                val (rolledOver, unlocked) = db.checkAndRolloverCycle()
                if (rolledOver) {
                    mobileCycleCounter.set(0L)
                    wifiCycleCounter.set(0L)
                    todayBytesCounter.set(db.getTodayTotalBytes())
                    cachedHistoryCycles = db.getHistoryCycles()
                    stateDirty = true
                    if (unlocked) executeRequeryRules()
                }
            }
            if (now - lastCycleRolloverCheckMs >= 60_000L || adultFilter.lastSyncMs == 0L) {
                adultFilter.syncIfNeededAsync()
            }

            val hasLiveSpeed = (curSpeedDownBps > 0L || curSpeedUpBps > 0L)
            if (isUiActive && (stateDirty || hasLiveSpeed || prevTickHadSpeed)) {
                prevTickHadSpeed = hasLiveSpeed
                emitState(force = true)
            } else {
                prevTickHadSpeed = hasLiveSpeed
            }
        }

        if (now - lastDbUsageFlushMs >= 5_000L) {
            lastDbUsageFlushMs = now
            flushUsageToDatabase()
            if (blockedUdpCooldown.isNotEmpty()) {
                val cdIter = blockedUdpCooldown.entries.iterator()
                while (cdIter.hasNext()) {
                    if (now >= cdIter.next().value) cdIter.remove()
                }
            }
        }

        val runIdleSweep = now - lastIdleHousekeepMs >= 1000L
        if (runIdleSweep) lastIdleHousekeepMs = now

        // Refill rate limiter buckets and restore read interest on throttled sockets
        if (throttledTcpSessions.isNotEmpty()) {
            val iter = throttledTcpSessions.iterator()
            while (iter.hasNext()) {
                val s = iter.next()
                if (s.state != TcpState.ESTABLISHED || s.channel == null) {
                    iter.remove()
                    continue
                }
                val rateBps = getEffectiveThrottleBps(s.appInfo)
                if (rateBps == null) {
                    s.selKey?.let { k ->
                        if (k.isValid) k.interestOps(k.interestOps() or SelectionKey.OP_READ)
                    }
                    iter.remove()
                    continue
                }
                val bKey = s.appInfo.packages.firstOrNull() ?: s.appInfo.leaderAppName
                val b = throttleBuckets.getOrPut(bKey) { RateTokenBucket(rateBps, minOf(rateBps, 8192L), now) }
                b.rateBps = rateBps
                b.refill(now)
                if (b.tokens >= 512L && s.unackedBytes < 32768) {
                    s.selKey?.let { k ->
                        if (k.isValid) k.interestOps(k.interestOps() or SelectionKey.OP_READ)
                    }
                    iter.remove()
                }
            }
        }

        if (hasUrgentWork || runIdleSweep) {
            val tcpIter = tcpSessions.values.iterator()
            while (tcpIter.hasNext()) {
                val s = tcpIter.next()
                if (runIdleSweep) {
                    if (s.state == TcpState.PENDING && now - s.lastActivityMs > 10_000L) {
                        closeTcpSession(s)
                        continue
                    }
                    if (now - s.lastActivityMs > 600_000L) {
                        sendTcpRst(s)
                        closeTcpSession(s)
                        continue
                    }
                }
                if (s.state == TcpState.ESTABLISHED && s.unackedSegments.isNotEmpty()) {
                    var dropStalledSession = false
                    for (seg in s.unackedSegments) {
                        if (seg.retries >= 5 && now - seg.lastSentMs > 2_000L) {
                            dropStalledSession = true
                            break
                        }
                        if (now - seg.lastSentMs > 250L && seg.retries < 5) {
                            seg.lastSentMs = now
                            seg.retries++
                            val pkt = PacketCodec.buildTcpPacket(
                                ipVersion = s.ipVersion,
                                srcIp = s.srvIp,
                                srcPort = s.srvPort,
                                dstIp = s.appIp,
                                dstPort = s.appPort,
                                seqNum = seg.seqStart,
                                ackNum = s.rcvNxt,
                                flags = 0x18,
                                windowSize = 65535,
                                payload = seg.data,
                                payloadOff = 0,
                                payloadLen = seg.data.size
                            )
                            writeToTun(pkt)
                        }
                    }
                    if (dropStalledSession) {
                        sendTcpRst(s)
                        closeTcpSession(s)
                    }
                }
            }
        }

        if (runIdleSweep && udpSessions.isNotEmpty()) {
            val udpIter = udpSessions.values.iterator()
            while (udpIter.hasNext()) {
                val u = udpIter.next()
                val maxIdle = if (u.srvPort == 53) 10_000L else 30_000L
                if (now - u.lastActivityMs > maxIdle) {
                    closeUdpSession(u)
                }
            }
        }
    }

    private fun updateLogsHostname(serverIp: String, hostname: String) {
        var updated = false
        synchronized(accessLogs) {
            for (i in accessLogs.indices) {
                val item = accessLogs[i]
                if (item.serverIp == serverIp && item.serverHost.isNullOrBlank()) {
                    accessLogs[i] = item.copy(serverHost = hostname)
                    updated = true
                }
            }
        }
        if (updated) {
            logRevision.incrementAndGet()
            stateDirty = true
            if (isUiActive) {
                try { selector?.wakeup() } catch (_: Exception) {}
            }
        }
    }
    private fun recordLog(appInfo: UidAppInfo, pkt: ParsedPacket, decision: FilterDecision) {
        val host = dnsSniffer.peek(pkt.dstIpStr)?.hostname
        if (host == null && isUiActive && db.isDnsSniffing() && pkt.dstPort != 53) {
            dnsSniffer.startReverseLookup(pkt.dstIp, pkt.dstIpStr)
        }
        val item = AccessLogItem(
            id = logIdSeq.getAndIncrement(),
            timestamp = System.currentTimeMillis(),
            appName = appInfo.leaderAppName,
            pkgKey = appInfo.packages.firstOrNull() ?: "unknown",
            uid = appInfo.uid,
            serverIp = pkt.dstIpStr,
            serverHost = host,
            serverPort = pkt.dstPort,
            protocol = pkt.protocol,
            decision = decision,
            profile = currentProfile
        )
        synchronized(accessLogs) {
            accessLogs.add(0, item)
            if (accessLogs.size > 300) {
                accessLogs.removeAt(accessLogs.lastIndex)
            }
        }
        logRevision.incrementAndGet()
    }
    private fun recordCustomLog(
        appInfo: UidAppInfo,
        serverIp: String,
        serverHost: String?,
        serverPort: Int,
        protocol: Int,
        decision: FilterDecision
    ) {
        val item = AccessLogItem(
            id = logIdSeq.getAndIncrement(),
            timestamp = System.currentTimeMillis(),
            appName = appInfo.leaderAppName,
            pkgKey = appInfo.packages.firstOrNull() ?: "unknown",
            uid = appInfo.uid,
            serverIp = serverIp,
            serverHost = serverHost,
            serverPort = serverPort,
            protocol = protocol,
            decision = decision,
            profile = currentProfile
        )
        synchronized(accessLogs) {
            accessLogs.add(0, item)
            if (accessLogs.size > 300) {
                accessLogs.removeAt(accessLogs.lastIndex)
            }
        }
        logRevision.incrementAndGet()
    }
}