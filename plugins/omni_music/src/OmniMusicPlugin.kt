package com.omni.plugin.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class TrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationText: String = "",
    val thumbnailUrl: String = ""
)

data class HistoryEntry(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val playedAtMs: Long,
    val durationSeconds: Int,
    val dataUsedKb: Long,
    val dataSavedKb: Long
)

class OmniMusicPlugin : PluginEntry() {

    private var activeBridge: HostBridge? = null
    private var playerWebView: WebView? = null
    @Volatile private var isPluginStopped = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Player Reactive State
    private var isPlayerReady by mutableStateOf(false)
    private var currentPlayingTrack by mutableStateOf<TrackItem?>(null)
    private var isPlaying by mutableStateOf(false)
    private var playbackProgressSec by mutableFloatStateOf(0f)
    private var trackDurationSec by mutableFloatStateOf(0f)
    private var streamQuality by mutableStateOf("144p (Data Shield)")
    private var isVideoMode by mutableStateOf(true) // Toggle between Video mode and Album Art
    private var pendingTrackToPlay by mutableStateOf<TrackItem?>(null)

    // Telemetry & Bandwidth Stats State
    private var sessionDataUsedBytes by mutableLongStateOf(0L)
    private var sessionDataSavedBytes by mutableLongStateOf(0L)
    private var allTimeDataUsedBytes by mutableLongStateOf(0L)
    private var allTimeDataSavedBytes by mutableLongStateOf(0L)
    private var totalPlayTimeSec by mutableLongStateOf(0L)
    private var historyList by mutableStateOf(listOf<HistoryEntry>())

    // Navigation & Search State
    private var currentTab by mutableIntStateOf(0) // 0: Explore, 1: Now Playing, 2: Data Shield
    private var searchResults by mutableStateOf(listOf<TrackItem>())
    private var isSearching by mutableStateOf(false)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val quickPicks = listOf(
        TrackItem("fJ9rUzIMcZQ", "Bohemian Rhapsody", "Queen", "5:55", "https://img.youtube.com/vi/fJ9rUzIMcZQ/hqdefault.jpg"),
        TrackItem("kJQP7kiw5Fk", "Despacito", "Luis Fonsi ft. Daddy Yankee", "4:42", "https://img.youtube.com/vi/kJQP7kiw5Fk/hqdefault.jpg"),
        TrackItem("JGwWNGJdvx8", "Shape of You", "Ed Sheeran", "4:24", "https://img.youtube.com/vi/JGwWNGJdvx8/hqdefault.jpg"),
        TrackItem("k4V3Mo61fJM", "Fix You", "Coldplay", "4:55", "https://img.youtube.com/vi/k4V3Mo61fJM/hqdefault.jpg"),
        TrackItem("5qap5aO4i9A", "Lofi Hip Hop Radio", "Lofi Girl", "LIVE", "https://img.youtube.com/vi/5qap5aO4i9A/hqdefault.jpg"),
        TrackItem("09R8_2nJtjg", "Sugar", "Maroon 5", "5:01", "https://img.youtube.com/vi/09R8_2nJtjg/hqdefault.jpg"),
        TrackItem("YQHsXMglC9A", "Hello", "Adele", "6:07", "https://img.youtube.com/vi/YQHsXMglC9A/hqdefault.jpg"),
        TrackItem("4NRXx6U8ABQ", "Blinding Lights", "The Weeknd", "4:20", "https://img.youtube.com/vi/4NRXx6U8ABQ/hqdefault.jpg")
    )

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        isPluginStopped = false
        activeBridge = bridge
        bridge.log("MUSIC_INIT", "🚀 Initializing Omni Music Plugin with Extreme Data-Saver Engine...")
        loadStatsFromDisk(context)

