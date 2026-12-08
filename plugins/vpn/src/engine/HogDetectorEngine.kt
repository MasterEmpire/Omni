package com.omni.plugin.vpn.engine

import com.omni.plugin.vpn.model.AppUsageStats
import com.omni.plugin.vpn.model.NetworkProfile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

data class HogVerdict(
    val smoothedSpeedBps: Long = 0L,
    val rolling30sBytes: Long = 0L,
    val isHog: Boolean = false,
    val score: Int = 0,
    val reason: String? = null
)

class HogDetectorEngine {

    private class AppWindowState {
        val buckets = LongArray(WINDOW_SECONDS)
        var bucketIndex = 0
        var rollingSumBytes = 0L
        var ewmaBps = 0.0
        var lastDownBps = 0L
        var lastUpBps = 0L
        var sustainSeconds = 0
        var dripSeconds = 0
        var dominantSeconds = 0
        var hogLatched = false
        var latchedAtMs = 0L
        var coolSeconds = 0
        var score = 0
        var reason: String? = null
    }

    private val states = ConcurrentHashMap<String, AppWindowState>()
    private val mutedUntilMs = ConcurrentHashMap<String, Long>()
    private var lastProfile: NetworkProfile? = null
    @Volatile private var currentTopHogPkg: String? = null

    fun reset() {
        states.clear()
        currentTopHogPkg = null
    }
    fun hasActiveState(): Boolean = states.isNotEmpty() || currentTopHogPkg != null

    fun mute(pkgKey: String, durationMs: Long = DEFAULT_MUTE_MS) {
        mutedUntilMs[pkgKey] = System.currentTimeMillis() + durationMs
        states[pkgKey]?.let { st ->
            st.hogLatched = false
            st.score = 0
            st.reason = null
            st.sustainSeconds = 0
            st.dripSeconds = 0
            st.dominantSeconds = 0
            st.coolSeconds = 0
        }
        if (currentTopHogPkg == pkgKey) {
            recomputeTopHog()
        }
    }

    fun dismissPackages(packages: List<String>) {
        for (pkg in packages) {
            states[pkg]?.let { st ->
                st.hogLatched = false
                st.score = 0
                st.reason = null
                st.sustainSeconds = 0
                st.dripSeconds = 0
                st.dominantSeconds = 0
                st.coolSeconds = 0
            }
            if (currentTopHogPkg == pkg) {
                currentTopHogPkg = null
            }
        }
        recomputeTopHog()
    }

