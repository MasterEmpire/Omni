package com.omni.plugin.player

import android.content.Context
import android.net.Uri
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import com.omni.hub.api.HostBridge
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// ========================================================
// 1. EXTRACTOR MODAL (AUTO BRIDGE + COPY-PASTE JSON)
// ========================================================

@Composable
fun StudyExtractorSheet(
    context: Context,
    bridge: HostBridge,
    video: VideoItem,
    cues: List<SubtitleCue>,
    onDeckCreated: (StudyReelDeck) -> Unit,
    onOpenExistingDeck: (StudyReelDeck) -> Unit,
    onClose: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val cleanMovieTitle = remember(video.name) {
        OpenSubtitlesService.cleanTitle(video.name).ifEmpty { video.name.substringBeforeLast(".") }
    }
    var existingDecks by remember(video.id) {
        mutableStateOf(StudyReelStore.getDecksForVideo(context, video.id, video.path))
    }

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Copy/Paste, 1 = Auto AI
    var focusMode by remember { mutableStateOf("ALL") } // "ALL", "SLANG_IDIOMS", "RARE_VOCAB"
    var jsonInput by remember { mutableStateOf("") }
    var isExtracting by remember { mutableStateOf(false) }
    var extractStatus by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val provider = remember { OmniAiBridgeClient.getProvider(context) }
    val providerLabel = if (provider == OmniAiBridgeClient.PROVIDER_OMNI_BROWSER) {
        "Omni Browser (${OmniAiBridgeClient.getModel(context)})"
    } else {
        "Groq (Qwen 3.8 27B)"
    }

    fun buildAndOpenFromJson(rawJson: String) {
        val (moments, err) = StudyPromptBuilder.parseAiMomentsJson(rawJson, cues)
        if (err != null || moments.isEmpty()) {
            errorMsg = err ?: "No moments found in JSON."
            return
        }
        val deck = StudyReelDeck(
            title = cleanMovieTitle,
            sourceVideoId = video.id,
            sourceVideoUri = video.uri.toString(),
            sourceVideoPath = video.path,
            moments = moments
        )
        StudyReelStore.saveDeck(context, deck)
        existingDecks = StudyReelStore.getDecksForVideo(context, video.id, video.path)
        bridge.showToast("Built TikTok Reel with ${moments.size} moments!")
        onDeckCreated(deck)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f))
            .clickable(onClick = onClose)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xFF0B0E14), RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .clickable(enabled = false) {}
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "English Study Reels",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Extract B2+ idioms, slang & rare vocab into a TikTok feed",
                        color = Color(0xFF00E676),
                        fontSize = 11.sp
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF8B949E))
                }
            }

            // Existing Reels for this Movie
            if (existingDecks.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "SAVED REELS FOR THIS MOVIE",
                    color = Color(0xFF8B949E),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(6.dp))
                existingDecks.forEach { deck ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF00E676).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFF00E676).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenExistingDeck(deck) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "▶  ${deck.title}",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${deck.moments.size} study clips • ${deck.moments.count { it.mastered }} mastered",
                                    color = Color(0xFF00E676),
                                    fontSize = 11.sp
                                )
                            }
                            Text("OPEN ›", color = Color(0xFF00E676), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (cues.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color(0xFFF85149).copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Load an .srt subtitle first (via CC button) so we have timestamps to extract.",
                        color = Color(0xFFF85149),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                return@Column
            }

            // Focus Filter Pills
            Text("Learner Focus (B2 → C2)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    "ALL" to "All Gems",
                    "SLANG_IDIOMS" to "Slang & Idioms",
                    "RARE_VOCAB" to "Rare Vocab"
                ).forEach { (key, label) ->
                    val sel = focusMode == key
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (sel) Color(0xFF00E676).copy(alpha = 0.2f) else Color(0xFF161B22),
                        border = BorderStroke(1.dp, if (sel) Color(0xFF00E676) else Color.White.copy(alpha = 0.12f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { focusMode = key }
                    ) {
                        Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                color = if (sel) Color(0xFF00E676) else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Mode Switcher: Copy/Paste vs Auto Bridge
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(0 to "📋 Copy & Paste JSON", 1 to "⚡ Auto AI Extract").forEach { (idx, label) ->
                    val sel = selectedTab == idx
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (sel) Color(0xFF58A6FF).copy(alpha = 0.2f) else Color(0xFF161B22),
                        border = BorderStroke(1.dp, if (sel) Color(0xFF58A6FF) else Color.White.copy(alpha = 0.12f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !isExtracting) {
                                selectedTab = idx
                                errorMsg = null
                            }
                    ) {
                        Box(modifier = Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                color = if (sel) Color(0xFF58A6FF) else Color(0xFF8B949E),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (selectedTab == 0) {
                val compressedPreview = remember(cues) { StudyPromptBuilder.compressSrtForAi(cues) }
                Text(
                    text = "${cues.size} cues compressed (${compressedPreview.length / 1000} KB) — ready for Gemini, ChatGPT, or Claude.",
                    color = Color(0xFF8B949E),
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(8.dp))

                Button(
                    onClick = {
                        val bundle = StudyPromptBuilder.buildCopyPasteBundle(cues, cleanMovieTitle, focusMode)
                        clipboard.setText(AnnotatedString(bundle))
                        bridge.showToast("Copied Prompt + SRT! Paste in AI, copy JSON, then paste below.")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6FEB)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text("1. Copy Prompt + Cleaned SRT", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("2. Paste AI JSON Result", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "📥 Paste Clipboard",
                        color = Color(0xFF00E676),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                val clipText = clipboard.getText()?.text
                                if (!clipText.isNullOrBlank()) {
                                    jsonInput = clipText
                                    errorMsg = null
                                } else {
                                    bridge.showToast("Clipboard is empty")
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                Spacer(Modifier.height(6.dp))

                OutlinedTextField(
                    value = jsonInput,
                    onValueChange = {
                        jsonInput = it
                        errorMsg = null
                    },
                    minLines = 4,
                    maxLines = 6,
                    placeholder = { Text("[{\"start\":\"00:12:04.2\",\"end\":\"00:12:07.8\",\"line\":\"...\",\"phrase\":\"...\",\"meaning\":\"...\"}]", fontSize = 11.sp) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFF00E676),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.2f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = { buildAndOpenFromJson(jsonInput) },
                    enabled = jsonInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text("▶  Build TikTok Study Reel", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF161B22),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Engine: $providerLabel",
                            color = Color(0xFF00E676),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Automatically scans all ${cues.size} lines through your configured AI bridge and launches the TikTok reel.",
                            color = Color(0xFF8B949E),
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (isExtracting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        CircularProgressIndicator(color = Color(0xFF00E676), strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Text(extractStatus.ifBlank { "Scanning movie..." }, color = Color.White, fontSize = 12.sp)
                    }
                }

                Button(
                    onClick = {
                        if (isExtracting) return@Button
                        isExtracting = true
                        errorMsg = null
                        extractStatus = "Preparing transcript..."
                        scope.launch {
                            val (moments, err) = StudyAiExtractor.extractViaBridge(
                                context = context,
                                bridge = bridge,
                                cues = cues,
                                movieTitle = cleanMovieTitle,
                                focusMode = focusMode,
                                onStatus = { extractStatus = it }
                            )
                            isExtracting = false
                            if (moments.isNotEmpty()) {
                                val deck = StudyReelDeck(
                                    title = cleanMovieTitle,
                                    sourceVideoId = video.id,
                                    sourceVideoUri = video.uri.toString(),
                                    sourceVideoPath = video.path,
                                    moments = moments
                                )
                                StudyReelStore.saveDeck(context, deck)
                                bridge.showToast("Extracted ${moments.size} study moments!")
                                onDeckCreated(deck)
                            } else {
                                errorMsg = err ?: "Could not extract moments."
                            }
                        }
                    },
                    enabled = !isExtracting,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text(
                        if (isExtracting) "Extracting..." else "⚡ Extract & Launch Reel",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }

            if (errorMsg != null) {
                Spacer(Modifier.height(8.dp))
                Text(errorMsg!!, color = Color(0xFFF85149), fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

// ========================================================
// 2. TIKTOK VERTICAL SWIPE REEL PLAYER
// ========================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudyReelsFeedScreen(
    context: Context,
    bridge: HostBridge,
    deck: StudyReelDeck,
    onDeckUpdated: (StudyReelDeck) -> Unit,
    onJumpToMovie: (videoId: Long, path: String, uriStr: String, seekMs: Long) -> Unit,
    onClose: () -> Unit
) {
    var currentDeck by remember(deck.id) { mutableStateOf(deck) }
    var filterMode by remember { mutableStateOf("ALL") } // "ALL", "TO_LEARN", "STARRED"
    var isLoopCurrent by remember { mutableStateOf(true) }
    var isSlowMo by remember { mutableStateOf(false) }
    var isZoomFill by remember { mutableStateOf(false) }
    var isPausedByUser by remember { mutableStateOf(false) }
    var revealedMeaningId by remember { mutableStateOf<String?>(null) }
    var isPlayingState by remember { mutableStateOf(true) }
    var clipProgress by remember { mutableFloatStateOf(0f) }

    // Export Dialog State
    var showExportDialog by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgressText by remember { mutableStateOf("") }
    var exportProgressFraction by remember { mutableFloatStateOf(0f) }
    var exportJob by remember { mutableStateOf<Job?>(null) }

    val scope = rememberCoroutineScope()

    BackHandler {
        if (isExporting) {
            exportJob?.cancel()
            isExporting = false
        } else if (showExportDialog) {
            showExportDialog = false
        } else {
            onClose()
        }
    }

    val activeMoments = remember(currentDeck.moments, filterMode) {
        when (filterMode) {
            "TO_LEARN" -> currentDeck.moments.filter { !it.mastered }
            "STARRED" -> currentDeck.moments.filter { it.starred }
            else -> currentDeck.moments
        }
    }

    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { activeMoments.size.coerceAtLeast(1) }
    )

    LaunchedEffect(filterMode) {
        if (pagerState.currentPage != 0) {
            pagerState.scrollToPage(0)
        }
        revealedMeaningId = null
        isPausedByUser = false
    }

    val player = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }

    // Load the deck's source video once
    LaunchedEffect(currentDeck.sourceVideoUri, currentDeck.sourceVideoPath) {
        val uri = runCatching { Uri.parse(currentDeck.sourceVideoUri) }.getOrNull()
            ?: if (currentDeck.sourceVideoPath.isNotEmpty()) Uri.fromFile(java.io.File(currentDeck.sourceVideoPath)) else null
        if (uri != null) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
        }
    }

    LaunchedEffect(isSlowMo) {
        player.playbackParameters = PlaybackParameters(if (isSlowMo) 0.75f else 1.0f)
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlayingState = playing
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    // Seek whenever active page changes
    LaunchedEffect(pagerState.settledPage, activeMoments) {
        val idx = pagerState.settledPage
        val moment = activeMoments.getOrNull(idx) ?: return@LaunchedEffect
        revealedMeaningId = null
        isPausedByUser = false
        clipProgress = 0f
        player.seekTo(moment.clipStartMs)
        player.play()
    }

    // Loop / Auto-scroll monitor loop
    LaunchedEffect(pagerState.settledPage, activeMoments, isLoopCurrent, isPausedByUser) {
        while (isActive) {
            val idx = pagerState.settledPage
            val moment = activeMoments.getOrNull(idx)
            if (moment != null) {
                val span = (moment.clipEndMs - moment.clipStartMs).coerceAtLeast(500L)
                val cur = player.currentPosition
                clipProgress = ((cur - moment.clipStartMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)

                if (!isPausedByUser && cur >= moment.clipEndMs) {
                    if (isLoopCurrent) {
                        player.seekTo(moment.clipStartMs)
                        if (!player.isPlaying) player.play()
                    } else if (idx < activeMoments.lastIndex) {
                        pagerState.animateScrollToPage(idx + 1)
                    } else {
                        player.seekTo(moment.clipStartMs)
                    }
                }
            }
            delay(80L)
        }
    }

    fun updateMoment(targetId: String, transform: (StudyMoment) -> StudyMoment) {
        val updatedList = currentDeck.moments.map { if (it.id == targetId) transform(it) else it }
        val updatedDeck = currentDeck.copy(moments = updatedList)
        currentDeck = updatedDeck
        StudyReelStore.saveDeck(context, updatedDeck)
        onDeckUpdated(updatedDeck)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (activeMoments.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = if (filterMode == "STARRED") "No starred clips yet" else "All clips mastered!",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { filterMode = "ALL" },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676))
                    ) {
                        Text("Show All Clips", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            VerticalPager(
                state = pagerState,
                key = { idx -> activeMoments.getOrNull(idx)?.id ?: "empty_$idx" },
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val moment = activeMoments.getOrNull(pageIndex) ?: return@VerticalPager
                val isCurrentPage = pagerState.currentPage == pageIndex
                val isMeaningOpen = revealedMeaningId == moment.id

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable {
                            if (isMeaningOpen) {
                                revealedMeaningId = null
                                isPausedByUser = false
                                player.play()
                            } else {
                                if (player.isPlaying) {
                                    isPausedByUser = true
                                    player.pause()
                                } else {
                                    isPausedByUser = false
                                    player.play()
                                }
                            }
                        }
                ) {
                    if (isCurrentPage) {
                        var pageTexView by remember { mutableStateOf<TextureView?>(null) }
                        DisposableEffect(pageIndex) {
                            onDispose {
                                pageTexView?.let { player.clearVideoTextureView(it) }
                            }
                        }
                        AndroidView(
                            factory = { ctx ->
                                val tv = TextureView(ctx).apply { keepScreenOn = true }
                                val layout = AspectRatioFrameLayout(ctx).apply {
                                    resizeMode = if (isZoomFill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    addView(
                                        tv,
                                        ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    )
                                    val vs = player.videoSize
                                    if (vs.width > 0 && vs.height > 0) {
                                        setAspectRatio((vs.width * vs.pixelWidthHeightRatio) / vs.height.toFloat())
                                    }
                                }