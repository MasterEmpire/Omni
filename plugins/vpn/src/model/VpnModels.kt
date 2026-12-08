package com.omni.plugin.vpn.model

import android.graphics.Bitmap

enum class NetworkProfile(val label: String) {
    WIFI("Wi-Fi"),
    MOBILE("Cellular")
}

enum class RuleAction(val code: Int) {
    NONE(0),
    ALLOW(1),
    DENY(2);

    companion object {
        fun fromCode(code: Int): RuleAction = when (code) {
            1 -> ALLOW
            2 -> DENY
            else -> NONE
        }
    }
}

enum class FilterDecision {
    ALLOW,
    DENY,
    PENDING_NEW,
    PENDING_DUP,
    WAIT_DNS
}

enum class DenyMode(val label: String) {
    RST("Instant Reset"),
    SILENT_DROP("Silent Drop")
}
enum class BundleCycleMode(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MANUAL("Manual")
}

enum class UsageTimeframe(val label: String) {
    TODAY("Today"),
    WEEK("7 Days"),
    MONTH("30 Days"),
    ALL_TIME("All Time"),
    HISTORY("History")
}

data class UsageHistoryCycle(
    val id: Long,
    val label: String,
    val cycleType: String,
    val startedAt: Long,
    val endedAt: Long,
    val wifiBytes: Long,
    val mobileBytes: Long,
    val topAppsSummary: String
) {
    val totalBytes: Long get() = wifiBytes + mobileBytes
}

data class FirewallRule(
    val id: Long,
    val pkgKey: String,
    val pkg2: String?,
    val pkg3: String?,
    val appName: String,
    val hostPattern: String,
    val hostType: Int, // 0 = IP / wildcard, 1 = hostname / wildcard
    val port: Int,     // -1 = any port
    val protocol: Int, // 0 = any, 6 = TCP, 17 = UDP
    val wifiAction: RuleAction,
    val mobileAction: RuleAction,
    val isPolicy: Boolean,
    val priority: Int, // -10 = global pre, 0 = per-app, +10 = global post
    val createdAt: Long
)

data class PendingConnection(
    val id: Long,
    val pkgKey: String,
    val pkg2: String?,
    val pkg3: String?,
    val appName: String,
    val allAppNames: String,
    val uid: Int,
    val serverIp: String,
    val serverHost: String?,
    val serverPort: Int,
    val localIp: String,
    val localPort: Int,
    val protocol: Int,
    val createdAt: Long
) {
    fun pkgsList(): List<String> = listOfNotNull(pkgKey, pkg2, pkg3).filter { it.isNotBlank() }
}

data class AccessLogItem(
    val id: Long,
    val timestamp: Long,
    val appName: String,
    val pkgKey: String,
    val uid: Int,
    val serverIp: String,
    val serverHost: String?,
    val serverPort: Int,
    val protocol: Int,
    val decision: FilterDecision,
    val profile: NetworkProfile
)

data class AppPolicyItem(
    val uid: Int,
    val appName: String,
    val leaderPkg: String,
    val packages: List<String>,
    val isSystem: Boolean,
    val wifiAction: RuleAction,
    val mobileAction: RuleAction,
    val customRules: List<FirewallRule>,
    val iconBitmap: Bitmap? = null,
    val isVip: Boolean = false,
    val isThrottled: Boolean = false,
    val throttleKbps: Int = 0
)

data class AppUsageStats(
    val pkgKey: String,
    val appName: String,
    val liveSpeedDownBps: Long = 0L,
    val liveSpeedUpBps: Long = 0L,
    val totalWifiBytes: Long = 0L,
    val totalMobileBytes: Long = 0L,
    val smoothedSpeedBps: Long = 0L,
    val rolling30sBytes: Long = 0L,
    val isHog: Boolean = false,
    val hogScore: Int = 0,
    val hogReason: String? = null
) {
    val totalBytes: Long get() = totalWifiBytes + totalMobileBytes
    val liveSpeedTotalBps: Long get() = liveSpeedDownBps + liveSpeedUpBps
}

data class VpnRuntimeState(
    val isRunning: Boolean = false,
    val isStarting: Boolean = false,
    val profile: NetworkProfile = NetworkProfile.WIFI,
    val activeFlows: Int = 0,
    val allowedCount: Long = 0L,
    val blockedCount: Long = 0L,
    val allowedAppsCount: Int = 0,
    val blockedAppsCount: Int = 0,
    val pendingCount: Int = 0,
    val bytesOut: Long = 0L,
    val bytesIn: Long = 0L,
    val speedDownBps: Long = 0L,
    val speedUpBps: Long = 0L,
    val appUsageList: List<AppUsageStats> = emptyList(),
    val activeHog: AppUsageStats? = null,
    val denyMode: DenyMode = DenyMode.RST,
    val filterUdp: Boolean = true,
    val blockIpv6: Boolean = true,
    val dnsSniffing: Boolean = true,
    val autoStartVpn: Boolean = false,
    val wifiAllowByDefault: Boolean = true,
    val mutedHogs: List<String> = emptyList(),
    val cellularLockdown: Boolean = false,
    val mobileCapMb: Int = 0,
    val mobileCycleBytes: Long = 0L,
    val autoLockdownOnCap: Boolean = false,
    val vipCount: Int = 0,
    val cycleMode: BundleCycleMode = BundleCycleMode.DAILY,
    val historyCycles: List<UsageHistoryCycle> = emptyList(),
    val todayBytes: Long = 0L
,
    val adultDomainCount: Int = 0,
    val adultLastSyncMs: Long = 0L,
    val adultSyncing: Boolean = false,
    val globalThrottleEnabled: Boolean = false,
    val globalThrottleKbps: Int = 35,
    val throttledAppsCount: Int = 0
)