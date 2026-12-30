package com.omni.plugin.focus

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AppOpsManager
import android.graphics.Path
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.hub.api.AccessibilityListener
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

data class LockedAppItem(
    val packageName: String,
    val appName: String,
    val addedAt: Long = System.currentTimeMillis()
)

data class InstalledAppInfo(
    val packageName: String,
    val appName: String
)

object NetworkClockGuard {
    @Volatile var networkOffsetMs: Long = 0L
    @Volatile var lastSyncElapsedRealtime: Long = 0L

    fun syncNetworkTime(bridge: HostBridge) {
        Thread {
            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(6, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url("https://www.google.com")
                    .head()
                    .build()
                val resp = client.newCall(req).execute()
                val dateHeader = resp.header("Date")
                if (!dateHeader.isNullOrEmpty()) {
                    val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US)
                    val serverTime = format.parse(dateHeader)?.time
                    if (serverTime != null) {
                        val localTime = System.currentTimeMillis()
                        networkOffsetMs = serverTime - localTime
                        lastSyncElapsedRealtime = SystemClock.elapsedRealtime()
                        bridge.log("CLOCK_SYNC", "Network clock synced: offset=${networkOffsetMs}ms")
                    }
                }
            } catch (e: Exception) {
                bridge.log("CLOCK_SYNC_WARN", "Network clock sync exception: ${e.message}")
            }
        }.start()
    }

    fun getAccurateTimeMs(): Long {
        val localTime = System.currentTimeMillis()
        return localTime + networkOffsetMs
    }
}

object TelegramDetector {
    private val webApkCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun isTelegram(context: Context, pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        val lowerPkg = pkg.lowercase(Locale.US)
        if (lowerPkg.contains("telegram") ||
            lowerPkg == "org.thunderdog.challegram" ||
            lowerPkg == "nekox.messenger" ||
            lowerPkg == "org.forkclient.messenger" ||
            lowerPkg == "com.ime.android" ||
            lowerPkg == "org.aka.messenger") {
            return true
        }

        // WebAPK PWA Detection (Chrome/Chromium PWAs)
        if (lowerPkg.startsWith("org.chromium.webapk") || lowerPkg.contains("webapk")) {
            return webApkCache.computeIfAbsent(pkg) {
                try {
                    val pm = context.packageManager
                    val ai = pm.getApplicationInfo(pkg, 0)
                    val label = pm.getApplicationLabel(ai).toString().lowercase(Locale.US)
                    label.contains("telegram")
                } catch (_: Exception) {
                    false
                }
            }
        }

        return false
    }
}
object MovieBoxDetector {
    private val labelCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun isMovieBox(context: Context, pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        val lowerPkg = pkg.lowercase(Locale.US)
        if (lowerPkg.contains("moviebox") ||
            lowerPkg.startsWith("com.community.mbox") ||
            lowerPkg == "com.community.oneroom") {
            return true
        }
        if (lowerPkg == "android" || lowerPkg == "com.android.systemui") return false
        return labelCache.computeIfAbsent(pkg) {
            try {
                val pm = context.packageManager
                val ai = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(ai).toString().lowercase(Locale.US)
                label.contains("moviebox") || label.contains("movie box")
            } catch (_: Exception) {
                false
            }
        }
    }
}

object NativeDistractionDetector {
    private val webApkCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private val NATIVE_APP_PACKAGES = setOf(
        // Reddit & third-party clients
        "com.reddit.frontpage",
        "com.rubenmayayo.reddit",
        "ml.docilealligator.infinityforreddit",
        "com.laurencedawson.reddit_sync",
        "com.laurencedawson.reddit_sync.pro",
        "com.laurencedawson.reddit_sync.dev",
        "free.reddit.news",
        "reddit.news",
        "com.andrewshu.android.reddit",
        "com.onelouder.baconreader",
        "com.onelouder.baconreader.premium",
        "o.o.joey",
        "com.giuseppe.rif",
        // Discord & mod clients
        "com.discord",
        "com.aliucord",
        "com.aliucord.installer",
        "app.revenge.mobile",
        "com.vendetta.app",
        "com.bunny.app",
        // Twitter / X & alt clients
        "com.twitter.android",
        "com.twitter.android.lite",
        "com.dw.twidere",
        "org.mariotaku.twidere",
        "com.twitpane",
        "com.levelup.touiteur",
        "com.handmark.tweetcaster",
        // Bluesky, Threads, Instagram, TikTok, Facebook, Snapchat, Tumblr, Pinterest
        "xyz.blueskyweb.app",
        "com.instagram.barcelona",
        "com.instagram.android",
        "com.instagram.lite",
        "com.zhiliaoapp.musically",
        "com.zhiliaoapp.musically.go",
        "com.ss.android.ugc.trill",
        "com.ss.android.ugc.aweme",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.facebook.orca",
        "com.snapchat.android",
        "com.tumblr",
        "com.pinterest",
        "com.pinterest.twa",
        // VK, OK.ru, Mastodon, Lemmy, Pixiv, DeviantArt, Patreon, Steam, Twitch, Kick, Video/File hubs
        "com.vkontakte.android",
        "com.vk.im",
        "com.vtosters.android",
        "ru.ok.android",
        "ru.mail.mailapp",
        "org.joinmastodon.android",
        "org.joinmastodon.android.sk",
        "app.tusky",
        "com.keylesspalace.tusky",
        "com.gotosocial",
        "zone.lesion.fedilab",
        "fr.gouv.etalab.mastodon",
        "org.joinlemmy.jerboa",
        "com.lemy.voyager",
        "me.micrusa.mlem",
        "jp.pxv.android",
        "com.deviantart.android",
        "com.patreon.android",
        "com.valvesoftware.android.steam.community",
        "tv.twitch.tv.android",
        "tv.twitchmod.android.app",
        "com.kick.mobile",
        "com.odysee.app",
        "com.dailymotion.dailymotion",
        "com.vimeo.android.videoapp",
        "mega.privacy.android.app",
        "com.medium.reader",
        "com.substack.app",
        "com.itch.io"
    )

    private val BLOCKED_WEBAPK_KEYWORDS = listOf(
        "reddit", "discord", "twitter", "bluesky", "bsky", "threads",
        "instagram", "tiktok", "tumblr", "pinterest", "mastodon", "misskey",
        "lemmy", "pixiv", "deviantart", "patreon", "subscribestar",
        "onlyfans", "fansly", "twitch", "kick", "4chan", "nitter",
        "pornhub", "xvideos", "xnxx", "hentai", "rule34", "furaffinity",
        "newgrounds", "vk"
    )

    fun isBlockedNativeApp(context: Context, pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        val lower = pkg.lowercase(Locale.US)
        if (NATIVE_APP_PACKAGES.contains(lower)) return true

        if (lower.contains("discord") ||
            lower.contains("bsky") ||
            lower.contains("bluesky") ||
            lower.contains("mastodon") ||
            lower.contains("lemmy") ||
            lower.contains("4chan") ||
            lower.contains("nitter")) {
            return true
        }

        if (lower.startsWith("org.chromium.webapk") || lower.contains("webapk") || lower.contains(".twa")) {
            return webApkCache.computeIfAbsent(pkg) {
                try {
                    val pm = context.packageManager
                    val ai = pm.getApplicationInfo(pkg, 0)
                    val label = pm.getApplicationLabel(ai).toString().lowercase(Locale.US)
                    BLOCKED_WEBAPK_KEYWORDS.any { label.contains(it) }
                } catch (_: Exception) {
                    false
                }
            }
        }
        return false
    }
}
object NewAppGuard {
    private val lock = Any()
    @Volatile var quarantineActive: Boolean = false
    @Volatile var quarantineStartMs: Long = 0L
    @Volatile var quarantineUntilMs: Long = 0L
    @Volatile var baselinePackages: Set<String> = emptySet()
    @Volatile var baselineReady: Boolean = false
    @Volatile var quarantinedNewApps: Set<String> = emptySet()
    @Volatile private var snapshottingInProgress: Boolean = false

    private val checkCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val essentialCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private val ESSENTIAL_SYSTEM_PACKAGES = setOf(
        "com.android.vending",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.providers.downloads.ui",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.dialer",
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.emergency",
        "com.samsung.android.messaging",
        "com.google.android.apps.messaging",
        "com.android.mms"
    )

