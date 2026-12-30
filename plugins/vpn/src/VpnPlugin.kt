package com.omni.plugin.vpn

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.hub.api.VpnDispatcher
import com.omni.hub.api.VpnServiceHandle
import com.omni.hub.api.VpnSessionListener
import com.omni.plugin.vpn.db.VpnDatabase
import com.omni.plugin.vpn.engine.AdultContentFilter
import com.omni.plugin.vpn.engine.ProxyEngine
import com.omni.plugin.vpn.model.AccessLogItem
import com.omni.plugin.vpn.model.AppPolicyItem
import com.omni.plugin.vpn.model.FirewallRule
import com.omni.plugin.vpn.model.NetworkProfile
import com.omni.plugin.vpn.model.PendingConnection
import com.omni.plugin.vpn.model.RuleAction
import com.omni.plugin.vpn.model.VpnRuntimeState
import com.omni.plugin.vpn.model.AppUsageStats
import com.omni.plugin.vpn.model.BundleCycleMode
import com.omni.plugin.vpn.model.UsageTimeframe
import com.omni.plugin.vpn.policy.AppAttribution
import com.omni.plugin.vpn.ui.VpnRootScreen
import java.util.concurrent.Executors

class VpnPlugin : PluginEntry() {

    private var db: VpnDatabase? = null
    private var attribution: AppAttribution? = null
    private var engine: ProxyEngine? = null
    private var adultFilter: AdultContentFilter? = null
    private var appContext: Context? = null
    private var hostBridge: HostBridge? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile private var isUiVisible: Boolean = false
    @Volatile private var userRequestedStop: Boolean = false

    private var runtimeState by mutableStateOf(VpnRuntimeState())
    private val appsState = mutableStateListOf<AppPolicyItem>()
    private val pendingState = mutableStateListOf<PendingConnection>()
    private val logsState = mutableStateListOf<AccessLogItem>()
    private val globalRulesState = mutableStateListOf<FirewallRule>()
    private var selectedTimeframe by mutableStateOf(UsageTimeframe.TODAY)
    private val timeframeUsageState = mutableStateListOf<AppUsageStats>()
    private var lastTimeframeSyncMs: Long = 0L
    private var lastSeenLogRevision: Long = -1L
    private fun isForcedVpnLocked(ctx: Context?): Boolean {
        val c = (ctx ?: appContext)?.applicationContext ?: return false
        val prefs = c.getSharedPreferences("omni_focus_shield_ipc", Context.MODE_PRIVATE)
        val forced = prefs.getBoolean("forced_vpn_active", false)
        return forced && !com.omni.hub.api.AccessibilityDispatcher.isServiceActive(c)
    }
    private fun ensureInitialized(context: Context, bridge: HostBridge, dataDirOverride: String? = null) {
        val ctx = context.applicationContext
        appContext = ctx
        hostBridge = bridge
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(8850)
        } catch (_: Exception) {}

