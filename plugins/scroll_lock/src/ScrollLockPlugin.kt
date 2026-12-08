package com.omni.plugin.scrolllock

import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.View
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.net.Uri
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.hub.api.AccessibilityListener
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

class ScrollLockPlugin : PluginEntry() {

    private var scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun getActiveScope(): CoroutineScope {
        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        }
        return scope
    }

    private var activeContext: Context? = null
    private var activeBridge: HostBridge? = null

    private val accessibilityListener: AccessibilityListener = { event, service ->
        handleAccessibilityEvent(event, service)
    }

    private val targetPackages = globalTargetPackages

    private val appDisplayNames = mapOf(
        "com.zhiliaoapp.musically" to "TikTok",
        "com.zhiliaoapp.musically.go" to "TikTok Lite",
        "com.tiktok.lite.go" to "TikTok Lite",
        "com.ss.android.ugc.trill" to "TikTok Asia",
        "com.instagram.android" to "Instagram",
        "com.instagram.lite" to "Instagram Lite",
        "com.google.android.youtube" to "YouTube Shorts",
        "com.twitter.android" to "X (Twitter)",
        "com.reddit.frontpage" to "Reddit"
    )

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        activeContext = context
        activeBridge = bridge
        loadPersistedState(bridge)
        createNotificationChannel(context)
        ensureMonitoringRunning(context, bridge)
        AccessibilityDispatcher.addListener(accessibilityListener)
        val daemonPrefs = context.getSharedPreferences("omni_daemon_registry", Context.MODE_PRIVATE)
        val daemonJson = try { JSONObject(daemonPrefs.getString("active_daemons", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        if (!daemonJson.has("scroll_lock")) {
            daemonJson.put("scroll_lock", "com.omni.plugin.scrolllock.ScrollLockPlugin")
            daemonPrefs.edit().putString("active_daemons", daemonJson.toString()).apply()
        }

        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF0D1117),
                        surface = Color(0xFF161B22),
                        primary = Color(0xFFF85149)
                    )
                ) {
                    ScrollLockDashboard(context, bridge)
                }
            }
        }
    }

    override fun onStart(context: Context, bridge: HostBridge, baseDir: String) {
        activeContext = context
        activeBridge = bridge
        loadPersistedState(bridge)
        createNotificationChannel(context)
        ensureMonitoringRunning(context, bridge)
        AccessibilityDispatcher.addListener(accessibilityListener)
        bridge.log("SCROLL_LOCK", "🛡️ ScrollLock Sentinel armed with Screen-Aware Battery Optimization.")
    }

    override fun onStop(context: Context) {
        activeBridge?.let { savePersistedState(it) }
        dismissSirenNotification(context)
        if (isWakeLockHeld) {
            activeBridge?.releaseWakeLock()
            isWakeLockHeld = false
        }
        activeBridge?.log("SCROLL_LOCK", "🛡️ ScrollLock UI session dismissed. Background sentinel monitoring & session timers preserved.")
    }
    override fun onSystemEvent(event: String, payload: Map<String, Any>) {
        if (event == "FORCE_TEARDOWN") {
            isRunning = false
            globalMonitorJob?.cancel()
            globalMonitorJob = null
            AccessibilityDispatcher.removeListener(accessibilityListener)
            screenReceiver?.let {
                try { activeContext?.applicationContext?.unregisterReceiver(it) } catch (_: Exception) {}
            }
            screenReceiver = null
            dismissSirenNotification(activeContext ?: return)
            if (isWakeLockHeld) {
                activeBridge?.releaseWakeLock()
                isWakeLockHeld = false
            }
            activeBridge?.let { savePersistedState(it) }
        }
    }

    private fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun hasOverlayPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else true
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    private fun isAccessibilityEnabledInSettings(context: Context): Boolean {
        return try {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            enabledServices.contains(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun getMissingPermissions(context: Context): List<String> {
        val missing = mutableListOf<String>()
        if (!hasUsageStatsPermission(context)) missing.add("Usage Access")
        if (!hasOverlayPermission(context)) missing.add("Display Over Other Apps")
        if (!hasNotificationPermission(context)) missing.add("Notifications")
        return missing
    }

    private fun isNightCurfew(): Boolean {
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        // Hardcoded Curfew: 11:00 PM (23:00) to 6:00 AM (06:00)
        return hour >= 23 || hour < 6
    }

    private fun getForegroundApp(context: Context): String? {
        try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return lastKnownForegroundApp
            val now = System.currentTimeMillis()

            // Sliding window: query recent slice or retrospective 15m if uninitialized
            val beginTime = if (lastEventQueryTimeMs > 0L && (now - lastEventQueryTimeMs) < 60_000L) {
                (lastEventQueryTimeMs - 5000L).coerceAtLeast(now - 15 * 60 * 1000L)
            } else {
                now - 15 * 60 * 1000L
            }

            val events = usm.queryEvents(beginTime, now)
            lastEventQueryTimeMs = now

            val event = UsageEvents.Event()
            var latestPackage: String? = null
            var latestTimestamp = 0L

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    if (event.timeStamp >= latestTimestamp) {
                        latestTimestamp = event.timeStamp
                        latestPackage = event.packageName
                    }
                }
            }

            if (latestPackage != null) {
                lastKnownForegroundApp = latestPackage
            }

            return lastKnownForegroundApp
        } catch (_: Exception) {
            return lastKnownForegroundApp
        }
    }

    private fun kickToHome(context: Context, bridge: HostBridge, reason: String) {
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(homeIntent)
            bridge.vibrate(600L)
            bridge.showToast("⛔ ScrollLock: $reason")
            bridge.log("SCROLL_LOCK_EVICT", reason)
        } catch (e: Exception) {
            bridge.log("SCROLL_LOCK_ERR", "Eviction failed: ${e.message}")
        }
    }

    private fun checkImmediateEviction(context: Context, bridge: HostBridge) {
        try {
            val now = System.currentTimeMillis()
            val fgApp = getForegroundApp(context)
            val isA11yTrulyActive = AccessibilityDispatcher.isServiceActive(context)
            val canBypassYoutube = youtubeSafeBypass && isA11yTrulyActive
            val targetsSnapshot = targetPackages.toList()
            val isTargetApp = fgApp != null && targetsSnapshot.contains(fgApp) && !(canBypassYoutube && fgApp == "com.google.android.youtube")

            if (isTargetApp) {
                val appName = appDisplayNames[fgApp] ?: fgApp ?: "Target App"
                if (isNightCurfew()) {
                    kickToHome(context, bridge, "Bedtime Curfew Active (11PM-6AM). Put the phone down!")
                } else if (now < penaltyUntilMs) {
                    val rem = ((penaltyUntilMs - now) / 60_000L).coerceAtLeast(1)
                    kickToHome(context, bridge, "Penalty active! Locked out of $appName for $rem more min.")
                } else if (now < manualLockUntilMs) {
                    val rem = ((manualLockUntilMs - now) / 60_000L).coerceAtLeast(1)
                    kickToHome(context, bridge, "Self-imposed focus lock! $rem more min remaining.")
                }
            }
        } catch (_: Exception) {}
    }

    private fun ensureMonitoringRunning(context: Context, bridge: HostBridge) {
        synchronized(sentinelLock) {
            // Guarded Screen-State Receiver (Enables CPU Deep Sleep when screen is dark)
            if (screenReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent?) {
                        when (intent?.action) {
                            Intent.ACTION_SCREEN_OFF -> {
                                lastScreenOffTimestamp = System.currentTimeMillis()
                                lastEventQueryTimeMs = 0L
                                if (isWakeLockHeld) {
                                    bridge.releaseWakeLock()
                                    isWakeLockHeld = false
                                    bridge.log("SCROLL_LOCK", "🌙 Screen OFF: WakeLock released. Sentinel hibernating in Deep Sleep.")
                                }
                            }
                            Intent.ACTION_SCREEN_ON,
                            Intent.ACTION_USER_PRESENT -> {
                                lastEventQueryTimeMs = 0L
                                val now = System.currentTimeMillis()
                                if (lastScreenOffTimestamp > 0L && (now - lastScreenOffTimestamp >= 15 * 60 * 1000L)) {
                                    currentSessionMs = 0L
                                    savePersistedState(bridge)
                                    bridge.log("SCROLL_LOCK", "⏱️ Screen off >= 15 min. Cleanly reset session counter.")
                                }
                                if (!isWakeLockHeld) {
                                    bridge.acquireWakeLock("ScrollLockSentinel")
                                    isWakeLockHeld = true
                                    bridge.log("SCROLL_LOCK", "☀️ Screen ON: WakeLock engaged for active sentinel.")
                                }
                                checkImmediateEviction(context, bridge)
                            }
                        }
                    }
                }
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                try {
                    context.applicationContext.registerReceiver(receiver, filter)
                    screenReceiver = receiver
                } catch (_: Exception) {}
            }

            if (globalMonitorJob?.isActive == true) return
            isRunning = true

            globalMonitorJob = getActiveScope().launch {
                var lastTickMs = System.currentTimeMillis()
                var lastTamperNagMs = 0L
                var lastTileSyncMs = 0L
                var lastDiskSaveMs = 0L
                var wasInTargetApp = false

                while (isActive) {
                try {
                    delay(5000L) // Relaxed to 5.0 seconds (massive CPU relief)

                    // 1. Verify Display State & Lockscreen (Sleep if dark or keyguard engaged)
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                    val isScreenInteractive = pm?.isInteractive ?: true
                    val isLocked = km?.isKeyguardLocked ?: false

                    if (!isScreenInteractive || isLocked) {
                        if (isWakeLockHeld) {
                            bridge.releaseWakeLock()
                            isWakeLockHeld = false
                            lastScreenOffTimestamp = System.currentTimeMillis()
                            lastEventQueryTimeMs = 0L
                            bridge.log("SCROLL_LOCK", "🌙 Screen dark or locked: Released WakeLock. Sleeping...")
                        }
                        lastTickMs = System.currentTimeMillis()
                        continue // Skip polling UsageStatsManager! Zero CPU drain!
                    } else {
                        if (!isWakeLockHeld) {
                            bridge.acquireWakeLock("ScrollLockSentinel")
                            isWakeLockHeld = true
                            val now = System.currentTimeMillis()
                            if (lastScreenOffTimestamp > 0L && (now - lastScreenOffTimestamp >= 15 * 60 * 1000L)) {
                                currentSessionMs = 0L
                                bridge.log("SCROLL_LOCK", "⏱️ Screen off >= 15 min. Cleanly reset session counter.")
                            }
                            bridge.log("SCROLL_LOCK", "☀️ Screen active: WakeLock engaged.")
                        }
                    }

                    val now = System.currentTimeMillis()
                    val delta = (now - lastTickMs).coerceIn(0L, 8000L)
                    lastTickMs = now

                // Sync manual lock state if engaged externally via Quick Settings Tile
                if (now - lastTileSyncMs > 3000L) {
                    lastTileSyncMs = now
                    try {
                        val sf = java.io.File(context.getDir("plugins_data", Context.MODE_PRIVATE), "scroll_lock/scroll_lock_state.json")
                        if (sf.exists()) {
                            val diskLock = JSONObject(sf.readText(Charsets.UTF_8)).optLong("manual_lock_until_ms", 0L)
                            if (diskLock > manualLockUntilMs) {
                                manualLockUntilMs = diskLock
                            }
                        }
                    } catch (_: Exception) {}
                }

                // Check midnight reset
                val currentDay = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
                if (lastResetDay != currentDay) {
                    lastResetDay = currentDay
                    totalTimeTodayMs = 0L
                    totalEvictionsToday = 0
                    nightBlocksToday = 0
                    shortsDeflectedToday = 0
                    savePersistedState(bridge)
                }

                // 1. Anti-Tamper Watchdog Verification (Usage + Overlay + Notifications)
                val missingPerms = getMissingPermissions(context)
                if (missingPerms.isNotEmpty()) {
                    val missingSummary = missingPerms.joinToString(", ")
                    if (!tamperDetected) {
                        tamperDetected = true
                        sabotageStrikes++
                        savePersistedState(bridge)
                        bridge.log("SCROLL_LOCK_TAMPER", "🚨 INTEGRITY BREACH: [$missingSummary] revoked! Strike #$sabotageStrikes recorded.")
                    }

                    // Pester relentlessly every 7 seconds: Haptics, Siren Alert, and Direct Screen Takeover
                    if (now - lastTamperNagMs > 7_000L) {
                        lastTamperNagMs = now
                        bridge.vibrate(900L)
                        val targetIntent = createSettingsIntent(context)
                        bridge.log("WATCHDOG", "🚨 BREACH ($missingSummary). Target: ${targetIntent.action} | data=${targetIntent.data}")

                        sendSirenNotification(
                            context,
                            "🚨 SCROLLLOCK PERMISSION BREACH",
                            "Missing: $missingSummary! Strike #$sabotageStrikes. Tap to restore immediately."
                        )

                        try {
                            context.startActivity(targetIntent)
                            bridge.log("WATCHDOG", "✅ context.startActivity() invoked successfully.")
                        } catch (t: Throwable) {
                            bridge.log("WATCHDOG_ERR", "❌ context.startActivity() blocked/failed: ${t.message}")
                        }
                    }
                    continue
                } else {
                    if (tamperDetected) {
                        tamperDetected = false
                        dismissSirenNotification(context)
                        bridge.showToast("✅ ScrollLock Integrity Restored: All permissions active.")
                        bridge.log("SCROLL_LOCK", "✅ All permissions restored. Siren dismissed.")
                    }
                }

                // 2. Poll Active Foreground App (with YouTube Safe Bypass support)
                val fgApp = getForegroundApp(context)
                val isA11yTrulyActive = AccessibilityDispatcher.isServiceActive(context)
                val canBypassYoutube = youtubeSafeBypass && isA11yTrulyActive
                val targetsSnapshot = targetPackages.toList()
                val isTargetApp = fgApp != null && targetsSnapshot.contains(fgApp) && !(canBypassYoutube && fgApp == "com.google.android.youtube")

                if (isTargetApp) {
                    val appName = appDisplayNames[fgApp] ?: fgApp ?: "Target App"

                    // Rule A: Bedtime Curfew Eviction (11PM - 6AM)
                    if (isNightCurfew()) {
                        nightBlocksToday++
                        totalEvictionsToday++
                        savePersistedState(bridge)
                        kickToHome(context, bridge, "Bedtime Curfew Active (11PM-6AM). Put the phone down!")
                        continue
                    }

                    // Rule B: Penalty Box Enforcement (1-hour cooldown)
                    if (now < penaltyUntilMs) {
                        totalEvictionsToday++
                        savePersistedState(bridge)
                        val remainingMin = ((penaltyUntilMs - now) / 60_000L).coerceAtLeast(1)
                        kickToHome(context, bridge, "Penalty active! You are locked out of $appName for $remainingMin more min.")
                        continue
                    }

                    // Rule C: Manual Self-Lockout Enforcement
                    if (now < manualLockUntilMs) {
                        totalEvictionsToday++
                        savePersistedState(bridge)
                        val remainingMin = ((manualLockUntilMs - now) / 60_000L).coerceAtLeast(1)
                        kickToHome(context, bridge, "Self-imposed focus lock! $remainingMin more min remaining.")
                        continue
                    }

                                    // Rule D: Session Accumulation & 30-Minute Cap
                currentSessionMs += delta
                totalTimeTodayMs += delta
                lastActiveAppTimeMs = now

                // Periodic disk flush every 10s while scrolling so task-killing cannot cheat
                if (now - lastDiskSaveMs >= 10000L) {
                    lastDiskSaveMs = now
                    savePersistedState(bridge)
                }

                // 30 Minutes Continuous Limit Reached!
                if (currentSessionMs >= 30 * 60 * 1000L) {
                    currentSessionMs = 0L
                    penaltyUntilMs = now + (60 * 60 * 1000L) // 1 Hour Penalty
                    totalEvictionsToday++
                    savePersistedState(bridge)
                    bridge.log("SCROLL_LOCK", "⛔ 30m limit hit on $appName! Entering 1-hour penalty box.")
                    kickToHome(context, bridge, "30-minute scroll limit reached! 1-hour penalty box initiated.")
                    continue
                }

            } else {
                if (wasInTargetApp) {
                    // Instant disk flush on exiting target app
                    savePersistedState(bridge)
                }

                // Grace Period: Only reset session if absent from all target apps for >= 15 continuous minutes
                if (lastActiveAppTimeMs > 0L && (now - lastActiveAppTimeMs >= 15 * 60 * 1000L)) {
                    if (currentSessionMs > 0L) {
                        currentSessionMs = 0L
                        savePersistedState(bridge)
                        bridge.log("SCROLL_LOCK", "⏱️ 15m away from target apps. Session counter cleanly reset.")
                    }
                }
            }
            wasInTargetApp = isTargetApp
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    bridge.log("SCROLL_LOCK_ERR", "Sentinel loop auto-recovered from glitch: ${t.message}")
                    delay(1000L)
                }
            }
        }
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ScrollLock Anti-Doom Sentinel Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority eviction alerts and tamper breach warnings"
                enableVibration(true)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun handleYouTubeShortsDeflect(service: AccessibilityService) {
        val now = System.currentTimeMillis()
        if (now - lastDeflectMs < 1200L) return

        val root = try { service.rootInActiveWindow } catch (_: Exception) { null } ?: return
        try {
            val shortsReel = root.findAccessibilityNodeInfosByViewId("com.google.android.youtube:id/reel_watch_fragment_root")
            val shortsPlayer = if (shortsReel.isNullOrEmpty()) root.findAccessibilityNodeInfosByViewId("com.google.android.youtube:id/reel_recycler") else shortsReel
            val isShorts = !shortsPlayer.isNullOrEmpty()

            if (isShorts) {
                lastDeflectMs = now
                var clicked = false

                // Tier 1: Click Home button on bottom navigation bar
                val homeNodes = root.findAccessibilityNodeInfosByText("Home")
                if (!homeNodes.isNullOrEmpty()) {
                    for (node in homeNodes) {
                        var target: AccessibilityNodeInfo? = node
                        while (target != null && !target.isClickable) {
                            target = target.parent
                        }
                        if (target?.isClickable == true) {
                            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            clicked = true
                            break
                        }
                    }
                }

                // Tier 2: Fallback Global Action Back
                if (!clicked) {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }

                shortsDeflectedToday++
                activeBridge?.let { savePersistedState(it) }
                activeBridge?.vibrate(350L)
                activeBridge?.showToast("🚫 Shorts Deflected! Educational YouTube allowed.")
                activeBridge?.log("SCROLL_LOCK", "🚫 YouTube Short deflected (Tier: ${if (clicked) "HomeTab" else "GlobalBack"})")
            }
        } catch (e: Exception) {
            activeBridge?.log("SCROLL_LOCK_ERR", "Error in shorts deflector: ${e.message}")
        }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent, service: AccessibilityService) {
        val context = activeContext ?: service
        val bridge = activeBridge

        val pkg = event.packageName?.toString() ?: return
        if (pkg.isEmpty() ||
            pkg == context.packageName ||
            pkg == "com.omni.hub" ||
            pkg.contains("inputmethod") ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            return
        }

        // 1. YouTube Shorts Safe Bypass
        if (youtubeSafeBypass && pkg == "com.google.android.youtube") {
            handleYouTubeShortsDeflect(service)
            return
        }

        // 2. Target Doomscroll Package Filter
        val targetsSnapshot = targetPackages.toList()
        if (!targetsSnapshot.contains(pkg)) return

        // 3. Check Lock Conditions (Penalty Box, Manual Lock, Bedtime Curfew)
        val now = System.currentTimeMillis()
        val inPenalty = now < penaltyUntilMs
        val inManualLock = now < manualLockUntilMs
        val isCurfew = isNightCurfew()
        val isLocked = inPenalty || inManualLock || isCurfew
        if (!isLocked) return

        // 4. Window Geometry Inspection for Pop-up (Freeform) View
        val windows = try {
            service.windows
        } catch (_: Exception) {
            emptyList()
        }

        data class TargetWindowEntry(val root: AccessibilityNodeInfo, val bounds: Rect, val pkg: String)
        val targetWindows = mutableListOf<TargetWindowEntry>()

        if (windows.isNotEmpty()) {
            for (w in windows) {
                val root = try { w.root } catch (_: Exception) { null } ?: continue
                val wPkg = root.packageName?.toString() ?: continue
                if (targetsSnapshot.contains(wPkg)) {
                    val rect = Rect()
                    w.getBoundsInScreen(rect)
                    targetWindows.add(TargetWindowEntry(root, rect, wPkg))
                }
            }
        }

        if (targetWindows.isEmpty()) {
            val activeRoot = try { service.rootInActiveWindow } catch (_: Exception) { null }
            if (activeRoot != null) {
                val rootPkg = activeRoot.packageName?.toString() ?: ""
                if (targetsSnapshot.contains(rootPkg)) {
                    val rect = Rect()
                    activeRoot.getBoundsInScreen(rect)
                    targetWindows.add(TargetWindowEntry(activeRoot, rect, rootPkg))
                }
            }
        }

        if (targetWindows.isEmpty()) return

        val dm = context.resources.displayMetrics
        val screenWidth = dm.widthPixels
        val screenHeight = dm.heightPixels

        val primaryWindow = targetWindows.maxByOrNull { it.bounds.width() * it.bounds.height() } ?: targetWindows.first()
        val bounds = primaryWindow.bounds
        val targetPkg = primaryWindow.pkg
        val appName = appDisplayNames[targetPkg] ?: targetPkg

        val isPopup = bounds.width() < (screenWidth * 0.96f) ||
                      bounds.height() < (screenHeight * 0.92f) ||
                      bounds.top > 80 || bounds.left > 10

        if (isPopup) {
            // Ruthless Pop-up Sniper Neutralization
            if (bridge != null) {
                val killed = huntAndKillMultiWindow(service, targetWindows, bridge, appName)
                if (killed) {
                    bridge.log("SCROLL_LOCK_POPUP", "🎯 Pop-up sniper neutralized freeform window for $appName")
                    return
                }
            }
        } else {
            // Full-screen Eviction via Direct Home Intent
            if (now - lastEvictionDeflectTimeMs >= 600L) {
                lastEvictionDeflectTimeMs = now
                val reason = when {
                    isCurfew -> "Bedtime Curfew Active (11PM-6AM). Put the phone down!"
                    inPenalty -> "Penalty active! Locked out of $appName."
                    inManualLock -> "Self-imposed focus lock active!"
                    else -> "ScrollLock active!"
                }
                if (bridge != null) {
                    kickToHome(context, bridge, reason)
                } else {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(homeIntent)
                }
            }
        }
    }

    private fun huntAndKillMultiWindow(
        service: AccessibilityService,
        windows: List<Any>,
        bridge: HostBridge,
        appLabel: String
    ): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastTapAttemptTimeMs < 400L) return false

        // STAGE 1: Direct Headshot on android:id/close_window
        for (w in windows) {
            val root = getWindowRoot(w) ?: continue
            val closeNodes = root.findAccessibilityNodeInfosByViewId("android:id/close_window")
            if (closeNodes.isNotEmpty()) {
                val closeBtn = closeNodes[0]
                if (closeBtn.isClickable) {
                    lastTapAttemptTimeMs = now
                    if (closeBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        engageKillSuccess(bridge)
                        return true
                    }
                } else {
                    closeBtn.parent?.let { parent ->
                        if (parent.isClickable) {
                            lastTapAttemptTimeMs = now
                            if (parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                engageKillSuccess(bridge)
                                return true
                            }
                        }
                    }
                }
            }
        }

        // STAGE 2: Direct Target on Samsung 'Quick options' Pill Handle
        for (w in windows) {
            val root = getWindowRoot(w) ?: continue
            val quickPill = findNodeByDescOrText(root, "Quick options")
            if (quickPill != null) {
                val qBounds = Rect()
                quickPill.getBoundsInScreen(qBounds)
                lastTapAttemptTimeMs = now
                var expanded = false
                if (quickPill.isClickable) {
                    expanded = quickPill.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                if (!expanded && quickPill.parent?.isClickable == true) {
                    expanded = quickPill.parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                if (!expanded && qBounds.width() > 0 && qBounds.height() > 0) {
                    expanded = dispatchTapGesture(service, qBounds.centerX().toFloat(), qBounds.centerY().toFloat(), bridge)
                }
                if (expanded) return false
            }
        }

        // STAGE 3: Secondary Handle on android:id/caption
        for (w in windows) {
            val root = getWindowRoot(w) ?: continue
            val captionNodes = root.findAccessibilityNodeInfosByViewId("android:id/caption")
            if (captionNodes.isNotEmpty()) {
                val caption = captionNodes[0]
                val capBounds = Rect()
                caption.getBoundsInScreen(capBounds)
                var expanded = false
                if (caption.isClickable) {
                    expanded = caption.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                if (!expanded) {
                    for (i in 0 until caption.childCount) {
                        val child = caption.getChild(i) ?: continue
                        if (child.isClickable) {
                            expanded = child.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            if (expanded) break
                        }
                    }
                }
                if (!expanded && capBounds.width() > 0 && capBounds.height() > 0) {
                    expanded = dispatchTapGesture(service, capBounds.centerX().toFloat(), capBounds.centerY().toFloat(), bridge)
                }
                lastTapAttemptTimeMs = now
            }
        }

        // STAGE 4: Minimize candidate fallback
        for (w in windows) {
            val root = getWindowRoot(w) ?: continue
            val minNodes = root.findAccessibilityNodeInfosByViewId("android:id/minimize_window")
            if (minNodes.isNotEmpty()) {
                val minBtn = minNodes[0]
                if (minBtn.isClickable) {
                    lastTapAttemptTimeMs = now
                    if (minBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        engageKillSuccess(bridge)
                        return true
                    }
                }
            }
        }

        // STAGE 5: Generic Close Candidate Search
        for (w in windows) {
            val root = getWindowRoot(w) ?: continue
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            findCloseCandidates(root, candidates)
            for (cand in candidates) {
                if (cand.viewIdResourceName == "android:id/close_window") continue
                if (cand.isClickable) {
                    lastTapAttemptTimeMs = now
                    if (cand.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        engageKillSuccess(bridge)
                        return true
                    }
                }
            }
        }

        return false
    }

    private fun getWindowRoot(entry: Any): AccessibilityNodeInfo? {
        return try {
            val field = entry.javaClass.getDeclaredField("root")
            field.isAccessible = true
            field.get(entry) as? AccessibilityNodeInfo
        } catch (_: Exception) {
            null
        }
    }

    private fun engageKillSuccess(bridge: HostBridge) {
        bridge.vibrate(200L)
        bridge.showToast("⛔ ScrollLock: Floating pop-up window closed!")
    }

    private fun dispatchTapGesture(service: AccessibilityService, x: Float, y: Float, bridge: HostBridge): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return try {
                val path = Path().apply { moveTo(x, y) }
                val stroke = GestureDescription.StrokeDescription(path, 0, 50)
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                service.dispatchGesture(gesture, null, null)
            } catch (e: Exception) {
                bridge.log("SCROLL_LOCK_TAP_ERR", "Physical gesture error: ${e.message}")
                false
            }
        }
        return false
    }

    private fun findNodeByDescOrText(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val lowerTarget = target.lowercase(Locale.US)
        val desc = node.contentDescription?.toString()?.lowercase(Locale.US) ?: ""
        val text = node.text?.toString()?.lowercase(Locale.US) ?: ""

        if (desc.contains(lowerTarget) || text.contains(lowerTarget)) {
            if (node.isClickable) return node
            if (node.parent?.isClickable == true) return node.parent
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            val found = findNodeByDescOrText(child, target)
            if (found != null) return found
        }
        return null
    }

    private fun findCloseCandidates(node: AccessibilityNodeInfo?, results: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        val id = node.viewIdResourceName?.lowercase(Locale.US) ?: ""
        val desc = node.contentDescription?.toString()?.lowercase(Locale.US) ?: ""
        val text = node.text?.toString()?.lowercase(Locale.US) ?: ""

        val isCloseId = id.contains("close") || id.contains("dismiss") || id.contains("cancel") || id.contains("exit")
        val isCloseDesc = desc.contains("close") || desc.contains("dismiss") || desc.contains("exit") || desc == "x"
        val isCloseText = text == "close" || text == "x" || text == "✕" || text == "✖"

        if (isCloseId || isCloseDesc || isCloseText) {
            results.add(node)
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                findCloseCandidates(child, results)
            }
        }
    }

    private fun createSettingsIntent(context: Context): Intent {
        return when {
            !hasUsageStatsPermission(context) -> {
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            }
            !hasOverlayPermission(context) -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                } else {
                    Intent(Settings.ACTION_SETTINGS)
                }
            }
            !hasNotificationPermission(context) -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                }
            }
            else -> {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            }
        }.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    }

    private fun dismissSirenNotification(context: Context) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(8892)
        } catch (_: Exception) {}
    }

    private fun sendSirenNotification(context: Context, title: String, message: String) {
        try {
            val specificIntent = createSettingsIntent(context)
            val pi = android.app.PendingIntent.getActivity(
                context,
                8891,
                specificIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )

            activeBridge?.log("WATCHDOG_NOTIF", "Posting siren alert with FullScreenIntent: ${specificIntent.action}")

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(true)
                .build()

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(8892, notif)
        } catch (e: Exception) {
            activeBridge?.log("WATCHDOG_ERR", "Failed to dispatch siren notification: ${e.message}")
        }
    }

    private fun loadPersistedState(bridge: HostBridge) {
        try {
            val bytes = bridge.readFile("scroll_lock_state.json") ?: return
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            totalTimeTodayMs = json.optLong("total_time_today_ms", 0L)
            totalEvictionsToday = json.optInt("total_evictions_today", 0)
            nightBlocksToday = json.optInt("night_blocks_today", 0)
            sabotageStrikes = json.optInt("sabotage_strikes", 0)
            lastResetDay = json.optInt("last_reset_day", -1)
            penaltyUntilMs = json.optLong("penalty_until_ms", 0L)
            manualLockUntilMs = json.optLong("manual_lock_until_ms", 0L)

            val savedSessionMs = json.optLong("current_session_ms", 0L)
            val savedLastActive = json.optLong("last_active_app_time_ms", 0L)
            val now = System.currentTimeMillis()

            // Anti-Tamper Session Recovery: If absent for less than 15 mins, restore exact accrued time
            if (savedLastActive > 0L && (now - savedLastActive < 15 * 60 * 1000L)) {
                currentSessionMs = savedSessionMs
                lastActiveAppTimeMs = savedLastActive
                bridge.log("SCROLL_LOCK", "🛡️ [RECOVERY] Active doom scroll session resumed at ${savedSessionMs / 1000}s (${(now - savedLastActive) / 1000}s since last active). Reset blocked.")
            } else if (savedLastActive > 0L && (now - savedLastActive >= 15 * 60 * 1000L)) {
                currentSessionMs = 0L
                lastActiveAppTimeMs = 0L
            } else {
                currentSessionMs = savedSessionMs
                lastActiveAppTimeMs = savedLastActive
            }

            youtubeSafeBypass = json.optBoolean("youtube_safe_bypass", false)
            shortsDeflectedToday = json.optInt("shorts_deflected_today", 0)

            val targetsArray = json.optJSONArray("target_packages")
            if (targetsArray != null && targetsArray.length() > 0) {
                for (i in 0 until targetsArray.length()) {
                    val p = targetsArray.getString(i)
                    if (!targetPackages.contains(p)) targetPackages.add(p)
                }
            }
        } catch (_: Exception) {}
    }

    private fun savePersistedState(bridge: HostBridge) {
        try {
            val json = JSONObject().apply {
                put("total_time_today_ms", totalTimeTodayMs)
                put("total_evictions_today", totalEvictionsToday)
                put("night_blocks_today", nightBlocksToday)
                put("sabotage_strikes", sabotageStrikes)
                put("last_reset_day", lastResetDay)
                put("penalty_until_ms", penaltyUntilMs)
                put("manual_lock_until_ms", manualLockUntilMs)
                put("current_session_ms", currentSessionMs)
                put("last_active_app_time_ms", lastActiveAppTimeMs)
                put("youtube_safe_bypass", youtubeSafeBypass)
                put("shorts_deflected_today", shortsDeflectedToday)

                val arr = JSONArray()
                targetPackages.forEach { arr.put(it) }
                put("target_packages", arr)
            }
            bridge.saveFile("scroll_lock_state.json", json.toString(2).toByteArray(Charsets.UTF_8))
        } catch (_: Exception) {}
    }

    @Composable
    fun ScrollLockDashboard(context: Context, bridge: HostBridge) {
        var currentTimeMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        var selectedManualMinutes by remember { mutableIntStateOf(30) }
        var missingPerms by remember { mutableStateOf(getMissingPermissions(context)) }
        var isA11yActive by remember { mutableStateOf(AccessibilityDispatcher.isServiceActive(context)) }
        var isSettingsA11yEnabled by remember { mutableStateOf(isAccessibilityEnabledInSettings(context)) }

        LaunchedEffect(Unit) {
            while (true) {
                currentTimeMs = System.currentTimeMillis()
                missingPerms = getMissingPermissions(context)
                isA11yActive = AccessibilityDispatcher.isServiceActive(context)
                isSettingsA11yEnabled = isAccessibilityEnabledInSettings(context)
                delay(1000L)
            }
        }

        val inPenalty = currentTimeMs < penaltyUntilMs
        val inManualLock = currentTimeMs < manualLockUntilMs
        val isCurfew = isNightCurfew()

        val scrollState = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0D1117))
                .statusBarsPadding()
                .verticalScroll(scrollState)
                .padding(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFFDA3633), Color(0xFFF85149)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("🛡️", fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("ScrollLock", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            missingPerms.isNotEmpty() -> Color(0xFFDA3633)
                                            inPenalty || inManualLock || isCurfew -> Color(0xFFD29922)
                                            else -> Color(0xFF238636)
                                        }
                                    )
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                when {
                                    missingPerms.isNotEmpty() -> "DEFCON 1: TAMPER BREACH (${missingPerms.size})"
                                    inPenalty -> "PENALTY BOX ACTIVE"
                                    inManualLock -> "FOCUS LOCKOUT ACTIVE"
                                    isCurfew -> "NIGHT CURFEW ENGAGED"
                                    else -> "SENTINEL ARMED & MONITORING"
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    missingPerms.isNotEmpty() -> Color(0xFFF85149)
                                    inPenalty || inManualLock || isCurfew -> Color(0xFFE3B341)
                                    else -> Color(0xFF3FB950)
                                }
                            )
                        }
                    }
                }

                Button(
                    onClick = { bridge.close() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF21262D)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Exit", color = Color(0xFFC9D1D9), fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(14.dp))

            // Tamper Breach Alert Card (Usage, Overlay, Notifications)
            if (missingPerms.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF490202)),
                    border = BorderStroke(1.dp, Color(0xFFF85149)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🚨", fontSize = 20.sp)
                            Spacer(Modifier.width(8.dp))
                            Text("CRITICAL PERMISSIONS MISSING!", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "ScrollLock watchdog detected missing permissions: ${missingPerms.joinToString(", ")}. Haptic nag active.",
                            color = Color(0xFFFFD2D2),
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.height(10.dp))

                        if (!hasUsageStatsPermission(context)) {
                            Button(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(intent)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDA3633)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().height(36.dp)
                            ) {
                                Text("1. Grant Usage Access", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(6.dp))
                        }

                        if (!hasOverlayPermission(context)) {
                            Button(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:${context.packageName}")
                                    ).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(intent)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBC4C00)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().height(36.dp)
                            ) {
                                Text("2. Grant Overlay (Draw Over Apps)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(6.dp))
                        }

                        if (!hasNotificationPermission(context)) {
                            Button(
                                onClick = {
                                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        }
                                    } else {
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = android.net.Uri.parse("package:${context.packageName}")
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        }
                                    }
                                    context.startActivity(intent)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8957E5)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().height(36.dp)
                            ) {
                                Text("3. Grant Notification Access", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Hero Status Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
                border = BorderStroke(
                    1.dp,
                    when {
                        inPenalty -> Color(0xFFF85149)
                        inManualLock -> Color(0xFF1F6FEB)
                        isCurfew -> Color(0xFF8957E5)
                        else -> Color(0xFF238636)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    when {
                        inPenalty -> {
                            val remMs = penaltyUntilMs - currentTimeMs
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("⛔ 1-HOUR PENALTY BOX", color = Color(0xFFF85149), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("Continuous 30m limit blown. Target apps locked.", color = Color(0xFF8B949E), fontSize = 11.sp)
                                }
                                Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFFF85149).copy(alpha = 0.2f)) {
                                    Text(
                                        formatTimer(remMs),
                                        color = Color(0xFFF85149),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        inManualLock -> {
                            val remMs = manualLockUntilMs - currentTimeMs
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("🔒 SELF-IMPOSED LOCKOUT", color = Color(0xFF58A6FF), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("Irreversible deep work lockdown active.", color = Color(0xFF8B949E), fontSize = 11.sp)
                                }
                                Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1F6FEB).copy(alpha = 0.2f)) {
                                    Text(
                                        formatTimer(remMs),
                                        color = Color(0xFF58A6FF),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        isCurfew -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("🌙 BEDTIME CURFEW ACTIVE", color = Color(0xFFBC8CFF), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("11:00 PM – 6:00 AM lockdown. Instant eviction armed.", color = Color(0xFF8B949E), fontSize = 11.sp)
                                }
                                Text("SLEEP", color = Color(0xFFBC8CFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                        }

                        else -> {
                            val sessionSec = (currentSessionMs / 1000L).coerceAtLeast(0L)
                            val maxSec = 30 * 60L
                            val progress = (sessionSec.toFloat() / maxSec.toFloat()).coerceIn(0f, 1f)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                                                    Text("CURRENT SCROLL SESSION", color = Color(0xFF3FB950), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("Resets only after 15 min off target apps", color = Color(0xFF8B949E), fontSize = 11.sp)
                                }
                                Text(
                                    "${sessionSec / 60}m / 30m",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = if (progress > 0.8f) Color(0xFFF85149) else Color(0xFF238636),
                                trackColor = Color(0xFF21262D)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // YouTube Safe Mode (Shorts Deflector) Card - Prominent High Placement
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
                border = BorderStroke(
                    1.dp,
                    if (youtubeSafeBypass) Color(0xFF8957E5).copy(alpha = 0.8f) else Color.White.copy(alpha = 0.08f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("📺", fontSize = 16.sp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "YouTube Safe Mode",
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontSize = 13.sp
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Allow long-form videos & lectures. Deflect Shorts to Home.",
                                color = Color(0xFF8B949E),
                                fontSize = 11.sp
                            )
                        }

                        if (isA11yActive) {
                            Switch(
                                checked = youtubeSafeBypass,
                                onCheckedChange = { active ->
                                    youtubeSafeBypass = active
                                    savePersistedState(bridge)
                                    bridge.showToast(if (active) "YouTube Safe Mode active: Shorts deflected!" else "YouTube Safe Mode disabled: Strict block armed.")
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFF8957E5)
                                )
                            )
                        } else {
                            Button(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(intent)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSettingsA11yEnabled) Color(0xFFDA3633) else Color(0xFF8957E5)
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(
                                    if (isSettingsA11yEnabled) "Revive (Toggle Off/On)" else "Enable A11y",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (youtubeSafeBypass) {
                        Spacer(Modifier.height(10.dp))
                        if (isA11yActive) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "🛡️ Long-form YouTube permitted",
                                    color = Color(0xFFBC8CFF),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF8957E5).copy(alpha = 0.2f)) {
                                    Text(
                                        "🚫 $shortsDeflectedToday Deflected",
                                        color = Color(0xFFBC8CFF),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFFDA3633).copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, Color(0xFFDA3633).copy(alpha = 0.5f))
                            ) {
                                Text(
                                    if (isSettingsA11yEnabled)
                                        "⚠️ Service Zombie Detected: System settings show ON, but Binder IPC is dead. Toggle OFF then ON in Accessibility settings. YouTube is strictly restricted."
                                    else
                                        "⚠️ Accessibility permission revoked. YouTube is strictly restricted like TikTok until permission is restored.",
                                    color = Color(0xFFFFD2D2),
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(8.dp),
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Telemetry Grid
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    icon = "⏱️",
                    label = "Today's Scroll",
                    value = formatMinutes(totalTimeTodayMs / 60_000L),
                    valueColor = Color.White
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    icon = "🔨",
                    label = "Evictions",
                    value = "$totalEvictionsToday kicks",
                    valueColor = Color(0xFFF85149)
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    icon = "🌙",
                    label = "Night Blocks",
                    value = "$nightBlocksToday blocks",
                    valueColor = Color(0xFFBC8CFF)
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    icon = "⚠️",
                    label = "Sabotage Strikes",
                    value = "$sabotageStrikes strikes",
                    valueColor = if (sabotageStrikes > 0) Color(0xFFDA3633) else Color(0xFF8B949E)
                )
            }

            Spacer(Modifier.height(14.dp))

            // Self-Imposed Lockout Selector
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Self-Imposed Deep Focus", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                    Text("No cancel button. Once locked, it cannot be undone.", color = Color(0xFF8B949E), fontSize = 11.sp)
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(15, 30, 60, 120).forEach { mins ->
                            val isSelected = selectedManualMinutes == mins
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) Color(0xFF1F6FEB) else Color(0xFF21262D),
                                border = BorderStroke(1.dp, if (isSelected) Color(0xFF58A6FF) else Color(0xFF30363D)),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selectedManualMinutes = mins }
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (mins >= 60) "${mins / 60}h" else "${mins}m",
                                        color = if (isSelected) Color.White else Color(0xFF8B949E),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Button(
                        onClick = {
                            manualLockUntilMs = System.currentTimeMillis() + (selectedManualMinutes * 60_000L)
                            savePersistedState(bridge)
                            bridge.showToast("Locked out of target apps for $selectedManualMinutes minutes!")
                        },
                        enabled = !inPenalty && !inManualLock,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDA3633)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().height(36.dp)
                    ) {
                        Text("Engage Lockout (Irreversible)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    @Composable
    private fun MetricCard(
        modifier: Modifier = Modifier,
        icon: String,
        label: String,
        value: String,
        valueColor: Color
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF161B22),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = modifier
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(icon, fontSize = 12.sp)
                    Spacer(Modifier.width(4.dp))
                    Text(label, color = Color(0xFF8B949E), fontSize = 10.sp)
                }
                Spacer(Modifier.height(4.dp))
                Text(value, color = valueColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
    }

    private fun formatMinutes(mins: Long): String {
        val h = mins / 60
        val m = mins % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    private fun formatTimer(ms: Long): String {
        if (ms <= 0) return "00:00"
        val totalSec = ms / 1000L
        val minutes = totalSec / 60
        val seconds = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    companion object {
        private const val CHANNEL_ID = "scroll_lock_alerts_channel"
        private val sentinelLock = Any()
        @Volatile private var globalMonitorJob: Job? = null

        // Singleton State Variables across Background Daemon & UI Sessions
        @Volatile var isRunning = false
        @Volatile var currentSessionMs = 0L
        @Volatile var lastActiveAppTimeMs = 0L
        @Volatile var penaltyUntilMs = 0L
        @Volatile var manualLockUntilMs = 0L
        @Volatile var totalTimeTodayMs = 0L
        @Volatile var totalEvictionsToday = 0
        @Volatile var nightBlocksToday = 0
        @Volatile var sabotageStrikes = 0
        @Volatile var lastResetDay = -1
        @Volatile var tamperDetected = false
        @Volatile var youtubeSafeBypass = false
        @Volatile var shortsDeflectedToday = 0
        @Volatile var lastDeflectMs = 0L
        @Volatile var isWakeLockHeld = false
        @Volatile var lastScreenOffTimestamp = 0L
        @Volatile var screenReceiver: BroadcastReceiver? = null
        @Volatile var lastKnownForegroundApp: String? = null
        @Volatile var lastEventQueryTimeMs = 0L
        @Volatile var lastTapAttemptTimeMs = 0L
        @Volatile var lastEvictionDeflectTimeMs = 0L

        val globalTargetPackages = mutableStateListOf(
            "com.zhiliaoapp.musically",      // TikTok Global
            "com.zhiliaoapp.musically.go",   // TikTok Lite
            "com.tiktok.lite.go",            // TikTok Lite (Alternative)
            "com.ss.android.ugc.trill",      // TikTok Alternative
            "com.instagram.android",         // Instagram Reels
            "com.instagram.lite",            // Instagram Lite
            "com.google.android.youtube",    // YouTube Shorts
            "com.twitter.android",           // X / Twitter
            "com.reddit.frontpage"           // Reddit
        )
    }
}