    fun onTick(
        nowMs: Long,
        profile: NetworkProfile,
        downBytesMap: Map<String, Long>,
        upBytesMap: Map<String, Long>
    ) {
        // Never flag anything on Wi-Fi; clear cellular rolling windows on profile switch
        if (profile != NetworkProfile.MOBILE) {
            if (lastProfile == NetworkProfile.MOBILE || states.isNotEmpty()) {
                states.clear()
                currentTopHogPkg = null
            }
            lastProfile = profile
            return
        }
        lastProfile = profile

        val activeKeys = HashSet<String>(states.keys)
        activeKeys.addAll(downBytesMap.keys)
        activeKeys.addAll(upBytesMap.keys)

        // Pass 1: Update 30s rolling ring buffer, EWMA speed, and total device pipe speed
        var totalDeviceEwma = 0.0
        for (pkg in activeKeys) {
            val st = states.getOrPut(pkg) { AppWindowState() }
            val down = downBytesMap[pkg] ?: 0L
            val up = upBytesMap[pkg] ?: 0L
            val tickBytes = down + up
            st.lastDownBps = down
            st.lastUpBps = up

            val old = st.buckets[st.bucketIndex]
            st.rollingSumBytes = (st.rollingSumBytes - old + tickBytes).coerceAtLeast(0L)
            st.buckets[st.bucketIndex] = tickBytes
            st.bucketIndex = (st.bucketIndex + 1) % WINDOW_SECONDS

            val alpha = if (tickBytes.toDouble() >= st.ewmaBps) 0.25 else 0.30
            st.ewmaBps = alpha * tickBytes.toDouble() + (1.0 - alpha) * st.ewmaBps
            totalDeviceEwma += st.ewmaBps
        }

        // Pass 2: Evaluate multi-signal hog verdict with anti-flap hysteresis
        for (pkg in activeKeys) {
            val st = states[pkg] ?: continue
            val muteExpiry = mutedUntilMs[pkg]
            if (muteExpiry != null) {
                if (nowMs < muteExpiry) {
                    st.hogLatched = false
                    st.score = 0
                    st.reason = null
                    continue
                } else {
                    mutedUntilMs.remove(pkg)
                }
            }

            val smoothed = st.ewmaBps.roundToLong()
            val burn30s = st.rollingSumBytes

            if (smoothed >= SUSTAINED_SPEED_BPS) st.sustainSeconds++ else st.sustainSeconds = 0
            if (smoothed >= DRIP_SPEED_BPS) st.dripSeconds++ else st.dripSeconds = 0

            val share = if (totalDeviceEwma >= MIN_PIPE_SHARE_TOTAL_BPS) {
                st.ewmaBps / totalDeviceEwma
            } else {
                0.0
            }
            if (share >= PIPE_SHARE_RATIO && smoothed >= PIPE_SHARE_MIN_APP_BPS) {
                st.dominantSeconds++
            } else {
                st.dominantSeconds = 0
            }

            val hitSustained = st.sustainSeconds >= SUSTAINED_HOLD_SEC
            val hitBurn = burn30s >= ROLLING_30S_BURN_BYTES
            val hitDrip = st.dripSeconds >= DRIP_HOLD_SEC
            val hitDominant = st.dominantSeconds >= DOMINANT_HOLD_SEC

            if (!st.hogLatched) {
                if (hitSustained || hitBurn || hitDrip || hitDominant) {
                    st.hogLatched = true
                    st.latchedAtMs = nowMs
                    st.coolSeconds = 0
                }
            } else {
                val minLatchElapsed = (nowMs - st.latchedAtMs) >= MIN_LATCH_MS
                val isBelowExit = smoothed < EXIT_SPEED_BPS && burn30s < EXIT_BURN_BYTES
                if (minLatchElapsed && isBelowExit) {
                    st.coolSeconds++
                    if (st.coolSeconds >= COOL_EXIT_SEC) {
                        st.hogLatched = false
                        st.coolSeconds = 0
                        st.score = 0
                        st.reason = null
                    }
                } else {
                    st.coolSeconds = 0
                }
            }

            if (st.hogLatched) {
                val speedScore = ((smoothed.toDouble() / SUSTAINED_SPEED_BPS) * 35.0).toInt().coerceIn(0, 45)
                val burnScore = ((burn30s.toDouble() / ROLLING_30S_BURN_BYTES) * 40.0).toInt().coerceIn(0, 45)
                val dripBonus = if (hitDrip) 15 else 0
                st.score = (speedScore + burnScore + dripBonus).coerceIn(30, 100)

                st.reason = when {
                    burn30s >= ROLLING_30S_BURN_BYTES ->
                        "Burned ${formatCompactBytes(burn30s)} in 30s • ${formatCompactSpeed(smoothed)}"
                    hitSustained ->
                        "Sustained ${formatCompactSpeed(smoothed)} drain"
                    hitDrip ->
                        "Steady background drip (${formatCompactSpeed(smoothed)} for ${st.dripSeconds}s)"
                    else ->
                        "Eating ${(share * 100).toInt()}% of cellular pipe • ${formatCompactSpeed(smoothed)}"
                }
            } else {
                st.score = 0
                st.reason = null
            }

            if (!st.hogLatched && st.rollingSumBytes == 0L && smoothed < 100L) {
                states.remove(pkg)
            }
        }

        recomputeTopHog()
    }