        if (db == null) {
            val resolvedDir = dataDirOverride ?: bridge.getPluginDir()
            val database = VpnDatabase(ctx, resolvedDir)
            val attr = AppAttribution(ctx, database)
            val filter = AdultContentFilter(ctx, resolvedDir) {
                mainHandler.post {
                    runtimeState = runtimeState.copy(
                        adultDomainCount = adultFilter?.domainCount ?: 0,
                        adultLastSyncMs = adultFilter?.lastSyncMs ?: 0L,
                        adultSyncing = adultFilter?.isSyncing == true
                    )
                    engine?.emitState()
                }
            }
            db = database
            attribution = attr
            adultFilter = filter
            filter.ensureReadyAndSyncAsync()
            engine = ProxyEngine(
                context = ctx,
                db = database,
                attribution = attr,
                adultFilter = filter,
                onStateUpdate = { next ->
                    mainHandler.post {
                        if (!isUiVisible) {
                            if (runtimeState.isRunning != next.isRunning || runtimeState.isStarting != next.isStarting) {
                                runtimeState = runtimeState.copy(
                                    isRunning = next.isRunning,
                                    isStarting = next.isStarting
                                )
                            }
                            return@post
                        }
                        val (allowedApps, blockedApps) = computeAppCounts(next.profile, next.wifiAllowByDefault)
                        runtimeState = next.copy(
                            allowedAppsCount = allowedApps,
                            blockedAppsCount = blockedApps
                        )
                        refreshPendingAndLogs()
                        val now = System.currentTimeMillis()
                        if (selectedTimeframe != UsageTimeframe.ALL_TIME &&
                            selectedTimeframe != UsageTimeframe.HISTORY &&
                            now - lastTimeframeSyncMs >= 5_000L
                        ) {
                            lastTimeframeSyncMs = now
                            refreshTimeframeUsage(selectedTimeframe, flushFirst = false)
                        }
                    }
                },
                onPendingAdded = { _ ->
                    if (isUiVisible) {
                        mainHandler.post {
                            if (isUiVisible) refreshPendingAndLogs()
                        }
                    }
                }
            )
            VpnDispatcher.setListener(object : VpnSessionListener {
                override fun onVpnHandleReady(handle: VpnServiceHandle) {
                    if (userRequestedStop || (db?.wasVpnWanted() != true && !isForcedVpnLocked(ctx))) {
                        handle.stopVpnService()
                        return
                    }
                    if (engine?.start(handle) == true) {
                        db?.setVpnWanted(true)
                        mainHandler.post {
                            runtimeState = runtimeState.copy(isRunning = true, isStarting = false)
                        }
                    }
                }

                override fun onVpnRevoked() {
                    val locked = isForcedVpnLocked(ctx)
                    userRequestedStop = !locked
                    if (!locked) {
                        db?.setVpnWanted(false)
                    }
                    engine?.stop()
                    mainHandler.post {
                        runtimeState = runtimeState.copy(isRunning = false, isStarting = false)
                    }
                }
            })

            // Live state recovery on plugin reload or startup
            val activeHandle = VpnDispatcher.getActiveHandle()
            if (activeHandle != null) {
                val wanted = database.wasVpnWanted() || isForcedVpnLocked(ctx)
                if (wanted) {
                    userRequestedStop = false
                    if (engine?.start(activeHandle) == true) {
                        database.setVpnWanted(true)
                        runtimeState = runtimeState.copy(isRunning = true, isStarting = false)
                    }
                } else {
                    userRequestedStop = true
                    activeHandle.stopVpnService()
                    runtimeState = runtimeState.copy(isRunning = false, isStarting = false)
                }
            } else if (database.wasVpnWanted() || isForcedVpnLocked(ctx)) {
                if (bridge.isVpnPrepared() && !runtimeState.isRunning) {
                    startVpn(bridge)
                }
            }
        }
        refreshAllUiData()
    }

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        ensureInitialized(context, bridge)
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                androidx.compose.runtime.DisposableEffect(Unit) {
                    isUiVisible = true
                    engine?.setUiActive(true)
                    onDispose {
                        isUiVisible = false
                        engine?.setUiActive(false)
                    }
                }
                VpnRootScreen(
                    state = runtimeState,
                    apps = appsState,
                    pending = pendingState,
                    logs = logsState,
                    globalRules = globalRulesState,
                    onToggleVpn = { toggleVpn(bridge) },
                    onRefreshApps = {
                        attribution?.clearCache()
                        refreshAllUiData()
                    },
                    onSetAppPolicy = { app, profile, action ->
                        // Instant UI update first so chips never feel frozen
                        applyOptimisticAppPolicy(app.packages, profile, action)
                        if (action != RuleAction.NONE) {
                            pendingState.removeAll { p -> p.pkgsList().any { app.packages.contains(it) } }
                        }
                        if (action == RuleAction.DENY) {
                            engine?.dismissHogForPackages(app.packages)
                        }
                        syncCountsIntoRuntimeState()

                        ioExecutor.execute {
                            db?.setAppPolicy(app.packages, app.appName, profile, action)
                            if (action != RuleAction.NONE) {
                                db?.removePendingForPackages(app.packages)
                            }
                            engine?.requeryRules()
                            val remaining = db?.getPendingConnections() ?: emptyList()
                            mainHandler.post {
                                pendingState.clear()
                                pendingState.addAll(remaining)
                                syncCountsIntoRuntimeState()
                            }
                        }
                    },
                    onAddCustomRule = { pkgs, appName, host, port, proto, wifi, mobile, priority ->
                        ioExecutor.execute {
                            db?.addRule(pkgs, appName, host, port, proto, wifi, mobile, priority)
                            engine?.requeryRules()
                            refreshAllUiData()
                        }
                    },
                    onDeleteRule = { id ->
                        ioExecutor.execute {
                            db?.deleteRule(id)
                            engine?.requeryRules()
                            refreshAllUiData()
                        }
                    },
                    onResolvePending = { item, allow, wholeApp ->
                        val act = if (allow) RuleAction.ALLOW else RuleAction.DENY
                        val pkgs = item.pkgsList()
                        val activeProfile = engine?.currentProfile ?: attribution?.resolveCurrentProfile() ?: NetworkProfile.MOBILE
                        if (wholeApp) {
                            applyOptimisticAppPolicy(pkgs, activeProfile, act)
                            pendingState.removeAll { p -> p.pkgsList().any { pkgs.contains(it) } }
                        } else {
                            pendingState.removeAll { it.id == item.id }
                        }
                        syncCountsIntoRuntimeState()

                        ioExecutor.execute {
                            if (wholeApp) {
                                db?.setAppPolicy(pkgs, item.appName, activeProfile, act)
                                db?.removePendingForPackages(pkgs)
                            } else {
                                val host = item.serverHost?.takeIf { it.isNotBlank() } ?: item.serverIp
                                db?.addRule(pkgs, item.appName, host, item.serverPort, item.protocol, act, act, 0)
                                db?.removePending(item.id)
                            }
                            engine?.requeryRules()
                            val remaining = db?.getPendingConnections() ?: emptyList()
                            mainHandler.post {
                                pendingState.clear()
                                pendingState.addAll(remaining)
                                syncCountsIntoRuntimeState()
                            }
                            refreshAllUiData()
                        }
                    },
                    onClearPending = {
                        pendingState.clear()
                        syncCountsIntoRuntimeState()
                        ioExecutor.execute {
                            db?.clearAllPending()
                            engine?.requeryRules()
                        }
                    },
                    onUpdateDenyMode = { m ->
                        db?.setDenyMode(m)
                        runtimeState = runtimeState.copy(denyMode = m)
                        engine?.emitState()
                    },
                    onUpdateFilterUdp = { v ->
                        db?.setFilterUdp(v)
                        runtimeState = runtimeState.copy(filterUdp = v)
                        engine?.requeryRules()
                        engine?.emitState()
                    },
                    onUpdateBlockIpv6 = { v ->
                        db?.setBlockIpv6(v)
                        runtimeState = runtimeState.copy(blockIpv6 = v)
                        engine?.emitState()
                    },
                    onUpdateDnsSniffing = { v ->
                        db?.setDnsSniffing(v)
                        runtimeState = runtimeState.copy(dnsSniffing = v)
                        engine?.emitState()
                    },
                    onUpdateAutoStart = { v ->
                        db?.setAutoStart(v)
                        runtimeState = runtimeState.copy(autoStartVpn = v)
                        engine?.emitState()
                    },
                    onUpdateWifiAllowByDefault = { v ->
                        db?.setWifiAllowByDefault(v)
                        runtimeState = runtimeState.copy(wifiAllowByDefault = v)
                        syncCountsIntoRuntimeState()
                        engine?.requeryRules()
                        engine?.emitState()
                    },
                    onExportJson = {
                        val json = db?.exportRulesJson() ?: "{}"
                        bridge.copyToClipboard(json)
                    },
                    onImportJson = { raw ->
                        ioExecutor.execute {
                            try {
                                val n = db?.importRulesJson(raw) ?: 0
                                engine?.requeryRules()
                                refreshAllUiData()
                                mainHandler.post {
                                    bridge.showToast("Imported $n rules & settings")
                                }
                            } catch (e: Exception) {
                                mainHandler.post {
                                    bridge.showToast("Import failed: ${e.message}")
                                }
                            }
                        }
                    },
                    onMuteHog = { pkgKey -> engine?.muteHog(pkgKey) },
                    onUnmuteHog = { pkgKey -> engine?.unmuteHog(pkgKey) },
                    onUnmuteAllHogs = { engine?.unmuteAllHogs() },
                    selectedTimeframe = selectedTimeframe,
                    timeframeUsage = timeframeUsageState,
                    onSelectTimeframe = { tf ->
                        selectedTimeframe = tf
                        refreshTimeframeUsage(tf, flushFirst = true)
                    },
                    onToggleAppVip = { app ->
                        val nextVip = !app.isVip
                        for (i in appsState.indices) {
                            if (appsState[i].packages.any { app.packages.contains(it) }) {
                                appsState[i] = appsState[i].copy(isVip = nextVip)
                            }
                        }
                        ioExecutor.execute {
                            db?.setAppVip(app.packages, app.appName, nextVip)
                            engine?.requeryRules()
                            mainHandler.post {
                                syncCountsIntoRuntimeState()
                                engine?.emitState()
                            }
                        }
                    },
                    onUpdateCycleMode = { mode ->
                        db?.setBundleCycleMode(mode)
                        runtimeState = runtimeState.copy(cycleMode = mode)
                        engine?.emitState()
                    },
                    onArchiveCycle = {
                        ioExecutor.execute {
                            val eng = engine
                            if (eng != null) {
                                eng.archiveCycleAndReset()
                            } else {
                                db?.archiveAndResetCycle(manual = true)
                            }
                            mainHandler.post {
                                syncCountsIntoRuntimeState()
                                refreshTimeframeUsage(selectedTimeframe, flushFirst = false)
                                bridge.showToast("Cycle saved to History")
                            }
                        }
                    },
                    onDeleteHistoryCycle = { id ->
                        ioExecutor.execute {
                            db?.deleteHistoryCycle(id)
                            mainHandler.post {
                                syncCountsIntoRuntimeState()
                                engine?.emitState()
                            }
                        }
                    },
                    onResetUsageStats = {
                        ioExecutor.execute {
                            val eng = engine
                            if (eng != null) {
                                eng.resetUsageStats()
                            } else {
                                db?.clearAppUsageHistory()
                                db?.setMobileCycleBytes(0L)
                            }
                            mainHandler.post {
                                timeframeUsageState.clear()
                                syncCountsIntoRuntimeState()
                                bridge.showToast("All usage history wiped")
                            }
                        }
                    },
                    onClearAccessLogs = {
                        engine?.clearAccessLogs()
                        logsState.clear()
                    },
                    onToggleCellularLockdown = { enabled ->
                        db?.setCellularLockdown(enabled)
                        runtimeState = runtimeState.copy(cellularLockdown = enabled)
                        engine?.setCellularLockdown(enabled)
                    },
                    onUpdateMobileCapMb = { mb ->
                        db?.setMobileCapMb(mb)
                        runtimeState = runtimeState.copy(mobileCapMb = mb)
                        engine?.emitState()
                    },
                    onUpdateAutoLockdownOnCap = { enabled ->
                        db?.setAutoLockdownOnCap(enabled)
                        runtimeState = runtimeState.copy(autoLockdownOnCap = enabled)
                        engine?.emitState()
                    },
                    onSyncAdultList = {
                        adultFilter?.syncIfNeededAsync(force = true)
                    },
                    onUpdateGlobalThrottle = { enabled, kbps ->
                        db?.setGlobalThrottleEnabled(enabled)
                        db?.setGlobalThrottleKbps(kbps)
                        runtimeState = runtimeState.copy(
                            globalThrottleEnabled = enabled,
                            globalThrottleKbps = kbps
                        )
                        engine?.syncThrottleConfig()
                        bridge.vibrate(35L)
                        bridge.showToast(if (enabled) "Global speed limit: $kbps KB/s" else "Global speed limit off")
                    },
                    onSetAppThrottle = { app, isThrottled, kbps ->
                        for (i in appsState.indices) {
                            if (appsState[i].packages.any { app.packages.contains(it) }) {
                                appsState[i] = appsState[i].copy(isThrottled = isThrottled, throttleKbps = kbps)
                            }
                        }
                        bridge.vibrate(35L)
                        val label = if (!isThrottled) {
                            "${app.appName}: Full speed"
                        } else if (kbps > 0) {
                            "${app.appName}: Limited to $kbps KB/s"
                        } else {
                            "${app.appName}: Limited to ${runtimeState.globalThrottleKbps} KB/s"
                        }
                        bridge.showToast(label)
                        ioExecutor.execute {
                            db?.setAppThrottle(app.packages, app.appName, isThrottled, kbps)
                            engine?.syncThrottleConfig()
                            mainHandler.post {
                                syncCountsIntoRuntimeState()
                                engine?.emitState()
                            }
                        }
                    },
                    onClose = { bridge.close() }
                )
            }
        }
    }

    override fun onStart(context: Context, bridge: HostBridge, baseDir: String) {
        ensureInitialized(context, bridge)
        if (db?.isAutoStart() == true || db?.wasVpnWanted() == true) {
            if (bridge.isVpnPrepared() && !runtimeState.isRunning) {
                startVpn(bridge)
            }
        }
    }

    override fun onStop(context: Context) {
        isUiVisible = false
        engine?.setUiActive(false)
        // Persist latest usage counters immediately whenever the UI closes/backgrounds
        ioExecutor.execute {
            engine?.flushUsageNow()
        }
    }

    override fun onSystemEvent(event: String, payload: Map<String, Any>) {
        val ctx = (payload["context"] as? Context) ?: appContext ?: return
        val bridge = (payload["bridge"] as? HostBridge) ?: hostBridge ?: return
        val vpnDataDir = java.io.File(
            ctx.applicationContext.getDir("plugins_data", Context.MODE_PRIVATE),
            "vpn"
        ).apply { mkdirs() }.absolutePath
        ensureInitialized(ctx, bridge, vpnDataDir)

        when (event) {
            "FORCE_TEARDOWN" -> {
                userRequestedStop = false
                VpnDispatcher.setListener(null)
                engine?.stop()
            }
            "START_VPN" -> {
                if (!runtimeState.isRunning && !runtimeState.isStarting && engine?.isRunningNow() != true && !bridge.isVpnServiceRunning()) {
                    startVpn(bridge)
                }
            }
            "STOP_FORCED_VPN" -> {
                if (!isForcedVpnLocked(ctx)) {
                    userRequestedStop = true
                    db?.setVpnWanted(false)
                    engine?.stop()
                    bridge.stopVpnService()
                    mainHandler.post {
                        runtimeState = runtimeState.copy(isRunning = false, isStarting = false)
                    }
                }
            }
            "VPN_AUTO_RESUME" -> {
                if ((db?.wasVpnWanted() == true || isForcedVpnLocked(ctx)) && bridge.isVpnPrepared() && !runtimeState.isRunning) {
                    startVpn(bridge)
                } else if (!isForcedVpnLocked(ctx)) {
                    userRequestedStop = true
                    engine?.stop()
                    bridge.stopVpnService()
                }
            }
            "TOGGLE_VPN" -> {
                toggleVpn(bridge)
            }
            "TELEGRAM_POLICY_CHANGED" -> {
                engine?.notifyTelegramPolicyChanged()
            }
        }
    }

    private fun applyOptimisticAppPolicy(packages: List<String>, profile: NetworkProfile?, action: RuleAction) {
        for (i in appsState.indices) {
            val item = appsState[i]
            if (item.packages.any { packages.contains(it) }) {
                appsState[i] = item.copy(
                    wifiAction = if (profile == NetworkProfile.WIFI || profile == null) action else item.wifiAction,
                    mobileAction = if (profile == NetworkProfile.MOBILE || profile == null) action else item.mobileAction
                )
            }
        }
    }

    private fun computeAppCounts(profile: NetworkProfile, wifiDefaultAllow: Boolean): Pair<Int, Int> {
        var allowed = 0
        var blocked = 0
        for (app in appsState) {
            val raw = if (profile == NetworkProfile.WIFI) app.wifiAction else app.mobileAction
            val eff = if (profile == NetworkProfile.WIFI && wifiDefaultAllow && raw == RuleAction.NONE) {
                RuleAction.ALLOW
            } else {
                raw
            }
            if (eff == RuleAction.ALLOW) allowed++
            else if (eff == RuleAction.DENY) blocked++
        }
        return allowed to blocked
    }

    private fun syncCountsIntoRuntimeState() {
        val database = db ?: return
        val curProfile = engine?.currentProfile ?: attribution?.resolveCurrentProfile() ?: runtimeState.profile
        val wifiDef = database.isWifiAllowByDefault()
        val (allowedApps, blockedApps) = computeAppCounts(curProfile, wifiDef)
        val isEngRunning = engine?.isRunningNow() ?: runtimeState.isRunning
        runtimeState = runtimeState.copy(
            isRunning = isEngRunning,
            profile = curProfile,
            allowedAppsCount = allowedApps,
            blockedAppsCount = blockedApps,
            pendingCount = pendingState.size,
            denyMode = database.getDenyMode(),
            filterUdp = database.isFilterUdp(),
            blockIpv6 = database.isBlockIpv6(),
            dnsSniffing = database.isDnsSniffing(),
            autoStartVpn = database.isAutoStart(),
            wifiAllowByDefault = wifiDef,
            cellularLockdown = database.isCellularLockdown(),
            mobileCapMb = database.getMobileCapMb(),
            mobileCycleBytes = engine?.getMobileCycleBytes() ?: database.getMobileCycleBytes(),
            autoLockdownOnCap = database.isAutoLockdownOnCap(),
            vipCount = database.getVipCount(),
            cycleMode = database.getBundleCycleMode(),
            historyCycles = database.getHistoryCycles(),
            todayBytes = database.getTodayTotalBytes(),
            adultDomainCount = adultFilter?.domainCount ?: 0,
            adultLastSyncMs = adultFilter?.lastSyncMs ?: 0L,
            adultSyncing = adultFilter?.isSyncing == true,
            globalThrottleEnabled = database.isGlobalThrottleEnabled(),
            globalThrottleKbps = database.getGlobalThrottleKbps(),
            throttledAppsCount = database.getThrottledApps().size
        )
    }

    private fun toggleVpn(bridge: HostBridge) {
        if (runtimeState.isRunning || runtimeState.isStarting || engine?.isRunningNow() == true || bridge.isVpnServiceRunning()) {
            if (isForcedVpnLocked(appContext)) {
                bridge.showToast("🛡️ VPN locked ON during curfew while Accessibility is disabled!")
                bridge.vibrate(120L)
                return
            }
            userRequestedStop = true
            db?.setVpnWanted(false)
            engine?.stop()
            bridge.stopVpnService()
            runtimeState = runtimeState.copy(isRunning = false, isStarting = false)
        } else {
            startVpn(bridge)
        }
    }

    private fun startVpn(bridge: HostBridge) {
        userRequestedStop = false
        db?.setVpnWanted(true)
        if (Build.VERSION.SDK_INT >= 33 && !bridge.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            bridge.requestPermission(Manifest.permission.POST_NOTIFICATIONS) {
                proceedStartVpn(bridge)
            }
        } else {
            proceedStartVpn(bridge)
        }
    }

    private fun proceedStartVpn(bridge: HostBridge) {
        runtimeState = runtimeState.copy(isStarting = true)
        bridge.prepareVpn { granted ->
            if (!granted || userRequestedStop) {
                db?.setVpnWanted(false)
                runtimeState = runtimeState.copy(isStarting = false, isRunning = false)
                if (!granted) bridge.showToast("VPN permission required")
                return@prepareVpn
            }
            bridge.startVpnService { handle ->
                if (userRequestedStop) {
                    handle?.stopVpnService()
                    runtimeState = runtimeState.copy(isStarting = false, isRunning = false)
                    return@startVpnService
                }
                if (handle == null) {
                    db?.setVpnWanted(false)
                    runtimeState = runtimeState.copy(isStarting = false, isRunning = false)
                    bridge.showToast("Failed starting VPN service")
                } else if (engine?.start(handle) == true) {
                    db?.setVpnWanted(true)
                }
            }
        }
    }

    private fun refreshAllUiData() {
        val attr = attribution ?: return
        val database = db ?: return
        ioExecutor.execute {
            database.checkAndRolloverCycle()
            val loadedApps = attr.loadAllAppItems()
            val globals = database.getAllRules().filter { it.pkgKey == "*" }
            val pend = database.getPendingConnections()
            val savedUsage = if (runtimeState.isRunning) null else database.getUsageByTimeframe(com.omni.plugin.vpn.model.UsageTimeframe.ALL_TIME)
            mainHandler.post {
                appsState.clear()
                appsState.addAll(loadedApps)
                globalRulesState.clear()
                globalRulesState.addAll(globals)
                pendingState.clear()
                pendingState.addAll(pend)
                if (savedUsage != null) {
                    runtimeState = runtimeState.copy(appUsageList = savedUsage)
                }
                syncCountsIntoRuntimeState()
                refreshTimeframeUsage(selectedTimeframe, flushFirst = false)
                engine?.emitState()
            }
        }
    }

    private fun refreshTimeframeUsage(tf: UsageTimeframe, flushFirst: Boolean) {
        val database = db ?: return
        if (tf == UsageTimeframe.HISTORY) return
        ioExecutor.execute {
            if (flushFirst && runtimeState.isRunning) {
                engine?.flushUsageNow()
            }
            val list = database.getUsageByTimeframe(tf)
            mainHandler.post {
                if (selectedTimeframe == tf) {
                    timeframeUsageState.clear()
                    timeframeUsageState.addAll(list)
                }
            }
        }
    }

    private fun refreshPendingAndLogs() {
        val database = db ?: return
        val pend = database.getPendingConnections()
        if (pend != pendingState.toList()) {
            pendingState.clear()
            pendingState.addAll(pend)
        }
        val eng = engine
        val rev = eng?.logRevision?.get() ?: 0L
        val snap = eng?.let {
            synchronized(it.accessLogs) { it.accessLogs.toList() }
        } ?: emptyList()
        if (rev != lastSeenLogRevision || snap.size != logsState.size) {
            lastSeenLogRevision = rev
            logsState.clear()
            logsState.addAll(snap)
        }
    }
}