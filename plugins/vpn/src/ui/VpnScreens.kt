package com.omni.plugin.vpn.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.plugin.vpn.model.AccessLogItem
import com.omni.plugin.vpn.model.AppPolicyItem
import com.omni.plugin.vpn.model.AppUsageStats
import com.omni.plugin.vpn.model.BundleCycleMode
import com.omni.plugin.vpn.model.DenyMode
import com.omni.plugin.vpn.model.FilterDecision
import com.omni.plugin.vpn.model.FirewallRule
import com.omni.plugin.vpn.model.NetworkProfile
import com.omni.plugin.vpn.model.PendingConnection
import com.omni.plugin.vpn.model.RuleAction
import com.omni.plugin.vpn.model.VpnRuntimeState
import com.omni.plugin.vpn.model.UsageHistoryCycle
import com.omni.plugin.vpn.model.UsageTimeframe
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private object VpnPalette {
    val BgCanvas = Color(0xFF000000)
    val SurfaceCard = Color(0xFF131418)
    val SurfaceElevated = Color(0xFF1C1D24)
    val Hairline = Color(0xFF282A34)
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFF8E8E93)
    val TextTertiary = Color(0xFF5C5C62)
    val AppleBlue = Color(0xFF0A84FF)
    val AppleGreen = Color(0xFF30D158)
    val AppleRed = Color(0xFFFF453A)
    val AppleAmber = Color(0xFFFF9F0A)
}

enum class VpnTab(val title: String) {
    SHIELD("Shield"),
    USAGE("Usage"),
    APPS("Apps"),
    ACTIVITY("Activity")
}

@Composable
fun VpnRootScreen(
    state: VpnRuntimeState,
    apps: List<AppPolicyItem>,
    pending: List<PendingConnection>,
    logs: List<AccessLogItem>,
    globalRules: List<FirewallRule>,
    onToggleVpn: () -> Unit,
    onRefreshApps: () -> Unit,
    onSetAppPolicy: (AppPolicyItem, NetworkProfile?, RuleAction) -> Unit,
    onAddCustomRule: (packages: List<String>, appName: String, host: String, port: Int, proto: Int, wifi: RuleAction, mobile: RuleAction, priority: Int) -> Unit,
    onDeleteRule: (Long) -> Unit,
    onResolvePending: (PendingConnection, Boolean, Boolean) -> Unit, // item, allow, wholeApp
    onClearPending: () -> Unit,
    onUpdateDenyMode: (DenyMode) -> Unit,
    onUpdateFilterUdp: (Boolean) -> Unit,
    onUpdateBlockIpv6: (Boolean) -> Unit,
    onUpdateDnsSniffing: (Boolean) -> Unit,
    onUpdateAutoStart: (Boolean) -> Unit,
    onUpdateWifiAllowByDefault: (Boolean) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: (String) -> Unit,
    onMuteHog: (String) -> Unit,
    onUnmuteHog: (String) -> Unit,
    onUnmuteAllHogs: () -> Unit,
    onResetUsageStats: () -> Unit,
    onClearAccessLogs: () -> Unit,
    onToggleCellularLockdown: (Boolean) -> Unit,
    onUpdateMobileCapMb: (Int) -> Unit,
    onUpdateAutoLockdownOnCap: (Boolean) -> Unit,
    selectedTimeframe: UsageTimeframe,
    timeframeUsage: List<AppUsageStats>,
    onSelectTimeframe: (UsageTimeframe) -> Unit,
    onToggleAppVip: (AppPolicyItem) -> Unit,
    onUpdateCycleMode: (BundleCycleMode) -> Unit,
    onArchiveCycle: () -> Unit,
    onDeleteHistoryCycle: (Long) -> Unit,
    onSyncAdultList: () -> Unit = {},
    onUpdateGlobalThrottle: (Boolean, Int) -> Unit = { _, _ -> },
    onSetAppThrottle: (AppPolicyItem, Boolean, Int) -> Unit = { _, _, _ -> },
    onClose: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(VpnTab.SHIELD) }
    var selectedAppDetail by remember { mutableStateOf<AppPolicyItem?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showVipManager by remember { mutableStateOf(false) }
    var appFilterMode by remember { mutableIntStateOf(1) }

    // Keep detail view synced when app list refreshes
    val syncedApp = remember(apps, selectedAppDetail) {
        selectedAppDetail?.let { sel -> apps.find { it.leaderPkg == sel.leaderPkg } ?: sel }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VpnPalette.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (syncedApp != null) {
            AppDetailScreen(
                app = syncedApp,
                wifiAllowByDefault = state.wifiAllowByDefault,
                onBack = { selectedAppDetail = null },
                onSetPolicy = { prof, act -> onSetAppPolicy(syncedApp, prof, act) },
                onToggleVip = { onToggleAppVip(syncedApp) },
                globalThrottleEnabled = state.globalThrottleEnabled,
                globalThrottleKbps = state.globalThrottleKbps,
                onToggleThrottle = { throttled, kbps -> onSetAppThrottle(syncedApp, throttled, kbps) },
                onAddRule = { host, port, proto, wifi, mobile ->
                    onAddCustomRule(syncedApp.packages, syncedApp.appName, host, port, proto, wifi, mobile, 0)
                },
                onDeleteRule = onDeleteRule
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                // Sleek Minimal Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "VPN",
                            color = VpnPalette.TextPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp
                        )
                        ProfileBadge(profile = state.profile, isRunning = state.isRunning)
                        if (state.cellularLockdown && state.profile == NetworkProfile.MOBILE) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = VpnPalette.AppleAmber.copy(alpha = 0.16f),
                                border = BorderStroke(0.8.dp, VpnPalette.AppleAmber.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "LOCKDOWN",
                                    color = VpnPalette.AppleAmber,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showSettingsSheet = true }) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = VpnPalette.TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = onClose) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Close",
                                tint = VpnPalette.TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Main Content
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        VpnTab.SHIELD -> ShieldOverviewTab(
                            state = state,
                            apps = apps,
                            pendingCount = pending.size,
                            recentLogs = logs.take(4),
                            onToggleVpn = onToggleVpn,
                            onSetAppPolicy = onSetAppPolicy,
                            onMuteHog = onMuteHog,
                            onToggleCellularLockdown = onToggleCellularLockdown,
                            onChokeSpeed = { app ->
                                val nextThrottled = !app.isThrottled
                                onSetAppThrottle(app, nextThrottled, 0)
                            },
                            onOpenVipManager = { showVipManager = true },
                            onOpenPending = {
                                appFilterMode = 1
                                selectedTab = VpnTab.APPS
                            },
                            onOpenAllowed = {
                                appFilterMode = 2
                                selectedTab = VpnTab.APPS
                            },
                            onOpenBlocked = {
                                appFilterMode = 3
                                selectedTab = VpnTab.APPS
                            },
                            onOpenUsage = { selectedTab = VpnTab.USAGE },
                            onOpenActivity = { selectedTab = VpnTab.ACTIVITY }
                        )
                        VpnTab.USAGE -> UsageTab(
                            state = state,
                            apps = apps,
                            selectedTimeframe = selectedTimeframe,
                            timeframeUsage = timeframeUsage,
                            onSelectTimeframe = onSelectTimeframe,
                            onSetAppPolicy = onSetAppPolicy,
                            onMuteHog = onMuteHog,
                            onUnmuteHog = onUnmuteHog,
                            onUnmuteAllHogs = onUnmuteAllHogs,
                            onArchiveCycle = onArchiveCycle,
                            onDeleteHistoryCycle = onDeleteHistoryCycle,
                            onResetUsageStats = onResetUsageStats,
                            onOpenApp = { selectedAppDetail = it }
                        )
                        VpnTab.APPS -> AppsTab(
                            apps = apps,
                            pending = pending,
                            currentProfile = state.profile,
                            wifiAllowByDefault = state.wifiAllowByDefault,
                            filterMode = appFilterMode,
                            onFilterModeChange = { appFilterMode = it },
                            onRefresh = onRefreshApps,
                            onSetAppPolicy = onSetAppPolicy,
                            onToggleThrottle = { app ->
                                val nextThrottled = !app.isThrottled
                                onSetAppThrottle(app, nextThrottled, 0)
                            },
                            onResolvePending = onResolvePending,
                            onClearAllPending = onClearPending,
                            onOpenApp = { selectedAppDetail = it }
                        )
                        VpnTab.ACTIVITY -> ActivityAndRulesTab(
                            logs = logs,
                            globalRules = globalRules,
                            onQuickRule = { log, allow ->
                                val host = log.serverHost ?: log.serverIp
                                val pkgs = listOf(log.pkgKey)
                                val act = if (allow) RuleAction.ALLOW else RuleAction.DENY
                                onAddCustomRule(pkgs, log.appName, host, log.serverPort, log.protocol, act, act, 0)
                            },
                            onClearLogs = onClearAccessLogs,
                            onAddGlobalRule = { host, port, proto, wifi, mobile, isPre ->
                                onAddCustomRule(listOf("*"), "Global", host, port, proto, wifi, mobile, if (isPre) -10 else 10)
                            },
                            onDeleteRule = onDeleteRule
                        )
                    }
                }

                // Sleek Apple-Style Bottom Pill Bar
                BottomNavBar(
                    selectedTab = selectedTab,
                    pendingCount = pending.size,
                    onSelect = { selectedTab = it }
                )
            }
        }
    }

    if (showSettingsSheet) {
        VpnSettingsDialog(
            state = state,
            onDismiss = { showSettingsSheet = false },
            onUpdateDenyMode = onUpdateDenyMode,
            onUpdateFilterUdp = onUpdateFilterUdp,
            onUpdateBlockIpv6 = onUpdateBlockIpv6,
            onUpdateDnsSniffing = onUpdateDnsSniffing,
            onUpdateAutoStart = onUpdateAutoStart,
            onUpdateWifiAllowByDefault = onUpdateWifiAllowByDefault,
            onToggleCellularLockdown = onToggleCellularLockdown,
            onUpdateCycleMode = onUpdateCycleMode,
            onUpdateMobileCapMb = onUpdateMobileCapMb,
            onUpdateAutoLockdownOnCap = onUpdateAutoLockdownOnCap,
            onUpdateGlobalThrottle = onUpdateGlobalThrottle,
            onOpenVipManager = { showSettingsSheet = false; showVipManager = true },
            onSyncAdultList = onSyncAdultList,
            onResetUsageStats = onResetUsageStats,
            onExportJson = onExportJson,
            onImportJson = onImportJson
        )
    }

    if (showVipManager) {
        VipManagerDialog(
            apps = apps,
            onToggleVip = onToggleAppVip,
            onDismiss = { showVipManager = false }
        )
    }
}

