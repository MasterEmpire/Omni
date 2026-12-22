package com.omni.plugin.music

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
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
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.plugin.music.engine.DiscoveryShelf
import com.omni.plugin.music.engine.MoodTile
import com.omni.plugin.music.engine.MusicDiscoveryEngine
import com.omni.plugin.music.engine.NewPipeAudioResolver
import com.omni.plugin.music.engine.ResolvedAudioStream
import com.omni.plugin.music.models.*
import com.omni.plugin.music.recorder.MusicAudioRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class OmniMusicPlugin : PluginEntry() {

    private var activeBridge: HostBridge? = null
    private var activeContext: Context? = null
    private var playerWebView: WebView? = null
    private var exoPlayer: ExoPlayer? = null
    @Volatile private var isPluginStopped = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val recorder = MusicAudioRecorder()

    // Streaming Player & Queue State
    private var isPlayerReady by mutableStateOf(false)
    private var currentPlayingTrack by mutableStateOf<TrackItem?>(null)
    private var isPlaying by mutableStateOf(false)
    private var playbackProgressSec by mutableFloatStateOf(0f)
    private var trackDurationSec by mutableFloatStateOf(0f)
    private var streamQuality by mutableStateOf("144p (Data Shield)")
    private var isVideoMode by mutableStateOf(false)
    private var pendingTrackToPlay by mutableStateOf<TrackItem?>(null)
    private var trackWasSeeked by mutableStateOf(false)
    @Volatile private var userRequestedPause = false
    @Volatile private var lastKnownGoodPosSec = 0f
    @Volatile private var recoveryAttempts = 0
    @Volatile private var lastRecoveryAtMs = 0L
    @Volatile private var isRecovering = false
    @Volatile private var lastBackgroundedAtMs = 0L
    @Volatile private var bgPauseNudgeDoneForTrack = false
    private var recoveryRunnable: Runnable? = null
    private var stallWatchdogRunnable: Runnable? = null
    private var playerHostContainer: FrameLayout? = null
    @Volatile private var isPlayerInteractive = false
    @Volatile private var currentEmbedUseNoCookie = true
    @Volatile private var hasActiveIframeLoad = false
    private var isDirectStreamActive by mutableStateOf(false)
    private var isResolvingStream by mutableStateOf(false)
    private var isIFrameFallbackActive by mutableStateOf(false)
    private var directStreamInfoLabel by mutableStateOf("")
    @Volatile private var directStreamBitrateKbps = 128
    @Volatile private var hasRetriedDirectStream = false
    private var directResolveJob: kotlinx.coroutines.Job? = null
    private var autoDownloadEnabled by mutableStateOf(false)
    private var activeDownloadTrackId by mutableStateOf<String?>(null)
    private var activeDownloadProgress by mutableFloatStateOf(0f)
    private var activeDownloadJob: kotlinx.coroutines.Job? = null
    private var autoPlayNextEnabled by mutableStateOf(true)
    private var isShuffleEnabled by mutableStateOf(false)
    private var playQueue by mutableStateOf(MusicDiscoveryEngine.allCuratedTracks)
    private var currentQueueIndex by mutableIntStateOf(0)
    private var showQueueSheet by mutableStateOf(false)

    // Favorites, Recent Searches & Autocomplete
    private var favoriteTracks by mutableStateOf(listOf<TrackItem>())
    private var favoriteIds by mutableStateOf(setOf<String>())
    private var recentSearches by mutableStateOf(listOf<String>())
    private var searchSuggestions by mutableStateOf(listOf<String>())

    // Native IFrame Fullscreen & Sleep Timer
    private var fullscreenCustomView by mutableStateOf<View?>(null)
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var sleepTimerLabel by mutableStateOf("Off")
    private var sleepTimerRemainingSec by mutableIntStateOf(0)
    private var sleepAtEndOfTrack by mutableStateOf(false)

    // Offline Vault Player State
    private var activeVaultTrack by mutableStateOf<VaultTrack?>(null)
    private var isVaultPlaying by mutableStateOf(false)
    private var vaultPositionMs by mutableLongStateOf(0L)
    private var vaultDurationMs by mutableLongStateOf(0L)
    private var isOfflineDeckActive by mutableStateOf(false)
    private var vaultTracks by mutableStateOf(listOf<VaultTrack>())
    private var vaultSavedKeys by mutableStateOf(setOf<String>())

    // App Mode & Drawer Controls
    private var appMode by mutableStateOf(AppMode.MUSIC)
    private var recordMusicModeOnly by mutableStateOf(true)
    private var openDrawerAction: (() -> Unit)? = null

    // Discovery Hub & Search State
    private var currentTab by mutableIntStateOf(0) // 0: Explore, 1: Player, 2: Vault, 3: Stats
    private var selectedGenre by mutableStateOf("All")
    private var genreTracksCache by mutableStateOf<Map<String, List<TrackItem>>>(emptyMap())
    private var isGenreLoading by mutableStateOf(false)
    private var selectedVideoCategory by mutableStateOf("All")
    private var videoFeedCache by mutableStateOf<Map<String, List<TrackItem>>>(emptyMap())
    private var isVideoFeedLoading by mutableStateOf(false)
    private var searchResults by mutableStateOf(listOf<TrackItem>())
    private var isSearching by mutableStateOf(false)
    private var searchError by mutableStateOf<String?>(null)
    private var activeSearchQuery by mutableStateOf("")

    // Telemetry & Bandwidth Stats State
    private var sessionDataUsedBytes by mutableLongStateOf(0L)
    private var sessionDataSavedBytes by mutableLongStateOf(0L)
    private var allTimeDataUsedBytes by mutableLongStateOf(0L)
    private var allTimeDataSavedBytes by mutableLongStateOf(0L)
    private var totalPlayTimeSec by mutableLongStateOf(0L)
    private var historyList by mutableStateOf(listOf<HistoryEntry>())

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        isPluginStopped = false
        activeBridge = bridge
        activeContext = context.applicationContext
        recorder.attach(context, bridge)
        bridge.log("MUSIC_INIT", "🚀 Initializing Omni Music Discovery Hub...")
        loadStatsFromDisk(context)
        ioScope.launch { NewPipeAudioResolver.warmUp() }

        bridge.setOnBackPressedHandler {
            when {
                fullscreenCustomView != null -> {
                    exitFullscreen()
                    true
                }
                showQueueSheet -> {
                    showQueueSheet = false
                    true
                }
                activeSearchQuery.isNotEmpty() || searchResults.isNotEmpty() || searchError != null -> {
                    activeSearchQuery = ""
                    searchResults = emptyList()
                    searchError = null
                    searchSuggestions = emptyList()
                    true
                }
                currentTab != 0 -> {
                    currentTab = 0
                    true
                }
                else -> false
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
                    LaunchedEffect(Unit) {
                        reloadVault(context)
                    }

                    val lifecycleOwner = context as? androidx.lifecycle.LifecycleOwner
                    DisposableEffect(lifecycleOwner) {
                        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            when (event) {
                                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                                    if (!isOfflineDeckActive && (isPlaying || isRecovering) && !userRequestedPause) {
                                        playerWebView?.onResume()
                                        playerWebView?.resumeTimers()
                                    }
                                    recorder.checkPendingReArmOnResume(context, bridge)
                                }
                                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                                    lastBackgroundedAtMs = System.currentTimeMillis()
                                    if (!isOfflineDeckActive && (isPlaying || isRecovering) && !userRequestedPause) {
                                        playerWebView?.onResume()
                                        playerWebView?.resumeTimers()
                                    }
                                }
                                else -> {}
                            }
                        }
                        lifecycleOwner?.lifecycle?.addObserver(observer)
                        onDispose {
                            lifecycleOwner?.lifecycle?.removeObserver(observer)
                        }
                    }

                    LaunchedEffect(sleepTimerRemainingSec) {
                        if (sleepTimerRemainingSec > 0) {
                            delay(1000L)
                            if (sleepTimerRemainingSec == 1) {
                                sleepTimerRemainingSec = 0
                                sleepTimerLabel = "Off"
                                triggerSleepPause()
                            } else if (sleepTimerRemainingSec > 1) {
                                sleepTimerRemainingSec -= 1
                            }
                        }
                    }

                    if (fullscreenCustomView != null) {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                            AndroidView(
                                factory = {
                                    val v = fullscreenCustomView!!
                                    (v.parent as? android.view.ViewGroup)?.removeView(v)
                                    v
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    LaunchedEffect(recorder.vaultRefreshSignal) {
                        if (recorder.vaultRefreshSignal > 0) {
                            reloadVault(context)
                        }
                    }

                    LaunchedEffect(isOfflineDeckActive, isDirectStreamActive, isVaultPlaying, isPlaying, activeVaultTrack, currentPlayingTrack) {
                        var subTicks = 0
                        while ((isOfflineDeckActive && isVaultPlaying) || (isDirectStreamActive && isPlaying)) {
                            val ep = exoPlayer
                            if (ep != null) {
                                val posMs = ep.currentPosition.coerceAtLeast(0L)
                                val durMs = ep.duration.coerceAtLeast(0L)
                                if (isOfflineDeckActive) {
                                    vaultPositionMs = posMs
                                    if (durMs > 0L) vaultDurationMs = durMs
                                } else {
                                    val posSec = posMs / 1000f
                                    playbackProgressSec = posSec
                                    if (posSec > 0f) lastKnownGoodPosSec = posSec
                                    if (durMs > 0L) {
                                        trackDurationSec = durMs / 1000f
                                        recorder.updateExpectedDuration(durMs)
                                    }
                                    subTicks++
                                    if (subTicks >= 4) {
                                        subTicks = 0
                                        val usedSecBytes = ((directStreamBitrateKbps.coerceAtLeast(48) * 1000L) / 8L)
                                        val normalSecBytes = 409_600L
                                        val savedSecBytes = (normalSecBytes - usedSecBytes).coerceAtLeast(0L)
                                        sessionDataUsedBytes += usedSecBytes
                                        sessionDataSavedBytes += savedSecBytes
                                        allTimeDataUsedBytes += usedSecBytes
                                        allTimeDataSavedBytes += savedSecBytes
                                        totalPlayTimeSec += 1L
                                    }
                                }
                            }
                            delay(250)
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1117))) {
                        OmniMusicScreen(context, bridge)
                    }
                }
            }
        }
    }

    override fun onStop(context: Context) {
        isPluginStopped = true
        exitFullscreen()
        activeBridge?.log("MUSIC_LIFECYCLE", "🛑 Omni Music stopping. Saving telemetry & disarming tape...")
        saveStatsToDisk(context)
        activeBridge?.let { recorder.disarm(it) }
        activeBridge?.releaseWakeLock()
        activeBridge?.stopMediaPlayback()
        mainHandler.removeCallbacksAndMessages(null)
        exoPlayer?.release()
        exoPlayer = null
        cancelRecoveryAndWatchdog()
        directResolveJob?.cancel()
        directResolveJob = null
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        playerHostContainer?.removeAllViews()
        playerHostContainer = null
        playerWebView?.let { wv ->
            (wv.parent as? android.view.ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        playerWebView = null
    }

    private fun reloadVault(context: Context) {
        ioScope.launch {
            val scanned = recorder.scanVaultTracks(context)
            val keys = scanned.map { recorder.buildVaultFilename(it.artist, it.title).lowercase(Locale.US) }.toSet()
            withContext(Dispatchers.Main) {
                vaultTracks = scanned
                vaultSavedKeys = keys
            }
        }
    }

    private fun isTrackSavedInVault(track: TrackItem): Boolean {
        val key = recorder.buildVaultFilename(track.artist, track.title).lowercase(Locale.US)
        return vaultSavedKeys.contains(key)
    }

    private fun getOrCreateExoPlayer(context: Context): ExoPlayer {
        exoPlayer?.let { return it }
        val audioAttrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()
        val dataSourceFactory = DefaultDataSource.Factory(
            context.applicationContext,
            NewPipeAudioResolver.createChunkedHttpDataSourceFactory()
        )
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 750, 1_500)
            .build()
        return ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        if (isDirectStreamActive) {
                            this@OmniMusicPlugin.isPlaying = playing
                            val track = currentPlayingTrack
                            if (track != null) {
                                activeContext?.let { ctx ->
                                    val allowRecording = !recordMusicModeOnly || appMode == AppMode.MUSIC
                                    if (allowRecording) {
                                        recorder.onPlaybackState(
                                            context = ctx,
                                            track = track,
                                            state = if (playing) 1 else 2,
                                            durationSec = (duration.coerceAtLeast(0L)) / 1000f,
                                            currentPosSec = (currentPosition.coerceAtLeast(0L)) / 1000f,
                                            trackWasSeeked = trackWasSeeked
                                        )
                                    }
                                }
                                if (playing) {
                                    activeBridge?.acquireWakeLock("OmniMusicPlayback")
                                    activeBridge?.startMediaPlayback(track.title, track.artist, true) { shouldPlay ->
                                        if (shouldPlay) this@OmniMusicPlugin.play() else this@OmniMusicPlugin.pause()
                                    }
                                } else {
                                    if (!recorder.isArmed && !isResolvingStream) {
                                        activeBridge?.releaseWakeLock()
                                    }
                                    activeBridge?.updateMediaPlayback(track.title, track.artist, false)
                                }
                            }
                        } else {
                            isVaultPlaying = playing
                            activeVaultTrack?.let { vt ->
                                if (playing) {
                                    activeBridge?.startMediaPlayback(vt.title, "${vt.artist} • Offline Vault", true) { shouldPlay ->
                                        if (shouldPlay) play() else pause()
                                    }
                                } else {
                                    activeBridge?.updateMediaPlayback(vt.title, "${vt.artist} • Offline Vault", false)
                                }
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            if (isDirectStreamActive) {
                                if (duration > 0L) trackDurationSec = duration / 1000f
                            } else {
                                vaultDurationMs = duration.coerceAtLeast(0L)
                            }
                        } else if (playbackState == Player.STATE_ENDED) {
                            if (isDirectStreamActive) {
                                this@OmniMusicPlugin.isPlaying = false
                                activeContext?.let { ctx ->
                                    val allowRecording = !recordMusicModeOnly || appMode == AppMode.MUSIC
                                    if (allowRecording) {
                                        recorder.onPlaybackState(ctx, currentPlayingTrack, 0, trackDurationSec, trackDurationSec, trackWasSeeked)
                                    }
                                }
                                if (!recorder.isArmed) activeBridge?.releaseWakeLock()
                                currentPlayingTrack?.let { recordCompletedPlay(it, trackDurationSec.roundToInt()) }
                                if (sleepAtEndOfTrack) {
                                    sleepAtEndOfTrack = false
                                    sleepTimerLabel = "Off"
                                    activeBridge?.showToast("🌙 Sleep Timer stopped playback")
                                } else if (autoPlayNextEnabled && playQueue.isNotEmpty()) {
                                    activeBridge?.log("MUSIC_QUEUE", "⏭️ Direct stream ended -> Auto-playing next track.")
                                    playNextInQueue()
                                }
                            } else {
                                isVaultPlaying = false
                                vaultPositionMs = 0L
                                if (sleepAtEndOfTrack) {
                                    sleepAtEndOfTrack = false
                                    sleepTimerLabel = "Off"
                                    activeBridge?.showToast("🌙 Sleep Timer stopped playback")
                                } else if (autoPlayNextEnabled && isOfflineDeckActive) {
                                    playNextVaultTrack(context)
                                }
                            }
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (!isDirectStreamActive) return
                        val track = currentPlayingTrack ?: return
                        val resumeMs = currentPosition.coerceAtLeast((lastKnownGoodPosSec * 1000f).toLong())
                        activeBridge?.log("AUDIO_EXO_ERR", "💥 ExoPlayer error (${error.errorCodeName}): ${error.message}")
                        if (recorder.isRecording) {
                            recorder.abortAndDiscard("Stream error (${error.errorCodeName})")
                        }
                        if (!hasRetriedDirectStream && !userRequestedPause) {
                            hasRetriedDirectStream = true
                            trackWasSeeked = true
                            NewPipeAudioResolver.invalidate(track.id)
                            activeBridge?.log("AUDIO_EXO_RETRY", "🔄 Re-extracting fresh audio URL for '${track.title}' @ ${resumeMs / 1000}s")
                            startDirectAudioStream(track, startPosMs = resumeMs)
                        } else if (!userRequestedPause) {
                            activeBridge?.log("AUDIO_FALLBACK", "↪️ Switching '${track.title}' to IFrame fallback @ ${resumeMs / 1000}s")
                            activeBridge?.showToast("Switching to compatibility player...")
                            switchDirectToIFrameFallback(track, startSec = (resumeMs / 1000L).toInt())
                        }
                    }
                })
                exoPlayer = this
            }
    }

    private fun startDirectAudioStream(track: TrackItem, startPosMs: Long = 0L) {
        val ctx = activeContext ?: return
        directResolveJob?.cancel()
        cancelRecoveryAndWatchdog()
        playerWebView?.let { wv ->
            wv.post { wv.evaluateJavascript("javascript:pauseVideo();", null) }
        }
        isIFrameFallbackActive = false
        isDirectStreamActive = true
        isResolvingStream = true
        directStreamInfoLabel = "Resolving audio..."
        streamQuality = "Extracting audio..."

        directResolveJob = ioScope.launch {
            val resolved = NewPipeAudioResolver.resolveBestAudio(track.id) { tag, msg ->
                activeBridge?.log(tag, msg)
            }
            withContext(Dispatchers.Main) {
                if (isPluginStopped || currentPlayingTrack?.id != track.id || !isDirectStreamActive) return@withContext
                isResolvingStream = false
                if (resolved != null && resolved.url.isNotBlank()) {
                    directStreamBitrateKbps = resolved.bitrateKbps
                    directStreamInfoLabel = "${resolved.bitrateKbps} kbps ${resolved.formatName} • ${resolved.source}"
                    streamQuality = "${resolved.bitrateKbps} kbps ${resolved.formatName} (Audio Only)"
                    if (resolved.durationSec > 0L) trackDurationSec = resolved.durationSec.toFloat()

                    val ep = getOrCreateExoPlayer(ctx)
                    ep.setMediaItem(MediaItem.fromUri(resolved.url))
                    if (startPosMs > 0L) ep.seekTo(startPosMs)
                    ep.prepare()
                    ep.playWhenReady = !userRequestedPause
                    activeBridge?.log("AUDIO_EXO", "▶️ Streaming '${track.title}' natively via ExoPlayer (${resolved.bitrateKbps} kbps ${resolved.formatName}, ${resolved.source})")
                    val allowAutoSave = autoDownloadEnabled && (!recordMusicModeOnly || appMode == AppMode.MUSIC)
                    if (allowAutoSave && !isTrackSavedInVault(track) && activeDownloadTrackId != track.id) {
                        downloadTrackDirect(track, preResolved = resolved, silentIfExists = true)
                    }
                } else {
                    activeBridge?.log("AUDIO_FALLBACK", "⚠️ No direct audio URL for '${track.title}'. Falling back to IFrame.")
                    activeBridge?.showToast("Audio-only unavailable — using web player")
                    switchDirectToIFrameFallback(track, startSec = (startPosMs / 1000L).toInt())
                }
            }
        }
    }

    private fun switchDirectToIFrameFallback(track: TrackItem, startSec: Int = 0) {
        directResolveJob?.cancel()
        isResolvingStream = false
        isDirectStreamActive = false
        isIFrameFallbackActive = true
        directStreamInfoLabel = "Web Player Fallback"
        exoPlayer?.stop()
        if (playerWebView == null) {
            pendingTrackToPlay = track
        } else {
            loadFreshTrackIframe(track, startSec = startSec, useNoCookie = true)
            armStallWatchdog(-99, timeoutMs = 9_000L, allowDuringRecovery = true)
        }
    }

    private fun downloadTrackDirect(
        track: TrackItem,
        preResolved: ResolvedAudioStream? = null,
        silentIfExists: Boolean = false
    ) {
        val ctx = activeContext ?: return
        if (recorder.isTrackInVault(ctx, track.artist, track.title)) {
            if (!silentIfExists) activeBridge?.showToast("Already saved in Vault")
            return
        }
        if (activeDownloadTrackId == track.id) {
            if (!silentIfExists) activeBridge?.showToast("Already downloading...")
            return
        }

        activeDownloadJob?.cancel()
        activeDownloadTrackId = track.id
        activeDownloadProgress = 0f
        if (!silentIfExists) activeBridge?.showToast("⬇ Downloading ${track.title}...")

        activeDownloadJob = ioScope.launch {
            try {
                val stream = preResolved ?: NewPipeAudioResolver.resolveBestAudio(track.id) { tag, msg ->
                    activeBridge?.log(tag, msg)
                }
                if (stream == null || stream.url.isBlank()) {
                    withContext(Dispatchers.Main) {
                        activeBridge?.showToast("Download failed: could not resolve audio")
                    }
                    return@launch
                }

                val vaultDir = recorder.getVaultDirectory(ctx)
                val baseName = recorder.buildVaultFilename(track.artist, track.title)
                val savedFile = NewPipeAudioResolver.downloadAudioStream(
                    stream = stream,
                    targetDir = vaultDir,
                    baseFilename = baseName,
                    onProgress = { frac ->
                        mainHandler.post {
                            if (activeDownloadTrackId == track.id) {
                                activeDownloadProgress = frac
                            }
                        }
                    },
                    isCancelled = { isPluginStopped },
                    logger = { tag, msg -> activeBridge?.log(tag, msg) }
                )

                if (savedFile != null && savedFile.exists()) {
                    if (savedFile.name.endsWith(".m4a", ignoreCase = true)) {
                        val art = recorder.fetchArtworkBytes(track.id)
                        recorder.injectMp4Metadata(savedFile, track.title, track.artist, art)
                    }
                    val mbSize = String.format(Locale.US, "%.1f", savedFile.length() / (1024.0 * 1024.0))
                    activeBridge?.log("AUDIO_DL", "✅ Direct download saved: ${savedFile.name} ($mbSize MB)")
                    withContext(Dispatchers.Main) {
                        recorder.savedCount++
                        reloadVault(ctx)
                        activeBridge?.showToast("💾 Saved: ${track.title} ($mbSize MB)")
                    }
                } else if (!isPluginStopped) {
                    withContext(Dispatchers.Main) {
                        activeBridge?.showToast("Download failed for ${track.title}")
                    }
                }
            } catch (e: Exception) {
                activeBridge?.log("AUDIO_DL_ERR", "Download error: ${e.message}")
            } finally {
                withContext(Dispatchers.Main) {
                    if (activeDownloadTrackId == track.id) {
                        activeDownloadTrackId = null
                        activeDownloadProgress = 0f
                    }
                }
            }
        }
    }
    private fun playVaultTrack(context: Context, track: VaultTrack) {
        directResolveJob?.cancel()
        isResolvingStream = false
        isDirectStreamActive = false
        isIFrameFallbackActive = false
        if (isPlaying) pause()
        cancelRecoveryAndWatchdog()
        isRecovering = false
        userRequestedPause = true
        isOfflineDeckActive = true
        activeVaultTrack = track
        vaultPositionMs = 0L
        vaultDurationMs = track.durationMs
        currentTab = 1

        val ep = getOrCreateExoPlayer(context)
        ep.setMediaItem(MediaItem.fromUri(Uri.fromFile(track.file)))
        ep.prepare()
        ep.play()
        activeBridge?.log("MUSIC_VAULT", "🎧 Playing offline Vault track: ${track.title}")
    }

    private fun playNextVaultTrack(context: Context) {
        if (vaultTracks.isEmpty()) return
        val curIdx = vaultTracks.indexOfFirst { it.file.absolutePath == activeVaultTrack?.file?.absolutePath }
        val nextIdx = if (isShuffleEnabled && vaultTracks.size > 1) {
            var r = (0 until vaultTracks.size).random()
            while (r == curIdx) r = (0 until vaultTracks.size).random()
            r
        } else {
            if (curIdx >= 0 && curIdx + 1 < vaultTracks.size) curIdx + 1 else 0
        }
        playVaultTrack(context, vaultTracks[nextIdx])
    }

    private fun playPrevVaultTrack(context: Context) {
        if (vaultTracks.isEmpty()) return
        val curIdx = vaultTracks.indexOfFirst { it.file.absolutePath == activeVaultTrack?.file?.absolutePath }
        val prevIdx = if (curIdx > 0) curIdx - 1 else vaultTracks.lastIndex
        playVaultTrack(context, vaultTracks[prevIdx])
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
                        lastBackgroundedAtMs = System.currentTimeMillis()
                        activeBridge?.log("MUSIC_BG_SHIELD", "🛡️ Intercepted OS background visibility ($visibility) -> Spoofed View.VISIBLE")
                    }
                    super.onWindowVisibilityChanged(View.VISIBLE)
                }
            }
        }.apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try {
                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                } catch (_: Exception) {}
            }
            (parent as? android.view.ViewGroup)?.removeView(this)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )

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

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    if (fullscreenCustomView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    activeBridge?.log("MUSIC_FULLSCREEN", "🖥️ Entering IFrame Fullscreen")
                    fullscreenCustomView = view
                    fullscreenCallback = callback
                    activeBridge?.setImmersiveMode(true)
                    activeBridge?.setScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                }

                override fun onHideCustomView() {
                    activeBridge?.log("MUSIC_FULLSCREEN", "📱 Exiting IFrame Fullscreen")
                    exitFullscreen()
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    activeBridge?.log("MUSIC_WEBVIEW", "📄 Host HTML page finished loading: $url")
                }

                override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                    activeBridge?.log("MUSIC_RENDER_CRASH", "💥 Music WebView renderer died (didCrash=${detail?.didCrash()}). Rebuilding...")
                    isPlayerReady = false
                    playerHostContainer?.removeAllViews()
                    try {
                        (view?.parent as? android.view.ViewGroup)?.removeView(view)
                        view?.destroy()
                    } catch (_: Exception) {}
                    playerWebView = null
                    val track = currentPlayingTrack
                    if (!isPluginStopped && !isOfflineDeckActive && !userRequestedPause && track != null) {
                        val resumeAt = lastKnownGoodPosSec.coerceAtLeast(playbackProgressSec).coerceAtLeast(0f)
                        trackWasSeeked = true
                        mainHandler.postDelayed({
                            if (!isPluginStopped && !isOfflineDeckActive && !userRequestedPause) {
                                activeContext?.let { ctx ->
                                    val wv = getOrCreateWebView(ctx)
                                    playerHostContainer?.let { host ->
                                        host.removeAllViews()
                                        host.addView(
                                            wv,
                                            FrameLayout.LayoutParams(
                                                FrameLayout.LayoutParams.MATCH_PARENT,
                                                FrameLayout.LayoutParams.MATCH_PARENT
                                            )
                                        )
                                    }
                                    val appOrigin = "https://" + ctx.packageName
                                    wv.loadDataWithBaseURL(appOrigin, buildPlayerHtml(appOrigin, track.id, resumeAt.toInt().coerceAtLeast(0)), "text/html", "UTF-8", null)
                                }
                            }
                        }, 600L)
                    }
                    return true
                }
            }

            addJavascriptInterface(MusicBridge(), "OmniBridge")

            val bootTrack = pendingTrackToPlay ?: currentPlayingTrack
            if (bootTrack != null) {
                pendingTrackToPlay = null
                currentEmbedUseNoCookie = true
                hasActiveIframeLoad = true
                val appOrigin = "https://" + context.packageName
                val htmlPayload = buildPlayerHtml(appOrigin, bootTrack.id, startSec = 0, useNoCookie = true)
                activeBridge?.log("MUSIC_WEBVIEW", "Loading initial track '${bootTrack.title}' via youtube-nocookie")
                loadDataWithBaseURL(appOrigin, htmlPayload, "text/html", "UTF-8", null)
            } else {
                activeBridge?.log("MUSIC_WEBVIEW", "Player ready (idle — no dummy track preloaded)")
            }
        }
        playerWebView = wv
        return wv
    }

    private fun loadFreshTrackIframe(track: TrackItem, startSec: Int = 0, useNoCookie: Boolean = true) {
        val ctx = activeContext ?: return
        val wv = playerWebView ?: run {
            pendingTrackToPlay = track
            return
        }
        val appOrigin = "https://" + ctx.packageName
        currentEmbedUseNoCookie = useNoCookie
        hasActiveIframeLoad = true
        isPlayerReady = false
        pendingTrackToPlay = null
        val hostLabel = if (useNoCookie) "youtube-nocookie.com" else "www.youtube.com"
        activeBridge?.log("MUSIC_ACTION", "🌐 Direct iframe load: ${track.id} @ ${startSec}s ($hostLabel)")
        wv.loadDataWithBaseURL(
            appOrigin,
            buildPlayerHtml(appOrigin, track.id, startSec = startSec, useNoCookie = useNoCookie),
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun buildPlayerHtml(
        appOrigin: String,
        initialVideoId: String,
        startSec: Int = 0,
        useNoCookie: Boolean = true
    ): String {
        val embedHost = if (useNoCookie) "https://www.youtube-nocookie.com" else "https://www.youtube.com"
        val startParam = if (startSec > 0) "&start=$startSec" else ""
        return """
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
                        src="$embedHost/embed/$initialVideoId?enablejsapi=1&origin=$appOrigin&autoplay=1&fs=1&playsinline=1&modestbranding=1&rel=0&iv_load_policy=3$startParam"
                        allow="autoplay; encrypted-media; picture-in-picture; fullscreen; accelerometer; gyroscope"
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
                        if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_IFRAME", "YT.Player onReady fired!");
                        if (player.playVideo) {
                            try { player.playVideo(); } catch(e) {}
                        }
                        window.OmniBridge.onNativeReady();
                    }

                    function onPlayerStateChange(event) {
                        var state = event.data;
                        var dur = (player && player.getDuration) ? player.getDuration() : 0;
                        var cur = (player && player.getCurrentTime) ? player.getCurrentTime() : 0;
                        var stateName = "UNKNOWN(" + state + ")";
                        if (state === -1) stateName = "UNSTARTED";
                        else if (state === 0) stateName = "ENDED";
                        else if (state === 1) stateName = "PLAYING";
                        else if (state === 2) stateName = "PAUSED";
                        else if (state === 3) stateName = "BUFFERING";
                        else if (state === 5) stateName = "CUED";

                        if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_STATE", "State: " + stateName + " | Cur: " + cur.toFixed(1) + "s | Dur: " + dur + "s");
                        window.OmniBridge.onNativeStateChange(state, dur, cur);

                        if (state === 1) {
                            startTicker();
                        } else {
                            stopTicker();
                        }
                    }

                    function onPlayerQualityChange(event) {
                        if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_IFRAME", "Playback quality: " + event.data);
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

                    function loadTrack(videoId, startSec) {
                        var start = (typeof startSec === 'number' && startSec > 0) ? startSec : 0;
                        if (window.OmniBridge) window.OmniBridge.onNativeLog("MUSIC_ACTION", "loadTrack: " + videoId + " @ " + start.toFixed(1) + "s");
                        if (player && player.loadVideoById) {
                            player.loadVideoById({
                                videoId: videoId,
                                startSeconds: start,
                                suggestedQuality: 'small'
                            });
                        }
                    }

                    function playVideo() { if (player && player.playVideo) player.playVideo(); }
                    function pauseVideo() { if (player && player.pauseVideo) player.pauseVideo(); }
                    function seekTo(sec) { if (player && player.seekTo) player.seekTo(sec, true); }
                </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun cancelRecoveryAndWatchdog() {
        recoveryRunnable?.let { mainHandler.removeCallbacks(it) }
        recoveryRunnable = null
        stallWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        stallWatchdogRunnable = null
    }

    private fun armStallWatchdog(
        reasonState: Int,
        timeoutMs: Long? = null,
        allowDuringRecovery: Boolean = false
    ) {
        stallWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        if (userRequestedPause || isOfflineDeckActive || currentPlayingTrack == null) return
        val delayMs = timeoutMs ?: if (reasonState == -1) 3_500L else 5_500L
        val watchdog = Runnable {
            val recoveryOk = allowDuringRecovery || !isRecovering
            if (!isPluginStopped && !isOfflineDeckActive && !userRequestedPause && !isPlaying && recoveryOk && currentPlayingTrack != null) {
                scheduleStreamRecovery("Stalled in state $reasonState")
            }
        }
        stallWatchdogRunnable = watchdog
        mainHandler.postDelayed(watchdog, delayMs)
    }

    private fun scheduleStreamRecovery(reason: String) {
        if (isPluginStopped || isOfflineDeckActive || userRequestedPause) return
        val track = currentPlayingTrack ?: return
        val now = System.currentTimeMillis()
        if (now - lastRecoveryAtMs > 45_000L) {
            recoveryAttempts = 0
        }
        if (recoveryAttempts >= 3) {
            isRecovering = false
            activeBridge?.log("MUSIC_RECOVER_ERR", "🛑 Recovery exhausted (3 attempts) for '${track.title}' ($reason)")
            activeBridge?.showToast("Stream interrupted ($reason). Tap Play to retry.")
            return
        }
        recoveryRunnable?.let { mainHandler.removeCallbacks(it) }
        recoveryAttempts += 1
        lastRecoveryAtMs = now
        isRecovering = true
        trackWasSeeked = true
        val resumeAt = lastKnownGoodPosSec.coerceAtLeast(playbackProgressSec).coerceAtLeast(0f)
        val delayMs = if (recoveryAttempts == 1) 250L else 350L
        val attempt = recoveryAttempts

        activeBridge?.log(
            "MUSIC_RECOVER",
            "🩹 [$reason] Auto-resuming '${track.title}' at ${String.format(Locale.US, "%.1f", resumeAt)}s (Attempt $attempt/3 in ${delayMs}ms)"
        )

        val nextNoCookie = if (attempt == 1) currentEmbedUseNoCookie else !currentEmbedUseNoCookie
        val task = Runnable {
            if (isPluginStopped || isOfflineDeckActive || userRequestedPause) {
                isRecovering = false
                return@Runnable
            }
            val startInt = resumeAt.toInt().coerceAtLeast(0)
            loadFreshTrackIframe(track, startSec = startInt, useNoCookie = nextNoCookie)
            armStallWatchdog(-99, timeoutMs = 9_000L, allowDuringRecovery = true)
        }
        recoveryRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun PersistentPlayerComponent(context: Context, interactive: Boolean, modifier: Modifier = Modifier) {
        SideEffect { isPlayerInteractive = interactive }
        AndroidView(
            factory = { ctx ->
                val wv = getOrCreateWebView(ctx)
                val host = playerHostContainer ?: object : FrameLayout(ctx) {
                    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
                        return if (isPlayerInteractive) super.dispatchTouchEvent(ev) else false
                    }

                    override fun onInterceptTouchEvent(ev: android.view.MotionEvent?): Boolean {
                        return if (isPlayerInteractive) super.onInterceptTouchEvent(ev) else true
                    }
                }.also { playerHostContainer = it }
                (host.parent as? android.view.ViewGroup)?.removeView(host)
                if (wv.parent !== host) {
                    (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                    host.removeAllViews()
                    host.addView(
                        wv,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                host
            },
            update = { host ->
                val wv = playerWebView
                if (wv != null && wv.parent !== host) {
                    (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                    host.removeAllViews()
                    host.addView(
                        wv,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            },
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
                if (userRequestedPause) {
                    playerWebView?.evaluateJavascript("javascript:pauseVideo();", null)
                } else {
                    pendingTrackToPlay?.let { pending ->
                        pendingTrackToPlay = null
                        loadFreshTrackIframe(pending, startSec = 0, useNoCookie = true)
                    }
                }
            }
        }

        @JavascriptInterface
        fun onNativeStateChange(state: Int, duration: Float, currentTime: Float) {
            mainHandler.post {
                if (isOfflineDeckActive) return@post

                val allowRecording = !recordMusicModeOnly || appMode == AppMode.MUSIC
                if (allowRecording) {
                    activeContext?.let { ctx ->
                        recorder.onPlaybackState(
                            context = ctx,
                            track = currentPlayingTrack,
                            state = state,
                            durationSec = duration,
                            currentPosSec = currentTime,
                            trackWasSeeked = trackWasSeeked
                        )
                    }
                }

                if (currentTime > 0f) {
                    lastKnownGoodPosSec = currentTime
                    playbackProgressSec = currentTime
                }

                when (state) {
                    1 -> { // Playing
                        isPlaying = true
                        isRecovering = false
                        bgPauseNudgeDoneForTrack = false
                        stallWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
                        stallWatchdogRunnable = null
                        if (duration > 0f) trackDurationSec = duration
                        activeBridge?.acquireWakeLock("OmniMusicPlayback")
                        currentPlayingTrack?.let { track ->
                            activeBridge?.startMediaPlayback(track.title, track.artist, true) { shouldPlay ->
                                if (shouldPlay) play() else pause()
                            }
                        }
                    }
                    2 -> { // Paused
                        isPlaying = false
                        stallWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
                        stallWatchdogRunnable = null
                        val sinceBgMs = System.currentTimeMillis() - lastBackgroundedAtMs
                        if (!userRequestedPause && !isOfflineDeckActive && currentPlayingTrack != null && !bgPauseNudgeDoneForTrack && sinceBgMs in 0..2500L) {
                            bgPauseNudgeDoneForTrack = true
                            activeBridge?.log("MUSIC_RECOVER", "🩹 Unrequested pause ${sinceBgMs}ms after backgrounding -> sending one-shot resume")
                            mainHandler.postDelayed({
                                if (!isPluginStopped && !isOfflineDeckActive && !userRequestedPause && !isPlaying) {
                                    playerWebView?.evaluateJavascript("javascript:playVideo();", null)
                                }
                            }, 350L)
                            return@post
                        }
                        if (!recorder.isArmed && !isRecovering) {
                            activeBridge?.releaseWakeLock()
                        }
                        currentPlayingTrack?.let { track ->
                            activeBridge?.updateMediaPlayback(track.title, track.artist, false)
                        }
                    }
                    3, -1 -> { // Buffering or Unstarted
                        isPlaying = false
                        if (!userRequestedPause && !isRecovering) {
                            armStallWatchdog(state)
                        }
                    }
                    0 -> { // Ended
                        isPlaying = false
                        isRecovering = false
                        cancelRecoveryAndWatchdog()
                        recoveryAttempts = 0
                        lastKnownGoodPosSec = 0f
                        if (!recorder.isArmed) {
                            activeBridge?.releaseWakeLock()
                        }
                        currentPlayingTrack?.let { recordCompletedPlay(it, trackDurationSec.roundToInt()) }

                        if (sleepAtEndOfTrack) {
                            sleepAtEndOfTrack = false
                            sleepTimerLabel = "Off"
                            activeBridge?.showToast("🌙 Sleep Timer stopped playback")
                        } else if (autoPlayNextEnabled && playQueue.isNotEmpty()) {
                            activeBridge?.log("MUSIC_QUEUE", "⏭️ Track ended -> Auto-playing next track in queue.")
                            playNextInQueue()
                        }
                    }
                }
            }
        }

        @JavascriptInterface
        fun onNativeTick(currentTime: Float, duration: Float) {
            mainHandler.post {
                if (isOfflineDeckActive) return@post
                playbackProgressSec = currentTime
                if (currentTime > 0f) {
                    lastKnownGoodPosSec = currentTime
                }
                if (recoveryAttempts > 0 && System.currentTimeMillis() - lastRecoveryAtMs > 20_000L) {
                    recoveryAttempts = 0
                }
                if (duration > 0f) {
                    trackDurationSec = duration
                    recorder.updateExpectedDuration((duration * 1000L).toLong())
                }

                val usedSecBytes = 17_920L
                val normalSecBytes = 409_600L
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
            }
        }

        @JavascriptInterface
        fun onNativeError(code: Int, description: String) {
            mainHandler.post {
                activeBridge?.log("MUSIC_ERROR", "💥 Player Error [$code]: $description")
                if (recorder.isRecording) {
                    recorder.abortAndDiscard("Stream error ($code)")
                }
                if (code == 5 && !userRequestedPause && !isOfflineDeckActive && currentPlayingTrack != null) {
                    scheduleStreamRecovery("Error 5")
                    return@post
                }
                if ((code == 101 || code == 150) && currentEmbedUseNoCookie && recoveryAttempts == 0 && !userRequestedPause && !isOfflineDeckActive && currentPlayingTrack != null) {
                    scheduleStreamRecovery("Embed check $code -> fallback")
                    return@post
                }
                activeBridge?.showToast("Notice ($code): $description")
                if (autoPlayNextEnabled && playQueue.size > 1 && (code == 101 || code == 150 || code == 100)) {
                    activeBridge?.log("MUSIC_QUEUE", "⏭️ Embed restricted ($code) -> Auto-skipping to next track.")
                    playNextInQueue()
                }
            }
        }
    }

    private fun playTrack(
        track: TrackItem,
        queueContext: List<TrackItem>? = null,
        switchTabToPlayer: Boolean = true,
        isAutoAdvance: Boolean = false
    ) {
        exoPlayer?.pause()
        isOfflineDeckActive = false

        if (!queueContext.isNullOrEmpty()) {
            playQueue = queueContext
            val idx = queueContext.indexOfFirst { it.id == track.id }
            currentQueueIndex = if (idx >= 0) idx else 0
        } else {
            val idx = playQueue.indexOfFirst { it.id == track.id }
            if (idx >= 0) {
                currentQueueIndex = idx
            } else {
                playQueue = listOf(track) + playQueue
                currentQueueIndex = 0
            }
        }

        cancelRecoveryAndWatchdog()
        userRequestedPause = false
        isRecovering = false
        recoveryAttempts = 0
        lastKnownGoodPosSec = 0f
        bgPauseNudgeDoneForTrack = false
        recorder.onTrackSwitched(track)
        trackWasSeeked = false
        currentPlayingTrack = track
        playbackProgressSec = 0f
        trackDurationSec = 0f
        if (switchTabToPlayer) currentTab = 1

        val allowRecording = !recordMusicModeOnly || appMode == AppMode.MUSIC
        val ctx = activeContext
        val bridge = activeBridge
        val shouldPromptNow = isVideoMode &&
            (!isAutoAdvance || recorder.needsReArmAfterRevoke) &&
            allowRecording &&
            !recorder.isArmed &&
            !recorder.userDeclinedThisSession &&
            !recorder.hasPromptedThisSession &&
            ctx != null &&
            bridge != null

        if (shouldPromptNow) {
            recorder.requestAutoArm(ctx!!, bridge!!) {
                dispatchTrackToWebView(track)
            }
        } else {
            dispatchTrackToWebView(track)
        }
    }

    private fun dispatchTrackToWebView(track: TrackItem) {
        activeBridge?.log("MUSIC_ACTION", "▶️ Dispatching stream: '${track.title}' by '${track.artist}' [${track.id}] (Queue ${currentQueueIndex + 1}/${playQueue.size}, videoMode=$isVideoMode)")
        hasRetriedDirectStream = false
        if (!isVideoMode) {
            startDirectAudioStream(track, startPosMs = 0L)
            return
        }
        isDirectStreamActive = false
        isResolvingStream = false
        isIFrameFallbackActive = false
        directStreamInfoLabel = "Video Player"
        exoPlayer?.stop()
        currentEmbedUseNoCookie = true
        if (playerWebView == null) {
            pendingTrackToPlay = track
        } else {
            loadFreshTrackIframe(track, startSec = 0, useNoCookie = true)
            armStallWatchdog(-99, timeoutMs = 9_000L, allowDuringRecovery = true)
        }
    }

    private fun exitFullscreen() {
        val cb = fullscreenCallback
        fullscreenCallback = null
        fullscreenCustomView = null
        try { cb?.onCustomViewHidden() } catch (_: Exception) {}
        activeBridge?.setImmersiveMode(false)
        activeBridge?.setScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }

    private fun triggerSleepPause() {
        userRequestedPause = true
        cancelRecoveryAndWatchdog()
        if (isOfflineDeckActive) {
            exoPlayer?.pause()
        } else {
            pause()
        }
        activeBridge?.showToast("🌙 Sleep Timer paused playback")
    }

    private fun setSleepTimer(label: String, minutes: Int, atEndOfTrack: Boolean = false) {
        sleepTimerLabel = label
        sleepAtEndOfTrack = atEndOfTrack
        sleepTimerRemainingSec = if (!atEndOfTrack && minutes > 0) minutes * 60 else 0
        activeBridge?.showToast(
            when {
                atEndOfTrack -> "🌙 Sleep after this track"
                minutes > 0 -> "🌙 Sleep timer set for ${minutes}m"
                else -> "Sleep timer turned off"
            }
        )
    }

    private fun toggleFavorite(track: TrackItem) {
        if (favoriteIds.contains(track.id)) {
            favoriteTracks = favoriteTracks.filterNot { it.id == track.id }
            favoriteIds = favoriteIds - track.id
            activeBridge?.showToast("Removed from Liked")
        } else {
            favoriteTracks = listOf(track) + favoriteTracks.filterNot { it.id == track.id }
            favoriteIds = favoriteIds + track.id
            activeBridge?.showToast("❤️ Added to Liked")
        }
        activeBridge?.let { saveStatsToDisk(it.getPluginDir()) }
    }

    private fun playNextInQueue() {
        if (playQueue.isEmpty()) return
        val nextIdx = if (isShuffleEnabled && playQueue.size > 1) {
            var r = (0 until playQueue.size).random()
            while (r == currentQueueIndex) r = (0 until playQueue.size).random()
            r
        } else {
            if (currentQueueIndex + 1 < playQueue.size) currentQueueIndex + 1 else 0
        }
        currentQueueIndex = nextIdx
        playTrack(playQueue[nextIdx], queueContext = null, switchTabToPlayer = false, isAutoAdvance = true)
    }

    private fun playPrevInQueue() {
        if (playQueue.isEmpty()) return
        val prevIdx = if (currentQueueIndex > 0) currentQueueIndex - 1 else playQueue.lastIndex
        currentQueueIndex = prevIdx
        playTrack(playQueue[prevIdx], queueContext = null, switchTabToPlayer = false, isAutoAdvance = true)
    }

    private fun play() {
        userRequestedPause = false
        if (isDirectStreamActive) {
            exoPlayer?.play()
        } else {
            playerWebView?.post { playerWebView?.evaluateJavascript("javascript:playVideo();", null) }
        }
    }

    private fun pause() {
        userRequestedPause = true
        isRecovering = false
        cancelRecoveryAndWatchdog()
        if (isDirectStreamActive) {
            exoPlayer?.pause()
        } else {
            playerWebView?.post { playerWebView?.evaluateJavascript("javascript:pauseVideo();", null) }
        }
    }

    private fun seek(seconds: Float) {
        playbackProgressSec = seconds
        lastKnownGoodPosSec = seconds
        if (seconds <= 1.5f) {
            trackWasSeeked = false
        } else {
            trackWasSeeked = true
            recorder.onUserSeeked(seconds)
        }
        if (isDirectStreamActive) {
            exoPlayer?.seekTo((seconds * 1000f).toLong().coerceAtLeast(0L))
        } else {
            playerWebView?.post { playerWebView?.evaluateJavascript("javascript:seekTo($seconds);", null) }
        }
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
        historyList = (listOf(entry) + historyList).take(100)
        activeBridge?.let { saveStatsToDisk(it.getPluginDir()) }
    }

    private fun searchMusic(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return

        activeSearchQuery = clean
        searchError = null
        searchSuggestions = emptyList()

        if (!clean.contains("youtu.be/") && !clean.contains("watch?v=")) {
            recentSearches = (listOf(clean) + recentSearches.filterNot { it.equals(clean, ignoreCase = true) }).take(12)
            activeBridge?.let { saveStatsToDisk(it.getPluginDir()) }
        }

        if (clean.contains("youtu.be/") || clean.contains("watch?v=")) {
            val videoId = clean.substringAfterLast("/").substringAfter("v=").take(11)
            playTrack(TrackItem(videoId, "YouTube Stream", "Direct Link", "Stream", "https://img.youtube.com/vi/$videoId/hqdefault.jpg"))
            return
        }

        isSearching = true
        searchResults = emptyList()

        ioScope.launch {
            val (results, errMsg) = MusicDiscoveryEngine.search(clean) { tag, msg ->
                activeBridge?.log(tag, msg)
            }
            withContext(Dispatchers.Main) {
                searchResults = results
                searchError = errMsg
                isSearching = false
            }
        }
    }

    private fun selectGenre(genre: String, customQuery: String? = null) {
        selectedGenre = genre
        if (genre == "All") return

        if (genreTracksCache.containsKey(genre) && !genreTracksCache[genre].isNullOrEmpty()) {
            return
        }

        isGenreLoading = true
        val query = customQuery ?: "$genre music official audio"
        ioScope.launch {
            val (results, _) = MusicDiscoveryEngine.search(query) { tag, msg ->
                activeBridge?.log(tag, msg)
            }
            withContext(Dispatchers.Main) {
                if (results.isNotEmpty()) {
                    genreTracksCache = genreTracksCache + (genre to results)
                }
                isGenreLoading = false
            }
        }
    }
    private fun selectVideoCategory(category: String) {
        selectedVideoCategory = category
        if (videoFeedCache.containsKey(category) && !videoFeedCache[category].isNullOrEmpty()) {
            return
        }
        isVideoFeedLoading = true
        val query = if (category == "All" || category == "Trending") {
            "trending popular videos podcasts tech"
        } else {
            "$category videos full"
        }
        ioScope.launch {
            val (results, _) = MusicDiscoveryEngine.search(query) { tag, msg ->
                activeBridge?.log(tag, msg)
            }
            withContext(Dispatchers.Main) {
                if (results.isNotEmpty()) {
                    videoFeedCache = videoFeedCache + (category to results)
                }
                isVideoFeedLoading = false
            }
        }
    }

    private fun loadStatsFromDisk(context: Context) {
        try {
            val statsFile = File(context.getDir("plugins_data", Context.MODE_PRIVATE), "omni_music/music_stats.json")
            if (statsFile.exists()) {
                val json = JSONObject(statsFile.readText(Charsets.UTF_8))
                allTimeDataUsedBytes = json.optLong("allTimeDataUsedBytes", 0L)
                autoDownloadEnabled = json.optBoolean("autoDownloadEnabled", false)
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

                val favArr = json.optJSONArray("favorites") ?: JSONArray()
                val favList = mutableListOf<TrackItem>()
                for (i in 0 until favArr.length()) {
                    val o = favArr.getJSONObject(i)
                    favList.add(
                        TrackItem(
                            id = o.getString("id"),
                            title = o.getString("title"),
                            artist = o.getString("artist"),
                            durationText = o.optString("durationText", ""),
                            thumbnailUrl = o.optString("thumbnailUrl", "")
                        )
                    )
                }
                favoriteTracks = favList
                favoriteIds = favList.map { it.id }.toSet()

                val recArr = json.optJSONArray("recentSearches") ?: JSONArray()
                val recList = mutableListOf<String>()
                for (i in 0 until recArr.length()) {
                    val s = recArr.optString(i, "").trim()
                    if (s.isNotEmpty()) recList.add(s)
                }
                recentSearches = recList
            }
        } catch (_: Exception) {}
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
                put("autoDownloadEnabled", autoDownloadEnabled)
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

                val favArr = JSONArray()
                favoriteTracks.forEach { t ->
                    favArr.put(JSONObject().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("artist", t.artist)
                        put("durationText", t.durationText)
                        put("thumbnailUrl", t.thumbnailUrl)
                    })
                }
                put("favorites", favArr)

                val recArr = JSONArray()
                recentSearches.forEach { recArr.put(it) }
                put("recentSearches", recArr)
            }
            statsFile.writeText(json.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    @Composable
    fun OmniMusicScreen(context: Context, bridge: HostBridge) {
        val shouldMountWebView = (!isOfflineDeckActive && !isDirectStreamActive && (isVideoMode || isIFrameFallbackActive) && currentPlayingTrack != null)
        val isVideoVisibleOnScreen = (shouldMountWebView && currentTab == 1 && isVideoMode)
        val hasAnyActiveDeck = if (isOfflineDeckActive) activeVaultTrack != null else currentPlayingTrack != null
        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
        val drawerScope = rememberCoroutineScope()

        openDrawerAction = { drawerScope.launch { drawerState.open() } }

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = (currentTab != 1),
            drawerContent = {
                AppSideDrawer(
                    context = context,
                    bridge = bridge,
                    onCloseDrawer = { drawerScope.launch { drawerState.close() } }
                )
            }
        ) {
            Scaffold(
                bottomBar = {
                    Column {
                        if (hasAnyActiveDeck && currentTab != 1) {
                            val title = if (isOfflineDeckActive) activeVaultTrack!!.title else currentPlayingTrack!!.title
                            val subtitle = when {
                                isOfflineDeckActive -> "💾 Offline Vault • 0 KB Data"
                                isResolvingStream -> "⏳ Resolving live audio..."
                                isDirectStreamActive -> "⚡ ${directStreamInfoLabel.ifBlank { "ExoPlayer Audio" }}"
                                isIFrameFallbackActive -> "⚠️ Web Fallback"
                                isVideoMode -> "🎬 Video Player"
                                else -> "${currentPlayingTrack!!.artist} • ${appMode.label}"
                            }
                            val subtitleColor = when {
                                isOfflineDeckActive -> Color(0xFF58A6FF)
                                isResolvingStream || isIFrameFallbackActive -> Color(0xFFD29922)
                                else -> Color(0xFF1DB954)
                            }
                            val thumb = if (isOfflineDeckActive) "" else currentPlayingTrack!!.thumbnailUrl
                            val playing = if (isOfflineDeckActive) isVaultPlaying else isPlaying
                            val progress = if (isOfflineDeckActive) {
                                if (vaultDurationMs > 0L) vaultPositionMs.toFloat() / vaultDurationMs.toFloat() else 0f
                            } else {
                                if (trackDurationSec > 0f) playbackProgressSec / trackDurationSec else 0f
                            }

                            MiniPlayerBar(
                                title = title,
                                subtitle = subtitle,
                                subtitleColor = subtitleColor,
                                thumbUrl = thumb,
                                coverBytes = if (isOfflineDeckActive) activeVaultTrack?.coverBytes else null,
                                isPlaying = playing,
                                isLoading = !isOfflineDeckActive && isResolvingStream,
                                progress = progress,
                                onPlayPause = {
                                    if (isOfflineDeckActive) {
                                        if (isVaultPlaying) exoPlayer?.pause() else exoPlayer?.play()
                                    } else {
                                        if (isPlaying) pause() else play()
                                    }
                                },
                                onNext = {
                                    if (isOfflineDeckActive) playNextVaultTrack(context) else playNextInQueue()
                                },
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
                                label = { Text(if (appMode == AppMode.VIDEO) "Home" else "Explore", fontSize = 10.sp) },
                                colors = navColors()
                            )
                            NavigationBarItem(
                                selected = currentTab == 1,
                                onClick = { currentTab = 1 },
                                icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Player") },
                                label = { Text("Player", fontSize = 10.sp) },
                                colors = navColors()
                            )
                            NavigationBarItem(
                                selected = currentTab == 2,
                                onClick = {
                                    currentTab = 2
                                    reloadVault(context)
                                },
                                icon = { Icon(Icons.Default.Check, contentDescription = "Offline Vault") },
                                label = { Text("Vault (${vaultTracks.size})", fontSize = 10.sp) },
                                colors = navColors()
                            )
                            NavigationBarItem(
                                selected = currentTab == 3,
                                onClick = { currentTab = 3 },
                                icon = { Icon(Icons.Default.Info, contentDescription = "Stats") },
                                label = { Text("Stats", fontSize = 10.sp) },
                                colors = navColors()
                            )
                        }
                    }
                },
                containerColor = Color(0xFF0D1117)
            ) { padding ->
                Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                    if (shouldMountWebView) {
                        PersistentPlayerComponent(
                            context = context,
                            interactive = isVideoVisibleOnScreen,
                            modifier = if (isVideoVisibleOnScreen) {
                                Modifier
                                    .zIndex(2f)
                                    .align(Alignment.TopCenter)
                                    .padding(top = 62.dp, start = 20.dp, end = 20.dp)
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(20.dp))
                            } else {
                                Modifier
                                    .zIndex(-1f)
                                    .align(Alignment.TopStart)
                                    .size(240.dp, 180.dp)
                                    .graphicsLayer { alpha = 0.004f }
                            }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(1f)
                            .background(Color(0xFF0D1117))
                    ) {
                        when (currentTab) {
                            0 -> ExploreTab(context, bridge)
                            1 -> NowPlayingTab(context, bridge)
                            2 -> OfflineVaultTab(context, bridge)
                            3 -> DataStatsTab(context, bridge)
                        }
                    }
                }
            }
        }
        if (showQueueSheet) {
            UpNextQueueDialog(context)
        }
    }

    @Composable
    private fun AppSideDrawer(context: Context, bridge: HostBridge, onCloseDrawer: () -> Unit) {
        ModalDrawerSheet(
            drawerContainerColor = Color(0xFF161B22),
            modifier = Modifier.width(295.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Drawer Brand Header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0xFF1DB954)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (appMode == AppMode.MUSIC) "🎧" else "📺", fontSize = 19.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Omni Stream", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Mode & Deck Controls", color = Color(0xFF8B949E), fontSize = 11.sp)
                    }
                }

                HorizontalDivider(color = Color(0xFF30363D))

                // 1. Mode Switcher
                Text("EXPERIENCE MODE", color = Color(0xFF8B949E), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppMode.entries.forEach { mode ->
                        val selected = appMode == mode
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) Color(0xFF1DB954).copy(alpha = 0.16f) else Color(0xFF0D1117),
                            border = BorderStroke(1.dp, if (selected) Color(0xFF1DB954) else Color(0xFF30363D)),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                appMode = mode
                                currentTab = 0
                                if (mode == AppMode.VIDEO) {
                                    isVideoMode = true
                                    if (videoFeedCache.isEmpty()) selectVideoCategory(selectedVideoCategory)
                                }
                                onCloseDrawer()
                            }
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (mode == AppMode.MUSIC) "🎵" else "📺", fontSize = 18.sp)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (mode == AppMode.MUSIC) "Music Mode" else "Home / Video Mode",
                                        color = if (selected) Color(0xFF1DB954) else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = if (mode == AppMode.MUSIC) "Spotify-style music hub" else "YouTube home feed & podcasts",
                                        color = Color(0xFF8B949E),
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF30363D))

                                // Direct Vault Downloads (No Recording Needed)
                Text("DIRECT VAULT DOWNLOADS", color = Color(0xFF8B949E), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0D1117),
                    border = BorderStroke(1.dp, if (autoDownloadEnabled) Color(0xFF1DB954).copy(alpha = 0.55f) else Color(0xFF30363D))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                autoDownloadEnabled = !autoDownloadEnabled
                                saveStatsToDisk(bridge.getPluginDir())
                                bridge.showToast(if (autoDownloadEnabled) "⬇ Auto-save enabled (direct download)" else "Auto-save disabled")
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Save Played Songs", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Direct HTTP download • No recording popup", color = Color(0xFF8B949E), fontSize = 9.sp)
                        }
                        Switch(
                            checked = autoDownloadEnabled,
                            onCheckedChange = { enabled ->
                                autoDownloadEnabled = enabled
                                saveStatsToDisk(bridge.getPluginDir())
                                bridge.showToast(if (enabled) "⬇ Auto-save enabled (direct download)" else "Auto-save disabled")
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color(0xFF1DB954))
                        )
                    }
                }
// 2. Tape Recorder Controls
                Text("TAPE RECORDER", color = Color(0xFF8B949E), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0D1117),
                    border = BorderStroke(1.dp, recorder.recorderState.color.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(recorder.recorderState.color))
                            Spacer(Modifier.width(8.dp))
                            Text(recorder.recorderState.label, color = recorder.recorderState.color, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                if (recorder.isArmed) {
                                    recorder.disarm(bridge)
                                    bridge.showToast("Tape Deck Disarmed")
                                } else {
                                    recorder.requestAutoArm(context, bridge, forceManual = true)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (recorder.isArmed) Color(0xFFDA3633) else Color(0xFF1DB954)
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().height(34.dp)
                        ) {
                            Text(
                                text = if (recorder.isArmed) "Disarm Tape Deck" else "Arm Tape Deck",
                                color = if (recorder.isArmed) Color.White else Color.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { recordMusicModeOnly = !recordMusicModeOnly },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Save Music Mode Only", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("Skip auto-saving in Video Mode", color = Color(0xFF8B949E), fontSize = 9.sp)
                            }
                            Switch(
                                checked = recordMusicModeOnly,
                                onCheckedChange = { recordMusicModeOnly = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color(0xFF1DB954))
                            )
                        }
                    }
                }

                // 3. Playback Switches
                Text("PLAYBACK SETTINGS", color = Color(0xFF8B949E), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { autoPlayNextEnabled = !autoPlayNextEnabled },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-Play Next Track", color = Color.White, fontSize = 12.sp)
                    Switch(
                        checked = autoPlayNextEnabled,
                        onCheckedChange = { autoPlayNextEnabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color(0xFF1DB954))
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { isShuffleEnabled = !isShuffleEnabled },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Shuffle Queue", color = Color.White, fontSize = 12.sp)
                    Switch(
                        checked = isShuffleEnabled,
                        onCheckedChange = { isShuffleEnabled = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color(0xFF1DB954))
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { isVideoMode = !isVideoMode },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Show Video in Player", color = Color.White, fontSize = 12.sp)
                    Switch(
                        checked = isVideoMode,
                        onCheckedChange = { isVideoMode = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color(0xFF1DB954))
                    )
                }

                HorizontalDivider(color = Color(0xFF30363D))

                // Sleep Timer Selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("SLEEP TIMER", color = Color(0xFF8B949E), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    val timerText = when {
                        sleepAtEndOfTrack -> "End of Track"
                        sleepTimerRemainingSec > 0 -> formatSeconds(sleepTimerRemainingSec)
                        else -> "Off"
                    }
                    Text(timerText, color = if (timerText != "Off") Color(0xFF1DB954) else Color(0xFF8B949E), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val options = listOf(
                        Triple("Off", 0, false),
                        Triple("15m", 15, false),
                        Triple("30m", 30, false),
                        Triple("60m", 60, false),
                        Triple("Track End", 0, true)
                    )
                    items(options) { (label, mins, endTrack) ->
                        val active = sleepTimerLabel == label
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) Color(0xFF1DB954) else Color(0xFF0D1117),
                            border = BorderStroke(1.dp, if (active) Color(0xFF1DB954) else Color(0xFF30363D)),
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                                setSleepTimer(label, mins, endTrack)
                            }
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color.Black else Color(0xFFC9D1D9),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                // 4. Quick Vault & Bandwidth Summary
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0D1117),
                    border = BorderStroke(1.dp, Color(0xFF30363D)),
                    modifier = Modifier.fillMaxWidth().clickable {
                        currentTab = 3
                        onCloseDrawer()
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Data Saved: ${formatMb(allTimeDataSavedBytes)}", color = Color(0xFF1DB954), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Offline Vault: ${vaultTracks.size} Track(s)", color = Color(0xFF8B949E), fontSize = 10.sp)
                        }
                        Text("View →", color = Color(0xFF58A6FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    @Composable
    private fun navColors() = NavigationBarItemDefaults.colors(
        selectedIconColor = Color(0xFF1DB954),
        selectedTextColor = Color(0xFF1DB954),
        unselectedIconColor = Color(0xFF8B949E),
        unselectedTextColor = Color(0xFF8B949E),
        indicatorColor = Color(0xFF21262D)
    )

    @Composable
    private fun ExploreTab(context: Context, bridge: HostBridge) {
        var searchQuery by remember(activeSearchQuery) { mutableStateOf(activeSearchQuery) }
        val focusManager = LocalFocusManager.current

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // Clean Uncluttered Top Bar with Hamburger Drawer Trigger
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { openDrawerAction?.invoke() }) {
                        Icon(Icons.Default.Menu, contentDescription = "Open Drawer", tint = Color.White)
                    }
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text(
                            text = if (appMode == AppMode.MUSIC) "Omni Music" else "Omni Home",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = Color.White
                        )
                        Text(
                            text = when {
                                recorder.isRecording -> "🔴 Capturing Clean Audio"
                                recorder.isArmed -> "🎙️ Tape Ready • ${appMode.label}"
                                else -> "🛡️ ${appMode.label} Mode"
                            },
                            fontSize = 10.sp,
                            color = if (recorder.isRecording) Color(0xFFF85149) else Color(0xFF1DB954),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Quick Mode Pill (also opens drawer)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF30363D)),
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { openDrawerAction?.invoke() }
                ) {
                    Text(
                        text = if (appMode == AppMode.MUSIC) "🎵 Music ▾" else "📺 Video ▾",
                        color = Color(0xFFC9D1D9),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Search Input + Live Autocomplete Trigger
            LaunchedEffect(searchQuery) {
                val trimmed = searchQuery.trim()
                if (trimmed.length >= 2 && trimmed != activeSearchQuery && !trimmed.startsWith("http")) {
                    delay(300L)
                    val sug = withContext(Dispatchers.IO) {
                        MusicDiscoveryEngine.fetchAutocompleteSuggestions(trimmed)
                    }
                    searchSuggestions = sug
                } else {
                    searchSuggestions = emptyList()
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = if (appMode == AppMode.MUSIC) "Search any song, artist, or YouTube link..." else "Search videos, podcasts, channels, or link...",
                        color = Color(0xFF8B949E),
                        fontSize = 12.sp
                    )
                },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF8B949E)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty() || searchResults.isNotEmpty() || searchError != null) {
                        IconButton(onClick = {
                            searchQuery = ""
                            activeSearchQuery = ""
                            searchResults = emptyList()
                            searchError = null
                            searchSuggestions = emptyList()
                        }) {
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

            // Live Autocomplete Suggestions
            AnimatedVisibility(visible = searchSuggestions.isNotEmpty() && !isSearching) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF30363D)),
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                ) {
                    Column {
                        searchSuggestions.forEach { sug ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        searchQuery = sug
                                        searchMusic(sug)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF8B949E), modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(sug, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // Recent Searches Chips when input is empty and not viewing search results
            if (searchQuery.isEmpty() && searchResults.isEmpty() && recentSearches.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    items(recentSearches) { recent ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF161B22),
                            border = BorderStroke(1.dp, Color(0xFF30363D)),
                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                                focusManager.clearFocus()
                                searchQuery = recent
                                searchMusic(recent)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("🕒 $recent", color = Color(0xFFC9D1D9), fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (isSearching) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color(0xFF1DB954), strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("Searching YouTube...", color = Color(0xFF8B949E), fontSize = 12.sp)
                    }
                }
            } else if (searchError != null && searchResults.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(20.dp)) {
                        Text("🔍", fontSize = 34.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(searchError!!, color = Color(0xFFC9D1D9), fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { searchMusic(activeSearchQuery) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954))
                        ) {
                            Text("Retry Search", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else if (searchResults.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Results for \"$activeSearchQuery\" (${searchResults.size})", color = Color(0xFF8B949E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("Clear", color = Color(0xFF1DB954), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                        searchQuery = ""
                        activeSearchQuery = ""
                        searchResults = emptyList()
                        searchError = null
                    })
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(searchResults, key = { it.id }) { track ->
                        if (appMode == AppMode.VIDEO) {
                            VideoFeedCard(
                                track = track,
                                isCurrent = !isOfflineDeckActive && currentPlayingTrack?.id == track.id,
                                onSelect = { playTrack(track, queueContext = searchResults) }
                            )
                        } else {
                            TrackRowItem(
                                track = track,
                                isCurrent = !isOfflineDeckActive && currentPlayingTrack?.id == track.id,
                                isSaved = isTrackSavedInVault(track),
                                onSelect = { playTrack(track, queueContext = searchResults) }
                            )
                        }
                    }
                }
            } else if (appMode == AppMode.VIDEO) {
                // YouTube-Style Generic Video / Home Feed
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    items(MusicDiscoveryEngine.videoCategories) { cat ->
                        val isSelected = selectedVideoCategory == cat
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (isSelected) Color.White else Color(0xFF161B22),
                            border = BorderStroke(1.dp, if (isSelected) Color.White else Color(0xFF30363D)),
                            modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { selectVideoCategory(cat) }
                        ) {
                            Text(
                                text = cat,
                                color = if (isSelected) Color.Black else Color(0xFFC9D1D9),
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                val feedTracks = videoFeedCache[selectedVideoCategory] ?: if (selectedVideoCategory == "All") MusicDiscoveryEngine.videoHomeCurated else emptyList()
                if (isVideoFeedLoading && feedTracks.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(feedTracks, key = { it.id }) { vid ->
                            VideoFeedCard(
                                track = vid,
                                isCurrent = !isOfflineDeckActive && currentPlayingTrack?.id == vid.id,
                                onSelect = { playTrack(vid, queueContext = feedTracks) }
                            )
                        }
                    }
                }
            } else {
                // Music Mode: Spotify-Style Discovery Hub
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    items(MusicDiscoveryEngine.genres) { genre ->
                        val isSelected = selectedGenre == genre
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (isSelected) Color(0xFF1DB954) else Color(0xFF161B22),
                            border = BorderStroke(1.dp, if (isSelected) Color(0xFF1DB954) else Color(0xFF30363D)),
                            modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { selectGenre(genre) }
                        ) {
                            Text(
                                text = genre,
                                color = if (isSelected) Color.Black else Color(0xFFC9D1D9),
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                if (selectedGenre != "All") {
                    val liveTracks = genreTracksCache[selectedGenre].orEmpty()
                    if (isGenreLoading && liveTracks.isEmpty()) {
                        Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color(0xFF1DB954), strokeWidth = 3.dp)
                        }
                    } else if (liveTracks.isEmpty()) {
                        Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Could not load $selectedGenre tracks.", color = Color(0xFF8B949E), fontSize = 12.sp)
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = { selectGenre(selectedGenre) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954))
                                ) {
                                    Text("Reload", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        Text("$selectedGenre Mix (${liveTracks.size})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 8.dp))
                        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(liveTracks, key = { it.id }) { track ->
                                TrackRowItem(
                                    track = track,
                                    isCurrent = !isOfflineDeckActive && currentPlayingTrack?.id == track.id,
                                    isSaved = isTrackSavedInVault(track),
                                    onSelect = { playTrack(track, queueContext = liveTracks) }
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        item {
                            Text("Jump Back In", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Spacer(Modifier.height(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                MusicDiscoveryEngine.moodTiles.chunked(2).forEach { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { tile ->
                                            MoodTileCard(tile = tile, modifier = Modifier.weight(1f)) {
                                                selectGenre(tile.genreKey, tile.searchQuery)
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }

                        items(MusicDiscoveryEngine.homeShelves) { shelf ->
                            ShelfSection(shelf = shelf)
                        }
                        if (favoriteTracks.isNotEmpty()) {
                            item {
                                ShelfSection(
                                    shelf = DiscoveryShelf(
                                        title = "❤️ Liked Tracks",
                                        subtitle = "${favoriteTracks.size} favorite(s)",
                                        tracks = favoriteTracks
                                    )
                                )
                            }
                        }

                        if (historyList.isNotEmpty()) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Recently Played", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("Stats (${historyList.size})", color = Color(0xFF1DB954), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { currentTab = 3 })
                                }
                            }
                            items(historyList.take(8)) { history ->
                                val track = TrackItem(history.id, history.title, history.artist, formatSeconds(history.durationSeconds), history.thumbnailUrl)
                                TrackRowItem(
                                    track = track,
                                    isCurrent = !isOfflineDeckActive && currentPlayingTrack?.id == track.id,
                                    isSaved = isTrackSavedInVault(track),
                                    onSelect = { playTrack(track, queueContext = MusicDiscoveryEngine.allCuratedTracks) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun VideoFeedCard(track: TrackItem, isCurrent: Boolean, onSelect: () -> Unit) {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
            border = BorderStroke(1.dp, if (isCurrent) Color(0xFF1DB954) else Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onSelect() }
        ) {
            Column {
                Box(modifier = Modifier.fillMaxWidth().height(190.dp)) {
                    RemoteArtwork(url = track.thumbnailUrl, modifier = Modifier.fillMaxSize())
                    if (track.durationText.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.Black.copy(alpha = 0.82f),
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                        ) {
                            Text(
                                text = track.durationText,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = track.title,
                        color = if (isCurrent) Color(0xFF1DB954) else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(track.artist, color = Color(0xFF8B949E), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    @Composable
    private fun MoodTileCard(tile: MoodTile, modifier: Modifier = Modifier, onClick: () -> Unit) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF161B22),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = modifier.height(52.dp).clip(RoundedCornerShape(10.dp)).clickable { onClick() }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier.width(48.dp).fillMaxHeight().background(
                        Brush.linearGradient(listOf(tile.accent, tile.accent.copy(alpha = 0.55f)))
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(tile.emoji, fontSize = 19.sp)
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = tile.title,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }
    }

    @Composable
    private fun ShelfSection(shelf: DiscoveryShelf) {
        Column {
            Text(shelf.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(shelf.subtitle, color = Color(0xFF8B949E), fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(shelf.tracks, key = { it.id }) { track ->
                    ShelfTrackCard(
                        track = track,
                        isSaved = isTrackSavedInVault(track),
                        onClick = { playTrack(track, queueContext = shelf.tracks) }
                    )
                }
            }
        }
    }

    @Composable
    private fun ShelfTrackCard(track: TrackItem, isSaved: Boolean, onClick: () -> Unit) {
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.width(136.dp).clickable { onClick() }
        ) {
            Column(modifier = Modifier.padding(8.dp)) {
                Box(modifier = Modifier.fillMaxWidth().height(98.dp)) {
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxSize()) {
                        RemoteArtwork(url = track.thumbnailUrl, modifier = Modifier.fillMaxSize())
                    }
                    if (isSaved) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF1DB954),
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                        ) {
                            Text("✓", color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(track.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color(0xFF8B949E), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    @Composable
    private fun NowPlayingTab(context: Context, bridge: HostBridge) {
        if (isOfflineDeckActive) {
            val vt = activeVaultTrack
            if (vt == null) {
                EmptyPlayerState()
                return
            }
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF161B22),
                        border = BorderStroke(1.dp, Color(0xFF58A6FF).copy(alpha = 0.5f))
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF58A6FF)))
                            Spacer(Modifier.width(6.dp))
                            Text("Offline Vault • 0 KB Data", color = Color(0xFF58A6FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    AutoNextPill()
                }

                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                    modifier = Modifier.size(220.dp)
                ) {
                    VaultCoverImage(coverBytes = vt.coverBytes, modifier = Modifier.fillMaxSize())
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(vt.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(vt.artist, color = Color(0xFF8B949E), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    var isDraggingVault by remember(vt.file.absolutePath) { mutableStateOf(false) }
                    var dragVaultFrac by remember(vt.file.absolutePath) { mutableFloatStateOf(0f) }
                    val progressFrac = if (isDraggingVault) dragVaultFrac else if (vaultDurationMs > 0L) (vaultPositionMs.toFloat() / vaultDurationMs.toFloat()).coerceIn(0f, 1f) else 0f
                    val displayVaultMs = if (isDraggingVault && vaultDurationMs > 0L) (dragVaultFrac * vaultDurationMs).toLong() else vaultPositionMs
                    Slider(
                        value = progressFrac,
                        onValueChange = { frac ->
                            isDraggingVault = true
                            dragVaultFrac = frac
                        },
                        onValueChangeFinished = {
                            if (vaultDurationMs > 0L) {
                                val target = (dragVaultFrac * vaultDurationMs).toLong()
                                vaultPositionMs = target
                                exoPlayer?.seekTo(target)
                            }
                            isDraggingVault = false
                        },
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFF58A6FF), inactiveTrackColor = Color(0xFF21262D)),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatSeconds((displayVaultMs / 1000L).toInt()), color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Text(formatSeconds((vaultDurationMs / 1000L).toInt()), color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { playPrevVaultTrack(context) }) {
                        Text("⏮", color = Color.White, fontSize = 22.sp)
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF58A6FF))
                            .clickable { if (isVaultPlaying) exoPlayer?.pause() else exoPlayer?.play() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isVaultPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.Black,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    IconButton(onClick = { playNextVaultTrack(context) }) {
                        Text("⏭", color = Color.White, fontSize = 22.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            return
        }

        val track = currentPlayingTrack
        if (track == null) {
            EmptyPlayerState()
            return
        }

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, recorder.recorderState.color.copy(alpha = 0.5f)),
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                        if (recorder.isArmed) recorder.disarm(bridge)
                        else recorder.requestAutoArm(context, bridge, forceManual = true)
                    }
                ) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(recorder.recorderState.color))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = recorder.recorderState.label,
                            color = recorder.recorderState.color,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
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
                            modifier = Modifier.clickable {
                                if (!isVideoMode) {
                                    isVideoMode = true
                                    activeBridge?.log("MUSIC_MODE", "🎬 User switched to VIDEO mode")
                                    val resumeSec = playbackProgressSec.toInt().coerceAtLeast(0)
                                    if (isDirectStreamActive) {
                                        switchDirectToIFrameFallback(track, startSec = resumeSec)
                                        isIFrameFallbackActive = false
                                    }
                                }
                            }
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
                            modifier = Modifier.clickable {
                                if (isVideoMode) {
                                    isVideoMode = false
                                    activeBridge?.log("MUSIC_MODE", "🎵 User switched to AUDIO (ExoPlayer) mode")
                                    val resumeMs = (playbackProgressSec * 1000f).toLong().coerceAtLeast(0L)
                                    playerWebView?.let { wv ->
                                        wv.stopLoading()
                                        wv.loadUrl("about:blank")
                                    }
                                    startDirectAudioStream(track, startPosMs = resumeMs)
                                }
                            }
                        ) {
                            Text(
                                "🎵 Audio",
                                color = if (!isVideoMode) Color.Black else Color(0xFF8B949E),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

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

            AnimatedVisibility(visible = recorder.activeSavingInfo != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF58A6FF).copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color(0xFF58A6FF).copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("⚙️", fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Saving offline: ${recorder.activeSavingInfo?.title}",
                            color = Color(0xFF58A6FF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = track.title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "${track.artist} • ${if (directStreamInfoLabel.isNotBlank()) directStreamInfoLabel else streamQuality}",
                        color = Color(0xFF8B949E),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val isSaved = isTrackSavedInVault(track)
                    val isDlThis = activeDownloadTrackId == track.id
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSaved) Color(0xFF1DB954).copy(alpha = 0.2f) else Color(0xFF161B22),
                        border = BorderStroke(1.dp, if (isSaved || isDlThis) Color(0xFF1DB954) else Color(0xFF30363D)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isSaved && !isDlThis) {
                                downloadTrackDirect(track, silentIfExists = false)
                            }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isSaved -> Text("✓", color = Color(0xFF1DB954), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                isDlThis -> Text(
                                    "${(activeDownloadProgress * 100f).roundToInt()}%",
                                    color = Color(0xFF1DB954),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                else -> Text("⬇", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    val isLiked = favoriteIds.contains(track.id)
                    IconButton(onClick = { toggleFavorite(track) }, modifier = Modifier.size(36.dp)) {
                        Text(if (isLiked) "❤️" else "🤍", fontSize = 19.sp)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isShuffleEnabled) Color(0xFF1DB954).copy(alpha = 0.2f) else Color(0xFF161B22),
                        border = BorderStroke(1.dp, if (isShuffleEnabled) Color(0xFF1DB954) else Color(0xFF30363D)),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                            isShuffleEnabled = !isShuffleEnabled
                            bridge.showToast(if (isShuffleEnabled) "🔀 Shuffle ON" else "Shuffle OFF")
                        }
                    ) {
                        Text("🔀", fontSize = 14.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                var isDraggingStream by remember(track.id) { mutableStateOf(false) }
                var dragStreamFrac by remember(track.id) { mutableFloatStateOf(0f) }
                val progressFraction = if (isDraggingStream) dragStreamFrac else if (trackDurationSec > 0f) (playbackProgressSec / trackDurationSec).coerceIn(0f, 1f) else 0f
                val displayPosSec = if (isDraggingStream && trackDurationSec > 0f) dragStreamFrac * trackDurationSec else playbackProgressSec
                Slider(
                    value = progressFraction,
                    onValueChange = { frac ->
                        isDraggingStream = true
                        dragStreamFrac = frac
                    },
                    onValueChangeFinished = {
                        if (trackDurationSec > 0f) seek(dragStreamFrac * trackDurationSec)
                        isDraggingStream = false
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
                    Text(formatSeconds(displayPosSec.roundToInt()), color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(formatSeconds(trackDurationSec.roundToInt()), color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { playPrevInQueue() }) {
                    Text("⏮", color = Color.White, fontSize = 22.sp)
                }

                IconButton(onClick = { seek((playbackProgressSec - 10f).coerceAtLeast(0f)) }) {
                    Text("-10s", color = Color(0xFF8B949E), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1DB954))
                        .clickable { if (!isResolvingStream) { if (isPlaying) pause() else play() } },
                    contentAlignment = Alignment.Center
                ) {
                    if (isResolvingStream) {
                        CircularProgressIndicator(color = Color.Black, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                    } else {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.Black,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                IconButton(onClick = { seek((playbackProgressSec + 10f).coerceAtMost(trackDurationSec)) }) {
                    Text("+10s", color = Color(0xFF8B949E), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                IconButton(onClick = { playNextInQueue() }) {
                    Text("⏭", color = Color.White, fontSize = 22.sp)
                }
            }

            // Clickable Up Next Queue Pill + Auto-Next Toggle
            val nextIdx = if (currentQueueIndex + 1 < playQueue.size) currentQueueIndex + 1 else 0
            val nextTrack = playQueue.getOrNull(nextIdx)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFF30363D)),
                    modifier = Modifier.weight(1f).padding(end = 8.dp).clip(RoundedCornerShape(12.dp)).clickable {
                        showQueueSheet = true
                    }
                ) {
                    Text(
                        text = if (nextTrack != null && playQueue.size > 1) "📋 Up Next (${playQueue.size}): ${nextTrack.title}" else "📋 Queue (${playQueue.size})",
                        color = Color(0xFFC9D1D9),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                AutoNextPill()
            }
        }
    }

    @Composable
    private fun AutoNextPill() {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (autoPlayNextEnabled) Color(0xFF1DB954).copy(alpha = 0.2f) else Color(0xFF161B22),
            border = BorderStroke(1.dp, if (autoPlayNextEnabled) Color(0xFF1DB954) else Color(0xFF30363D)),
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                autoPlayNextEnabled = !autoPlayNextEnabled
            }
        ) {
            Text(
                text = if (autoPlayNextEnabled) "⏭ Auto-Next: ON" else "⏭ Auto-Next: OFF",
                color = if (autoPlayNextEnabled) Color(0xFF1DB954) else Color(0xFF8B949E),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }

    @Composable
    private fun EmptyPlayerState() {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🎵", fontSize = 42.sp)
                Spacer(Modifier.height(10.dp))
                Text("No Track Active", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Pick a song from Explore or play from Offline Vault", color = Color(0xFF8B949E), fontSize = 12.sp)
            }
        }
    }
    @Composable
    private fun UpNextQueueDialog(context: Context) {
        AlertDialog(
            onDismissRequest = { showQueueSheet = false },
            containerColor = Color(0xFF161B22),
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isOfflineDeckActive) "Offline Vault Queue (${vaultTracks.size})" else "Up Next (${playQueue.size})",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isShuffleEnabled) Color(0xFF1DB954) else Color(0xFF21262D),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                            isShuffleEnabled = !isShuffleEnabled
                        }
                    ) {
                        Text(
                            text = if (isShuffleEnabled) "🔀 Shuffle ON" else "🔀 Off",
                            color = if (isShuffleEnabled) Color.Black else Color(0xFFC9D1D9),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            },
            text = {
                if (isOfflineDeckActive) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(vaultTracks, key = { it.file.absolutePath }) { vt ->
                            val isCurr = activeVaultTrack?.file?.absolutePath == vt.file.absolutePath
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isCurr) Color(0xFF58A6FF).copy(alpha = 0.16f) else Color(0xFF0D1117),
                                border = BorderStroke(1.dp, if (isCurr) Color(0xFF58A6FF) else Color(0xFF30363D)),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    playVaultTrack(context, vt)
                                    showQueueSheet = false
                                }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(vt.title, color = if (isCurr) Color(0xFF58A6FF) else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(vt.artist, color = Color(0xFF8B949E), fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(playQueue.indices.toList()) { idx ->
                            val item = playQueue[idx]
                            val isCurr = idx == currentQueueIndex && currentPlayingTrack?.id == item.id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isCurr) Color(0xFF1DB954).copy(alpha = 0.16f) else Color(0xFF0D1117),
                                border = BorderStroke(1.dp, if (isCurr) Color(0xFF1DB954) else Color(0xFF30363D)),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    currentQueueIndex = idx
                                    playTrack(item, queueContext = null, switchTabToPlayer = false)
                                    showQueueSheet = false
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(item.title, color = if (isCurr) Color(0xFF1DB954) else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.artist, color = Color(0xFF8B949E), fontSize = 10.sp, maxLines = 1)
                                    }
                                    if (!isCurr && playQueue.size > 1) {
                                        IconButton(
                                            onClick = {
                                                val updated = playQueue.toMutableList()
                                                updated.removeAt(idx)
                                                playQueue = updated
                                                if (idx < currentQueueIndex) currentQueueIndex -= 1
                                            },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "Remove", tint = Color(0xFF8B949E), modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showQueueSheet = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF21262D))
                ) {
                    Text("Close", color = Color(0xFFC9D1D9))
                }
            }
        )
    }

    @Composable
    private fun OfflineVaultTab(context: Context, bridge: HostBridge) {
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Offline Music Vault", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    Text("Music/Omni Music • ${vaultTracks.size} Saved Track(s)", color = Color(0xFF1DB954), fontSize = 11.sp)
                }
                if (vaultTracks.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF1DB954),
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                            isShuffleEnabled = true
                            val pick = vaultTracks.random()
                            playVaultTrack(context, pick)
                        }
                    ) {
                        Text("🔀 Shuffle", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = { reloadVault(context) }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Vault", tint = Color(0xFF58A6FF))
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Saved Session", "${recorder.savedCount}", "M4A 192kbps", Color(0xFF1DB954), Modifier.weight(1f))
                StatCard("Discarded", "${recorder.discardedCount}", "Seek/Skip clean", Color(0xFFD29922), Modifier.weight(1f))
            }

            Spacer(Modifier.height(14.dp))

            if (vaultTracks.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("📼", fontSize = 36.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Your Offline Vault is empty", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (recorder.isArmed) "Play any song from 0:00 to the end and it will save here automatically!"
                            else "Tap 'Arm Tape' on Explore or Player to auto-save songs you listen to.",
                            color = Color(0xFF8B949E),
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vaultTracks, key = { it.file.absolutePath }) { vt ->
                        val isCurrent = isOfflineDeckActive && activeVaultTrack?.file?.absolutePath == vt.file.absolutePath
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) Color(0xFF58A6FF).copy(alpha = 0.14f) else Color(0xFF161B22),
                            border = BorderStroke(1.dp, if (isCurrent) Color(0xFF58A6FF) else Color.White.copy(alpha = 0.08f)),
                            modifier = Modifier.fillMaxWidth().clickable { playVaultTrack(context, vt) }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.size(44.dp)) {
                                        VaultCoverImage(coverBytes = vt.coverBytes, modifier = Modifier.fillMaxSize())
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = vt.title,
                                            color = if (isCurrent) Color(0xFF58A6FF) else Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val mb = String.format(Locale.US, "%.1f MB", vt.sizeBytes / (1024.0 * 1024.0))
                                        val dur = if (vt.durationMs > 0L) formatSeconds((vt.durationMs / 1000L).toInt()) else ""
                                        Text(
                                            text = "${vt.artist} • $mb" + if (dur.isNotEmpty()) " • $dur" else "",
                                            color = Color(0xFF8B949E),
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        if (isCurrent) {
                                            exoPlayer?.stop()
                                            isOfflineDeckActive = false
                                            activeVaultTrack = null
                                        }
                                        vt.file.delete()
                                        reloadVault(context)
                                        bridge.showToast("Deleted ${vt.title}")
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFF85149).copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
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
        title: String,
        subtitle: String,
        subtitleColor: Color = Color(0xFF1DB954),
        thumbUrl: String,
        coverBytes: ByteArray?,
        isPlaying: Boolean,
        isLoading: Boolean = false,
        progress: Float,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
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
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = if (coverBytes != null || thumbUrl.isEmpty()) Color(0xFF58A6FF) else Color(0xFF1DB954),
                    trackColor = Color(0xFF30363D)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Card(shape = RoundedCornerShape(6.dp), modifier = Modifier.size(36.dp)) {
                            if (thumbUrl.isNotEmpty()) {
                                RemoteArtwork(url = thumbUrl, modifier = Modifier.fillMaxSize())
                            } else {
                                VaultCoverImage(coverBytes = coverBytes, modifier = Modifier.fillMaxSize())
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, color = subtitleColor, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onPlayPause, enabled = !isLoading, modifier = Modifier.size(34.dp)) {
                            if (isLoading) {
                                CircularProgressIndicator(color = Color(0xFF1DB954), strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            } else {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Close else Icons.Default.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                            Text("⏭", color = Color.White, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun TrackRowItem(track: TrackItem, isCurrent: Boolean, isSaved: Boolean = false, onSelect: () -> Unit) {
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(track.artist, color = Color(0xFF8B949E), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (isSaved) {
                                Spacer(Modifier.width(6.dp))
                                Text("✓ In Vault", color = Color(0xFF1DB954), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                if (track.durationText.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(track.durationText, color = Color(0xFF8B949E), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    @Composable
    private fun VaultCoverImage(coverBytes: ByteArray?, modifier: Modifier = Modifier) {
        val bitmap = remember(coverBytes) {
            coverBytes?.let { bytes ->
                try {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                } catch (_: Exception) {
                    null
                }
            }
        }
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
        } else {
            Box(modifier = modifier.background(Color(0xFF21262D)), contentAlignment = Alignment.Center) {
                Text("🎵", fontSize = 22.sp)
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