    fun computeNightWindowBounds(accurateTimeMs: Long): Pair<Long, Long>? {
        val cal = Calendar.getInstance().apply { timeInMillis = accurateTimeMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (hour in 6..21) return null

        val startCal = (cal.clone() as Calendar).apply {
            if (hour < 6) {
                add(Calendar.DAY_OF_YEAR, -1)
            }
            set(Calendar.HOUR_OF_DAY, 22)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = (cal.clone() as Calendar).apply {
            if (hour >= 22) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
            set(Calendar.HOUR_OF_DAY, 6)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return Pair(startCal.timeInMillis, endCal.timeInMillis)
    }

    fun isEssentialPackage(context: Context, pkg: String): Boolean {
        if (pkg.isEmpty()) return true
        if (pkg == context.packageName ||
            pkg == "com.omni.hub" ||
            pkg == "android" ||
            pkg == "com.android.systemui" ||
            pkg == "com.android.shell" ||
            ESSENTIAL_SYSTEM_PACKAGES.contains(pkg)) {
            return true
        }
        essentialCache[pkg]?.let { return it }

        val pm = context.packageManager
        val isEssential = try {
            val ai = pm.getApplicationInfo(pkg, 0)
            val isUnmodifiedSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val isAnySystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            if (isUnmodifiedSystem) {
                true
            } else if (isAnySystem) {
                val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val isSystemHome = pm.queryIntentActivities(homeIntent, 0)
                    .any { it.activityInfo?.packageName == pkg }
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                val isSystemIme = imm?.enabledInputMethodList?.any { it.packageName == pkg } == true ||
                    pkg.contains("inputmethod")
                isSystemHome || isSystemIme
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }

        essentialCache[pkg] = isEssential
        return isEssential
    }

    fun syncWindowAsync(
        context: Context,
        bridge: HostBridge,
        accurateTimeMs: Long,
        isPanicActive: Boolean,
        isNightActive: Boolean,
        onPersist: () -> Unit
    ) {
        val isEnforcing = isPanicActive || isNightActive
        if (!isEnforcing) {
            if (quarantineActive) {
                Thread {
                    syncWindow(context, bridge, accurateTimeMs, false, false, onPersist)
                }.start()
            }
            return
        }

        val nightBounds = if (isNightActive) computeNightWindowBounds(accurateTimeMs) else null
        val targetEndMs = maxOf(
            nightBounds?.second ?: 0L,
            if (isPanicActive) FocusShieldPlugin.manualLockUntilMs else 0L
        )
        val expired = quarantineActive && quarantineUntilMs > 0L && accurateTimeMs >= quarantineUntilMs
        if (!quarantineActive || expired || targetEndMs > quarantineUntilMs || !baselineReady) {
            if (!snapshottingInProgress) {
                Thread {
                    syncWindow(context, bridge, accurateTimeMs, isPanicActive, isNightActive, onPersist)
                }.start()
            }
        }
    }

    fun syncWindow(
        context: Context,
        bridge: HostBridge,
        accurateTimeMs: Long,
        isPanicActive: Boolean,
        isNightActive: Boolean,
        onPersist: () -> Unit
    ) {
        val isEnforcing = isPanicActive || isNightActive
        if (!isEnforcing) {
            var didReset = false
            synchronized(lock) {
                if (quarantineActive || baselinePackages.isNotEmpty() || quarantinedNewApps.isNotEmpty()) {
                    quarantineActive = false
                    quarantineStartMs = 0L
                    quarantineUntilMs = 0L
                    baselinePackages = emptySet()
                    baselineReady = false
                    quarantinedNewApps = emptySet()
                    checkCache.clear()
                    essentialCache.clear()
                    didReset = true
                }
            }
            if (didReset) {
                onPersist()
                bridge.log("FOCUS_SHIELD_NEW_APP", "🔓 Curfew/lock ended. New-App Guard reset cleanly.")
            }
            return
        }

        val nightBounds = if (isNightActive) computeNightWindowBounds(accurateTimeMs) else null
        val targetEndMs = maxOf(
            nightBounds?.second ?: 0L,
            if (isPanicActive) FocusShieldPlugin.manualLockUntilMs else 0L
        )

        var needsBaselineCapture = false
        var shouldPersist = false
        var startToUse = 0L

        synchronized(lock) {
            val expired = quarantineActive && quarantineUntilMs > 0L && accurateTimeMs >= quarantineUntilMs
            if (!quarantineActive || expired) {
                quarantineActive = true
                startToUse = if (nightBounds != null) minOf(accurateTimeMs, nightBounds.first) else accurateTimeMs
                quarantineStartMs = startToUse
                quarantineUntilMs = targetEndMs
                baselinePackages = emptySet()
                baselineReady = false
                quarantinedNewApps = emptySet()
                checkCache.clear()
                essentialCache.clear()
                needsBaselineCapture = true
                shouldPersist = true
            } else {
                if (nightBounds != null && (quarantineStartMs == 0L || nightBounds.first < quarantineStartMs)) {
                    quarantineStartMs = nightBounds.first
                    shouldPersist = true
                }
                if (targetEndMs > quarantineUntilMs) {
                    quarantineUntilMs = targetEndMs
                    shouldPersist = true
                }
                if (!baselineReady && !snapshottingInProgress) {
                    startToUse = quarantineStartMs
                    needsBaselineCapture = true
                }
            }
        }

        if (needsBaselineCapture) {
            snapshottingInProgress = true
            try {
                val pm = context.packageManager
                val installed = pm.getInstalledApplications(0)
                val base = HashSet<String>(installed.size)
                val lateCatch = HashSet<String>()

                for (app in installed) {
                    val pkg = app.packageName ?: continue
                    if (isEssentialPackage(context, pkg)) {
                        base.add(pkg)
                        continue
                    }
                    val installedAt = try {
                        pm.getPackageInfo(pkg, 0).firstInstallTime
                    } catch (_: Exception) {
                        0L
                    }
                    if (startToUse > 0L && installedAt >= startToUse) {
                        lateCatch.add(pkg)
                    } else {
                        base.add(pkg)
                    }
                }

                synchronized(lock) {
                    baselinePackages = base
                    if (lateCatch.isNotEmpty()) {
                        quarantinedNewApps = quarantinedNewApps + lateCatch
                    }
                    baselineReady = true
                }
                checkCache.clear()
                shouldPersist = true
                bridge.log(
                    "FOCUS_SHIELD_NEW_APP",
                    "🛡️ New-App Guard armed (baseline=${base.size}, caughtAfterStart=${lateCatch.size}, until=$quarantineUntilMs)"
                )
            } catch (e: Exception) {
                bridge.log("FOCUS_SHIELD_NEW_APP_ERR", "Snapshot failed: ${e.message}")
            } finally {
                snapshottingInProgress = false
            }
        }

        if (shouldPersist) {
            onPersist()
        }
    }

    fun onPackageAdded(
        context: Context,
        bridge: HostBridge,
        pkg: String,
        isPanicActive: Boolean,
        isNightActive: Boolean,
        accurateTimeMs: Long,
        onPersist: () -> Unit
    ) {
        if (pkg.isEmpty() || isEssentialPackage(context, pkg)) return
        syncWindow(context, bridge, accurateTimeMs, isPanicActive, isNightActive, onPersist)

        synchronized(lock) {
            quarantinedNewApps = quarantinedNewApps + pkg
            baselinePackages = baselinePackages - pkg
        }
        checkCache[pkg] = true
        onPersist()
        bridge.log("FOCUS_SHIELD_NEW_APP", "🆕 Quarantined newly downloaded app [$pkg] until curfew resets.")
    }

    fun isNewQuarantinedApp(
        context: Context,
        pkg: String,
        bridge: HostBridge? = null,
        onPersist: (() -> Unit)? = null
    ): Boolean {
        if (pkg.isEmpty() || !quarantineActive) return false
        if (quarantinedNewApps.contains(pkg)) return true
        checkCache[pkg]?.let { return it }

        if (isEssentialPackage(context, pkg)) {
            checkCache[pkg] = false
            return false
        }

        val isNew = try {
            val pm = context.packageManager
            val info = pm.getPackageInfo(pkg, 0)
            val flags = info.applicationInfo?.flags ?: 0
            val isUnmodifiedSystem = (flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            if (isUnmodifiedSystem) {
                false
            } else {
                val installedAfterStart = quarantineStartMs > 0L && info.firstInstallTime >= quarantineStartMs
                val missingFromBaseline = baselineReady && !baselinePackages.contains(pkg)
                installedAfterStart || missingFromBaseline
            }
        } catch (_: Exception) {
            baselineReady && !baselinePackages.contains(pkg)
        }

        checkCache[pkg] = isNew
        if (isNew) {
            synchronized(lock) {
                quarantinedNewApps = quarantinedNewApps + pkg
            }
            if (onPersist != null) {
                Thread { onPersist() }.start()
            }
            bridge?.log("FOCUS_SHIELD_NEW_APP", "🚫 Blocked newly downloaded app [$pkg] during active curfew/lock.")
        }
        return isNew
    }

    fun loadFromJson(json: JSONObject, accurateTimeMs: Long) {
        val active = json.optBoolean("quarantine_active", false)
        val startMs = json.optLong("quarantine_start_ms", 0L)
        val untilMs = json.optLong("quarantine_until_ms", 0L)
        if (!active || (untilMs > 0L && accurateTimeMs >= untilMs)) {
            synchronized(lock) {
                quarantineActive = false
                quarantineStartMs = 0L
                quarantineUntilMs = 0L
                baselinePackages = emptySet()
                baselineReady = false
                quarantinedNewApps = emptySet()
                checkCache.clear()
                essentialCache.clear()
            }
            return
        }

        val baseSet = HashSet<String>()
        json.optJSONArray("baseline_packages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "")
                if (p.isNotEmpty()) baseSet.add(p)
            }
        }
        val qSet = HashSet<String>()
        json.optJSONArray("quarantined_new_apps")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "")
                if (p.isNotEmpty()) qSet.add(p)
            }
        }

        synchronized(lock) {
            quarantineActive = true
            quarantineStartMs = startMs
            quarantineUntilMs = untilMs
            baselinePackages = baseSet
            baselineReady = baseSet.isNotEmpty()
            quarantinedNewApps = qSet
            checkCache.clear()
        }
    }

    fun writeToJson(json: JSONObject) {
        synchronized(lock) {
            json.put("quarantine_active", quarantineActive)
            json.put("quarantine_start_ms", quarantineStartMs)
            json.put("quarantine_until_ms", quarantineUntilMs)
            json.put("baseline_packages", JSONArray(baselinePackages.toList()))
            json.put("quarantined_new_apps", JSONArray(quarantinedNewApps.toList()))
        }
    }
}
class FocusShieldPlugin : PluginEntry() {

    private val accessibilityListener: AccessibilityListener = { event, service ->
        handleAccessibilityEvent(event, service)
    }

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        isTornDown = false
        activeContext = context
        activeBridge = bridge
        loadPersistedState(bridge)
        ensureMonitoringRunning(context, bridge)
        AccessibilityDispatcher.addListener(accessibilityListener)