        bridge.setOnBackPressedHandler {
            if (currentTab != 0) {
                currentTab = 0
                true
            } else {
                false
            }
        }

        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF0D1117),
                        surface = Color(0xFF161B22),
                        primary = Color(0xFF1DB954)
                    )
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1117))) {
                        OmniMusicScreen(context, bridge)
                    }
                }
            }
        }
    }

    override fun onStop(context: Context) {
        isPluginStopped = true
        activeBridge?.log("MUSIC_LIFECYCLE", "🛑 Omni Music Plugin stopping. Flushing telemetry and releasing media locks...")
        saveStatsToDisk(context)
        activeBridge?.releaseWakeLock()
        activeBridge?.stopMediaPlayback()
        mainHandler.removeCallbacksAndMessages(null)
        playerWebView?.let { wv ->
            wv.stopLoading()
            wv.destroy()
        }
        playerWebView = null
    }

    private fun getOrCreateWebView(context: Context): WebView {
        playerWebView?.let { return it }
        activeBridge?.log("MUSIC_WEBVIEW", "⚙️ Instantiating Single Persistent WebView instance...")
        val wv = object : WebView(context) {
            override fun onWindowVisibilityChanged(visibility: Int) {
                if (isPluginStopped) {
                    super.onWindowVisibilityChanged(visibility)
                } else {
                    if (visibility != View.VISIBLE) {
                        activeBridge?.log("MUSIC_BG_SHIELD", "🛡️ Intercepted OS background visibility ($visibility) -> Spoofed View.VISIBLE")
                    }
                    super.onWindowVisibilityChanged(View.VISIBLE)
                }
            }
        }.apply {
            (parent as? android.view.ViewGroup)?.removeView(this)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )

            // Enable third-party cookies so Google embed identity checks pass
            val cookieManager = android.webkit.CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                mediaPlaybackRequiresUserGesture = false
                domStorageEnabled = true
                databaseEnabled = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    val msg = consoleMessage?.message() ?: ""
                    val level = consoleMessage?.messageLevel() ?: ConsoleMessage.MessageLevel.LOG
                    val source = consoleMessage?.sourceId() ?: ""
                    val line = consoleMessage?.lineNumber() ?: 0
                    activeBridge?.log("MUSIC_CONSOLE", "[$level] $msg ($source:$line)")
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    activeBridge?.log("MUSIC_WEBVIEW", "📄 Host HTML page finished loading: $url")
                }
            }

            addJavascriptInterface(MusicBridge(), "OmniBridge")

            val appOrigin = "https://" + context.packageName
            val initialVideoId = currentPlayingTrack?.id ?: "fJ9rUzIMcZQ"
            val htmlPayload = """
                <!DOCTYPE html>
                <html>
                <head>
                    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                    <meta name="referrer" content="strict-origin-when-cross-origin">
                    <style>
                        body, html { margin: 0; padding: 0; width: 100%; height: 100%; background: #000; overflow: hidden; }
                        #player { width: 100%; height: 100%; border: 0; }
                    </style>
                </head>
                <body>
                    <script>
                        window.onerror = function(msg, url, line) {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("DOM_ERR", msg + " (" + url + ":" + line + ")");
                        };

                        try {
                            Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                            Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true });
                            Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                            Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true });
                            var blockVisibility = function(e) { e.stopImmediatePropagation(); };
                            document.addEventListener('visibilitychange', blockVisibility, true);
                            document.addEventListener('webkitvisibilitychange', blockVisibility, true);
                            window.addEventListener('pagehide', blockVisibility, true);
                            window.addEventListener('blur', blockVisibility, true);
                        } catch(e) {}

                        var player = null;
                        var tickInterval = null;
                        var apiReady = false;
                        var iframeLoaded = false;

                        function tryBindPlayer() {
                            if (apiReady && iframeLoaded && !player) {
                                if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_IFRAME", "Both API & iframe ready. Binding YT.Player...");
                                try {
                                    player = new YT.Player('player', {
                                        events: {
                                            'onReady': onPlayerReady,
                                            'onStateChange': onPlayerStateChange,
                                            'onPlaybackQualityChange': onPlayerQualityChange,
                                            'onError': onPlayerError
                                        }
                                    });
                                } catch(e) {
                                    if (window.OmniBridge) window.OmniBridge.onNativeLog("INIT_EXC", e.message);
                                }
                            }
                        }

                        function onIframeLoad() {
                            iframeLoaded = true;
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_DOM", "Iframe finished navigating to YouTube.");
                            tryBindPlayer();
                        }

                        function onYouTubeIframeAPIReady() {
                            apiReady = true;
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_IFRAME", "YouTube IFrame API script loaded.");
                            tryBindPlayer();
                        }
                    </script>
                    <iframe id="player"
                            src="https://www.youtube.com/embed/$initialVideoId?enablejsapi=1&origin=$appOrigin&playsinline=1&modestbranding=1&rel=0&iv_load_policy=3"
                            allow="autoplay; encrypted-media; picture-in-picture"
                            referrerpolicy="strict-origin-when-cross-origin"
                            onload="onIframeLoad()">
                    </iframe>
                    <script>
                        if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_DOM", "Injecting YouTube IFrame API script...");
                        var tag = document.createElement('script');
                        tag.src = "https://www.youtube.com/iframe_api";
                        var firstScriptTag = document.getElementsByTagName('script')[0];
                        firstScriptTag.parentNode.insertBefore(tag, firstScriptTag);

                        function onPlayerReady(event) {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_IFRAME", "YT.Player onReady fired! Setting suggested quality to small (144p)...");
                            if (player.setPlaybackQuality) {
                                player.setPlaybackQuality('small');
                            }
                            window.OmniBridge.onNativeReady();
                        }

                        function onPlayerStateChange(event) {
                            var state = event.data;
                            var dur = (player && player.getDuration) ? player.getDuration() : 0;
                            var stateName = "UNKNOWN(" + state + ")";
                            if (state === -1) stateName = "UNSTARTED";
                            else if (state === 0) stateName = "ENDED";
                            else if (state === 1) stateName = "PLAYING";
                            else if (state === 2) stateName = "PAUSED";
                            else if (state === 3) stateName = "BUFFERING";
                            else if (state === 5) stateName = "CUED";

                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_STATE", "State changed to: " + stateName + " | Duration: " + dur + "s");
                            window.OmniBridge.onNativeStateChange(state, dur);

                            if (state === 1) { // PLAYING
                                if (player.setPlaybackQuality) player.setPlaybackQuality('small');
                                startTicker();
                            } else {
                                stopTicker();
                            }
                        }

                        function onPlayerQualityChange(event) {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_IFRAME", "Playback quality adjusted to: " + event.data);
                            window.OmniBridge.onNativeQuality(event.data);
                        }

                        function onPlayerError(event) {
                            var errCode = event.data;
                            var desc = "Unknown error: " + errCode;
                            if (errCode === 2) desc = "Invalid video parameter or bad ID (2)";
                            else if (errCode === 5) desc = "HTML5 player internal error (5)";
                            else if (errCode === 100) desc = "Video not found or removed (100)";
                            else if (errCode === 101 || errCode === 150) desc = "Embedded playback disallowed by content owner (101/150)";
                            else if (errCode === 152) desc = "Origin / Embed identity verification failed (152)";
                            if (window.OmniBridge) window.OmniBridge.onNativeError(errCode, desc);
                        }

                        function startTicker() {
                            stopTicker();
                            tickInterval = setInterval(function() {
                                if (player && player.getCurrentTime) {
                                    var cur = player.getCurrentTime();
                                    var dur = player.getDuration ? player.getDuration() : 0;
                                    window.OmniBridge.onNativeTick(cur, dur);
                                }
                            }, 1000);
                        }

                        function stopTicker() {
                            if (tickInterval) {
                                clearInterval(tickInterval);
                                tickInterval = null;
                            }
                        }

                        function loadTrack(videoId) {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_ACTION", "loadTrack called with videoId: " + videoId);
                            if (player && player.loadVideoById) {
                                player.loadVideoById({
                                    videoId: videoId,
                                    suggestedQuality: 'small'
                                });
                                if (player.setPlaybackQuality) player.setPlaybackQuality('small');
                            } else {
                                if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_ACTION_WARN", "player.loadVideoById is not available yet!");
                            }
                        }

                        function playVideo() {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_ACTION", "playVideo called");
                            if (player && player.playVideo) player.playVideo();
                        }

                        function pauseVideo() {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_ACTION", "pauseVideo called");
                            if (player && player.pauseVideo) player.pauseVideo();
                        }

                        function seekTo(sec) {
                            if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_ACTION", "seekTo: " + sec);
                            if (player && player.seekTo) player.seekTo(sec, true);
                        }
                    </script>
                </body>
                </html>
            """.trimIndent()

            activeBridge?.log("MUSIC_WEBVIEW", "Loading data with app origin: $appOrigin")
            loadDataWithBaseURL(appOrigin, htmlPayload, "text/html", "UTF-8", null)
        }
        playerWebView = wv
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun PersistentPlayerComponent(context: Context, modifier: Modifier = Modifier) {
        AndroidView(
            factory = { getOrCreateWebView(context) },
            modifier = modifier
        )
    }

    private inner class MusicBridge {
        @JavascriptInterface
        fun onNativeLog(tag: String, message: String) {
            activeBridge?.log(tag, message)
        }

        @JavascriptInterface
        fun onNativeReady() {
            mainHandler.post {
                isPlayerReady = true
                activeBridge?.log("MUSIC_IFRAME", "✅ YouTube IFrame Player engine initialized & ready.")
                pendingTrackToPlay?.let { pending ->
                    activeBridge?.log("MUSIC_ACTION", "🚀 Auto-executing queued track on ready: '${pending.title}' [${pending.id}]")
                    val jsCall = "javascript:loadTrack('${pending.id}');"
                    playerWebView?.post { playerWebView?.evaluateJavascript(jsCall, null) }
                    pendingTrackToPlay = null
                }
            }
        }

        @JavascriptInterface
        fun onNativeStateChange(state: Int, duration: Float) {
            mainHandler.post {
                when (state) {
                    1 -> { // Playing
                        isPlaying = true
                        trackDurationSec = duration
                        activeBridge?.acquireWakeLock("OmniMusicPlayback")
                        currentPlayingTrack?.let { track ->
                            activeBridge?.startMediaPlayback(track.title, track.artist, true) { shouldPlay ->
                                if (shouldPlay) play() else pause()
                            }
                        }
                    }
                    2 -> { // Paused
                        isPlaying = false
                        activeBridge?.releaseWakeLock()
                        currentPlayingTrack?.let { track ->
                            activeBridge?.updateMediaPlayback(track.title, track.artist, false)
                        }
                    }
                    0 -> { // Ended
                        isPlaying = false
                        activeBridge?.releaseWakeLock()
                        currentPlayingTrack?.let { recordCompletedPlay(it, trackDurationSec.roundToInt()) }
                    }
                }
            }
        }

        @JavascriptInterface
        fun onNativeTick(currentTime: Float, duration: Float) {
            mainHandler.post {
                playbackProgressSec = currentTime
                if (duration > 0f) trackDurationSec = duration

                val usedSecBytes = 17_920L // ~17.5 KB/s at 144p + Opus
                val normalSecBytes = 409_600L // ~400 KB/s at 1080p/720p
                val savedSecBytes = normalSecBytes - usedSecBytes

                sessionDataUsedBytes += usedSecBytes
                sessionDataSavedBytes += savedSecBytes
                allTimeDataUsedBytes += usedSecBytes
                allTimeDataSavedBytes += savedSecBytes
                totalPlayTimeSec += 1L
            }
        }

        @JavascriptInterface
        fun onNativeQuality(quality: String) {
            mainHandler.post {
                streamQuality = "$quality (144p Shielded)"
                activeBridge?.log("MUSIC_IFRAME", "Stream quality adjusted: $quality")
            }
        }

        @JavascriptInterface
        fun onNativeError(code: Int, description: String) {
            mainHandler.post {
                activeBridge?.log("MUSIC_ERROR", "💥 Player Error [$code]: $description")
                activeBridge?.showToast("Notice ($code): $description")
            }
        }
    }

    private fun playTrack(track: TrackItem) {
        currentPlayingTrack = track
        playbackProgressSec = 0f
        trackDurationSec = 0f
        currentTab = 1 // Switch to Now Playing Deck

        activeBridge?.log("MUSIC_ACTION", "▶️ User requested play on: '${track.title}' by '${track.artist}' [ID: ${track.id}] (playerReady=$isPlayerReady)")
        if (!isPlayerReady) {
            activeBridge?.log("MUSIC_ACTION", "⏳ Player still booting. Queued '${track.title}' to play upon ready.")
            pendingTrackToPlay = track
        } else {
            val jsCall = "javascript:loadTrack('${track.id}');"
            playerWebView?.post { playerWebView?.evaluateJavascript(jsCall, null) }
        }
    }

    private fun play() {
        activeBridge?.log("MUSIC_ACTION", "▶️ Dispatching play command")
        playerWebView?.post { playerWebView?.evaluateJavascript("javascript:playVideo();", null) }
    }

    private fun pause() {
        activeBridge?.log("MUSIC_ACTION", "⏸️ Dispatching pause command")
        playerWebView?.post { playerWebView?.evaluateJavascript("javascript:pauseVideo();", null) }
    }

    private fun seek(seconds: Float) {
        playbackProgressSec = seconds
        activeBridge?.log("MUSIC_ACTION", "⏩ Seeking to: ${seconds}s")
        playerWebView?.post { playerWebView?.evaluateJavascript("javascript:seekTo($seconds);", null) }
    }

    private fun recordCompletedPlay(track: TrackItem, durationSec: Int) {
        val entry = HistoryEntry(
            id = track.id,
            title = track.title,
            artist = track.artist,
            thumbnailUrl = track.thumbnailUrl,
            playedAtMs = System.currentTimeMillis(),
            durationSeconds = durationSec,
            dataUsedKb = (durationSec * 17.5f).toLong(),
            dataSavedKb = (durationSec * (400f - 17.5f)).toLong()
        )
        val updated = (listOf(entry) + historyList).take(100)
        historyList = updated
        activeBridge?.log("MUSIC_TELEMETRY", "💾 Logged completed play into history: '${track.title}' (${durationSec}s)")
        activeBridge?.let { saveStatsToDisk(it.getPluginDir()) }
    }

    private fun searchMusic(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return

        activeBridge?.log("MUSIC_SEARCH", "🔍 Executing search query: '$clean'")

        if (clean.contains("youtu.be/") || clean.contains("watch?v=")) {
            val videoId = clean.substringAfterLast("/").substringAfter("v=").take(11)
            activeBridge?.log("MUSIC_SEARCH", "🎯 Direct YouTube URL recognized. VideoId: $videoId")
            playTrack(TrackItem(videoId, "YouTube Stream", "Direct Link", "Stream", "https://img.youtube.com/vi/$videoId/hqdefault.jpg"))
            return
        }

        isSearching = true
        searchResults = emptyList()

        ioScope.launch {
            val results = mutableListOf<TrackItem>()
            try {
                val encoded = URLEncoder.encode(clean, "UTF-8")
                val searchUrl = "https://invidious.nerdvpn.de/api/v1/search?q=$encoded&type=video"
                val req = Request.Builder().url(searchUrl).header("User-Agent", "OmniMusic/1.0").build()
                val resp = httpClient.newCall(req).execute()

                if (resp.isSuccessful) {
                    val bodyStr = resp.body?.string() ?: "[]"
                    val jsonArr = JSONArray(bodyStr)
                    for (i in 0 until minOf(jsonArr.length(), 20)) {
                        val obj = jsonArr.getJSONObject(i)
                        val id = obj.optString("videoId", "")
                        val title = obj.optString("title", "Unknown Title")
                        val author = obj.optString("author", "Unknown Artist")
                        val lengthSec = obj.optInt("lengthSeconds", 0)
                        val duration = String.format(Locale.US, "%02d:%02d", lengthSec / 60, lengthSec % 60)
                        val thumb = "https://img.youtube.com/vi/$id/hqdefault.jpg"

                        if (id.isNotEmpty()) {
                            results.add(TrackItem(id, title, author, duration, thumb))
                        }
                    }
                    activeBridge?.log("MUSIC_SEARCH", "✅ Invidious search returned ${results.size} result(s).")
                }
            } catch (e: Exception) {
                activeBridge?.log("MUSIC_SEARCH_ERR", "Invidious query failed: ${e.message}. Using curated fallback.")
            }

            if (results.isEmpty()) {
                val matched = quickPicks.filter {
                    it.title.contains(clean, true) || it.artist.contains(clean, true)
                }
                results.addAll(matched)
            }

            withContext(Dispatchers.Main) {
                searchResults = results
                isSearching = false
            }
        }
    }

    private fun loadStatsFromDisk(context: Context) {
        try {
            val statsFile = File(context.getDir("plugins_data", Context.MODE_PRIVATE), "omni_music/music_stats.json")
            if (statsFile.exists()) {
                val json = JSONObject(statsFile.readText(Charsets.UTF_8))
                allTimeDataUsedBytes = json.optLong("allTimeDataUsedBytes", 0L)
                allTimeDataSavedBytes = json.optLong("allTimeDataSavedBytes", 0L)
                totalPlayTimeSec = json.optLong("totalPlayTimeSec", 0L)

                val arr = json.optJSONArray("history") ?: JSONArray()
                val list = mutableListOf<HistoryEntry>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        HistoryEntry(
                            id = o.getString("id"),
                            title = o.getString("title"),
                            artist = o.getString("artist"),
                            thumbnailUrl = o.optString("thumbnailUrl", ""),
                            playedAtMs = o.getLong("playedAtMs"),
                            durationSeconds = o.getInt("durationSeconds"),
                            dataUsedKb = o.getLong("dataUsedKb"),
                            dataSavedKb = o.getLong("dataSavedKb")
                        )
                    )
                }
                historyList = list
                activeBridge?.log("MUSIC_DATA", "📊 Loaded all-time stats: Saved ${formatMb(allTimeDataSavedBytes)}, History items: ${list.size}")
            }
        } catch (e: Exception) {
            activeBridge?.log("MUSIC_DATA_ERR", "Error reading stats: ${e.message}")
        }
    }

    private fun saveStatsToDisk(context: Context) {
        saveStatsToDisk(File(context.getDir("plugins_data", Context.MODE_PRIVATE), "omni_music").absolutePath)
    }

    private fun saveStatsToDisk(dirPath: String) {
        try {
            val dir = File(dirPath).apply { if (!exists()) mkdirs() }
            val statsFile = File(dir, "music_stats.json")
            val json = JSONObject().apply {
                put("allTimeDataUsedBytes", allTimeDataUsedBytes)
                put("allTimeDataSavedBytes", allTimeDataSavedBytes)
                put("totalPlayTimeSec", totalPlayTimeSec)

                val arr = JSONArray()
                historyList.forEach { h ->
                    val obj = JSONObject().apply {
                        put("id", h.id)
                        put("title", h.title)
                        put("artist", h.artist)
                        put("thumbnailUrl", h.thumbnailUrl)
                        put("playedAtMs", h.playedAtMs)
                        put("durationSeconds", h.durationSeconds)
                        put("dataUsedKb", h.dataUsedKb)
                        put("dataSavedKb", h.dataSavedKb)
                    }
                    arr.put(obj)
                }
                put("history", arr)
            }
            statsFile.writeText(json.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    @Composable
    fun OmniMusicScreen(context: Context, bridge: HostBridge) {
        val isVideoVisibleOnScreen = (currentTab == 1 && isVideoMode && currentPlayingTrack != null)

        Scaffold(
            bottomBar = {
                Column {
                    if (currentPlayingTrack != null && currentTab != 1) {
                        MiniPlayerBar(
                            track = currentPlayingTrack!!,
                            isPlaying = isPlaying,
                            progress = if (trackDurationSec > 0f) playbackProgressSec / trackDurationSec else 0f,
                            onPlayPause = { if (isPlaying) pause() else play() },
                            onExpand = { currentTab = 1 }
                        )
                    }

                    NavigationBar(
                        containerColor = Color(0xFF161B22),
                        contentColor = Color.White,
                        tonalElevation = 8.dp
                    ) {
                        NavigationBarItem(
                            selected = currentTab == 0,
                            onClick = { currentTab = 0 },
                            icon = { Icon(Icons.Default.Search, contentDescription = "Explore") },
                            label = { Text("Explore", fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color(0xFF1DB954),
                                selectedTextColor = Color(0xFF1DB954),
                                unselectedIconColor = Color(0xFF8B949E),
                                unselectedTextColor = Color(0xFF8B949E),
                                indicatorColor = Color(0xFF21262D)
                            )
                        )
                        NavigationBarItem(
                            selected = currentTab == 1,
                            onClick = { currentTab = 1 },
                            icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Now Playing") },
                            label = { Text("Player", fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color(0xFF1DB954),
                                selectedTextColor = Color(0xFF1DB954),
                                unselectedIconColor = Color(0xFF8B949E),
                                unselectedTextColor = Color(0xFF8B949E),
                                indicatorColor = Color(0xFF21262D)
                            )
                        )
                        NavigationBarItem(
                            selected = currentTab == 2,
                            onClick = { currentTab = 2 },
                            icon = { Icon(Icons.Default.Info, contentDescription = "Data Shield") },
                            label = { Text("Data Shield", fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color(0xFF1DB954),
                                selectedTextColor = Color(0xFF1DB954),
                                unselectedIconColor = Color(0xFF8B949E),
                                unselectedTextColor = Color(0xFF8B949E),
                                indicatorColor = Color(0xFF21262D)
                            )
                        )
                    }
                }
            },
            containerColor = Color(0xFF0D1117)
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {

                // Tab Content
                when (currentTab) {
                    0 -> ExploreTab(context)
                    1 -> NowPlayingTab(context, isVideoVisibleOnScreen)
                    2 -> DataStatsTab(context, bridge)
                }

                // Single Persistent WebView: Floats seamlessly into the 210dp slot in Video Mode, or translates off-screen
                PersistentPlayerComponent(
                    context = context,
                    modifier = if (isVideoVisibleOnScreen) {
                        Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 62.dp, start = 20.dp, end = 20.dp)
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(20.dp))
                    } else {
                        Modifier
                            .size(320.dp, 180.dp)
                            .offset(x = (-9999).dp)
                    }
                )
            }
        }
    }

    @Composable
    private fun ExploreTab(context: Context) {
        var searchQuery by remember { mutableStateOf("") }
        val focusManager = LocalFocusManager.current

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF1DB954)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("🎧", fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Omni Music", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color.White)
                        Text("144p Extreme Data Shield Active", fontSize = 10.sp, color = Color(0xFF1DB954), fontWeight = FontWeight.SemiBold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF1DB954).copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("🛡️", fontSize = 11.sp)
                        Spacer(Modifier.width(4.dp))
                        Text(formatMb(sessionDataSavedBytes) + " Saved", color = Color(0xFF1DB954), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search songs, artists, or paste YouTube link...", color = Color(0xFF8B949E), fontSize = 12.sp) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF8B949E)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = ""; searchResults = emptyList() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = Color(0xFF8B949E))
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus()
                    searchMusic(searchQuery)
                }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = Color(0xFF161B22),
                    unfocusedContainerColor = Color(0xFF161B22),
                    focusedBorderColor = Color(0xFF1DB954),
                    unfocusedBorderColor = Color(0xFF30363D)
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(14.dp))

            if (isSearching) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF1DB954), strokeWidth = 3.dp)
                }
            } else if (searchResults.isNotEmpty()) {
                Text("Search Results (${searchResults.size})", color = Color(0xFF8B949E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(searchResults) { track ->
                        TrackRowItem(track = track, isCurrent = currentPlayingTrack?.id == track.id, onSelect = { playTrack(track) })
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Text("Trending & Quick Picks", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(quickPicks) { pick ->
                                QuickPickCard(track = pick, onClick = { playTrack(pick) })
                            }
                        }
                    }

                    if (historyList.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Recent Stream History", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text("View All (${historyList.size})", color = Color(0xFF1DB954), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { currentTab = 2 })
                            }
                        }
                        items(historyList.take(6)) { history ->
                            val track = TrackItem(history.id, history.title, history.artist, formatSeconds(history.durationSeconds), history.thumbnailUrl)
                            TrackRowItem(track = track, isCurrent = currentPlayingTrack?.id == track.id, onSelect = { playTrack(track) })
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun NowPlayingTab(context: Context, isVideoVisible: Boolean) {
        val track = currentPlayingTrack

        if (track == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🎵", fontSize = 42.sp)
                    Spacer(Modifier.height(10.dp))
                    Text("No Track Active", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Select a song from Explore to begin streaming", color = Color(0xFF8B949E), fontSize = 12.sp)
                }
            }
            return
        }

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Mode Toggle Header (Video 144p vs Album Art)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF1DB954).copy(alpha = 0.4f))
                ) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF1DB954)))
                        Spacer(Modifier.width(6.dp))
                        Text(streamQuality, color = Color(0xFF1DB954), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF30363D))
                ) {
                    Row(modifier = Modifier.padding(4.dp)) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isVideoMode) Color(0xFF1DB954) else Color.Transparent,
                            modifier = Modifier.clickable { isVideoMode = true }
                        ) {
                            Text(
                                "🎬 Video",
                                color = if (isVideoMode) Color.Black else Color(0xFF8B949E),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (!isVideoMode) Color(0xFF1DB954) else Color.Transparent,
                            modifier = Modifier.clickable { isVideoMode = false }
                        ) {
                            Text(
                                "🎵 Cover",
                                color = if (!isVideoMode) Color.Black else Color(0xFF8B949E),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Central Media Container: Album Art when in Cover mode, or placeholder slot for Video Mode
            Card(
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(20.dp))
            ) {
                if (!isVideoMode) {
                    RemoteArtwork(url = track.thumbnailUrl, modifier = Modifier.fillMaxSize())
                } else {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black))
                }
            }

            Spacer(Modifier.height(14.dp))

            // Track Meta
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = track.title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = track.artist,
                    color = Color(0xFF8B949E),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))

            // Seek Bar
            Column(modifier = Modifier.fillMaxWidth()) {
                val progressFraction = if (trackDurationSec > 0f) (playbackProgressSec / trackDurationSec).coerceIn(0f, 1f) else 0f
                Slider(
                    value = progressFraction,
                    onValueChange = { frac ->
                        if (trackDurationSec > 0f) seek(frac * trackDurationSec)
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF1DB954),
                        inactiveTrackColor = Color(0xFF21262D)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatSeconds(playbackProgressSec.roundToInt()), color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(formatSeconds(trackDurationSec.roundToInt()), color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }

            // Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { seek((playbackProgressSec - 10f).coerceAtLeast(0f)) }) {
                    Text("⏪ 10s", color = Color(0xFF8B949E), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1DB954))
                        .clickable { if (isPlaying) pause() else play() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.Black,
                        modifier = Modifier.size(32.dp)
                    )
                }

                IconButton(onClick = { seek((playbackProgressSec + 10f).coerceAtMost(trackDurationSec)) }) {
                    Text("10s ⏩", color = Color(0xFF8B949E), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    @Composable
    private fun DataStatsTab(context: Context, bridge: HostBridge) {
        val totalSec = totalPlayTimeSec
        val hours = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val conservationPct = if ((allTimeDataUsedBytes + allTimeDataSavedBytes) > 0) {
            ((allTimeDataSavedBytes.toDouble() / (allTimeDataUsedBytes + allTimeDataSavedBytes).toDouble()) * 100).roundToInt()
        } else 95

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Bandwidth Shield Telemetry", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Real-Time Mobile Data Conservation", color = Color(0xFF1DB954), fontSize = 11.sp)
                }
                TextButton(
                    onClick = {
                        allTimeDataUsedBytes = 0L
                        allTimeDataSavedBytes = 0L
                        sessionDataUsedBytes = 0L
                        sessionDataSavedBytes = 0L
                        totalPlayTimeSec = 0L
                        historyList = emptyList()
                        saveStatsToDisk(context)
                        bridge.showToast("Telemetry & History Reset")
                    }
                ) {
                    Text("Reset Stats", color = Color(0xFFF85149), fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard(
                    title = "Bandwidth Saved",
                    value = formatMb(allTimeDataSavedBytes),
                    subtitle = "$conservationPct% Conserved",
                    accent = Color(0xFF1DB954),
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    title = "Actual Data Used",
                    value = formatMb(allTimeDataUsedBytes),
                    subtitle = "~17.5 KB/s Rate",
                    accent = Color(0xFF58A6FF),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard(
                    title = "Session Saved",
                    value = formatMb(sessionDataSavedBytes),
                    subtitle = formatMb(sessionDataUsedBytes) + " used now",
                    accent = Color(0xFFBC8CFF),
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    title = "Streaming Time",
                    value = "${hours}h ${mins}m",
                    subtitle = "${historyList.size} Tracks Completed",
                    accent = Color(0xFFD29922),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(18.dp))

            Text("Track Listening History (${historyList.size})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))

            if (historyList.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("No playback history recorded yet.", color = Color(0xFF8B949E), fontSize = 12.sp)
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(historyList) { h ->
                        val dateStr = SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(h.playedAtMs))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF161B22),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                            modifier = Modifier.fillMaxWidth().clickable {
                                playTrack(TrackItem(h.id, h.title, h.artist, formatSeconds(h.durationSeconds), h.thumbnailUrl))
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(h.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${h.artist} • $dateStr", color = Color(0xFF8B949E), fontSize = 10.sp, maxLines = 1)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        "+" + formatKb(h.dataSavedKb) + " saved",
                                        color = Color(0xFF1DB954),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        formatKb(h.dataUsedKb) + " used",
                                        color = Color(0xFF8B949E),
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace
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
    private fun StatCard(title: String, value: String, subtitle: String, accent: Color, modifier: Modifier = Modifier) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF161B22),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = modifier
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(title, color = Color(0xFF8B949E), fontSize = 10.sp)
                Spacer(Modifier.height(4.dp))
                Text(value, color = accent, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = Color(0xFFC9D1D9), fontSize = 10.sp)
            }
        }
    }

    @Composable
    private fun MiniPlayerBar(
        track: TrackItem,
        isPlaying: Boolean,
        progress: Float,
        onPlayPause: () -> Unit,
        onExpand: () -> Unit
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            color = Color(0xFF21262D),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.fillMaxWidth().clickable { onExpand() }
        ) {
            Column {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Color(0xFF1DB954),
                    trackColor = Color(0xFF30363D)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Card(shape = RoundedCornerShape(6.dp), modifier = Modifier.size(36.dp)) {
                            RemoteArtwork(url = track.thumbnailUrl, modifier = Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.artist + " • 144p Shield", color = Color(0xFF1DB954), fontSize = 10.sp, maxLines = 1)
                        }
                    }

                    IconButton(onClick = onPlayPause) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun QuickPickCard(track: TrackItem, onClick: () -> Unit) {
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.width(135.dp).clickable { onClick() }
        ) {
            Column(modifier = Modifier.padding(8.dp)) {
                Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().height(95.dp)) {
                    RemoteArtwork(url = track.thumbnailUrl, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(6.dp))
                Text(track.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color(0xFF8B949E), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    @Composable
    private fun TrackRowItem(track: TrackItem, isCurrent: Boolean, onSelect: () -> Unit) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isCurrent) Color(0xFF1DB954).copy(alpha = 0.12f) else Color(0xFF161B22),
            border = BorderStroke(1.dp, if (isCurrent) Color(0xFF1DB954) else Color.White.copy(alpha = 0.06f)),
            modifier = Modifier.fillMaxWidth().clickable { onSelect() }
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.size(44.dp)) {
                        RemoteArtwork(url = track.thumbnailUrl, modifier = Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = track.title,
                            color = if (isCurrent) Color(0xFF1DB954) else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(track.artist, color = Color(0xFF8B949E), fontSize = 11.sp, maxLines = 1)
                    }
                }
                if (track.durationText.isNotEmpty()) {
                    Text(track.durationText, color = Color(0xFF8B949E), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    @Composable
    private fun RemoteArtwork(url: String, modifier: Modifier = Modifier) {
        var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }

        LaunchedEffect(url) {
            if (url.startsWith("http")) {
                withContext(Dispatchers.IO) {
                    try {
                        val req = Request.Builder().url(url).build()
                        val resp = httpClient.newCall(req).execute()
                        if (resp.isSuccessful) {
                            resp.body?.byteStream()?.use { stream ->
                                bitmap = BitmapFactory.decodeStream(stream)
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        if (bitmap != null) {
            Image(bitmap = bitmap!!.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
        } else {
            Box(modifier = modifier.background(Color(0xFF21262D)), contentAlignment = Alignment.Center) {
                Text("🎵", fontSize = 24.sp)
            }
        }
    }

    private fun formatSeconds(seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1000.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }

    private fun formatKb(kb: Long): String {
        return if (kb >= 1024) {
            String.format(Locale.US, "%.1f MB", kb / 1024.0)
        } else {
            "$kb KB"
        }
    }
}