@Composable
private fun ShieldOverviewTab(
    state: VpnRuntimeState,
    apps: List<AppPolicyItem>,
    pendingCount: Int,
    recentLogs: List<AccessLogItem>,
    onToggleVpn: () -> Unit,
    onSetAppPolicy: (AppPolicyItem, NetworkProfile?, RuleAction) -> Unit,
    onMuteHog: (String) -> Unit,
    onToggleCellularLockdown: (Boolean) -> Unit,
    onChokeSpeed: (AppPolicyItem) -> Unit,
    onOpenVipManager: () -> Unit,
    onOpenPending: () -> Unit,
    onOpenAllowed: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenActivity: () -> Unit
) {
    val ringColor by animateColorAsState(
        targetValue = if (state.isRunning) VpnPalette.AppleGreen else VpnPalette.TextTertiary,
        label = "ring"
    )
    val btnBg by animateColorAsState(
        targetValue = if (state.isRunning) VpnPalette.AppleGreen.copy(alpha = 0.14f) else VpnPalette.SurfaceElevated,
        label = "bg"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Power Card
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = VpnPalette.SurfaceCard,
                border = BorderStroke(1.dp, if (state.isRunning) VpnPalette.AppleGreen.copy(alpha = 0.3f) else VpnPalette.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp, horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(116.dp)
                            .clip(CircleShape)
                            .background(btnBg)
                            .border(2.dp, ringColor, CircleShape)
                            .clickable { onToggleVpn() },
                        contentAlignment = Alignment.Center
                    ) {
                        ShieldVectorIcon(
                            tint = if (state.isRunning) VpnPalette.AppleGreen else VpnPalette.TextSecondary,
                            checked = state.isRunning,
                            size = 46.dp
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                                        Text(
                        text = if (state.isRunning) "Protection Active" else if (state.isStarting) "Starting..." else "Protection Off",
                        color = VpnPalette.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(Modifier.height(6.dp))

                    // Live Apple-style Speedometer Gauge (fixed-width halves prevent horizontal jitter)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (state.isRunning) VpnPalette.SurfaceElevated else Color.Transparent,
                        border = if (state.isRunning) BorderStroke(0.8.dp, VpnPalette.Hairline) else null,
                        modifier = if (state.isRunning) {
                            Modifier.width(248.dp).height(34.dp)
                        } else {
                            Modifier.padding(horizontal = 8.dp).defaultMinSize(minHeight = 34.dp)
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (state.isRunning) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (state.speedDownBps > 0 || state.speedUpBps > 0) VpnPalette.AppleGreen else VpnPalette.TextTertiary)
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                    Text(
                                        text = "↓ ${formatSpeed(state.speedDownBps)}",
                                        color = if (state.speedDownBps > 0) VpnPalette.AppleGreen else VpnPalette.TextSecondary,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    text = "•",
                                    color = VpnPalette.TextTertiary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    Text(
                                        text = "↑ ${formatSpeed(state.speedUpBps)}",
                                        color = if (state.speedUpBps > 0) VpnPalette.AppleBlue else VpnPalette.TextSecondary,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            } else {
                                Text(
                                    text = "Tap shield to route & filter device traffic locally",
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
        // One-Tap VIP Emergency Lockdown Card
        if (state.profile == NetworkProfile.MOBILE || state.cellularLockdown) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (state.cellularLockdown) VpnPalette.AppleAmber.copy(alpha = 0.12f) else VpnPalette.SurfaceCard,
                    border = BorderStroke(
                        1.dp,
                        if (state.cellularLockdown) VpnPalette.AppleAmber.copy(alpha = 0.45f) else VpnPalette.Hairline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Emergency Lockdown",
                                color = if (state.cellularLockdown) VpnPalette.AppleAmber else VpnPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.cellularLockdown) {
                                    "Active • Only ${state.vipCount} ★ VIP app${if (state.vipCount == 1) "" else "s"} allowed"
                                } else {
                                    "Overrides Allows • ${state.vipCount} ★ VIP${if (state.vipCount == 1) "" else "s"} set"
                                },
                                color = VpnPalette.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = VpnPalette.SurfaceElevated,
                            border = BorderStroke(0.8.dp, VpnPalette.AppleAmber.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onOpenVipManager() }
                        ) {
                            Text(
                                text = "★ VIPs",
                                color = VpnPalette.AppleAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }
                        Switch(
                            checked = state.cellularLockdown,
                            onCheckedChange = onToggleCellularLockdown,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = VpnPalette.AppleAmber
                            )
                        )
                    }
                }
            }
        }
        // Pending Alert Banner (only shown when > 0)
        if (pendingCount > 0) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = VpnPalette.AppleAmber.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, VpnPalette.AppleAmber.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onOpenPending() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "$pendingCount Connection${if (pendingCount == 1) "" else "s"} Waiting",
                                color = VpnPalette.AppleAmber,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Tap to allow or block unknown requests",
                                color = VpnPalette.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Icon(
                            Icons.Default.KeyboardArrowRight,
                            contentDescription = null,
                            tint = VpnPalette.AppleAmber
                        )
                    }
                }
            }
        }

        // Clickable 3-Metric Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricCard(
                    title = "Allowed",
                    value = state.allowedAppsCount.toString(),
                    subtitle = "${state.allowedCount} flows",
                    accent = VpnPalette.AppleGreen,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenAllowed
                )
                MetricCard(
                    title = "Blocked",
                    value = state.blockedAppsCount.toString(),
                    subtitle = "${state.blockedCount} hits",
                    accent = VpnPalette.AppleRed,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenBlocked
                )
                MetricCard(
                    title = "Today",
                    value = formatBytes(maxOf(state.todayBytes, state.bytesOut + state.bytesIn)),
                    subtitle = "${state.activeFlows} active",
                    accent = VpnPalette.AppleBlue,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenUsage
                )
            }
        }

        // Calm Cellular-only Data Hog Spotlight placed below steady metrics so top controls never jump
        val topHog = state.activeHog
        if (state.isRunning && state.profile == NetworkProfile.MOBILE && topHog != null) {
            val matchedApp = apps.find { it.packages.contains(topHog.pkgKey) || it.leaderPkg == topHog.pkgKey }
            val activeAction = matchedApp?.mobileAction ?: RuleAction.NONE

            if (activeAction != RuleAction.DENY) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VpnPalette.AppleRed.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, VpnPalette.AppleRed.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AppAvatar(matchedApp?.iconBitmap, matchedApp?.appName ?: topHog.appName, 36.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Cellular Data Hog",
                                        color = VpnPalette.AppleRed,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = matchedApp?.appName ?: topHog.appName,
                                        color = VpnPalette.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = topHog.hogReason ?: formatSpeed(topHog.smoothedSpeedBps),
                                        color = VpnPalette.TextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onMuteHog(topHog.pkgKey) },
                                    border = BorderStroke(1.dp, VpnPalette.Hairline),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(vertical = 6.dp),
                                    modifier = Modifier.weight(1f).height(34.dp)
                                ) {
                                    Text("Mute 10m", color = VpnPalette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (matchedApp != null) {
                                    Button(
                                        onClick = { onChokeSpeed(matchedApp) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (matchedApp.isThrottled) VpnPalette.AppleGreen.copy(alpha = 0.2f) else VpnPalette.AppleAmber.copy(alpha = 0.2f)
                                        ),
                                        border = BorderStroke(1.dp, if (matchedApp.isThrottled) VpnPalette.AppleGreen else VpnPalette.AppleAmber),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(vertical = 6.dp),
                                        modifier = Modifier.weight(1f).height(34.dp)
                                    ) {
                                        Text(
                                            text = if (matchedApp.isThrottled) "FULL SPEED" else "CHOKE SPEED",
                                            color = if (matchedApp.isThrottled) VpnPalette.AppleGreen else VpnPalette.AppleAmber,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Button(
                                        onClick = { onSetAppPolicy(matchedApp, state.profile, RuleAction.DENY) },
                                        colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleRed),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(vertical = 6.dp),
                                        modifier = Modifier.weight(1f).height(34.dp)
                                    ) {
                                        Text("BLOCK", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Recent Activity Preview
        if (recentLogs.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Recent Activity",
                        color = VpnPalette.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "See All",
                        color = VpnPalette.AppleBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { onOpenActivity() }
                    )
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, VpnPalette.Hairline)
                ) {
                    Column {
                        recentLogs.forEachIndexed { idx, log ->
                            AccessLogCompactRow(log)
                            if (idx < recentLogs.lastIndex) {
                                HorizontalDivider(color = VpnPalette.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageTab(
    state: VpnRuntimeState,
    apps: List<AppPolicyItem>,
    selectedTimeframe: UsageTimeframe,
    timeframeUsage: List<AppUsageStats>,
    onSelectTimeframe: (UsageTimeframe) -> Unit,
    onSetAppPolicy: (AppPolicyItem, NetworkProfile?, RuleAction) -> Unit,
    onMuteHog: (String) -> Unit,
    onUnmuteHog: (String) -> Unit,
    onUnmuteAllHogs: () -> Unit,
    onArchiveCycle: () -> Unit,
    onDeleteHistoryCycle: (Long) -> Unit,
    onResetUsageStats: () -> Unit,
    onOpenApp: (AppPolicyItem) -> Unit
) {
    var showResetConfirm by remember { mutableStateOf(false) }
    var showMutedSheet by remember { mutableStateOf(false) }

    val liveMap = remember(state.appUsageList) {
        state.appUsageList.associateBy { it.pkgKey }
    }
    val displayUsage = remember(selectedTimeframe, state.isRunning, state.appUsageList, timeframeUsage, liveMap) {
        val base = if (selectedTimeframe == UsageTimeframe.ALL_TIME && state.isRunning) {
            state.appUsageList
        } else {
            timeframeUsage.map { item ->
                val live = liveMap[item.pkgKey]
                if (live != null) {
                    item.copy(
                        liveSpeedDownBps = live.liveSpeedDownBps,
                        liveSpeedUpBps = live.liveSpeedUpBps,
                        isHog = live.isHog,
                        hogReason = live.hogReason
                    )
                } else {
                    item
                }
            }
        }
        base.filter { it.totalBytes > 0L }
    }
    val totalTraffic = remember(displayUsage) {
        displayUsage.sumOf { it.totalBytes }.coerceAtLeast(1L)
    }
    val periodTotalBytes = remember(displayUsage) {
        displayUsage.sumOf { it.totalBytes }
    }

    var calmLiveApp by remember { mutableStateOf<AppUsageStats?>(null) }
    LaunchedEffect(state.isRunning, state.activeHog, state.appUsageList) {
        if (!state.isRunning || state.activeHog != null) {
            calmLiveApp = null
            return@LaunchedEffect
        }
        val fastest = state.appUsageList
            .filter { it.liveSpeedTotalBps > 0L }
            .maxByOrNull { it.liveSpeedTotalBps }
        if (fastest != null) {
            calmLiveApp = fastest
        } else if (calmLiveApp != null) {
            val latest = state.appUsageList.find { it.pkgKey == calmLiveApp?.pkgKey }
            if (latest != null) calmLiveApp = latest
            kotlinx.coroutines.delay(2_500L)
            calmLiveApp = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Sleek Android-Style Timeframe Selector Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                UsageTimeframe.TODAY to "Today",
                UsageTimeframe.WEEK to "7D",
                UsageTimeframe.MONTH to "30D",
                UsageTimeframe.ALL_TIME to "All",
                UsageTimeframe.HISTORY to "History"
            ).forEach { (tf, lbl) ->
                val sel = selectedTimeframe == tf
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                    border = if (sel) null else BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelectTimeframe(tf) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = lbl,
                            color = if (sel) Color.White else VpnPalette.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (selectedTimeframe == UsageTimeframe.HISTORY) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VpnPalette.SurfaceCard,
                        border = BorderStroke(1.dp, VpnPalette.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${state.cycleMode.label} Cycle Active",
                                    color = VpnPalette.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Cell this cycle: ${formatBytes(state.mobileCycleBytes)}",
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = onArchiveCycle,
                                colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleBlue),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("Save Cycle", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                if (state.historyCycles.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(1.dp, VpnPalette.Hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No archived cycles yet. Finished Daily/Weekly cycles or saved bundles will appear here automatically.",
                                color = VpnPalette.TextTertiary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(state.historyCycles, key = { "cyc_${it.id}" }) { cyc ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(1.dp, VpnPalette.Hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = cyc.label,
                                            color = VpnPalette.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = VpnPalette.AppleBlue.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = cyc.cycleType,
                                                color = VpnPalette.AppleBlue,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Cell: ${formatBytes(cyc.mobileBytes)} • Wi-Fi: ${formatBytes(cyc.wifiBytes)}",
                                        color = VpnPalette.AppleGreen,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = cyc.topAppsSummary,
                                        color = VpnPalette.TextTertiary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { onDeleteHistoryCycle(cyc.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete Cycle",
                                        tint = VpnPalette.TextTertiary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(14.dp)) }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Overall Live Meter Card
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = VpnPalette.SurfaceCard,
                        border = BorderStroke(1.dp, VpnPalette.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Live Bandwidth",
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val isStreaming = state.speedDownBps > 0 || state.speedUpBps > 0
                                Row(
                                    modifier = Modifier.width(78.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (isStreaming) VpnPalette.AppleGreen else VpnPalette.TextTertiary)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (isStreaming) "Streaming" else "Idle",
                                        color = if (isStreaming) VpnPalette.AppleGreen else VpnPalette.TextTertiary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = VpnPalette.SurfaceElevated,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("Download", color = VpnPalette.TextSecondary, fontSize = 11.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = formatSpeed(state.speedDownBps),
                                            color = VpnPalette.AppleGreen,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = VpnPalette.SurfaceElevated,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("Upload", color = VpnPalette.TextSecondary, fontSize = 11.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = formatSpeed(state.speedUpBps),
                                            color = VpnPalette.AppleBlue,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Fixed-Height Spotlight Card (Cellular hog alert OR calm live/idle status)
                item {
                    val hog = if (state.profile == NetworkProfile.MOBILE) state.activeHog else null
                    val matchedHogApp = hog?.let { h ->
                        apps.find { it.packages.contains(h.pkgKey) || it.leaderPkg == h.pkgKey }
                    }
                    val activeLive = if (hog == null) calmLiveApp else null
                    val matchedLiveApp = activeLive?.let { l ->
                        apps.find { it.packages.contains(l.pkgKey) || it.leaderPkg == l.pkgKey }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (hog != null) VpnPalette.AppleRed.copy(alpha = 0.10f) else VpnPalette.SurfaceCard,
                        border = BorderStroke(
                            1.dp,
                            if (hog != null) VpnPalette.AppleRed.copy(alpha = 0.45f) else VpnPalette.Hairline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                    ) {
                        if (hog != null) {
                            val hogDisplayName = matchedHogApp?.appName ?: hog.appName
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppAvatar(matchedHogApp?.iconBitmap, hogDisplayName, 38.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "HOG • $hogDisplayName",
                                        color = VpnPalette.AppleRed,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = hog.hogReason ?: "↓ ${formatSpeed(hog.liveSpeedDownBps)}  ↑ ${formatSpeed(hog.liveSpeedUpBps)}",
                                        color = VpnPalette.TextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = VpnPalette.SurfaceElevated,
                                        border = BorderStroke(0.8.dp, VpnPalette.Hairline),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable { onMuteHog(hog.pkgKey) }
                                    ) {
                                        Text(
                                            text = "MUTE",
                                            color = VpnPalette.TextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                        )
                                    }
                                    if (matchedHogApp != null) {
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = VpnPalette.AppleRed.copy(alpha = 0.20f),
                                            border = BorderStroke(0.8.dp, VpnPalette.AppleRed),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(9.dp))
                                                .clickable { onSetAppPolicy(matchedHogApp, state.profile, RuleAction.DENY) }
                                        ) {
                                            Text(
                                                text = "CHOKE",
                                                color = VpnPalette.AppleRed,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (activeLive != null) {
                            val liveName = matchedLiveApp?.appName ?: activeLive.appName
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppAvatar(matchedLiveApp?.iconBitmap, liveName, 36.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = liveName,
                                        color = VpnPalette.TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Active • ↓ ${formatSpeed(activeLive.liveSpeedDownBps)}  ↑ ${formatSpeed(activeLive.liveSpeedUpBps)}",
                                        color = VpnPalette.AppleBlue,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                if (matchedLiveApp != null) {
                                    val activeAction = if (state.profile == NetworkProfile.WIFI) {
                                        if (state.wifiAllowByDefault && matchedLiveApp.wifiAction == RuleAction.NONE) RuleAction.ALLOW
                                        else matchedLiveApp.wifiAction
                                    } else {
                                        matchedLiveApp.mobileAction
                                    }
                                    val isBlocked = activeAction == RuleAction.DENY
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = if (isBlocked) VpnPalette.AppleGreen.copy(alpha = 0.16f) else VpnPalette.SurfaceElevated,
                                        border = BorderStroke(0.8.dp, if (isBlocked) VpnPalette.AppleGreen else VpnPalette.Hairline),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable {
                                                val next = if (isBlocked) RuleAction.ALLOW else RuleAction.DENY
                                                onSetAppPolicy(matchedLiveApp, state.profile, next)
                                            }
                                    ) {
                                        Text(
                                            text = if (isBlocked) "ALLOW" else "CHOKE",
                                            color = if (isBlocked) VpnPalette.AppleGreen else VpnPalette.TextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(VpnPalette.TextTertiary)
                                )
                                Text(
                                    text = when {
                                        !state.isRunning -> "VPN off • Showing saved usage history"
                                        state.profile == NetworkProfile.WIFI -> "Wi-Fi hog alerts off • Normal monitoring"
                                        else -> "No cellular data hogs detected"
                                    },
                                    color = VpnPalette.TextTertiary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Cellular Bundle Cap Progress Bar
                if (state.mobileCapMb > 0) {
                    item {
                        val capBytes = state.mobileCapMb.toLong() * 1024L * 1024L
                        val ratio = (state.mobileCycleBytes.toFloat() / capBytes.toFloat()).coerceIn(0f, 1f)
                        val pct = ((state.mobileCycleBytes.toDouble() / capBytes.toDouble()) * 100.0).toInt()
                        val capColor = when {
                            pct >= 100 -> VpnPalette.AppleRed
                            pct >= 80 -> VpnPalette.AppleAmber
                            else -> VpnPalette.AppleBlue
                        }
                        val capLabel = when {
                            pct >= 100 && state.cellularLockdown -> "${state.cycleMode.label} cap • Lockdown active"
                            pct >= 100 -> "${state.cycleMode.label} cap reached (${pct}%)"
                            pct >= 80 -> "${state.cycleMode.label} cap • ${pct}% used"
                            else -> "${state.cycleMode.label} bundle • ${pct}% used"
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (pct >= 80) capColor.copy(alpha = 0.10f) else VpnPalette.SurfaceCard,
                            border = BorderStroke(1.dp, if (pct >= 80) capColor.copy(alpha = 0.45f) else VpnPalette.Hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(capLabel, color = capColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "${formatBytes(state.mobileCycleBytes)} / ${state.mobileCapMb} MB",
                                        color = VpnPalette.TextSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(VpnPalette.SurfaceElevated)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(capColor)
                                    )
                                }
                            }
                        }
                    }
                }

                // Muted Hogs Pill
                if (state.mutedHogs.isNotEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(1.dp, VpnPalette.AppleAmber.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { showMutedSheet = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${state.mutedHogs.size} hog alert${if (state.mutedHogs.size == 1) "" else "s"} muted",
                                    color = VpnPalette.AppleAmber,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Tap to unmute",
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                // Leaderboard Header + Reset
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${selectedTimeframe.label} Usage",
                            color = VpnPalette.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = formatBytes(periodTotalBytes),
                                color = VpnPalette.AppleBlue,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = VpnPalette.SurfaceCard,
                                border = BorderStroke(0.8.dp, VpnPalette.Hairline),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showResetConfirm = true }
                            ) {
                                Text(
                                    text = "Reset",
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                if (displayUsage.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(1.dp, VpnPalette.Hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No app traffic recorded for ${selectedTimeframe.label.lowercase()} yet.",
                                color = VpnPalette.TextTertiary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(displayUsage, key = { "usage_${selectedTimeframe.name}_${it.pkgKey}" }) { usage ->
                        val matchedApp = apps.find { it.packages.contains(usage.pkgKey) || it.leaderPkg == usage.pkgKey }
                        val displayName = matchedApp?.appName ?: usage.appName
                        val ratio = (usage.totalBytes.toFloat() / totalTraffic.toFloat()).coerceIn(0f, 1f)
                        val pct = (ratio * 100).toInt()
                        val flaggedHog = usage.isHog && state.profile == NetworkProfile.MOBILE

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(
                                1.dp,
                                if (flaggedHog) VpnPalette.AppleRed.copy(alpha = 0.45f) else VpnPalette.Hairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { matchedApp?.let { onOpenApp(it) } }
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AppAvatar(matchedApp?.iconBitmap, displayName, 36.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        val vipPrefix = if (matchedApp?.isVip == true) "★ " else ""
                                        Text(
                                            text = if (flaggedHog) "$vipPrefix$displayName • HOG" else "$vipPrefix$displayName",
                                            color = if (flaggedHog) VpnPalette.AppleRed else VpnPalette.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val liveSuffix = if (usage.liveSpeedTotalBps > 0L) {
                                            " • ↓${formatSpeed(usage.liveSpeedDownBps)}"
                                        } else ""
                                        Text(
                                            text = "Wi-Fi: ${formatBytes(usage.totalWifiBytes)} • Cell: ${formatBytes(usage.totalMobileBytes)}$liveSuffix",
                                            color = when {
                                                flaggedHog -> VpnPalette.AppleRed
                                                usage.liveSpeedTotalBps > 0L -> VpnPalette.AppleBlue
                                                else -> VpnPalette.TextSecondary
                                            },
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = formatBytes(usage.totalBytes),
                                            color = VpnPalette.TextPrimary,
                                            fontSize = 13.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        if (matchedApp != null) {
                                            val activeAction = if (state.profile == NetworkProfile.WIFI) {
                                                if (state.wifiAllowByDefault && matchedApp.wifiAction == RuleAction.NONE) RuleAction.ALLOW
                                                else matchedApp.wifiAction
                                            } else {
                                                matchedApp.mobileAction
                                            }
                                            val isBlocked = activeAction == RuleAction.DENY

                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isBlocked) VpnPalette.AppleGreen.copy(alpha = 0.16f) else VpnPalette.AppleRed.copy(alpha = 0.16f),
                                                border = BorderStroke(0.8.dp, if (isBlocked) VpnPalette.AppleGreen else VpnPalette.AppleRed),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        val next = if (isBlocked) RuleAction.ALLOW else RuleAction.DENY
                                                        onSetAppPolicy(matchedApp, state.profile, next)
                                                    }
                                            ) {
                                                Text(
                                                    text = if (isBlocked) "ALLOW" else "CHOKE",
                                                    color = if (isBlocked) VpnPalette.AppleGreen else VpnPalette.AppleRed,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(VpnPalette.SurfaceElevated)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(if (flaggedHog) VpnPalette.AppleRed else if (pct > 40) VpnPalette.AppleAmber else VpnPalette.AppleBlue)
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(14.dp)) }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = VpnPalette.SurfaceElevated,
            title = { Text("Manage Bundle & Stats", color = VpnPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
            text = {
                Text(
                    "Save your current cycle into History and reset the Bundle counter, or wipe all usage history completely.",
                    color = VpnPalette.TextSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onArchiveCycle()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleBlue)
                ) { Text("Save Cycle & Reset", color = Color.White, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showResetConfirm = false }) {
                        Text("Cancel", color = VpnPalette.TextSecondary)
                    }
                    TextButton(onClick = {
                        showResetConfirm = false
                        onResetUsageStats()
                    }) {
                        Text("Wipe All", color = VpnPalette.AppleRed, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        )
    }

    if (showMutedSheet) {
        AlertDialog(
            onDismissRequest = { showMutedSheet = false },
            containerColor = VpnPalette.SurfaceElevated,
            title = { Text("Muted Hog Alerts", color = VpnPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.mutedHogs.forEach { pkg ->
                        val name = apps.find { it.packages.contains(pkg) || it.leaderPkg == pkg }?.appName ?: pkg
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(VpnPalette.SurfaceCard)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = name,
                                color = VpnPalette.TextPrimary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Unmute",
                                color = VpnPalette.AppleBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .clickable {
                                        onUnmuteHog(pkg)
                                        if (state.mutedHogs.size <= 1) showMutedSheet = false
                                    }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onUnmuteAllHogs(); showMutedSheet = false }) {
                    Text("Unmute All", color = VpnPalette.AppleAmber, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMutedSheet = false }) {
                    Text("Close", color = VpnPalette.TextSecondary)
                }
            }
        )
    }
}
@Composable
private fun AppsTab(
    apps: List<AppPolicyItem>,
    pending: List<PendingConnection>,
    currentProfile: NetworkProfile,
    wifiAllowByDefault: Boolean,
    filterMode: Int,
    onFilterModeChange: (Int) -> Unit,
    onRefresh: () -> Unit,
    onSetAppPolicy: (AppPolicyItem, NetworkProfile?, RuleAction) -> Unit,
    onToggleThrottle: (AppPolicyItem) -> Unit,
    onResolvePending: (PendingConnection, Boolean, Boolean) -> Unit,
    onClearAllPending: () -> Unit,
    onOpenApp: (AppPolicyItem) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val appsSnapshot = apps.toList()
    val pendingSnapshot = pending.toList()

    val pendingPkgSet = remember(pendingSnapshot) {
        pendingSnapshot.map { it.pkgKey }.toSet()
    }
    val pendingAppCount = remember(pendingSnapshot) {
        pendingSnapshot.groupBy { it.pkgKey }.size
    }

    val filtered = remember(appsSnapshot, query, filterMode, currentProfile, wifiAllowByDefault, pendingPkgSet) {
        val q = query.trim()
        appsSnapshot.filter { app ->
            val matchesQuery = q.isEmpty() || app.appName.contains(q, true) || app.leaderPkg.contains(q, true)
            val rawAct = if (currentProfile == NetworkProfile.WIFI) app.wifiAction else app.mobileAction
            val effectiveAct = if (currentProfile == NetworkProfile.WIFI && wifiAllowByDefault && rawAct == RuleAction.NONE) {
                RuleAction.ALLOW
            } else {
                rawAct
            }
            val matchesFilter = when (filterMode) {
                1 -> app.packages.any { pendingPkgSet.contains(it) } || pendingPkgSet.contains(app.leaderPkg)
                2 -> effectiveAct == RuleAction.ALLOW
                3 -> effectiveAct == RuleAction.DENY
                4 -> app.isSystem
                else -> !app.isSystem || app.wifiAction != RuleAction.NONE || app.mobileAction != RuleAction.NONE || app.customRules.isNotEmpty()
            }
            matchesQuery && matchesFilter
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Search Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = VpnPalette.SurfaceCard,
                border = BorderStroke(1.dp, VpnPalette.Hairline),
                modifier = Modifier.weight(1f).height(44.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = VpnPalette.TextTertiary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = VpnPalette.TextPrimary, fontSize = 14.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(VpnPalette.AppleBlue),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (query.isEmpty()) Text("Search apps", color = VpnPalette.TextTertiary, fontSize = 14.sp)
                            inner()
                        }
                    )
                    if (query.isNotEmpty()) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = VpnPalette.TextSecondary,
                            modifier = Modifier.size(16.dp).clickable { query = "" }
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = VpnPalette.SurfaceCard,
                border = BorderStroke(1.dp, VpnPalette.Hairline),
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).clickable { onRefresh() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = VpnPalette.TextSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Segmented Filter Pills with Pending badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val pendingLabel = if (pendingAppCount > 0) "Pending ($pendingAppCount)" else "Pending"
            listOf("Apps", pendingLabel, "Allowed", "Blocked", "System").forEachIndexed { idx, label ->
                val selected = filterMode == idx
                val isPendingPill = idx == 1
                val pillColor = if (selected) {
                    if (isPendingPill && pendingAppCount > 0) VpnPalette.AppleAmber else VpnPalette.AppleBlue
                } else {
                    VpnPalette.SurfaceCard
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = pillColor,
                    border = if (selected) null else BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onFilterModeChange(idx) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = label,
                            color = if (selected) {
                                if (isPendingPill && pendingAppCount > 0) Color.Black else Color.White
                            } else {
                                if (isPendingPill && pendingAppCount > 0) VpnPalette.AppleAmber else VpnPalette.TextSecondary
                            },
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (filterMode == 1 && pendingSnapshot.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${pendingSnapshot.size} connection request${if (pendingSnapshot.size == 1) "" else "s"}",
                    color = VpnPalette.TextTertiary,
                    fontSize = 11.sp
                )
                Text(
                    text = "Clear All",
                    color = VpnPalette.AppleRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onClearAllPending() }
                )
            }
        }

        var expandedKeys by remember { mutableStateOf(setOf<String>()) }

        if (filterMode == 1) {
            val pendingGroups = remember(pendingSnapshot, query) {
                val q = query.trim()
                pendingSnapshot.groupBy { it.pkgKey }.entries
                    .map { (key, list) -> Triple(key, list.first().appName, list) }
                    .filter { q.isEmpty() || it.second.contains(q, true) || it.first.contains(q, true) }
            }

            if (pendingGroups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ShieldVectorIcon(tint = VpnPalette.TextTertiary, checked = true, size = 36.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "No Pending Requests",
                            color = VpnPalette.TextSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "All connections resolved or allowed",
                            color = VpnPalette.TextTertiary,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(pendingGroups, key = { it.first }) { (pkgKey, appName, itemsForApp) ->
                        val icon = appsSnapshot.find { it.packages.contains(pkgKey) || it.leaderPkg == pkgKey }?.iconBitmap
                        PendingGroupCard(
                            pkgKey = pkgKey,
                            appName = appName,
                            itemsForApp = itemsForApp,
                            iconBitmap = icon,
                            isExpanded = expandedKeys.contains(pkgKey),
                            onToggleExpand = {
                                expandedKeys = if (expandedKeys.contains(pkgKey)) expandedKeys - pkgKey else expandedKeys + pkgKey
                            },
                            onResolve = onResolvePending
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { "${it.uid}_${it.leaderPkg}" }) { app ->
                    val effectiveWifi = if (wifiAllowByDefault && app.wifiAction == RuleAction.NONE) {
                        RuleAction.ALLOW
                    } else {
                        app.wifiAction
                    }
                    AppPolicyRow(
                        app = app,
                        effectiveWifiAction = effectiveWifi,
                        onToggleWifi = {
                            val next = if (wifiAllowByDefault) {
                                if (effectiveWifi == RuleAction.ALLOW) RuleAction.DENY else RuleAction.ALLOW
                            } else {
                                cycleAction(app.wifiAction)
                            }
                            onSetAppPolicy(app, NetworkProfile.WIFI, next)
                        },
                        onToggleMobile = {
                            val next = cycleAction(app.mobileAction)
                            onSetAppPolicy(app, NetworkProfile.MOBILE, next)
                        },
                        onToggleThrottle = { onToggleThrottle(app) },
                        onClick = { onOpenApp(app) }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun AppPolicyRow(
    app: AppPolicyItem,
    effectiveWifiAction: RuleAction,
    onToggleWifi: () -> Unit,
    onToggleMobile: () -> Unit,
    onToggleThrottle: () -> Unit,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = VpnPalette.SurfaceCard,
        border = BorderStroke(1.dp, VpnPalette.Hairline),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppAvatar(app.iconBitmap, app.appName, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (app.isVip) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = "VIP",
                            tint = VpnPalette.AppleAmber,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = app.appName,
                        color = VpnPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val sub = if (app.customRules.isNotEmpty()) {
                    "${app.customRules.size} custom rule${if (app.customRules.size == 1) "" else "s"}"
                } else {
                    app.leaderPkg
                }
                Text(
                    text = sub,
                    color = if (app.customRules.isNotEmpty()) VpnPalette.AppleBlue else VpnPalette.TextTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (app.isThrottled) VpnPalette.AppleAmber.copy(alpha = 0.20f) else VpnPalette.SurfaceElevated,
                    border = BorderStroke(0.8.dp, if (app.isThrottled) VpnPalette.AppleAmber else VpnPalette.Hairline),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onToggleThrottle() }
                ) {
                    Text(
                        text = if (app.isThrottled) (if (app.throttleKbps > 0) "🐢 ${app.throttleKbps}K" else "🐢 Choke") else "⚡ Full",
                        color = if (app.isThrottled) VpnPalette.AppleAmber else VpnPalette.TextTertiary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp)
                    )
                }
                ActionToggleChip(label = "Wi-Fi", action = effectiveWifiAction, onClick = onToggleWifi)
                ActionToggleChip(label = "Cell", action = app.mobileAction, onClick = onToggleMobile)
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Default.KeyboardArrowRight,
                    contentDescription = null,
                    tint = VpnPalette.TextTertiary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ActionToggleChip(label: String, action: RuleAction, onClick: () -> Unit) {
    val bg = when (action) {
        RuleAction.ALLOW -> VpnPalette.AppleGreen.copy(alpha = 0.16f)
        RuleAction.DENY -> VpnPalette.AppleRed.copy(alpha = 0.16f)
        RuleAction.NONE -> VpnPalette.SurfaceElevated
    }
    val fg = when (action) {
        RuleAction.ALLOW -> VpnPalette.AppleGreen
        RuleAction.DENY -> VpnPalette.AppleRed
        RuleAction.NONE -> VpnPalette.TextTertiary
    }
    val iconTxt = when (action) {
        RuleAction.ALLOW -> "✓"
        RuleAction.DENY -> "✕"
        RuleAction.NONE -> "•"
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(0.8.dp, fg.copy(alpha = 0.35f)),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(iconTxt, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AppDetailScreen(
    app: AppPolicyItem,
    wifiAllowByDefault: Boolean,
    onBack: () -> Unit,
    onSetPolicy: (NetworkProfile?, RuleAction) -> Unit,
    onToggleVip: () -> Unit,
    globalThrottleEnabled: Boolean,
    globalThrottleKbps: Int,
    onToggleThrottle: (Boolean, Int) -> Unit,
    onAddRule: (host: String, port: Int, proto: Int, wifi: RuleAction, mobile: RuleAction) -> Unit,
    onDeleteRule: (Long) -> Unit
) {
    var showAddRuleDialog by remember { mutableStateOf(false) }

    var liveWifiAction by remember(app.wifiAction, wifiAllowByDefault) {
        mutableStateOf(
            if (wifiAllowByDefault && app.wifiAction == RuleAction.NONE) RuleAction.ALLOW else app.wifiAction
        )
    }
    var liveMobileAction by remember(app.mobileAction) {
        mutableStateOf(app.mobileAction)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = VpnPalette.AppleBlue)
            }
            AppAvatar(app.iconBitmap, app.appName, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(app.appName, color = VpnPalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(app.leaderPkg, color = VpnPalette.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { showAddRuleDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add Rule", tint = VpnPalette.AppleBlue)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text("Default Policy", color = VpnPalette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, VpnPalette.Hairline)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        PolicySelectorRow(
                            title = if (wifiAllowByDefault && liveWifiAction == RuleAction.ALLOW && app.wifiAction == RuleAction.NONE) "Wi-Fi (Default Allow)" else "Wi-Fi",
                            action = liveWifiAction,
                            onSelect = { act ->
                                liveWifiAction = act
                                onSetPolicy(NetworkProfile.WIFI, act)
                            }
                        )
                        HorizontalDivider(color = VpnPalette.Hairline, thickness = 0.5.dp)
                        PolicySelectorRow(
                            title = "Cellular",
                            action = liveMobileAction,
                            onSelect = { act ->
                                liveMobileAction = act
                                onSetPolicy(NetworkProfile.MOBILE, act)
                            }
                        )
                        HorizontalDivider(color = VpnPalette.Hairline, thickness = 0.5.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "★ Emergency VIP",
                                    color = if (app.isVip) VpnPalette.AppleAmber else VpnPalette.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Allowed even during Cellular Lockdown",
                                    color = VpnPalette.TextTertiary,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = app.isVip,
                                onCheckedChange = { onToggleVip() },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = VpnPalette.AppleAmber
                                )
                            )
                        }
                    }
                }
            }

                        item {
                Text("Traffic Speed Choke (Sludge Mode)", color = VpnPalette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            item {
                var localThrottled by remember(app.isThrottled) { mutableStateOf(app.isThrottled) }
                var localKbpsText by remember(app.throttleKbps) {
                    mutableStateOf(if (app.throttleKbps > 0) app.throttleKbps.toString() else "")
                }
                var setFeedbackTick by remember { mutableIntStateOf(0) }
                var showSetFeedback by remember { mutableStateOf(false) }
                LaunchedEffect(setFeedbackTick) {
                    if (setFeedbackTick > 0) {
                        showSetFeedback = true
                        kotlinx.coroutines.delay(1500L)
                        showSetFeedback = false
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (localThrottled) VpnPalette.AppleAmber.copy(alpha = 0.12f) else VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, if (localThrottled) VpnPalette.AppleAmber.copy(alpha = 0.5f) else VpnPalette.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (localThrottled) "🐢 Speed Choke Active" else "Speed Choke (Sludge Mode)",
                                    color = if (localThrottled) VpnPalette.AppleAmber else VpnPalette.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (localThrottled) {
                                        val rate = localKbpsText.toIntOrNull()?.takeIf { it > 0 } ?: globalThrottleKbps
                                        "Strangled to ${rate} KB/s • Videos buffer forever, text works"
                                    } else {
                                        "Restricts connection speed to kill video feeds & save data"
                                    },
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = localThrottled,
                                onCheckedChange = { checked ->
                                    localThrottled = checked
                                    val kb = localKbpsText.toIntOrNull() ?: 0
                                    onToggleThrottle(checked, kb)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = VpnPalette.AppleAmber
                                )
                            )
                        }

                        if (localThrottled) {
                            HorizontalDivider(color = VpnPalette.Hairline)
                            Text("Speed Limit", color = VpnPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(30 to "30K (Text)", 60 to "60K", 128 to "128K", 0 to "Global (${globalThrottleKbps}K)").forEach { (kb, lbl) ->
                                    val isCur = if (kb == 0) localKbpsText.isEmpty() || localKbpsText == "0" else localKbpsText == kb.toString()
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isCur) VpnPalette.AppleAmber else VpnPalette.SurfaceElevated,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                localKbpsText = if (kb == 0) "" else kb.toString()
                                                onToggleThrottle(true, kb)
                                            }
                                    ) {
                                        Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                                            Text(
                                                text = lbl,
                                                color = if (isCur) Color.Black else Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = localKbpsText,
                                    onValueChange = { raw ->
                                        localKbpsText = raw.filter { it.isDigit() }.take(5)
                                    },
                                    placeholder = { Text("Global default (${globalThrottleKbps} KB/s)", color = VpnPalette.TextTertiary, fontSize = 11.sp) },
                                    label = { Text("Custom Speed (KB/s)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = VpnPalette.TextPrimary,
                                        unfocusedTextColor = VpnPalette.TextPrimary,
                                        focusedBorderColor = VpnPalette.AppleAmber,
                                        unfocusedBorderColor = VpnPalette.Hairline
                                    )
                                )
                                Button(
                                    onClick = {
                                        val rawKb = localKbpsText.toIntOrNull() ?: 0
                                        val kb = if (rawKb > 0) rawKb.coerceIn(5, 5000) else 0
                                        localKbpsText = if (kb > 0) kb.toString() else ""
                                        onToggleThrottle(true, kb)
                                        setFeedbackTick++
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (showSetFeedback) VpnPalette.AppleGreen else VpnPalette.AppleAmber
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = if (showSetFeedback) "✓ Set" else "Set",
                                        color = Color.Black,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Custom Exceptions", color = VpnPalette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "+ Add Rule",
                        color = VpnPalette.AppleBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { showAddRuleDialog = true }
                    )
                }
            }

            if (app.customRules.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = VpnPalette.SurfaceCard,
                        border = BorderStroke(1.dp, VpnPalette.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No per-host or port rules yet. Custom rules override the app's default policy.",
                            color = VpnPalette.TextTertiary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(app.customRules, key = { it.id }) { rule ->
                    RuleCard(rule = rule, onDelete = { onDeleteRule(rule.id) })
                }
            }
        }
    }

    if (showAddRuleDialog) {
        AddRuleDialog(
            title = "Rule for ${app.appName}",
            showPrePostChoice = false,
            onDismiss = { showAddRuleDialog = false },
            onConfirm = { host, port, proto, wifi, mobile, _ ->
                onAddRule(host, port, proto, wifi, mobile)
                showAddRuleDialog = false
            }
        )
    }
}

@Composable
private fun PolicySelectorRow(title: String, action: RuleAction, onSelect: (RuleAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = VpnPalette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                Triple(RuleAction.NONE, "Ask", VpnPalette.TextSecondary),
                Triple(RuleAction.ALLOW, "Allow", VpnPalette.AppleGreen),
                Triple(RuleAction.DENY, "Block", VpnPalette.AppleRed)
            ).forEach { (act, lbl, tint) ->
                val sel = action == act
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) tint.copy(alpha = 0.2f) else VpnPalette.SurfaceElevated,
                    border = BorderStroke(1.dp, if (sel) tint else VpnPalette.Hairline),
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onSelect(act) }
                ) {
                    Text(
                        text = lbl,
                        color = if (sel) tint else VpnPalette.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingGroupCard(
    pkgKey: String,
    appName: String,
    itemsForApp: List<PendingConnection>,
    iconBitmap: Bitmap?,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onResolve: (PendingConnection, Boolean, Boolean) -> Unit
) {
    val latest = itemsForApp.first()
    val count = itemsForApp.size

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = VpnPalette.SurfaceCard,
        border = BorderStroke(1.dp, VpnPalette.Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = count > 1) { onToggleExpand() },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AppAvatar(iconBitmap, appName, 38.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = appName,
                                color = VpnPalette.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (count > 1) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = VpnPalette.AppleAmber.copy(alpha = 0.2f),
                                    border = BorderStroke(0.6.dp, VpnPalette.AppleAmber.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = "$count",
                                        color = VpnPalette.AppleAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        val dest = if (!latest.serverHost.isNullOrBlank()) {
                            "${latest.serverHost}:${latest.serverPort}"
                        } else {
                            "${latest.serverIp}:${latest.serverPort}"
                        }
                        Text(
                            text = "${if (latest.protocol == 17) "UDP" else "TCP"} • $dest",
                            color = VpnPalette.AppleBlue,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (count > 1) {
                    Text(
                        text = if (isExpanded) "Hide" else "$count hosts ▾",
                        color = VpnPalette.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }

            if (isExpanded && count > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsForApp.forEach { entry ->
                        val h = if (!entry.serverHost.isNullOrBlank()) {
                            "${entry.serverHost}:${entry.serverPort}"
                        } else {
                            "${entry.serverIp}:${entry.serverPort}"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(VpnPalette.SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${if (entry.protocol == 17) "UDP" else "TCP"} $h",
                                color = VpnPalette.TextSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Deny",
                                color = VpnPalette.AppleRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .clickable { onResolve(entry, false, false) }
                            )
                            Text(
                                text = "Allow",
                                color = VpnPalette.AppleGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onResolve(entry, true, false) }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onResolve(latest, false, count > 1) },
                    colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleRed.copy(alpha = 0.16f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                ) {
                    Text(
                        text = if (count > 1) "Block App" else "Block",
                        color = VpnPalette.AppleRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Button(
                    onClick = { onResolve(latest, true, false) },
                    colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleGreen.copy(alpha = 0.16f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                ) {
                    Text(
                        text = "Allow Host",
                        color = VpnPalette.AppleGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Button(
                    onClick = { onResolve(latest, true, true) },
                    colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleBlue.copy(alpha = 0.18f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                ) {
                    Text(
                        text = "Allow App",
                        color = VpnPalette.AppleBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivityAndRulesTab(
    logs: List<AccessLogItem>,
    globalRules: List<FirewallRule>,
    onQuickRule: (AccessLogItem, Boolean) -> Unit,
    onClearLogs: () -> Unit,
    onAddGlobalRule: (host: String, port: Int, proto: Int, wifi: RuleAction, mobile: RuleAction, isPre: Boolean) -> Unit,
    onDeleteRule: (Long) -> Unit
) {
    var mode by remember { mutableStateOf(0) } // 0 = Live Feed, 1 = Global Rules
    var feedQuery by remember { mutableStateOf("") }
    var feedFilter by remember { mutableIntStateOf(0) } // 0 = All, 1 = Blocked, 2 = Allowed
    var selectedLog by remember { mutableStateOf<AccessLogItem?>(null) }
    var showAddGlobal by remember { mutableStateOf(false) }

    val filteredLogs = remember(logs.toList(), feedQuery, feedFilter) {
        val q = feedQuery.trim()
        logs.filter { log ->
            val matchesFilter = when (feedFilter) {
                1 -> log.decision == FilterDecision.DENY
                2 -> log.decision == FilterDecision.ALLOW
                else -> true
            }
            val matchesQuery = q.isEmpty() ||
                log.appName.contains(q, true) ||
                (log.serverHost?.contains(q, true) == true) ||
                log.serverIp.contains(q, true)
            matchesFilter && matchesQuery
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("Live Feed", "Global Rules").forEachIndexed { idx, lbl ->
                val sel = mode == idx
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                    border = if (sel) null else BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { mode = idx }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(lbl, color = if (sel) Color.White else VpnPalette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (mode == 1) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(18.dp)).clickable { showAddGlobal = true }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Add, contentDescription = "Add Global", tint = VpnPalette.AppleBlue, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (mode == 0) {
            // Search + Clear row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier.weight(1f).height(40.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = VpnPalette.TextTertiary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        androidx.compose.foundation.text.BasicTextField(
                            value = feedQuery,
                            onValueChange = { feedQuery = it },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = VpnPalette.TextPrimary, fontSize = 13.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(VpnPalette.AppleBlue),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (feedQuery.isEmpty()) Text("Search app, domain, or IP", color = VpnPalette.TextTertiary, fontSize = 13.sp)
                                inner()
                            }
                        )
                        if (feedQuery.isNotEmpty()) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Clear",
                                tint = VpnPalette.TextSecondary,
                                modifier = Modifier.size(15.dp).clickable { feedQuery = "" }
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).clickable { onClearLogs() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Delete, contentDescription = "Clear Feed", tint = VpnPalette.TextSecondary, modifier = Modifier.size(17.dp))
                    }
                }
            }

            // All / Blocked / Allowed Filter Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("All", "Blocked", "Allowed").forEachIndexed { idx, lbl ->
                    val sel = feedFilter == idx
                    val activeColor = when (idx) {
                        1 -> VpnPalette.AppleRed
                        2 -> VpnPalette.AppleGreen
                        else -> VpnPalette.AppleBlue
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (sel) activeColor.copy(alpha = 0.22f) else VpnPalette.SurfaceCard,
                        border = BorderStroke(1.dp, if (sel) activeColor else VpnPalette.Hairline),
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { feedFilter = idx }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = lbl,
                                color = if (sel) activeColor else VpnPalette.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            if (filteredLogs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (logs.isEmpty()) "No traffic logged yet" else "No matching connections",
                        color = VpnPalette.TextTertiary,
                        fontSize = 14.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredLogs, key = { it.id }) { log ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(1.dp, VpnPalette.Hairline),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { selectedLog = log }
                        ) {
                            AccessLogCompactRow(log)
                        }
                    }
                }
            }
        } else {
            if (globalRules.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No Global Pre/Post Rules", color = VpnPalette.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text("Tap + to block domains or IPs across all apps", color = VpnPalette.TextTertiary, fontSize = 12.sp)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(globalRules, key = { it.id }) { rule ->
                        RuleCard(rule = rule, onDelete = { onDeleteRule(rule.id) })
                    }
                }
            }
        }
    }
    selectedLog?.let { log ->
        AlertDialog(
            onDismissRequest = { selectedLog = null },
            containerColor = VpnPalette.SurfaceElevated,
            title = { Text(log.appName, color = VpnPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(log.serverHost ?: log.serverIp, color = VpnPalette.AppleBlue, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Text("${if (log.protocol == 17) "UDP" else "TCP"} • ${log.serverIp}:${log.serverPort}", color = VpnPalette.TextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onQuickRule(log, false); selectedLog = null }) {
                        Text("Block Host", color = VpnPalette.AppleRed, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { onQuickRule(log, true); selectedLog = null },
                        colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleGreen)
                    ) {
                        Text("Allow Host", color = Color.Black, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedLog = null }) {
                    Text("Close", color = VpnPalette.TextSecondary)
                }
            }
        )
    }

    if (showAddGlobal) {
        AddRuleDialog(
            title = "Global Rule (All Apps)",
            showPrePostChoice = true,
            onDismiss = { showAddGlobal = false },
            onConfirm = { host, port, proto, wifi, mobile, isPre ->
                onAddGlobalRule(host, port, proto, wifi, mobile, isPre)
                showAddGlobal = false
            }
        )
    }
}

@Composable
private fun RuleCard(rule: FirewallRule, onDelete: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = VpnPalette.SurfaceCard,
        border = BorderStroke(1.dp, VpnPalette.Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (rule.pkgKey == "*") {
                        val badge = if (rule.priority < 0) "PRE" else "POST"
                        Surface(shape = RoundedCornerShape(6.dp), color = VpnPalette.AppleBlue.copy(alpha = 0.16f)) {
                            Text(badge, color = VpnPalette.AppleBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                    Text(
                        text = rule.hostPattern,
                        color = VpnPalette.TextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val portStr = if (rule.port == -1) "Any port" else "Port ${rule.port}"
                val protoStr = when (rule.protocol) {
                    6 -> "TCP"
                    17 -> "UDP"
                    else -> "TCP/UDP"
                }
                Text(
                    text = "$protoStr • $portStr • Wi-Fi: ${rule.wifiAction.name} • Cell: ${rule.mobileAction.name}",
                    color = VpnPalette.TextSecondary,
                    fontSize = 11.sp
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = VpnPalette.AppleRed, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun AccessLogCompactRow(log: AccessLogItem) {
    val timeStr = remember(log.timestamp) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(log.timestamp))
    }
    val dotColor = when (log.decision) {
        FilterDecision.ALLOW -> VpnPalette.AppleGreen
        FilterDecision.DENY -> VpnPalette.AppleRed
        else -> VpnPalette.AppleAmber
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(log.appName, color = VpnPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val dest = if (!log.serverHost.isNullOrBlank()) "${log.serverHost}:${log.serverPort}" else "${log.serverIp}:${log.serverPort}"
            Text(dest, color = VpnPalette.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(timeStr, color = VpnPalette.TextTertiary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(if (log.protocol == 17) "UDP" else "TCP", color = VpnPalette.TextTertiary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun BottomNavBar(
    selectedTab: VpnTab,
    pendingCount: Int,
    onSelect: (VpnTab) -> Unit
) {
    Surface(
        color = VpnPalette.SurfaceCard,
        border = BorderStroke(0.8.dp, VpnPalette.Hairline),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            VpnTab.values().forEach { tab ->
                val selected = selectedTab == tab
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) VpnPalette.SurfaceElevated else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelect(tab) }
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tab.title,
                            color = if (selected) VpnPalette.AppleBlue else VpnPalette.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                        if (tab == VpnTab.APPS && pendingCount > 0) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(VpnPalette.AppleAmber)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (pendingCount > 99) "99+" else pendingCount.toString(),
                                    color = Color.Black,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddRuleDialog(
    title: String,
    showPrePostChoice: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (host: String, port: Int, proto: Int, wifi: RuleAction, mobile: RuleAction, isPre: Boolean) -> Unit
) {
    var host by remember { mutableStateOf("*") }
    var portStr by remember { mutableStateOf("*") }
    var proto by remember { mutableStateOf(0) } // 0=All, 6=TCP, 17=UDP
    var wifiAct by remember { mutableStateOf(RuleAction.DENY) }
    var mobileAct by remember { mutableStateOf(RuleAction.DENY) }
    var isPre by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VpnPalette.SurfaceElevated,
        title = { Text(title, color = VpnPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host / IP / Wildcard (e.g. *.ads.com, *)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = VpnPalette.TextPrimary, unfocusedTextColor = VpnPalette.TextPrimary)
                )
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it },
                    label = { Text("Port (* for any, or e.g. 443)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = VpnPalette.TextPrimary, unfocusedTextColor = VpnPalette.TextPrimary)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Any", 6 to "TCP", 17 to "UDP").forEach { (p, lbl) ->
                        val sel = proto == p
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { proto = p }
                        ) {
                            Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(lbl, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                PolicySelectorRow("Wi-Fi", wifiAct) { wifiAct = it }
                PolicySelectorRow("Cellular", mobileAct) { mobileAct = it }
                if (showPrePostChoice) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(true to "Pre-Filter (Priority)", false to "Post-Filter (Fallback)").forEach { (pre, lbl) ->
                            val sel = isPre == pre
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { isPre = pre }
                            ) {
                                Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(lbl, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val p = if (portStr.trim() == "*" || portStr.isBlank()) -1 else portStr.trim().toIntOrNull() ?: -1
                    onConfirm(host.trim().ifEmpty { "*" }, p, proto, wifiAct, mobileAct, isPre)
                },
                colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleBlue)
            ) {
                Text("Save Rule", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = VpnPalette.TextSecondary) }
        }
    )
}

@Composable
private fun VpnSettingsDialog(
    state: VpnRuntimeState,
    onDismiss: () -> Unit,
    onUpdateDenyMode: (DenyMode) -> Unit,
    onUpdateFilterUdp: (Boolean) -> Unit,
    onUpdateBlockIpv6: (Boolean) -> Unit,
    onUpdateDnsSniffing: (Boolean) -> Unit,
    onUpdateAutoStart: (Boolean) -> Unit,
    onUpdateWifiAllowByDefault: (Boolean) -> Unit,
    onToggleCellularLockdown: (Boolean) -> Unit,
    onUpdateCycleMode: (BundleCycleMode) -> Unit,
    onUpdateMobileCapMb: (Int) -> Unit,
    onUpdateAutoLockdownOnCap: (Boolean) -> Unit,
    onUpdateGlobalThrottle: (Boolean, Int) -> Unit,
    onOpenVipManager: () -> Unit,
    onSyncAdultList: () -> Unit,
    onResetUsageStats: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: (String) -> Unit
) {
    var importText by remember { mutableStateOf("") }
    var showImportBox by remember { mutableStateOf(false) }
    var showCustomCapBox by remember { mutableStateOf(false) }
    var customCapText by remember(state.mobileCapMb) {
        mutableStateOf(if (state.mobileCapMb > 0) state.mobileCapMb.toString() else "")
    }

    val scrollState = rememberScrollState()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VpnPalette.SurfaceElevated,
        title = { Text("Engine Settings", color = VpnPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VpnPalette.AppleGreen.copy(alpha = 0.12f),
                    border = BorderStroke(0.8.dp, VpnPalette.AppleGreen.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Safe VPN • Adult Filter",
                                color = VpnPalette.AppleGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.adultSyncing) {
                                    "Always enforced • Syncing blocklist..."
                                } else {
                                    "Always enforced • ${formatCompactCount(state.adultDomainCount)} domains"
                                },
                                color = VpnPalette.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = VpnPalette.SurfaceCard,
                            border = BorderStroke(0.8.dp, VpnPalette.AppleGreen.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !state.adultSyncing) { onSyncAdultList() }
                        ) {
                            Text(
                                text = if (state.adultSyncing) "Syncing" else "Sync",
                                color = VpnPalette.AppleGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Deny Behavior", color = VpnPalette.TextPrimary, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DenyMode.values().forEach { m ->
                            val sel = state.denyMode == m
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onUpdateDenyMode(m) }
                            ) {
                                Text(m.label, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                            }
                        }
                    }
                }

                // Global Data Saver / Speed Choke
                var globalThrottleOn by remember(state.globalThrottleEnabled) { mutableStateOf(state.globalThrottleEnabled) }
                var globalSpeedText by remember(state.globalThrottleKbps) { mutableStateOf(state.globalThrottleKbps.toString()) }
                var applyFeedbackTick by remember { mutableIntStateOf(0) }
                var showAppliedFeedback by remember { mutableStateOf(false) }
                LaunchedEffect(applyFeedbackTick) {
                    if (applyFeedbackTick > 0) {
                        showAppliedFeedback = true
                        kotlinx.coroutines.delay(1500L)
                        showAppliedFeedback = false
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (globalThrottleOn) VpnPalette.AppleAmber.copy(alpha = 0.12f) else VpnPalette.SurfaceCard,
                    border = BorderStroke(0.8.dp, if (globalThrottleOn) VpnPalette.AppleAmber.copy(alpha = 0.5f) else VpnPalette.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "🐢 Global Speed Choke",
                                    color = if (globalThrottleOn) VpnPalette.AppleAmber else VpnPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (globalThrottleOn) "All apps throttled to ${globalSpeedText.ifEmpty { "35" }} KB/s" else "Off • Normal full-speed connection",
                                    color = VpnPalette.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = globalThrottleOn,
                                onCheckedChange = { checked ->
                                    globalThrottleOn = checked
                                    val spd = globalSpeedText.toIntOrNull()?.coerceIn(5, 5000) ?: 35
                                    onUpdateGlobalThrottle(checked, spd)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = VpnPalette.AppleAmber
                                )
                            )
                        }

                        if (globalThrottleOn) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = globalSpeedText,
                                    onValueChange = { raw -> globalSpeedText = raw.filter { it.isDigit() }.take(5) },
                                    label = { Text("Speed Limit (KB/s)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = VpnPalette.TextPrimary,
                                        unfocusedTextColor = VpnPalette.TextPrimary,
                                        focusedBorderColor = VpnPalette.AppleAmber,
                                        unfocusedBorderColor = VpnPalette.Hairline
                                    )
                                )
                                Button(
                                    onClick = {
                                        val spd = globalSpeedText.toIntOrNull()?.coerceIn(5, 5000) ?: 35
                                        globalSpeedText = spd.toString()
                                        onUpdateGlobalThrottle(true, spd)
                                        applyFeedbackTick++
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (showAppliedFeedback) VpnPalette.AppleGreen else VpnPalette.AppleAmber
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = if (showAppliedFeedback) "✓ Applied" else "Apply",
                                        color = Color.Black,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
                SettingSwitchRow("Emergency Lockdown (★ VIPs Only)", state.cellularLockdown, onToggleCellularLockdown)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Emergency VIP Apps (${state.vipCount})", color = VpnPalette.TextPrimary, fontSize = 13.sp)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = VpnPalette.SurfaceCard,
                        border = BorderStroke(0.8.dp, VpnPalette.AppleAmber.copy(alpha = 0.45f)),
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onOpenVipManager() }
                    ) {
                        Text(
                            text = "★ Manage VIPs",
                            color = VpnPalette.AppleAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Bundle Reset Schedule", color = VpnPalette.TextPrimary, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        BundleCycleMode.values().forEach { mode ->
                            val sel = state.cycleMode == mode
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { onUpdateCycleMode(mode) }
                            ) {
                                Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                    Text(mode.label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Cellular Bundle Cap", color = VpnPalette.TextPrimary, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(0 to "Off", 100 to "100M", 500 to "500M", 1024 to "1G", 2048 to "2G").forEach { (mb, lbl) ->
                            val sel = state.mobileCapMb == mb && !showCustomCapBox
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable {
                                    showCustomCapBox = false
                                    onUpdateMobileCapMb(mb)
                                }
                            ) {
                                Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                    Text(lbl, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        val isCustom = state.mobileCapMb !in listOf(0, 100, 500, 1024, 2048) || showCustomCapBox
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isCustom) VpnPalette.AppleBlue else VpnPalette.SurfaceCard,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { showCustomCapBox = !showCustomCapBox }
                        ) {
                            Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                Text("Edit", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (showCustomCapBox) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = customCapText,
                                onValueChange = { raw -> customCapText = raw.filter { it.isDigit() }.take(6) },
                                label = { Text("Cap in MB") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = VpnPalette.TextPrimary, unfocusedTextColor = VpnPalette.TextPrimary)
                            )
                            Button(
                                onClick = {
                                    val mb = customCapText.toIntOrNull() ?: 0
                                    onUpdateMobileCapMb(mb)
                                    showCustomCapBox = false
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleBlue)
                            ) { Text("Set", color = Color.White) }
                        }
                    }
                }

                if (state.mobileCapMb > 0) {
                    SettingSwitchRow("Auto-Lockdown at 100% Cap", state.autoLockdownOnCap, onUpdateAutoLockdownOnCap)
                }

                SettingSwitchRow("Allow Wi-Fi by Default", state.wifiAllowByDefault, onUpdateWifiAllowByDefault)
                SettingSwitchRow("Filter UDP Traffic", state.filterUdp, onUpdateFilterUdp)
                SettingSwitchRow("Capture & Filter IPv6", state.blockIpv6, onUpdateBlockIpv6)
                SettingSwitchRow("Live DNS Domain Sniffing", state.dnsSniffing, onUpdateDnsSniffing)
                SettingSwitchRow("Auto-Start with Omni", state.autoStartVpn, onUpdateAutoStart)

                HorizontalDivider(color = VpnPalette.Hairline)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExportJson, modifier = Modifier.weight(1f)) {
                        Text("Copy Rules", color = VpnPalette.AppleBlue, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { showImportBox = !showImportBox }, modifier = Modifier.weight(1f)) {
                        Text("Import JSON", color = VpnPalette.AppleBlue, fontSize = 12.sp)
                    }
                }
                OutlinedButton(
                    onClick = { onResetUsageStats(); onDismiss() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Wipe All Usage History", color = VpnPalette.AppleRed, fontSize = 12.sp)
                }
                if (showImportBox) {
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text("Paste exported JSON") },
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = VpnPalette.TextPrimary, unfocusedTextColor = VpnPalette.TextPrimary)
                    )
                    Button(
                        onClick = { if (importText.isNotBlank()) { onImportJson(importText); showImportBox = false } },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = VpnPalette.AppleBlue)
                    ) { Text("Apply Imported Rules") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = VpnPalette.AppleBlue, fontWeight = FontWeight.SemiBold) }
        }
    )
}

@Composable
private fun VipManagerDialog(
    apps: List<AppPolicyItem>,
    onToggleVip: (AppPolicyItem) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val sortedApps = remember(apps.toList(), query) {
        val q = query.trim()
        apps.filter { q.isEmpty() || it.appName.contains(q, true) || it.leaderPkg.contains(q, true) }
            .sortedWith(compareByDescending<AppPolicyItem> { it.isVip }.thenBy { it.appName.lowercase() })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VpnPalette.SurfaceElevated,
        title = {
            Column {
                Text("Emergency VIP Apps", color = VpnPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("Only ★ VIPs stay online during Lockdown", color = VpnPalette.TextSecondary, fontSize = 11.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VpnPalette.SurfaceCard,
                    border = BorderStroke(1.dp, VpnPalette.Hairline),
                    modifier = Modifier.fillMaxWidth().height(40.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = VpnPalette.TextTertiary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        androidx.compose.foundation.text.BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = VpnPalette.TextPrimary, fontSize = 13.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(VpnPalette.AppleAmber),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (query.isEmpty()) Text("Search apps", color = VpnPalette.TextTertiary, fontSize = 13.sp)
                                inner()
                            }
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(sortedApps, key = { "vip_${it.uid}_${it.leaderPkg}" }) { app ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (app.isVip) VpnPalette.AppleAmber.copy(alpha = 0.12f) else VpnPalette.SurfaceCard,
                            border = BorderStroke(0.8.dp, if (app.isVip) VpnPalette.AppleAmber.copy(alpha = 0.45f) else VpnPalette.Hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleVip(app) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppAvatar(app.iconBitmap, app.appName, 30.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = app.appName,
                                    color = VpnPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (app.isVip) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = "VIP",
                                    tint = if (app.isVip) VpnPalette.AppleAmber else VpnPalette.TextTertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = VpnPalette.AppleAmber, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = VpnPalette.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChanged,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VpnPalette.AppleGreen)
        )
    }
}

@Composable
private fun ProfileBadge(profile: NetworkProfile, isRunning: Boolean) {
    val dotColor = if (!isRunning) VpnPalette.TextTertiary else if (profile == NetworkProfile.WIFI) VpnPalette.AppleBlue else VpnPalette.AppleGreen
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = VpnPalette.SurfaceCard,
        border = BorderStroke(1.dp, VpnPalette.Hairline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
            Text(profile.label, color = VpnPalette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    subtitle: String? = null,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val cardModifier = if (onClick != null) {
        modifier.clip(RoundedCornerShape(18.dp)).clickable { onClick() }
    } else {
        modifier
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = VpnPalette.SurfaceCard,
        border = BorderStroke(1.dp, VpnPalette.Hairline),
        modifier = cardModifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(title, color = VpnPalette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(3.dp))
            Text(value, color = accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = VpnPalette.TextTertiary, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun AppAvatar(bitmap: Bitmap?, name: String, size: Dp) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(11.dp))
        )
    } else {
        val letter = name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(11.dp))
                .background(Brush.linearGradient(listOf(VpnPalette.SurfaceElevated, Color(0xFF282B36)))),
            contentAlignment = Alignment.Center
        ) {
            Text(letter, color = VpnPalette.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ShieldVectorIcon(tint: Color, checked: Boolean, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val shield = Path().apply {
            moveTo(w * 0.50f, h * 0.08f)
            lineTo(w * 0.86f, h * 0.22f)
            lineTo(w * 0.86f, h * 0.48f)
            cubicTo(w * 0.86f, h * 0.72f, w * 0.68f, h * 0.87f, w * 0.50f, h * 0.94f)
            cubicTo(w * 0.32f, h * 0.87f, w * 0.14f, h * 0.72f, w * 0.14f, h * 0.48f)
            lineTo(w * 0.14f, h * 0.22f)
            close()
        }
        drawPath(
            path = shield,
            color = tint,
            style = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        if (checked) {
            val tick = Path().apply {
                moveTo(w * 0.34f, h * 0.51f)
                lineTo(w * 0.46f, h * 0.63f)
                lineTo(w * 0.68f, h * 0.39f)
            }
            drawPath(
                path = tick,
                color = tint,
                style = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

private fun cycleAction(cur: RuleAction): RuleAction = when (cur) {
    RuleAction.NONE -> RuleAction.ALLOW
    RuleAction.ALLOW -> RuleAction.DENY
    RuleAction.DENY -> RuleAction.NONE
}

private fun formatSpeed(bytesPerSec: Long): String {
    return when {
        bytesPerSec < 1024L -> "${bytesPerSec}B/s"
        bytesPerSec < 1024L * 1024L -> "${bytesPerSec / 1024L}KB/s"
        else -> String.format(Locale.US, "%.1fMB/s", bytesPerSec / (1024.0 * 1024.0))
    }
}
private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> "${bytes / 1024L}KB"
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2fGB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
private fun formatCompactCount(count: Int): String {
    return when {
        count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1000.0)
        else -> count.toString()
    }
}