        val daemonPrefs = context.getSharedPreferences("omni_daemon_registry", Context.MODE_PRIVATE)
        val daemonJson = try {
            JSONObject(daemonPrefs.getString("active_daemons", "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        if (!daemonJson.has("focus_shield")) {
            daemonJson.put("focus_shield", "com.omni.plugin.focus.FocusShieldPlugin")
            daemonPrefs.edit().putString("active_daemons", daemonJson.toString()).apply()
        }

        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF0D1117),
                        surface = Color(0xFF161B22),
                        primary = Color(0xFF58A6FF)
                    )
                ) {
                    FocusShieldScreen(context, bridge, this@FocusShieldPlugin)
                }
            }
        }
    }

    override fun onStart(context: Context, bridge: HostBridge, baseDir: String) {
        isTornDown = false
        activeContext = context
        activeBridge = bridge
        val daemonPrefs = context.getSharedPreferences("omni_daemon_registry", Context.MODE_PRIVATE)
        val daemonJson = try {
            JSONObject(daemonPrefs.getString("active_daemons", "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        if (!daemonJson.has("focus_shield")) {
            daemonJson.put("focus_shield", "com.omni.plugin.focus.FocusShieldPlugin")
            daemonPrefs.edit().putString("active_daemons", daemonJson.toString()).apply()
        }
        loadPersistedState(bridge)
        syncDiskState(context, bridge)
        val accurateAtStart = NetworkClockGuard.getAccurateTimeMs()
        val calStart = Calendar.getInstance().apply { timeInMillis = accurateAtStart }
        val hrStart = calStart.get(Calendar.HOUR_OF_DAY)
        val enforcingAtStart = (manualLockUntilMs > accurateAtStart) || (hrStart >= 22 || hrStart < 6)
        val forcedAtStart = enforcingAtStart && !AccessibilityDispatcher.isServiceActive(context)
        syncVpnIpcState(
            context = context,
            bridge = bridge,
            forcedActive = forcedAtStart,
            isEnforcing = enforcingAtStart,
            isEmergencyActive = isEmergencyWindowActive(accurateAtStart),
            forceNotifyVpn = true
        )
        if ((forcedAtStart || freedomModeEnabled) && !bridge.isVpnServiceRunning()) {
            if (forcedAtStart) {
                forcedVpnStartedEngine = true
                lastForcedVpnDispatchMs = System.currentTimeMillis()
            } else {
                freedomVpnBootDeadlineMs = System.currentTimeMillis() + 5500L
            }
            bridge.dispatchPluginEvent(
                "vpn",
                "START_VPN",
                mapOf("context" to context.applicationContext, "bridge" to bridge)
            )
        }
        ensureMonitoringRunning(context, bridge)
        AccessibilityDispatcher.addListener(accessibilityListener)
        checkImmediateEviction(context, bridge)
        bridge.log("FOCUS_SHIELD", "Focus Shield background sentinel armed with pop-up killer.")
    }

    override fun onStop(context: Context) {
        // UI dismissed: Keep background monitor and accessibility active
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
            packageReceiver?.let {
                try { activeContext?.applicationContext?.unregisterReceiver(it) } catch (_: Exception) {}
            }
            packageReceiver = null
            activeBridge?.let { dismissPopupOverlay(it) }
            if (isWakeLockHeld) {
                activeBridge?.releaseWakeLock()
                isWakeLockHeld = false
            }
        }
    }

        private fun isMainSettingsPackage(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        val lower = pkg.lowercase(Locale.US)
        return lower == "com.android.settings" || lower.startsWith("com.android.settings.")
    }

    private fun isDedicatedAccessibilityPackage(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        val lower = pkg.lowercase(Locale.US)
        return lower == "com.samsung.accessibility" || lower.startsWith("com.samsung.accessibility.")
    }

    private fun isAccessibilityScreenAllowed(
        pkg: String,
        className: String,
        isA11yActive: Boolean,
        isEmergencyActive: Boolean
    ): Boolean {
        val allowA11yUi = !isA11yActive || isEmergencyActive
        if (!allowA11yUi) return false
        if (isDedicatedAccessibilityPackage(pkg)) return true
        if (isMainSettingsPackage(pkg) && className.contains("accessibility", ignoreCase = true)) return true
        return false
    }

    private fun isBlockedSettingsOrA11y(
        pkg: String,
        className: String,
        isA11yActive: Boolean,
        isEmergencyActive: Boolean
    ): Boolean {
        if (!isMainSettingsPackage(pkg) && !isDedicatedAccessibilityPackage(pkg)) return false
        return !isAccessibilityScreenAllowed(pkg, className, isA11yActive, isEmergencyActive)
    }

    fun isEmergencyWindowActive(accurateTimeMs: Long = NetworkClockGuard.getAccurateTimeMs()): Boolean {
        if (emergencyWindowUntilMs > accurateTimeMs) return true
        val elapsedDeadline = emergencyElapsedUntilMs
        if (elapsedDeadline > 0L) {
            if (SystemClock.elapsedRealtime() < elapsedDeadline) return true
            emergencyElapsedUntilMs = 0L
        }
        return false
    }

    fun isEmergencyOnCooldown(accurateTimeMs: Long = NetworkClockGuard.getAccurateTimeMs()): Boolean {
        return !isEmergencyWindowActive(accurateTimeMs) && emergencyCooldownUntilMs > accurateTimeMs
    }

    fun triggerEmergencyWindow(context: Context, bridge: HostBridge): Boolean {
        val accurateTime = NetworkClockGuard.getAccurateTimeMs()
        val cal = Calendar.getInstance().apply { timeInMillis = accurateTime }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val isEnforcing = (manualLockUntilMs > accurateTime) || (hour >= 22 || hour < 6)
        if (!isEnforcing) {
            bridge.showToast("Emergency Window is only needed during an active curfew or lock.")
            return false
        }
        if (isEmergencyWindowActive(accurateTime)) {
            val remSec = ((emergencyWindowUntilMs - accurateTime) / 1000L).coerceAtLeast(1L)
            bridge.showToast("⏱️ Emergency Window already active (${remSec}s left)")
            return false
        }
        if (isEmergencyOnCooldown(accurateTime)) {
            val remMs = (emergencyCooldownUntilMs - accurateTime).coerceAtLeast(0L)
            val remMin = remMs / 60_000L
            val remSec = (remMs % 60_000L) / 1000L
            bridge.showToast("⏳ Emergency Window on cooldown (${remMin}m ${remSec}s left)")
            bridge.vibrate(60L)
            return false
        }

        emergencyWindowUntilMs = accurateTime + 60_000L
        emergencyElapsedUntilMs = SystemClock.elapsedRealtime() + 60_000L
        emergencyCooldownUntilMs = emergencyWindowUntilMs + (30L * 60_000L)
        targetFirstSeenTimeMs = 0L
        savePersistedState(bridge)
        syncVpnIpcState(
            context = context,
            bridge = bridge,
            forcedActive = !AccessibilityDispatcher.isServiceActive(context),
            isEnforcing = true,
            isEmergencyActive = true,
            forceNotifyVpn = true
        )
        dismissPopupOverlay(bridge)
        bridge.vibrate(100L)
        bridge.showToast("⏱️ 1-Minute Emergency Window active! Native apps, Accessibility & new apps unlocked for 60s.")
        bridge.log("FOCUS_SHIELD_EMERGENCY", "⏱️ Emergency 1m Window started until=$emergencyWindowUntilMs (nextAvailable=$emergencyCooldownUntilMs)")
        return true
    }

    fun syncVpnIpcState(
        context: Context,
        bridge: HostBridge,
        forcedActive: Boolean,
        isEnforcing: Boolean,
        isEmergencyActive: Boolean,
        forceNotifyVpn: Boolean = false
    ) {
        val telegramLocked = isEnforcing && !isEmergencyActive
        val manualUntil = manualLockUntilMs
        val emergUntil = emergencyWindowUntilMs
        val netOffset = NetworkClockGuard.networkOffsetMs
        val tgChanged = lastTelegramLockIpcState != telegramLocked
        val changed = (lastForcedVpnIpcState != forcedActive) ||
            tgChanged ||
            (lastSyncedManualLockIpcMs != manualUntil) ||
            (lastSyncedEmergencyIpcMs != emergUntil) ||
            (lastSyncedNetOffsetIpcMs != netOffset)

        if (changed) {
            lastForcedVpnIpcState = forcedActive
            lastTelegramLockIpcState = telegramLocked
            lastSyncedManualLockIpcMs = manualUntil
            lastSyncedEmergencyIpcMs = emergUntil
            lastSyncedNetOffsetIpcMs = netOffset
            try {
                context.applicationContext
                    .getSharedPreferences("omni_focus_shield_ipc", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("forced_vpn_active", forcedActive)
                    .putBoolean("telegram_lock_active", telegramLocked)
                    .putLong("manual_lock_until_ms", manualUntil)
                    .putLong("emergency_window_until_ms", emergUntil)
                    .putLong("network_offset_ms", netOffset)
                    .apply()
            } catch (_: Exception) {}
        }

        if ((tgChanged || forceNotifyVpn) && bridge.isVpnServiceRunning()) {
            bridge.dispatchPluginEvent(
                "vpn",
                "TELEGRAM_POLICY_CHANGED",
                mapOf("context" to context.applicationContext, "bridge" to bridge)
            )
        }
    }

    fun isFreedomActiveNow(bridge: HostBridge): Boolean {
        return freedomModeEnabled && bridge.isVpnServiceRunning()
    }

    private fun enforceVpnPolicies(
        context: Context,
        bridge: HostBridge,
        isEnforcing: Boolean,
        isA11yActive: Boolean
    ) {
        val shouldForceVpn = isEnforcing && !isA11yActive
        val isEmergency = isEmergencyWindowActive()
        syncVpnIpcState(context, bridge, shouldForceVpn, isEnforcing, isEmergency)

        if (shouldForceVpn) {
            if (!bridge.isVpnServiceRunning()) {
                forcedVpnStartedEngine = true
                val now = System.currentTimeMillis()
                if (now - lastForcedVpnDispatchMs >= 2500L) {
                    lastForcedVpnDispatchMs = now
                    bridge.dispatchPluginEvent(
                        "vpn",
                        "START_VPN",
                        mapOf("context" to context.applicationContext, "bridge" to bridge)
                    )
                }
            }
            return
        }

        if (forcedVpnStartedEngine) {
            forcedVpnStartedEngine = false
            lastForcedVpnDispatchMs = 0L
            if (!freedomModeEnabled && bridge.isVpnServiceRunning()) {
                bridge.dispatchPluginEvent(
                    "vpn",
                    "STOP_FORCED_VPN",
                    mapOf("context" to context.applicationContext, "bridge" to bridge)
                )
            }
        }

        enforceFreedomVpnInvariant(context, bridge)
    }

    private fun enforceFreedomVpnInvariant(context: Context, bridge: HostBridge) {
        if (!freedomModeEnabled) return
        if (bridge.isVpnServiceRunning()) {
            freedomVpnBootDeadlineMs = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (freedomVpnBootDeadlineMs > 0L && now < freedomVpnBootDeadlineMs) {
            return
        }
        freedomModeEnabled = false
        freedomVpnBootDeadlineMs = 0L
        savePersistedState(bridge)
        bridge.log("FOCUS_SHIELD_FREEDOM", "🛡️ VPN inactive — Freedom Mode auto-disabled; strict browser lockdown restored.")
        bridge.showToast("🛡️ VPN off — Freedom Mode disabled & browsers locked!")
    }

    fun setFreedomMode(context: Context, bridge: HostBridge, enable: Boolean) {
        if (enable) {
            freedomModeEnabled = true
            freedomVpnBootDeadlineMs = System.currentTimeMillis() + 5500L
            savePersistedState(bridge)
            if (!bridge.isVpnServiceRunning()) {
                val dispatched = bridge.dispatchPluginEvent(
                    "vpn",
                    "START_VPN",
                    mapOf("context" to context.applicationContext, "bridge" to bridge)
                )
                if (!dispatched) {
                    freedomModeEnabled = false
                    freedomVpnBootDeadlineMs = 0L
                    savePersistedState(bridge)
                    bridge.showToast("❌ VPN plugin unavailable — strict lockdown kept active.")
                } else {
                    bridge.showToast("🕊️ Freedom Mode: Starting Omni VPN...")
                }
            } else {
                freedomVpnBootDeadlineMs = 0L
                bridge.showToast("🕊️ Freedom Mode ON (Omni VPN protecting browsers)")
            }
        } else {
            freedomModeEnabled = false
            freedomVpnBootDeadlineMs = 0L
            savePersistedState(bridge)
            checkImmediateEviction(context, bridge)
            bridge.showToast("🔒 Strict Shield Mode restored (Browsers locked)")
        }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent, service: AccessibilityService) {
        if (isTornDown) return
        val bridge = activeBridge ?: return
        val context = activeContext ?: service

        // 1. FAST-EXIT GATE: 0ms overhead for keyboards, typing events, and Omni Hub itself
        val eventPkg = event.packageName?.toString() ?: ""
        if (eventPkg.isEmpty() ||
            eventPkg == context.packageName ||
            eventPkg == "com.omni.hub" ||
            eventPkg.contains("inputmethod") ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            lastA11yWindowPkg = eventPkg
            lastA11yWindowClass = event.className?.toString() ?: ""
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            !isOverlayMounted && targetFirstSeenTimeMs == 0L &&
            (eventPkg == "com.android.systemui" || eventPkg == "com.sec.android.app.launcher")) {
            return
        }

        var accurateTime = NetworkClockGuard.getAccurateTimeMs()
        if (manualLockUntilMs <= accurateTime || emergencyWindowUntilMs <= accurateTime) {
            val now = System.currentTimeMillis()
            if (now - lastAccessibilityDiskSyncMs >= 500L) {
                lastAccessibilityDiskSyncMs = now
                syncDiskState(context, bridge)
                accurateTime = NetworkClockGuard.getAccurateTimeMs()
            }
        }
        val isPanicActive = manualLockUntilMs > accurateTime
        val cal = Calendar.getInstance().apply { timeInMillis = accurateTime }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val isNightActive = hour >= 22 || hour < 6

        if (!isPanicActive && !isNightActive) {
            NewAppGuard.syncWindowAsync(context, bridge, accurateTime, false, false) {
                savePersistedState(bridge)
            }
            if (isOverlayMounted) {
                dismissPopupOverlay(bridge)
            }
            return
        }
        NewAppGuard.syncWindowAsync(context, bridge, accurateTime, isPanicActive, isNightActive) {
            savePersistedState(bridge)
        }
        val isEmergencyActive = isEmergencyWindowActive(accurateTime)
        val allowBrowsers = isFreedomActiveNow(bridge)
        val currentEventClass = if (lastA11yWindowPkg == eventPkg) lastA11yWindowClass else (event.className?.toString() ?: "")
        val blockedSettingsOrA11y = isBlockedSettingsOrA11y(eventPkg, currentEventClass, isA11yActive = true, isEmergencyActive = isEmergencyActive)
        if (eventPkg != lastTracedA11yPkg) {
            lastTracedA11yPkg = eventPkg
            val isMatch = (!allowBrowsers && KNOWN_BROWSER_PACKAGES.contains(eventPkg)) ||
                blockedSettingsOrA11y ||
                (!isEmergencyActive && (
                    CURFEW_APP_PACKAGES.contains(eventPkg) ||
                    customLockedApps.any { it.packageName == eventPkg } ||
                    TelegramDetector.isTelegram(context, eventPkg) ||
                    NativeDistractionDetector.isBlockedNativeApp(context, eventPkg) ||
                    MovieBoxDetector.isMovieBox(context, eventPkg) ||
                    NewAppGuard.isNewQuarantinedApp(context, eventPkg, bridge) { savePersistedState(bridge) }
                ))
            bridge.log(
                "FOCUS_SHIELD_TRACE",
                "A11y event: pkg='$eventPkg' type=${event.eventType} matched=$isMatch panic=$isPanicActive night=$isNightActive freedom=$allowBrowsers emergency=$isEmergencyActive"
            )
        }

        // 1b. Anti-Tamper Deflection for Android Settings, Samsung Accessibility, Telegram & Native Social Apps during active lock
        if (blockedSettingsOrA11y ||
            (!isEmergencyActive && (
                TelegramDetector.isTelegram(context, eventPkg) ||
                NativeDistractionDetector.isBlockedNativeApp(context, eventPkg)
            ))) {
            val now = System.currentTimeMillis()
            if (now - lastFullDeflectTimeMs >= 600L) {
                lastFullDeflectTimeMs = now
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(homeIntent)
                bridge.vibrate(200L)
            }
            return
        }

        val customPkgs = customLockedApps.map { it.packageName }.toSet()

        // 2. Dual-Window Inspection: Keep all target windows for sniper click, find largest for overlay shield
        val windows = try {
            service.windows
        } catch (_: Exception) {
            emptyList()
        }

        data class TargetWindowEntry(val root: AccessibilityNodeInfo, val bounds: Rect, val pkg: String)
        val targetWindows = mutableListOf<TargetWindowEntry>()
        var primaryContentWindow: TargetWindowEntry? = null
        var largestArea = 0

        if (windows.isNotEmpty()) {
            for (w in windows) {
                val root = try {
                    w.root
                } catch (_: Exception) {
                    null
                } ?: continue

                val pkg = root.packageName?.toString() ?: continue
                val clsForPkg = if (lastA11yWindowPkg == pkg) lastA11yWindowClass else ""
                val isBlockedPkg = (!allowBrowsers && KNOWN_BROWSER_PACKAGES.contains(pkg)) ||
                    isBlockedSettingsOrA11y(pkg, clsForPkg, isA11yActive = true, isEmergencyActive = isEmergencyActive) ||
                    (!isEmergencyActive && (
                        CURFEW_APP_PACKAGES.contains(pkg) ||
                        customPkgs.contains(pkg) ||
                        TelegramDetector.isTelegram(context, pkg) ||
                        NativeDistractionDetector.isBlockedNativeApp(context, pkg) ||
                        MovieBoxDetector.isMovieBox(context, pkg) ||
                        NewAppGuard.isNewQuarantinedApp(context, pkg, bridge) { savePersistedState(bridge) }
                    ))
                if (pkg != context.packageName && pkg != "com.omni.hub" && isBlockedPkg) {
                    val rect = Rect()
                    w.getBoundsInScreen(rect)
                    val entry = TargetWindowEntry(root, rect, pkg)
                    targetWindows.add(entry)

                    val area = rect.width() * rect.height()
                    if (rect.height() >= 350 && area > largestArea) {
                        largestArea = area
                        primaryContentWindow = entry
                    }
                }
            }
        }

        // Fallback: Check rootInActiveWindow ONLY IF its package is a blocked target & height >= 350px
        if (targetWindows.isEmpty()) {
            val activeRoot = try {
                service.rootInActiveWindow
            } catch (_: Exception) {
                null
            }
            if (activeRoot != null) {
                val rootPkg = activeRoot.packageName?.toString() ?: ""
                val clsForRoot = if (lastA11yWindowPkg == rootPkg) lastA11yWindowClass else ""
                val isBlockedRoot = (!allowBrowsers && KNOWN_BROWSER_PACKAGES.contains(rootPkg)) ||
                    isBlockedSettingsOrA11y(rootPkg, clsForRoot, isA11yActive = true, isEmergencyActive = isEmergencyActive) ||
                    (!isEmergencyActive && (
                        CURFEW_APP_PACKAGES.contains(rootPkg) ||
                        customPkgs.contains(rootPkg) ||
                        TelegramDetector.isTelegram(context, rootPkg) ||
                        NativeDistractionDetector.isBlockedNativeApp(context, rootPkg) ||
                        MovieBoxDetector.isMovieBox(context, rootPkg) ||
                        NewAppGuard.isNewQuarantinedApp(context, rootPkg, bridge) { savePersistedState(bridge) }
                    ))
                if (rootPkg != context.packageName && rootPkg != "com.omni.hub" &&
                    rootPkg != "com.sec.android.app.launcher" && rootPkg != "com.android.systemui" &&
                    !rootPkg.contains("inputmethod") &&
                    isBlockedRoot) {
                    val rect = Rect()
                    activeRoot.getBoundsInScreen(rect)
                    val entry = TargetWindowEntry(activeRoot, rect, rootPkg)
                    targetWindows.add(entry)
                    if (rect.height() >= 350) {
                        primaryContentWindow = entry
                    }
                }
            }
        }

        // If NO window on screen belongs to a blocked app:
        // If NO window on screen belongs to a blocked app:
        if (targetWindows.isEmpty()) {
            targetFirstSeenTimeMs = 0L
            if (isOverlayMounted) {
                val now = System.currentTimeMillis()
                // Only dismiss if the target window has truly vanished for > 2.5 seconds
                if (now - lastTargetSeenTimeMs > 2500L) {
                    dismissPopupOverlay(bridge)
                }
            }
            return
        }

        val now = System.currentTimeMillis()
        lastTargetSeenTimeMs = now
        if (targetFirstSeenTimeMs == 0L) {
            targetFirstSeenTimeMs = now
        }

        // Primary content window for the overlay shield (spans full pop-up body)
        val shieldWindow = primaryContentWindow ?: targetWindows.maxByOrNull { it.bounds.height() }!!
        val bounds = shieldWindow.bounds
        val pkg = shieldWindow.pkg

        val appLabel = try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            pkg
        }

        val realMetrics = android.util.DisplayMetrics()
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(realMetrics)
        } catch (_: Exception) {}
        val fallbackDm = context.resources.displayMetrics
        val baseW = if (realMetrics.widthPixels > 0) realMetrics.widthPixels else fallbackDm.widthPixels
        val baseH = if (realMetrics.heightPixels > 0) realMetrics.heightPixels else fallbackDm.heightPixels
        val isLandscapeWin = bounds.width() > bounds.height()
        val screenWidth = if (isLandscapeWin) maxOf(baseW, baseH) else minOf(baseW, baseH)
        val screenHeight = if (isLandscapeWin) minOf(baseW, baseH) else maxOf(baseW, baseH)

        val isPopup = bounds.width() < (screenWidth * 0.92f) ||
                      bounds.height() < (screenHeight * 0.84f) ||
                      bounds.top > 180 || bounds.left > 24

        if (now - targetFirstSeenTimeMs < 50L) {
            bridge.log(
                "FOCUS_SHIELD_TRACE",
                "Target window [$appLabel] ($pkg) bounds=$bounds screen=${screenWidth}x${screenHeight} isPopup=$isPopup"
            )
        }

        // 3. Execute Dual-Window Sniper on ALL target windows (searching pill window + content window)
        val killed = huntAndKillMultiWindow(service, targetWindows, bridge, appLabel)
        if (killed) {
            targetFirstSeenTimeMs = 0L
            return
        }

        // 4. Mount precision overlay ONLY IF sniper hasn't neutralized it within 350ms grace period
        var fallbackDeflect = false
        if (isPopup) {
            if (now - targetFirstSeenTimeMs >= 350L) {
                mountOrUpdatePopupOverlay(context, bridge, appLabel, bounds)
                if (!isOverlayMounted && !isClosingPopUp) {
                    fallbackDeflect = true
                }
            }
        }
        if (!isPopup || fallbackDeflect) {
            targetFirstSeenTimeMs = 0L
            dismissPopupOverlay(bridge)
            if (now - lastFullDeflectTimeMs >= 600L) {
                lastFullDeflectTimeMs = now
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(homeIntent)
                bridge.vibrate(200L)
                val clsForShield = if (lastA11yWindowPkg == pkg) lastA11yWindowClass else ""
                val isBlockedSet = isBlockedSettingsOrA11y(pkg, clsForShield, isA11yActive = true, isEmergencyActive = isEmergencyActive)
                val isNewApp = !isEmergencyActive && NewAppGuard.isNewQuarantinedApp(context, pkg, bridge) { savePersistedState(bridge) }
                val isNativeSocial = !isEmergencyActive && NativeDistractionDetector.isBlockedNativeApp(context, pkg)
                val reason = when {
                    isBlockedSet -> "Settings & Accessibility are locked to prevent tampering."
                    !isEmergencyActive && TelegramDetector.isTelegram(context, pkg) -> "Telegram is locked."
                    isNativeSocial -> "Native social/chat apps are locked during curfew & Freedom Mode."
                    !isEmergencyActive && (MovieBoxDetector.isMovieBox(context, pkg) || CURFEW_APP_PACKAGES.contains(pkg)) -> "MovieBox is locked during curfew & Focus Lock."
                    isNewApp -> "Newly downloaded apps are locked until curfew resets."
                    isPanicActive -> "Focus Lock active! Browsers and blacklist trapped."
                    isNightActive -> "Night Guard active (10:00 PM – 6:00 AM). Sleep mode engaged."
                    else -> "App is blacklisted."
                }
                bridge.showToast("Focus Shield: $appLabel is locked. $reason")
                bridge.log("FOCUS_SHIELD", "Deflected blocked app [$appLabel] ($pkg) to Home via Accessibility (fallback=$fallbackDeflect)!")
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

        // --- STAGE 1: Direct Headshot on android:id/close_window across all windows ---
        for (w in windows) {
            val root = (w as? Any)?.let { getWindowRoot(it) } ?: continue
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

        // --- STAGE 2: Direct Target on Samsung 'Quick options' Pill Handle (Window A) ---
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
                if (expanded) {
                    return false
                }
            }
        }

        // --- STAGE 3: Secondary Handle Fallback on android:id/caption ---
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

        // --- STAGE 4: Secondary Target: android:id/minimize_window ---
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

        // --- STAGE 5: Generic Close Candidate Search ---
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
        bridge.vibrate(150L)
        isClosingPopUp = true
        targetFirstSeenTimeMs = 0L
        dismissPopupOverlay(bridge)
        CoroutineScope(Dispatchers.Main).launch {
            delay(100L)
            dismissPopupOverlay(bridge)
            delay(250L)
            dismissPopupOverlay(bridge)
            isClosingPopUp = false
        }
    }

    private fun dispatchTapGesture(service: AccessibilityService, x: Float, y: Float, bridge: HostBridge): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return try {
                val path = Path().apply { moveTo(x, y) }
                val stroke = GestureDescription.StrokeDescription(path, 0, 50)
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                service.dispatchGesture(gesture, null, null)
            } catch (e: Exception) {
                bridge.log("FOCUS_SHIELD_TAP_ERR", "Physical gesture error: ${e.message}")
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



    private fun mountOrUpdatePopupOverlay(
        context: Context,
        bridge: HostBridge,
        appLabel: String,
        bounds: Rect
    ) {
        if (isClosingPopUp) {
            bridge.log("FOCUS_SHIELD_POPUP", "Suppressing overlay mount: window is actively closing.")
            return
        }

        val x = bounds.left.coerceAtLeast(0)
        val y = bounds.top.coerceAtLeast(0)
        val width = bounds.width().coerceAtLeast(350)
        val height = bounds.height().coerceAtLeast(400)

        if (!isOverlayMounted) {
            if (!bridge.canDrawOverlays()) {
                bridge.log("FOCUS_SHIELD_WARN", "Cannot mount pop-up shield: Overlay permission missing!")
                return
            }

            val overlayView = buildBlockingOverlayView(context, appLabel) {
                bridge.log("FOCUS_SHIELD_POPUP", "User tapped 'Dismiss Pop-Up' on overlay. Dispatching Home and eviction.")
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(homeIntent)
                dismissPopupOverlay(bridge)
            }

            val shown = bridge.showOverlay(
                tag = POPUP_OVERLAY_TAG,
                view = overlayView,
                width = width,
                height = height,
                gravity = Gravity.TOP or Gravity.START,
                x = x,
                y = y,
                focusable = false,
                touchable = true
            )

            if (shown) {
                isOverlayMounted = true
                lastOverlayBounds.set(bounds)
                bridge.log("FOCUS_SHIELD_POPUP", "Mounted precision shield on [$appLabel] covering full window: [x=$x, y=$y, ${width}x${height}]")
            }
        } else {
            if (lastOverlayBounds != bounds) {
                lastOverlayBounds.set(bounds)
                bridge.updateOverlay(POPUP_OVERLAY_TAG, x, y, width, height)
            }
        }
    }

    private fun dismissPopupOverlay(bridge: HostBridge) {
        if (isOverlayMounted) {
            bridge.dismissOverlay(POPUP_OVERLAY_TAG)
            isOverlayMounted = false
            lastOverlayBounds.setEmpty()
            bridge.log("FOCUS_SHIELD_POPUP", "Precision pop-up shield dismissed.")
        }
    }

    private fun buildBlockingOverlayView(
        context: Context,
        appLabel: String,
        onCloseClicked: () -> Unit
    ): View {
        val density = context.resources.displayMetrics.density
        return FrameLayout(context).apply {
            setBackgroundColor(android.graphics.Color.parseColor("#EE0D1117"))
            isClickable = true
            isFocusable = false

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(
                    (20 * density).toInt(),
                    (20 * density).toInt(),
                    (20 * density).toInt(),
                    (20 * density).toInt()
                )

                val iconView = TextView(context).apply {
                    text = "🔒"
                    textSize = 34f
                    gravity = Gravity.CENTER
                }
                addView(iconView)

                val titleView = TextView(context).apply {
                    text = "Focus Lock Active"
                    textSize = 17f
                    setTextColor(android.graphics.Color.WHITE)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(0, (8 * density).toInt(), 0, (4 * density).toInt())
                }
                addView(titleView)

                val descView = TextView(context).apply {
                    text = "$appLabel is locked in pop-up view."
                    textSize = 12f
                    setTextColor(android.graphics.Color.parseColor("#8B949E"))
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, (18 * density).toInt())
                }
                addView(descView)

                val closeBtn = Button(context).apply {
                    text = "Dismiss Pop-Up"
                    setTextColor(android.graphics.Color.WHITE)
                    setBackgroundColor(android.graphics.Color.parseColor("#DA3633"))
                    setOnClickListener {
                        onCloseClicked()
                    }
                }
                addView(closeBtn)
            }

            addView(
                container,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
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

    private fun getForegroundApp(context: Context): String? {
        try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return lastKnownForegroundApp
            val now = System.currentTimeMillis()

            val beginTime = if (lastEventQueryTimeMs > 0L && (now - lastEventQueryTimeMs) < 60_000L) {
                (lastEventQueryTimeMs - 5000L).coerceAtLeast(now - 15 * 60 * 1000L)
            } else {
                now - 15 * 60 * 1000L
            }

            val events = usm.queryEvents(beginTime, now)
            lastEventQueryTimeMs = now

            val event = UsageEvents.Event()
            var latestPackage: String? = null
            var latestClass: String? = null
            var latestTimestamp = 0L

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    if (event.timeStamp >= latestTimestamp) {
                        latestTimestamp = event.timeStamp
                        latestPackage = event.packageName
                        latestClass = event.className
                    }
                }
            }

            if (latestPackage != null) {
                lastKnownForegroundApp = latestPackage
                lastKnownForegroundClass = latestClass ?: ""
            }
            return lastKnownForegroundApp
        } catch (_: Exception) {
            return lastKnownForegroundApp
        }
    }

    private fun checkAndDeflectForeground(
        context: Context,
        bridge: HostBridge,
        isPanicActive: Boolean,
        isNightSchedule: Boolean
    ) {
        if (isOverlayMounted || isClosingPopUp) {
            return
        }

        val fgPkg = getForegroundApp(context) ?: return
        if (fgPkg == context.packageName || fgPkg == "com.omni.hub") return

        val accurateTime = NetworkClockGuard.getAccurateTimeMs()
        val isA11yActive = AccessibilityDispatcher.isServiceActive(context)
        val isEmergencyActive = isEmergencyWindowActive(accurateTime)
        val customPkgs = customLockedApps.map { it.packageName }.toSet()
        val allowBrowsers = isFreedomActiveNow(bridge)
        val isBrowser = !allowBrowsers && KNOWN_BROWSER_PACKAGES.contains(fgPkg)
        val isCurfewApp = !isEmergencyActive && (CURFEW_APP_PACKAGES.contains(fgPkg) || MovieBoxDetector.isMovieBox(context, fgPkg))
        val isCustomBlocked = !isEmergencyActive && customPkgs.contains(fgPkg)
        val isSettings = isBlockedSettingsOrA11y(fgPkg, lastKnownForegroundClass, isA11yActive, isEmergencyActive)
        val isTelegram = !isEmergencyActive && TelegramDetector.isTelegram(context, fgPkg)
        val isNativeSocial = !isEmergencyActive && NativeDistractionDetector.isBlockedNativeApp(context, fgPkg)
        val isNewApp = !isEmergencyActive && NewAppGuard.isNewQuarantinedApp(context, fgPkg, bridge) { savePersistedState(bridge) }

        val isTargetBlocked = isBrowser || isCurfewApp || isCustomBlocked || isSettings || isTelegram || isNativeSocial || isNewApp

        if (fgPkg != lastTracedFgPkg) {
            lastTracedFgPkg = fgPkg
            bridge.log(
                "FOCUS_SHIELD_TRACE",
                "UsageStats fgPkg='$fgPkg' blocked=$isTargetBlocked panic=$isPanicActive night=$isNightSchedule"
            )
        }

        if (isTargetBlocked) {
            val appLabel = try {
                val appInfo = context.packageManager.getApplicationInfo(fgPkg, 0)
                context.packageManager.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                fgPkg
            }

            val reason = when {
                isSettings -> "Settings & Accessibility are locked to prevent tampering."
                isTelegram -> "Telegram is locked."
                isNativeSocial -> "Native social/chat apps are locked during curfew & Freedom Mode."
                isNewApp -> "Newly downloaded apps are locked until curfew resets."
                isPanicActive -> "Focus Lock active! Browsers and blacklist trapped."
                isNightSchedule -> "Night Guard active (10:00 PM – 6:00 AM). Sleep mode engaged."
                else -> "App is blacklisted."
            }

            bridge.log("FOCUS_SHIELD", "Deflecting full-screen blocked app [$appLabel] ($fgPkg) to Home!")

            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(homeIntent)
            bridge.vibrate(200L)
            bridge.showToast("Focus Shield: $appLabel is locked. $reason")
        }
    }

    private fun checkImmediateEviction(context: Context, bridge: HostBridge) {
        try {
            syncDiskState(context, bridge)
            val accurateTime = NetworkClockGuard.getAccurateTimeMs()
            val isPanic = manualLockUntilMs > accurateTime
            val cal = Calendar.getInstance().apply { timeInMillis = accurateTime }
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val isNight = hour >= 22 || hour < 6
            NewAppGuard.syncWindowAsync(context, bridge, accurateTime, isPanic, isNight) {
                savePersistedState(bridge)
            }
            if (isPanic || isNight) {
                checkAndDeflectForeground(context, bridge, isPanic, isNight)
            }
        } catch (_: Exception) {}
    }

    private fun ensureMonitoringRunning(context: Context, bridge: HostBridge) {
        synchronized(sentinelLock) {
            if (screenReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent?) {
                        when (intent?.action) {
                            Intent.ACTION_SCREEN_OFF -> {
                                lastEventQueryTimeMs = 0L
                                dismissPopupOverlay(bridge)
                                if (isWakeLockHeld) {
                                    bridge.releaseWakeLock()
                                    isWakeLockHeld = false
                                }
                            }
                            Intent.ACTION_SCREEN_ON,
                            Intent.ACTION_USER_PRESENT -> {
                                lastEventQueryTimeMs = 0L
                                if (!isWakeLockHeld) {
                                    bridge.acquireWakeLock("FocusShieldSentinel")
                                    isWakeLockHeld = true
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
            if (packageReceiver == null) {
                val pkgReceiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent?) {
                        if (intent?.action == Intent.ACTION_PACKAGE_ADDED) {
                            val isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                            val pkg = intent.data?.schemeSpecificPart ?: ""
                            if (pkg.isNotEmpty() && !isReplacing) {
                                val accurateTime = NetworkClockGuard.getAccurateTimeMs()
                                val isPanic = manualLockUntilMs > accurateTime
                                val cal = Calendar.getInstance().apply { timeInMillis = accurateTime }
                                val hour = cal.get(Calendar.HOUR_OF_DAY)
                                val isNight = hour >= 22 || hour < 6
                                if (isPanic || isNight) {
                                    NewAppGuard.onPackageAdded(ctx, bridge, pkg, isPanic, isNight, accurateTime) {
                                        savePersistedState(bridge)
                                    }
                                }
                            }
                        }
                    }
                }
                val pkgFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
                    addDataScheme("package")
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.applicationContext.registerReceiver(pkgReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
                    } else {
                        context.applicationContext.registerReceiver(pkgReceiver, pkgFilter)
                    }
                    packageReceiver = pkgReceiver
                } catch (_: Exception) {}
            }

            if (globalMonitorJob?.isActive == true) return
            isRunning = true

            globalMonitorJob = CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                NetworkClockGuard.syncNetworkTime(bridge)
                var lastClockSyncTime = 0L
                var lastDiskSyncTimeMs = 0L

                while (isActive) {
                    try {
                        delay(350L)

                        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                        val isInteractive = pm?.isInteractive ?: true
                        val isLocked = km?.isKeyguardLocked ?: false

                        if (!isInteractive || isLocked) {
                            if (isWakeLockHeld) {
                                bridge.releaseWakeLock()
                                isWakeLockHeld = false
                            }
                            continue
                        } else {
                            if (!isWakeLockHeld) {
                                bridge.acquireWakeLock("FocusShieldSentinel")
                                isWakeLockHeld = true
                            }
                        }

                        val nowRealtime = SystemClock.elapsedRealtime()
                        if (nowRealtime - lastClockSyncTime > 15 * 60 * 1000L) {
                            lastClockSyncTime = nowRealtime
                            NetworkClockGuard.syncNetworkTime(bridge)
                        }

                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastDiskSyncTimeMs >= 1500L) {
                            lastDiskSyncTimeMs = nowMs
                            syncDiskState(context, bridge)
                        }

                        val accurateTime = NetworkClockGuard.getAccurateTimeMs()
                        val isPanicActive = manualLockUntilMs > accurateTime

                        val cal = Calendar.getInstance().apply { timeInMillis = accurateTime }
                        val hour = cal.get(Calendar.HOUR_OF_DAY)
                        val isNightSchedule = hour >= 22 || hour < 6

                        val isEnforcing = isPanicActive || isNightSchedule
                        val isA11yNow = AccessibilityDispatcher.isServiceActive(context)
                        enforceVpnPolicies(context, bridge, isEnforcing, isA11yNow)
                        NewAppGuard.syncWindow(context, bridge, accurateTime, isPanicActive, isNightSchedule) {
                            savePersistedState(bridge)
                        }

                        if (isOverlayMounted && (!isEnforcing || !AccessibilityDispatcher.isServiceActive(context))) {
                            dismissPopupOverlay(bridge)
                        }

                        if (isEnforcing) {
                            checkAndDeflectForeground(context, bridge, isPanicActive, isNightSchedule)
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        bridge.log("FOCUS_SHIELD_ERR", "Sentinel loop auto-recovered: ${t.message}")
                        delay(1000L)
                    }
                }
            }
        }
    }

    private fun syncDiskState(context: Context, bridge: HostBridge?) {
        try {
            var maxDiskLock = 0L
            var maxEmergUntil = 0L
            var maxCooldownUntil = 0L

            fun inspectFocusJson(json: JSONObject) {
                maxDiskLock = maxOf(maxDiskLock, json.optLong("manual_lock_until_ms", 0L))
                maxEmergUntil = maxOf(maxEmergUntil, json.optLong("emergency_window_until_ms", 0L))
                maxCooldownUntil = maxOf(maxCooldownUntil, json.optLong("emergency_cooldown_until_ms", 0L))
                if (json.has("freedom_mode")) {
                    freedomModeEnabled = json.optBoolean("freedom_mode", freedomModeEnabled)
                }
            }

            if (bridge != null) {
                val bytes = bridge.readFile("config/focus_shield_state.json")
                if (bytes != null && bytes.isNotEmpty()) {
                    inspectFocusJson(JSONObject(String(bytes, Charsets.UTF_8)))
                }
            }

            val focusCandidateFiles = listOf(
                java.io.File(context.getDir("plugins_data", Context.MODE_PRIVATE), "focus_shield/config/focus_shield_state.json"),
                java.io.File(context.getDir("plugins_data", Context.MODE_PRIVATE), "focus_shield/focus_shield_state.json")
            )
            for (f in focusCandidateFiles) {
                if (f.exists()) {
                    inspectFocusJson(JSONObject(f.readText(Charsets.UTF_8)))
                }
            }

            val scrollLockFile = java.io.File(context.getDir("plugins_data", Context.MODE_PRIVATE), "scroll_lock/scroll_lock_state.json")
            if (scrollLockFile.exists()) {
                val diskLock = JSONObject(scrollLockFile.readText(Charsets.UTF_8)).optLong("manual_lock_until_ms", 0L)
                maxDiskLock = maxOf(maxDiskLock, diskLock)
            }

            if (maxDiskLock > manualLockUntilMs) {
                manualLockUntilMs = maxDiskLock
                bridge?.log("FOCUS_SHIELD", "🔄 Synced manualLockUntilMs from disk: $manualLockUntilMs")
            }
            if (maxEmergUntil > emergencyWindowUntilMs) {
                emergencyWindowUntilMs = maxEmergUntil
            }
            if (maxCooldownUntil > emergencyCooldownUntilMs) {
                emergencyCooldownUntilMs = maxCooldownUntil
            }
        } catch (_: Exception) {}
    }

    private fun loadPersistedState(bridge: HostBridge) {
        try {
            val bytes = bridge.readFile("config/focus_shield_state.json")
            if (bytes != null && bytes.isNotEmpty()) {
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                manualLockUntilMs = json.optLong("manual_lock_until_ms", 0L)
                val appsArr = json.optJSONArray("custom_apps") ?: JSONArray()
                val list = mutableListOf<LockedAppItem>()
                for (i in 0 until appsArr.length()) {
                    val o = appsArr.getJSONObject(i)
                    list.add(
                        LockedAppItem(
                            packageName = o.getString("pkg"),
                            appName = o.getString("name"),
                            addedAt = o.optLong("time", 0L)
                        )
                    )
                }
                customLockedApps = list
                freedomModeEnabled = json.optBoolean("freedom_mode", false)
                emergencyWindowUntilMs = json.optLong("emergency_window_until_ms", 0L)
                emergencyCooldownUntilMs = json.optLong("emergency_cooldown_until_ms", 0L)
                NewAppGuard.loadFromJson(json, NetworkClockGuard.getAccurateTimeMs())
            }
        } catch (_: Exception) {}
    }

    private fun savePersistedState(bridge: HostBridge) {
        synchronized(stateFileLock) {
            try {
                val json = JSONObject().apply {
                    put("manual_lock_until_ms", manualLockUntilMs)
                    put("freedom_mode", freedomModeEnabled)
                    put("emergency_window_until_ms", emergencyWindowUntilMs)
                    put("emergency_cooldown_until_ms", emergencyCooldownUntilMs)
                    val arr = JSONArray()
                    customLockedApps.forEach { app ->
                        arr.put(JSONObject().apply {
                            put("pkg", app.packageName)
                            put("name", app.appName)
                            put("time", app.addedAt)
                        })
                    }
                    put("custom_apps", arr)
                    NewAppGuard.writeToJson(this)
                }
                bridge.saveFile("config/focus_shield_state.json", json.toString(2).toByteArray(Charsets.UTF_8))
            } catch (_: Exception) {}
        }
    }

    @Composable
    fun FocusShieldScreen(
        context: Context,
        bridge: HostBridge,
        plugin: FocusShieldPlugin
    ) {
        var showAddAppDialog by remember { mutableStateOf(false) }
        var appToAddPending by remember { mutableStateOf<InstalledAppInfo?>(null) }
        var currentTimeMs by remember { mutableLongStateOf(NetworkClockGuard.getAccurateTimeMs()) }
        var currentManualLockUntil by remember { mutableLongStateOf(manualLockUntilMs) }
        var lockedAppsList by remember { mutableStateOf(customLockedApps) }
        var isFreedomUi by remember { mutableStateOf(freedomModeEnabled) }
        var isVpnActiveUi by remember { mutableStateOf(bridge.isVpnServiceRunning()) }
        var currentEmergencyUntil by remember { mutableLongStateOf(emergencyWindowUntilMs) }
        var currentEmergencyCooldownUntil by remember { mutableLongStateOf(emergencyCooldownUntilMs) }

        LaunchedEffect(Unit) {
            NetworkClockGuard.syncNetworkTime(bridge)
            while (true) {
                currentTimeMs = NetworkClockGuard.getAccurateTimeMs()
                currentManualLockUntil = manualLockUntilMs
                lockedAppsList = customLockedApps
                isFreedomUi = freedomModeEnabled
                isVpnActiveUi = bridge.isVpnServiceRunning()
                currentEmergencyUntil = emergencyWindowUntilMs
                currentEmergencyCooldownUntil = emergencyCooldownUntilMs
                delay(1000L)
            }
        }

        val isPanicActive = currentManualLockUntil > currentTimeMs
        val remainingMs = (currentManualLockUntil - currentTimeMs).coerceAtLeast(0L)
        val remMin = remainingMs / 60_000L
        val remSec = (remainingMs % 60_000L) / 1000L

        val cal = Calendar.getInstance().apply { timeInMillis = currentTimeMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val isNightActive = hour >= 22 || hour < 6

        val hasUsageStats = remember(currentTimeMs) {
            hasUsageStatsPermission(context)
        }
        val isA11yActive = remember(currentTimeMs) {
            AccessibilityDispatcher.isServiceActive(context)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0D1117))
                .statusBarsPadding()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🛡️", fontSize = 24.sp)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Focus Shield", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF1F6FEB).copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, Color(0xFF58A6FF).copy(alpha = 0.5f))
                            ) {
                                Text(
                                    SHIELD_BUILD_VERSION,
                                    color = Color(0xFF58A6FF),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text("UsageStats & Pop-Up Hunter", color = Color(0xFF8B949E), fontSize = 11.sp)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF30363D))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isA11yActive) Color(0xFF3FB950) else Color(0xFFDA3633))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isA11yActive) "Pop-Up Sentry Armed" else "A11y Disabled",
                            color = Color(0xFFC9D1D9),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (!hasUsageStats) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF4C1C1C)),
                    border = BorderStroke(1.dp, Color(0xFFF85149)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Usage Access Required", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Grant Usage Access so Focus Shield can detect and deflect browsers.", color = Color(0xFFE8EAED), fontSize = 11.sp)
                        }
                        Button(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF85149)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Grant", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (!isA11yActive) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF381A4C)),
                    border = BorderStroke(1.dp, Color(0xFFBC8CFF)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Accessibility Needed for Pop-ups", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Enable Omni Accessibility Service to kill floating & freeform pop-up browser loopholes.", color = Color(0xFFE8EAED), fontSize = 11.sp)
                        }
                        Button(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8957E5)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Enable", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Big Panic Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isPanicActive) Color(0xFF3D1616) else Color(0xFF161B22)
                ),
                border = BorderStroke(
                    1.5.dp,
                    if (isPanicActive) Color(0xFFF85149) else Color(0xFF1F6FEB)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                if (isPanicActive) "🔒 1-Hour Lockout Active" else "Instant Emergency Shield",
                                color = if (isPanicActive) Color(0xFFF85149) else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                if (isPanicActive) "Irreversible: No early cancel" else "Locks external browsers, pop-ups, and blacklist immediately",
                                color = Color(0xFF8B949E),
                                fontSize = 11.sp
                            )
                        }

                        if (isPanicActive) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFF85149).copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, Color(0xFFF85149))
                            ) {
                                Text(
                                    String.format(Locale.US, "%02d:%02d", remMin, remSec),
                                    color = Color(0xFFF85149),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Button(
                        onClick = {
                            if (!isPanicActive) {
                                val accurateNow = NetworkClockGuard.getAccurateTimeMs()
                                val newUntil = accurateNow + 3600_000L
                                manualLockUntilMs = newUntil
                                currentManualLockUntil = newUntil
                                NewAppGuard.syncWindowAsync(context, bridge, accurateNow, true, isNightActive) {
                                    plugin.savePersistedState(bridge)
                                }
                                plugin.savePersistedState(bridge)
                                plugin.checkImmediateEviction(context, bridge)
                                bridge.vibrate(200L)
                                plugin.syncVpnIpcState(
                                    context = context,
                                    bridge = bridge,
                                    forcedActive = !isA11yActive,
                                    isEnforcing = true,
                                    isEmergencyActive = plugin.isEmergencyWindowActive(accurateNow),
                                    forceNotifyVpn = true
                                )
                                bridge.showToast("🔒 1-Hour Lockout Engaged! Pop-ups & browsers locked.")
                            } else {
                                bridge.showToast("⛔ Lockout is irreversible! Wait for timer.")
                                bridge.vibrate(60L)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPanicActive) Color(0xFF21262D) else Color(0xFF1F6FEB)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text(
                            if (isPanicActive) "⛔ Locked (Active for ${remMin}m ${remSec}s)" else "🛡️ Lock All Browsers for 1 Hour",
                            color = if (isPanicActive) Color(0xFFF85149) else Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Night Guard Card
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
                border = BorderStroke(1.dp, Color(0xFF30363D)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Text("🌙", fontSize = 22.sp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Night Guard (10:00 PM – 6:00 AM)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            val newAppCount = NewAppGuard.quarantinedNewApps.size
                            val subText = when {
                                (isPanicActive || isNightActive) && newAppCount > 0 ->
                                    "New-App Guard active • $newAppCount new app(s) jailed until reset"
                                isPanicActive || isNightActive ->
                                    "New-App Guard active • Blocks new downloads until reset"
                                else ->
                                    "Automatic sleep protection + New-App Guard"
                            }
                            Text(
                                subText,
                                color = if (newAppCount > 0 && (isPanicActive || isNightActive)) Color(0xFFF85149) else Color(0xFF8B949E),
                                fontSize = 10.sp
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isNightActive) Color(0xFF3FB950).copy(alpha = 0.2f) else Color(0xFF21262D)
                    ) {
                        Text(
                            if (isNightActive) "ACTIVE NOW" else "ARMED",
                            color = if (isNightActive) Color(0xFF3FB950) else Color(0xFF8B949E),
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            // Freedom Mode (VPN-Backed Browser Mode) Card
            val isForcedVpnUi = (isPanicActive || isNightActive) && !isA11yActive
            val isFreedomLinked = isFreedomUi && isVpnActiveUi
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isForcedVpnUi -> Color(0xFF2B1C12)
                        isFreedomLinked -> Color(0xFF13261F)
                        else -> Color(0xFF161B22)
                    }
                ),
                border = BorderStroke(
                    1.dp,
                    when {
                        isForcedVpnUi -> Color(0xFFFF6D00)
                        isFreedomLinked -> Color(0xFF3FB950)
                        isFreedomUi -> Color(0xFFD29922)
                        else -> Color(0xFF30363D)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Text(if (isForcedVpnUi) "🔒" else "🕊️", fontSize = 20.sp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Freedom Mode", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = when {
                                        isForcedVpnUi -> Color(0xFFFF6D00).copy(alpha = 0.25f)
                                        isFreedomLinked -> Color(0xFF3FB950).copy(alpha = 0.2f)
                                        isFreedomUi -> Color(0xFFD29922).copy(alpha = 0.2f)
                                        else -> Color(0xFF21262D)
                                    }
                                ) {
                                    Text(
                                        when {
                                            isForcedVpnUi -> "FORCED VPN"
                                            isFreedomLinked -> "VPN LINKED"
                                            isFreedomUi -> "CONNECTING VPN"
                                            else -> "OFF"
                                        },
                                        color = when {
                                            isForcedVpnUi -> Color(0xFFFFAB40)
                                            isFreedomLinked -> Color(0xFF3FB950)
                                            isFreedomUi -> Color(0xFFD29922)
                                            else -> Color(0xFF8B949E)
                                        },
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                when {
                                    isForcedVpnUi -> "Accessibility off — VPN forced ON & locked until Accessibility is enabled"
                                    isFreedomLinked -> "Browsers allowed via Omni VPN • Native social/chat apps locked"
                                    isFreedomUi -> "Waiting for Omni VPN • Browsers locked until VPN is active"
                                    else -> "Auto-starts Omni VPN to allow browsers while blocking native apps"
                                },
                                color = if (isForcedVpnUi) Color(0xFFFFAB40) else Color(0xFF8B949E),
                                fontSize = 10.sp
                            )
                        }
                    }

                    Switch(
                        checked = if (isForcedVpnUi) true else isFreedomUi,
                        enabled = !isForcedVpnUi,
                        onCheckedChange = { enabled ->
                            plugin.setFreedomMode(context, bridge, enabled)
                            isFreedomUi = freedomModeEnabled
                            isVpnActiveUi = bridge.isVpnServiceRunning()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = if (isForcedVpnUi) Color(0xFFFF6D00) else Color(0xFF3FB950)
                        )
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 1-Minute Emergency Window Card (30-Minute Cooldown)
            val isEmergActiveUi = currentEmergencyUntil > currentTimeMs
            val isEmergCooldownUi = !isEmergActiveUi && currentEmergencyCooldownUntil > currentTimeMs
            val emergRemSec = ((currentEmergencyUntil - currentTimeMs).coerceAtLeast(0L)) / 1000L
            val cdRemMs = (currentEmergencyCooldownUntil - currentTimeMs).coerceAtLeast(0L)
            val cdMin = cdRemMs / 60_000L
            val cdSec = (cdRemMs % 60_000L) / 1000L

            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isEmergActiveUi) Color(0xFF13261F) else Color(0xFF161B22)
                ),
                border = BorderStroke(
                    1.dp,
                    when {
                        isEmergActiveUi -> Color(0xFF3FB950)
                        isEmergCooldownUi -> Color(0xFF484F58)
                        else -> Color(0xFF58A6FF).copy(alpha = 0.55f)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Text("⏱️", fontSize = 20.sp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                when {
                                    isEmergActiveUi -> "Emergency Window Active (${emergRemSec}s)"
                                    isEmergCooldownUi -> "Emergency Window Cooldown"
                                    else -> "1-Min Emergency Window"
                                },
                                color = if (isEmergActiveUi) Color(0xFF3FB950) else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                when {
                                    isEmergActiveUi -> "Native apps, Accessibility & new apps open • Main Settings still locked"
                                    isEmergCooldownUi -> String.format(Locale.US, "Available again in %02dm %02ds", cdMin, cdSec)
                                    else -> "Unlocks native apps, Accessibility & new apps for 1m (30m cooldown)"
                                },
                                color = if (isEmergActiveUi) Color(0xFF81C995) else Color(0xFF8B949E),
                                fontSize = 10.sp
                            )
                        }
                    }

                    Button(
                        onClick = {
                            plugin.triggerEmergencyWindow(context, bridge)
                            currentEmergencyUntil = emergencyWindowUntilMs
                            currentEmergencyCooldownUntil = emergencyCooldownUntilMs
                        },
                        enabled = (isPanicActive || isNightActive) && !isEmergActiveUi && !isEmergCooldownUi,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isEmergActiveUi) Color(0xFF238636) else Color(0xFF1F6FEB),
                            disabledContainerColor = Color(0xFF21262D)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            when {
                                isEmergActiveUi -> "${emergRemSec}s"
                                isEmergCooldownUi -> "${cdMin}m"
                                else -> "Use 1m"
                            },
                            color = if ((isPanicActive || isNightActive) && !isEmergCooldownUi) Color.White else Color(0xFF8B949E),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Permanent Blacklist Section
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Permanent Blacklist (${lockedAppsList.size})", color = Color(0xFFC9D1D9), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Apps trapped forever in lockouts", color = Color(0xFF8B949E), fontSize = 10.sp)
                }

                Button(
                    onClick = { showAddAppDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF238636)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add App", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(8.dp))

            if (lockedAppsList.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("🔒", fontSize = 32.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("No custom apps blacklisted yet", color = Color(0xFF8B949E), fontSize = 13.sp)
                        Text("All web browsers are already auto-blocked.", color = Color(0xFF484F58), fontSize = 11.sp)
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(lockedAppsList, key = { it.packageName }) { app ->
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
                            border = BorderStroke(1.dp, Color(0xFF30363D)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.appName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(app.packageName, color = Color(0xFF8B949E), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFFF85149).copy(alpha = 0.15f),
                                    border = BorderStroke(1.dp, Color(0xFFF85149).copy(alpha = 0.4f))
                                ) {
                                    Text(
                                        "LOCKED",
                                        color = Color(0xFFF85149),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Comprehensive Installed Apps Picker Dialog
        if (showAddAppDialog) {
            val installedApps = remember {
                val pm = context.packageManager
                val appsMap = mutableMapOf<String, String>()

                val launcherIntent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
                val resolveList = pm.queryIntentActivities(launcherIntent, 0)
                for (ri in resolveList) {
                    val pkg = ri.activityInfo.packageName
                    if (pkg != context.packageName && pkg != "com.omni.hub") {
                        appsMap[pkg] = ri.loadLabel(pm).toString()
                    }
                }

                try {
                    val allApps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    for (app in allApps) {
                        val pkg = app.packageName
                        if (pkg != context.packageName && pkg != "com.omni.hub") {
                            val isUserApp = (app.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                                            (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                            if (isUserApp && !appsMap.containsKey(pkg)) {
                                val label = pm.getApplicationLabel(app).toString()
                                if (label.isNotBlank() && !label.startsWith("com.")) {
                                    appsMap[pkg] = label
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}

                appsMap.map { InstalledAppInfo(it.key, it.value) }
                    .sortedBy { it.appName.lowercase(Locale.US) }
            }

            var searchQuery by remember { mutableStateOf("") }
            val filteredApps = remember(searchQuery, installedApps) {
                if (searchQuery.isBlank()) installedApps
                else installedApps.filter {
                    it.appName.contains(searchQuery, ignoreCase = true) ||
                    it.packageName.contains(searchQuery, ignoreCase = true)
                }
            }

            AlertDialog(
                onDismissRequest = { showAddAppDialog = false },
                containerColor = Color(0xFF161B22),
                title = { Text("Select App to Blacklist", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search ${installedApps.size} installed apps...", color = Color(0xFF8B949E), fontSize = 12.sp) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF8B949E), modifier = Modifier.size(16.dp)) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text("⚠️ Caution: Added apps CANNOT be removed.", color = Color(0xFFF85149), fontSize = 10.sp, fontWeight = FontWeight.Bold)

                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(filteredApps, key = { it.packageName }) { appInfo ->
                                val isAlreadyAdded = lockedAppsList.any { it.packageName == appInfo.packageName }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isAlreadyAdded) Color(0xFF21262D) else Color.Transparent)
                                        .clickable(enabled = !isAlreadyAdded) {
                                            appToAddPending = appInfo
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(appInfo.appName, color = if (isAlreadyAdded) Color(0xFF8B949E) else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(appInfo.packageName, color = Color(0xFF484F58), fontSize = 9.sp, maxLines = 1)
                                    }

                                    if (isAlreadyAdded) {
                                        Text("Added", color = Color(0xFF8B949E), fontSize = 10.sp)
                                    } else {
                                        Text("+ Add", color = Color(0xFF58A6FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showAddAppDialog = false }) {
                        Text("Close", color = Color(0xFF8B949E))
                    }
                }
            )
        }

        // Irreversible Confirmation Prompt
        if (appToAddPending != null) {
            val pending = appToAddPending!!
            AlertDialog(
                onDismissRequest = { appToAddPending = null },
                containerColor = Color(0xFF21262D),
                title = { Text("⚠️ Lock ${pending.appName} Forever?", color = Color(0xFFF85149), fontWeight = FontWeight.Bold, fontSize = 16.sp) },
                text = {
                    Text(
                        "Once you add '${pending.appName}', there is NO undo and NO delete button. It will be permanently blocked from 10 PM to 6 AM and during any 1-hour lockout.\n\nAre you sure you want to lock it?",
                        color = Color(0xFFC9D1D9),
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val newItem = LockedAppItem(pending.packageName, pending.appName)
                            val updated = customLockedApps + newItem
                            customLockedApps = updated
                            lockedAppsList = updated
                            plugin.savePersistedState(bridge)
                            plugin.checkImmediateEviction(context, bridge)
                            bridge.vibrate(100L)
                            bridge.showToast("🔒 Permanently locked ${pending.appName}!")
                            appToAddPending = null
                            showAddAppDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDA3633))
                    ) {
                        Text("Yes, Lock Forever", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { appToAddPending = null }) {
                        Text("Cancel", color = Color(0xFF8B949E))
                    }
                }
            )
        }
    }

    companion object {
        private const val POPUP_OVERLAY_TAG = "focus_shield_popup_block"
        private const val SHIELD_BUILD_VERSION = "v2.6 • Safe Guard"
        private val sentinelLock = Any()
        private val stateFileLock = Any()
        @Volatile private var globalMonitorJob: Job? = null
        @Volatile var isRunning = false
        @Volatile var isTornDown = false
        @Volatile var manualLockUntilMs = 0L
        @Volatile var freedomModeEnabled = false
        @Volatile var freedomVpnBootDeadlineMs = 0L
        @Volatile var emergencyWindowUntilMs = 0L
        @Volatile var emergencyElapsedUntilMs = 0L
        @Volatile var emergencyCooldownUntilMs = 0L
        @Volatile var forcedVpnStartedEngine = false
        @Volatile var lastForcedVpnDispatchMs = 0L
        @Volatile var lastForcedVpnIpcState: Boolean? = null
        @Volatile var lastTelegramLockIpcState: Boolean? = null
        @Volatile var lastSyncedManualLockIpcMs: Long = -1L
        @Volatile var lastSyncedEmergencyIpcMs: Long = -1L
        @Volatile var lastSyncedNetOffsetIpcMs: Long = Long.MIN_VALUE
        @Volatile var customLockedApps = listOf<LockedAppItem>()
        @Volatile var isWakeLockHeld = false
        @Volatile var screenReceiver: BroadcastReceiver? = null
        @Volatile var packageReceiver: BroadcastReceiver? = null
        @Volatile var lastEventQueryTimeMs = 0L
        @Volatile var lastKnownForegroundApp: String? = null
        @Volatile var lastKnownForegroundClass: String = ""
        @Volatile var lastA11yWindowPkg: String = ""
        @Volatile var lastA11yWindowClass: String = ""
        @Volatile var activeContext: Context? = null
        @Volatile var activeBridge: HostBridge? = null

        @Volatile var isOverlayMounted = false
        @Volatile var isClosingPopUp = false
        @Volatile var targetFirstSeenTimeMs = 0L
        @Volatile var lastOverlayBounds = Rect()
        @Volatile var lastTargetSeenTimeMs = 0L
        @Volatile var lastSubtreeDumpTimeMs = 0L
        @Volatile var lastTapAttemptTimeMs = 0L
        @Volatile var lastFullDeflectTimeMs = 0L
        @Volatile var lastAccessibilityDiskSyncMs = 0L
        @Volatile var lastTracedA11yPkg: String? = null
        @Volatile var lastTracedFgPkg: String? = null

        val CURFEW_APP_PACKAGES = setOf(
            "com.community.moviebox"               // MovieBox (1-Hour Lockout & 10 PM - 6 AM Curfew)
        )

        val KNOWN_BROWSER_PACKAGES = setOf(
            "com.sec.android.app.sbrowser",        // Samsung Internet
            "com.sec.android.app.sbrowser.beta",   // Samsung Internet Beta
            "com.android.chrome",                  // Chrome Stable
            "com.chrome.beta",                     // Chrome Beta
            "com.chrome.dev",                      // Chrome Dev
            "com.chrome.canary",                   // Chrome Canary
            "org.mozilla.firefox",                 // Firefox
            "org.mozilla.firefox_beta",            // Firefox Beta
            "org.mozilla.focus",                   // Firefox Focus
            "org.mozilla.fenix",                   // Firefox Nightly
            "com.brave.browser",                   // Brave
            "com.brave.browser_beta",              // Brave Beta
            "com.brave.browser_nightly",           // Brave Nightly
            "com.microsoft.emmx",                  // Microsoft Edge
            "com.opera.browser",                   // Opera
            "com.opera.mini.native",               // Opera Mini
            "com.opera.touch",                     // Opera Touch
            "com.opera.gx",                        // Opera GX
            "com.duckduckgo.mobile.android",       // DuckDuckGo
            "com.kiwibrowser.browser",             // Kiwi Browser
            "com.vivaldi.browser",                 // Vivaldi
            "mark.via.gp",                         // Via Browser
            "org.torproject.torbrowser",           // Tor Browser
            "com.ucmobile.intl",                   // UC Browser
            "com.cloudmosa.puffinFree",            // Puffin
            "acr.browser.barebones",               // Lightning
            "com.mi.globalbrowser",                // Mi Browser
            "com.mi.globalbrowser.mini",           // Mint Browser
            "com.android.browser",                 // AOSP Browser
            "com.google.android.googlequicksearchbox", // Google Search App
            "com.google.android.apps.searchlite"   // Google Go
        )
    }
}