    private fun recomputeTopHog() {
        var bestPkg: String? = null
        var bestScore = -1
        var bestSpeed = -1L
        for ((pkg, st) in states) {
            if (!st.hogLatched) continue
            val spd = st.ewmaBps.roundToLong()
            if (st.score > bestScore || (st.score == bestScore && spd > bestSpeed)) {
                bestPkg = pkg
                bestScore = st.score
                bestSpeed = spd
            }
        }
        currentTopHogPkg = bestPkg
    }

    fun getVerdict(pkgKey: String): HogVerdict {
        val st = states[pkgKey] ?: return HogVerdict()
        return HogVerdict(
            smoothedSpeedBps = st.ewmaBps.roundToLong(),
            rolling30sBytes = st.rollingSumBytes,
            isHog = st.hogLatched,
            score = st.score,
            reason = st.reason
        )
    }

    fun getCurrentTopHog(
        appNameCache: Map<String, String>,
        wifiBytesMap: Map<String, AtomicLong>,
        mobileBytesMap: Map<String, AtomicLong>
    ): AppUsageStats? {
        val pkg = currentTopHogPkg ?: return null
        val st = states[pkg] ?: return null
        if (!st.hogLatched) return null
        return AppUsageStats(
            pkgKey = pkg,
            appName = appNameCache[pkg] ?: pkg,
            liveSpeedDownBps = st.lastDownBps,
            liveSpeedUpBps = st.lastUpBps,
            totalWifiBytes = wifiBytesMap[pkg]?.get() ?: 0L,
            totalMobileBytes = mobileBytesMap[pkg]?.get() ?: 0L,
            smoothedSpeedBps = st.ewmaBps.roundToLong(),
            rolling30sBytes = st.rollingSumBytes,
            isHog = true,
            hogScore = st.score,
            hogReason = st.reason
        )
    }

    fun unmute(pkgKey: String) {
        mutedUntilMs.remove(pkgKey)
    }

    fun unmuteAll() {
        mutedUntilMs.clear()
    }

    fun getMutedPackages(nowMs: Long = System.currentTimeMillis()): List<String> {
        val out = ArrayList<String>()
        val iter = mutedUntilMs.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (nowMs < e.value) {
                out.add(e.key)
            } else {
                iter.remove()
            }
        }
        return out
    }
    companion object {
        private const val WINDOW_SECONDS = 30
        private const val DEFAULT_MUTE_MS = 10 * 60_000L

        private const val SUSTAINED_SPEED_BPS = 120_000L       // ~120 KB/s smoothed
        private const val SUSTAINED_HOLD_SEC = 4               // Ignore 1-2s burst spikes
        private const val ROLLING_30S_BURN_BYTES = 2_000_000L  // 2 MB burned in 30s
        private const val DRIP_SPEED_BPS = 45_000L             // ~45 KB/s background drip
        private const val DRIP_HOLD_SEC = 12                   // Continuous 12+ seconds
        private const val MIN_PIPE_SHARE_TOTAL_BPS = 80_000L
        private const val PIPE_SHARE_RATIO = 0.70
        private const val PIPE_SHARE_MIN_APP_BPS = 55_000L
        private const val DOMINANT_HOLD_SEC = 8

        private const val MIN_LATCH_MS = 6_000L
        private const val EXIT_SPEED_BPS = 30_000L
        private const val EXIT_BURN_BYTES = 1_000_000L
        private const val COOL_EXIT_SEC = 4

        private fun formatCompactSpeed(bps: Long): String = when {
            bps < 1024L -> "${bps}B/s"
            bps < 1024L * 1024L -> "${bps / 1024L}KB/s"
            else -> String.format(Locale.US, "%.1fMB/s", bps / (1024.0 * 1024.0))
        }

        private fun formatCompactBytes(bytes: Long): String = when {
            bytes < 1024L * 1024L -> "${bytes / 1024L}KB"
            else -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
        }
    }
}