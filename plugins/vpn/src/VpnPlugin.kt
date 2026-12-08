package com.omni.plugin.vpn

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.core.app.NotificationCompat
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.hub.api.VpnDispatcher
import com.omni.hub.api.VpnServiceHandle
import com.omni.hub.api.VpnSessionListener
import com.omni.plugin.vpn.db.VpnDatabase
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
    private var appContext: Context? = null
    private var hostBridge: HostBridge? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var notifReceiverRegistered = false

    @Volatile private var isUiVisible: Boolean = false
    @Volatile private var userRequestedStop: Boolean = false
    @Volatile private var carouselPkgKey: String? = null
    @Volatile private var carouselLockTimeMs: Long = 0L
    @Volatile private var carouselRotations: Int = 0
    private val carouselRunnable = Runnable {
        advanceCarouselNotification()
    }

    private var runtimeState by mutableStateOf(VpnRuntimeState())
    private val appsState = mutableStateListOf<AppPolicyItem>()
    private val pendingState = mutableStateListOf<PendingConnection>()
    private val logsState = mutableStateListOf<AccessLogItem>()
    private val globalRulesState = mutableStateListOf<FirewallRule>()
    private var selectedTimeframe by mutableStateOf(UsageTimeframe.TODAY)
    private val timeframeUsageState = mutableStateListOf<AppUsageStats>()
    private var lastTimeframeSyncMs: Long = 0L

    private val notifActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            if (action != ACTION_NOTIF_ALLOW && action != ACTION_NOTIF_DENY) return
            val pkgs = intent.getStringArrayExtra(EXTRA_PKGS)?.toList()?.filter { it.isNotBlank() } ?: return
            val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: pkgs.firstOrNull() ?: "App"
            val allow = action == ACTION_NOTIF_ALLOW
            val ruleAct = if (allow) RuleAction.ALLOW else RuleAction.DENY
            val activeProfile = engine?.currentProfile ?: attribution?.resolveCurrentProfile() ?: NetworkProfile.WIFI

            // Clear locked carousel target so next pending app takes over immediately
            carouselPkgKey = null
            carouselLockTimeMs = 0L
            carouselRotations = 0
            mainHandler.removeCallbacks(carouselRunnable)

            // Optimistic UI update immediately
            applyOptimisticAppPolicy(pkgs, activeProfile, ruleAct)
            pendingState.removeAll { p -> p.pkgsList().any { pkgs.contains(it) } }

            ioExecutor.execute {
                db?.setAppPolicy(pkgs, appName, activeProfile, ruleAct)
                db?.removePendingForPackages(pkgs)
                engine?.requeryRules()
                val remaining = db?.getPendingConnections() ?: emptyList()
                mainHandler.post {
                    pendingState.clear()
                    pendingState.addAll(remaining)
                    syncCountsIntoRuntimeState()
                    if (remaining.isEmpty()) {
                        clearPendingNotification()
                    } else {
                        showPendingNotification(context.applicationContext, remaining)
                    }
                }
            }
        }
    }

    private fun ensureInitialized(context: Context, bridge: HostBridge) {
        val ctx = context.applicationContext
        appContext = ctx
        hostBridge = bridge
        registerNotifReceiver(ctx)

        if (db == null) {
            val database = VpnDatabase(ctx, bridge.getPluginDir())
            val attr = AppAttribution(ctx, database)
            db = database
            attribution = attr
            engine = ProxyEngine(
                context = ctx,
                db = database,
                attribution = attr,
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
                    mainHandler.post {
                        if (userRequestedStop || engine?.isRunningNow() != true || db?.wasVpnWanted() != true) {
                            clearPendingNotification()
                            return@post
                        }
                        carouselRotations = 0
                        val snap = db?.getPendingConnections() ?: emptyList()
                        if (isUiVisible) {
                            refreshPendingAndLogs()
                        }
                        if (snap.isNotEmpty()) {
                            showPendingNotification(ctx, snap)
                        }
                    }
                }
            )
            VpnDispatcher.setListener(object : VpnSessionListener {
                override fun onVpnHandleReady(handle: VpnServiceHandle) {
                    if (userRequestedStop || db?.wasVpnWanted() != true) {
                        handle.stopVpnService()
                        return
                    }
                    if (engine?.start(handle) == true) {
                        db?.setVpnWanted(true)
                    }
                }

                override fun onVpnRevoked() {
                    userRequestedStop = true
                    db?.setVpnWanted(false)
                    clearPendingNotification()
                    engine?.stop()
                    mainHandler.post {
                        runtimeState = runtimeState.copy(isRunning = false, isStarting = false)
                    }
                }
            })
        }
        refreshAllUiData()
    }

    private fun registerNotifReceiver(ctx: Context) {
        if (notifReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_NOTIF_ALLOW)
            addAction(ACTION_NOTIF_DENY)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(notifActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.registerReceiver(notifActionReceiver, filter)
            }
            notifReceiverRegistered = true
        } catch (_: Exception) {}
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
                                if (remaining.isEmpty()) clearPendingNotification()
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
                                if (remaining.isEmpty()) clearPendingNotification()
                            }
                            refreshAllUiData()
                        }
                    },
                    onClearPending = {
                        pendingState.clear()
                        clearPendingNotification()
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
        ensureInitialized(ctx, bridge)

        when (event) {
            "VPN_AUTO_RESUME" -> {
                if (db?.wasVpnWanted() == true && bridge.isVpnPrepared() && !runtimeState.isRunning) {
                    startVpn(bridge)
                } else {
                    userRequestedStop = true
                    clearPendingNotification()
                    engine?.stop()
                    bridge.stopVpnService()
                }
            }
            "TOGGLE_VPN" -> {
                toggleVpn(bridge)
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
        runtimeState = runtimeState.copy(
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
            todayBytes = database.getTodayTotalBytes()
        )
    }

    private fun toggleVpn(bridge: HostBridge) {
        if (runtimeState.isRunning || runtimeState.isStarting) {
            userRequestedStop = true
            db?.setVpnWanted(false)
            clearPendingNotification()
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
        if (pend.size != pendingState.size || pend.firstOrNull()?.id != pendingState.firstOrNull()?.id) {
            pendingState.clear()
            pendingState.addAll(pend)
        }
        val snap = engine?.let { eng ->
            synchronized(eng.accessLogs) { eng.accessLogs.toList() }
        } ?: emptyList()
        if (snap.size != logsState.size || snap.firstOrNull()?.id != logsState.firstOrNull()?.id) {
            logsState.clear()
            logsState.addAll(snap)
        }
    }

    private fun advanceCarouselNotification() {
        val ctx = appContext ?: return
        val currentItems = pendingState.toList()
        if (currentItems.isEmpty()) {
            clearPendingNotification()
            return
        }
        val distinctKeys = currentItems.map { it.pkgKey }.distinct()
        val curKey = carouselPkgKey
        val nextKey = if (curKey != null && distinctKeys.contains(curKey)) {
            val idx = distinctKeys.indexOf(curKey)
            distinctKeys[(idx + 1) % distinctKeys.size]
        } else {
            distinctKeys.firstOrNull()
        }
        carouselPkgKey = nextKey
        carouselLockTimeMs = System.currentTimeMillis()
        carouselRotations++
        showPendingNotification(ctx, currentItems)
    }

    private fun showPendingNotification(ctx: Context, items: List<PendingConnection>) {
        if (items.isEmpty()) {
            clearPendingNotification()
            return
        }
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    PENDING_CHANNEL_ID,
                    "VPN Pending Requests (Silent)",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                    setShowBadge(true)
                }
                nm.createNotificationChannel(ch)
            }

            val distinctKeys = items.map { it.pkgKey }.distinct()
            val now = System.currentTimeMillis()
            var curKey = carouselPkgKey

            // Keep current app locked for at least 5 seconds before rotating to the next waiting app
            if (curKey == null || !distinctKeys.contains(curKey)) {
                curKey = distinctKeys.first()
                carouselPkgKey = curKey
                carouselLockTimeMs = now
            } else if (now - carouselLockTimeMs >= 5000L && distinctKeys.size > 1) {
                val idx = distinctKeys.indexOf(curKey)
                curKey = distinctKeys[(idx + 1) % distinctKeys.size]
                carouselPkgKey = curKey
                carouselLockTimeMs = now
            }

            val appItems = items.filter { it.pkgKey == curKey }
            val target = appItems.firstOrNull() ?: items.first()
            val pkgs = target.pkgsList().toTypedArray()
            val otherAppsCount = distinctKeys.size - 1
            val profileLabel = (engine?.currentProfile ?: NetworkProfile.MOBILE).label
            val dest = target.serverHost?.takeIf { it.isNotBlank() } ?: target.serverIp

            val openIntent = Intent().apply {
                setClassName(ctx.packageName, "com.omni.hub.MainActivity")
                putExtra("extra_open_plugin_id", "vpn")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val openPi = PendingIntent.getActivity(
                ctx,
                8850,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val allowIntent = Intent(ACTION_NOTIF_ALLOW).apply {
                setPackage(ctx.packageName)
                putExtra(EXTRA_PKGS, pkgs)
                putExtra(EXTRA_APP_NAME, target.appName)
            }
            val allowPi = PendingIntent.getBroadcast(
                ctx,
                8901,
                allowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val denyIntent = Intent(ACTION_NOTIF_DENY).apply {
                setPackage(ctx.packageName)
                putExtra(EXTRA_PKGS, pkgs)
                putExtra(EXTRA_APP_NAME, target.appName)
            }
            val denyPi = PendingIntent.getBroadcast(
                ctx,
                8902,
                denyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val carouselExhausted = distinctKeys.size > 1 && carouselRotations >= MAX_CAROUSEL_ROTATIONS
            val builder = NotificationCompat.Builder(ctx, PENDING_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setContentIntent(openPi)
                .setPriority(NotificationCompat.PRIORITY_LOW)

            if (carouselExhausted) {
                builder
                    .setContentTitle("VPN • ${distinctKeys.size} apps waiting")
                    .setContentText("Tap to review $profileLabel requests in Pending")
            } else {
                val title = if (otherAppsCount > 0) {
                    "VPN • ${target.appName} (+${otherAppsCount} more waiting)"
                } else {
                    "VPN • ${target.appName}"
                }
                builder
                    .setContentTitle(title)
                    .setContentText("$profileLabel request → $dest:${target.serverPort}")
                    .addAction(android.R.drawable.ic_input_add, "Allow", allowPi)
                    .addAction(android.R.drawable.ic_delete, "Deny", denyPi)
            }

            nm.notify(8850, builder.build())

            // Re-arm timer up to MAX_CAROUSEL_ROTATIONS so pocket battery isn't drained forever
            mainHandler.removeCallbacks(carouselRunnable)
            if (distinctKeys.size > 1 && carouselRotations < MAX_CAROUSEL_ROTATIONS) {
                val remainingMs = (5000L - (now - carouselLockTimeMs)).coerceAtLeast(500L)
                mainHandler.postDelayed(carouselRunnable, remainingMs)
            }
        } catch (_: Exception) {}
    }

    private fun clearPendingNotification() {
        try {
            carouselPkgKey = null
            carouselLockTimeMs = 0L
            carouselRotations = 0
            mainHandler.removeCallbacks(carouselRunnable)
            val nm = appContext?.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(8850)
        } catch (_: Exception) {}
    }

    companion object {
        private const val MAX_CAROUSEL_ROTATIONS = 4
        private const val PENDING_CHANNEL_ID = "omni_vpn_pending_quiet"
        private const val ACTION_NOTIF_ALLOW = "com.omni.plugin.vpn.ACTION_NOTIF_ALLOW"
        private const val ACTION_NOTIF_DENY = "com.omni.plugin.vpn.ACTION_NOTIF_DENY"
        private const val EXTRA_PKGS = "extra_pkgs"
        private const val EXTRA_APP_NAME = "extra_app_name"
    }
}