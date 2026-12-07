package com.omni.plugin.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import com.omni.plugin.vpn.policy.AppAttribution
import com.omni.plugin.vpn.ui.VpnRootScreen

class VpnPlugin : PluginEntry() {

    private var db: VpnDatabase? = null
    private var attribution: AppAttribution? = null
    private var engine: ProxyEngine? = null
    private var appContext: Context? = null
    private var hostBridge: HostBridge? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var runtimeState by mutableStateOf(VpnRuntimeState())
    private val appsState = mutableStateListOf<AppPolicyItem>()
    private val pendingState = mutableStateListOf<PendingConnection>()
    private val logsState = mutableStateListOf<AccessLogItem>()
    private val globalRulesState = mutableStateListOf<FirewallRule>()

    private fun ensureInitialized(context: Context, bridge: HostBridge) {
        val ctx = context.applicationContext
        appContext = ctx
        hostBridge = bridge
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
                        runtimeState = next
                        refreshPendingAndLogs()
                    }
                },
                onPendingAdded = { appName ->
                    mainHandler.post {
                        refreshPendingAndLogs()
                        showPendingNotification(ctx, appName)
                    }
                }
            )
            VpnDispatcher.setListener(object : VpnSessionListener {
                override fun onVpnHandleReady(handle: VpnServiceHandle) {
                    if (engine?.start(handle) == true) {
                        db?.setVpnWanted(true)
                    }
                }

                override fun onVpnRevoked() {
                    engine?.stop()
                    db?.setVpnWanted(false)
                }
            })
        }
        refreshAllUiData()
    }

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        ensureInitialized(context, bridge)
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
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
                        db?.setAppPolicy(app.packages, app.appName, profile, action)
                        if (action != RuleAction.NONE) {
                            db?.removePendingForPackages(app.packages)
                        }
                        engine?.requeryRules()
                        refreshAllUiData()
                    },
                    onAddCustomRule = { pkgs, appName, host, port, proto, wifi, mobile, priority ->
                        db?.addRule(pkgs, appName, host, port, proto, wifi, mobile, priority)
                        engine?.requeryRules()
                        refreshAllUiData()
                    },
                    onDeleteRule = { id ->
                        db?.deleteRule(id)
                        engine?.requeryRules()
                        refreshAllUiData()
                    },
                    onResolvePending = { item, allow, wholeApp ->
                        val act = if (allow) RuleAction.ALLOW else RuleAction.DENY
                        if (wholeApp) {
                            db?.setAppPolicy(item.pkgsList(), item.appName, null, act)
                            db?.removePendingForPackages(item.pkgsList())
                        } else {
                            val host = item.serverHost?.takeIf { it.isNotBlank() } ?: item.serverIp
                            db?.addRule(item.pkgsList(), item.appName, host, item.serverPort, item.protocol, act, act, 0)
                            db?.removePending(item.id)
                        }
                        if (pendingState.size <= 1) clearPendingNotification()
                        engine?.requeryRules()
                        refreshAllUiData()
                    },
                    onClearPending = {
                        db?.clearAllPending()
                        clearPendingNotification()
                        engine?.requeryRules()
                        refreshPendingAndLogs()
                    },
                    onUpdateDenyMode = { m -> db?.setDenyMode(m); engine?.emitState() },
                    onUpdateFilterUdp = { v -> db?.setFilterUdp(v); engine?.requeryRules(); engine?.emitState() },
                    onUpdateBlockIpv6 = { v -> db?.setBlockIpv6(v); engine?.emitState() },
                    onUpdateDnsSniffing = { v -> db?.setDnsSniffing(v); engine?.emitState() },
                    onUpdateAutoStart = { v -> db?.setAutoStart(v); engine?.emitState() },
                    onExportJson = {
                        val json = db?.exportRulesJson() ?: "{}"
                        bridge.copyToClipboard(json)
                    },
                    onImportJson = { raw ->
                        try {
                            val n = db?.importRulesJson(raw) ?: 0
                            engine?.requeryRules()
                            refreshAllUiData()
                            bridge.showToast("Imported $n rules")
                        } catch (e: Exception) {
                            bridge.showToast("Import failed: ${e.message}")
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
        // Keep engine running if VPN is active
    }

    override fun onSystemEvent(event: String, payload: Map<String, Any>) {
        val ctx = (payload["context"] as? Context) ?: appContext ?: return
        val bridge = (payload["bridge"] as? HostBridge) ?: hostBridge ?: return
        ensureInitialized(ctx, bridge)

        when (event) {
            "VPN_AUTO_RESUME" -> {
                if (bridge.isVpnPrepared() && !runtimeState.isRunning) {
                    startVpn(bridge)
                }
            }
            "TOGGLE_VPN" -> {
                toggleVpn(bridge)
            }
        }
    }

    private fun toggleVpn(bridge: HostBridge) {
        if (runtimeState.isRunning) {
            db?.setVpnWanted(false)
            engine?.stop()
            bridge.stopVpnService()
            runtimeState = runtimeState.copy(isRunning = false, isStarting = false)
        } else {
            startVpn(bridge)
        }
    }

    private fun startVpn(bridge: HostBridge) {
        runtimeState = runtimeState.copy(isStarting = true)
        bridge.prepareVpn { granted ->
            if (!granted) {
                runtimeState = runtimeState.copy(isStarting = false)
                bridge.showToast("VPN permission required")
                return@prepareVpn
            }
            bridge.startVpnService { handle ->
                if (handle == null) {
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
        Thread {
            val loadedApps = attr.loadAllAppItems()
            val globals = database.getAllRules().filter { it.pkgKey == "*" }
            val pend = database.getPendingConnections()
            mainHandler.post {
                appsState.clear()
                appsState.addAll(loadedApps)
                globalRulesState.clear()
                globalRulesState.addAll(globals)
                pendingState.clear()
                pendingState.addAll(pend)
                engine?.emitState()
            }
        }.start()
    }

    private fun refreshPendingAndLogs() {
        val database = db ?: return
        val pend = database.getPendingConnections()
        pendingState.clear()
        pendingState.addAll(pend)
        val snap = engine?.let { eng ->
            synchronized(eng.accessLogs) { eng.accessLogs.toList() }
        } ?: emptyList()
        logsState.clear()
        logsState.addAll(snap)
    }

    private fun showPendingNotification(ctx: Context, appName: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    "omni_vpn_pending",
                    "VPN Pending Requests",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                nm.createNotificationChannel(ch)
            }
            val openIntent = Intent().apply {
                setClassName(ctx.packageName, "com.omni.hub.MainActivity")
                putExtra("extra_open_plugin_id", "vpn")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pi = PendingIntent.getActivity(
                ctx,
                8850,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val distinctApps = pendingState.map { it.appName }.distinct().take(4).joinToString(", ")
                .ifEmpty { appName }
            val notif = NotificationCompat.Builder(ctx, "omni_vpn_pending")
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("VPN • Connection Pending")
                .setContentText(distinctApps)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(8850, notif)
        } catch (_: Exception) {}
    }

    private fun clearPendingNotification() {
        try {
            val nm = appContext?.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(8850)
        } catch (_: Exception) {}
    }
}