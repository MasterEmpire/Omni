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
import androidx.compose.foundation.text.selection.SelectionContainer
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
                .heightIn(max = 640.dp)
                .align(Alignment.BottomCenter)
                .background(Color(0xFF0B0E14), RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .navigationBarsPadding()
                .imePadding()
                .clickable(enabled = false) {}
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Sheet Drag Handle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.22f))
                )
            }

            // Pinned Header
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

            Spacer(Modifier.height(10.dp))

            // Scrollable Middle Content (Never clips the bottom CTA button)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                // Existing Reels for this Movie
                if (existingDecks.isNotEmpty()) {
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
                    Spacer(Modifier.height(8.dp))
                }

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
                } else {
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

                    Spacer(Modifier.height(10.dp))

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
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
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

                    Spacer(Modifier.height(10.dp))

                    if (selectedTab == 0) {
                        val compressedPreview = remember(cues) { StudyPromptBuilder.compressSrtForAi(cues) }
                        Text(
                            text = "${cues.size} cues compressed (${(compressedPreview.length / 1000).coerceAtLeast(1)} KB) — ready for Gemini, ChatGPT, or Claude.",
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
                            modifier = Modifier.fillMaxWidth().height(40.dp)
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
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (jsonInput.isNotEmpty()) {
                                    Text(
                                        text = "Clear",
                                        color = Color(0xFF8B949E),
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable {
                                                jsonInput = ""
                                                errorMsg = null
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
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
                        }

                        Spacer(Modifier.height(6.dp))

                        OutlinedTextField(
                            value = jsonInput,
                            onValueChange = {
                                jsonInput = it
                                errorMsg = null
                            },
                            minLines = 3,
                            maxLines = 4,
                            placeholder = { Text("[{\"start\":\"00:12:04.2\",\"end\":\"00:12:07.8\",\"line\":\"...\",\"phrase\":\"...\",\"meaning\":\"...\"}]", fontSize = 11.sp) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF00E676),
                                unfocusedBorderColor = Color.White.copy(alpha = 0.2f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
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

                        if (isExtracting) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(vertical = 4.dp)
                            ) {
                                CircularProgressIndicator(color = Color(0xFF00E676), strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                                Text(extractStatus.ifBlank { "Scanning movie..." }, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }

                    // Selectable & 1-Tap Copyable Error Box
                    if (errorMsg != null) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x26F85149),
                            border = BorderStroke(1.dp, Color(0xFFF85149).copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Error Details",
                                        color = Color(0xFFF85149),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = Color(0xFF161B22),
                                        border = BorderStroke(0.8.dp, Color(0xFFF85149).copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                clipboard.setText(AnnotatedString(errorMsg!!))
                                                bridge.showToast("Error copied to clipboard")
                                            }
                                    ) {
                                        Text(
                                            text = "📋 Copy Error",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 105.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = errorMsg!!,
                                            color = Color(0xFFFFB4AE),
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pinned Bottom Primary CTA Button (Always visible!)
            if (cues.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                if (selectedTab == 0) {
                    Button(
                        onClick = { buildAndOpenFromJson(jsonInput) },
                        enabled = jsonInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text("▶  Build TikTok Study Reel", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                } else {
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
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            if (isExtracting) "Extracting..." else "⚡ Extract & Launch Reel",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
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
                                pageTexView = tv
                                player.setVideoTextureView(tv)
                                layout
                            },
                            update = { layout ->
                                layout.resizeMode = if (isZoomFill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                                val vs = player.videoSize
                                if (vs.width > 0 && vs.height > 0) {
                                    layout.setAspectRatio((vs.width * vs.pixelWidthHeightRatio) / vs.height.toFloat())
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF07090E)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = moment.targetPhrase,
                                color = Color(0xFF00E676).copy(alpha = 0.5f),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Bottom Gradient Scrim
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.65f),
                                        Color.Black.copy(alpha = 0.92f)
                                    )
                                )
                            )
                    )

                    // Center Pause Indicator
                    if (isCurrentPage && !isPlayingState && !isMeaningOpen) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.6f),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(62.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                CinePlayPauseIcon(isPlaying = false, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }
                    }

                    // Right-Side TikTok Action Rail
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 12.dp, bottom = 36.dp)
                    ) {
                        // Replay
                        ReelRailButton(
                            iconText = "↺",
                            label = "Replay",
                            isActive = false,
                            onClick = {
                                bridge.vibrate(25L)
                                isPausedByUser = false
                                player.seekTo(moment.clipStartMs)
                                player.play()
                            }
                        )

                        // Loop vs Auto-Next
                        ReelRailButton(
                            iconText = if (isLoopCurrent) "🔁" else "⏭",
                            label = if (isLoopCurrent) "Loop" else "Auto",
                            isActive = isLoopCurrent,
                            onClick = {
                                isLoopCurrent = !isLoopCurrent
                                bridge.showToast(if (isLoopCurrent) "Looping clip" else "Auto-scroll next clip")
                            }
                        )

                        // 0.75x Slow-Mo
                        ReelRailButton(
                            iconText = if (isSlowMo) ".75x" else "1.0x",
                            label = "Speed",
                            isActive = isSlowMo,
                            onClick = { isSlowMo = !isSlowMo }
                        )

                        // Star
                        ReelRailButton(
                            iconText = if (moment.starred) "★" else "☆",
                            label = "Star",
                            isActive = moment.starred,
                            activeColor = Color(0xFFFFD600),
                            onClick = {
                                bridge.vibrate(25L)
                                updateMoment(moment.id) { it.copy(starred = !it.starred) }
                            }
                        )

                        // Got it / Mastered
                        ReelRailButton(
                            iconText = "✓",
                            label = if (moment.mastered) "Done" else "Learn",
                            isActive = moment.mastered,
                            onClick = {
                                bridge.vibrate(30L)
                                val nextVal = !moment.mastered
                                updateMoment(moment.id) { it.copy(mastered = nextVal) }
                            }
                        )

                        // Fit / Zoom Fill
                        ReelRailButton(
                            iconText = if (isZoomFill) "⊡" else "⛶",
                            label = if (isZoomFill) "Fill" else "Fit",
                            isActive = isZoomFill,
                            onClick = { isZoomFill = !isZoomFill }
                        )

                        // Jump to full movie at this timestamp
                        if (!currentDeck.isExportedBundle) {
                            ReelRailButton(
                                iconText = "🎬",
                                label = "Movie",
                                isActive = false,
                                onClick = {
                                    player.pause()
                                    onJumpToMovie(
                                        currentDeck.sourceVideoId,
                                        currentDeck.sourceVideoPath,
                                        currentDeck.sourceVideoUri,
                                        moment.startMs
                                    )
                                }
                            )
                        }
                    }

                    // Bottom-Left Subtitle + Offline Tap-to-Define Card
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(start = 16.dp, end = 84.dp, bottom = 28.dp)
                    ) {
                        // Category + Timestamp Pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF00E676).copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, Color(0xFF00E676).copy(alpha = 0.6f))
                            ) {
                                Text(
                                    text = moment.category.uppercase(),
                                    color = Color(0xFF00E676),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Text(
                                text = StudyPromptBuilder.formatCompactTime(moment.startMs),
                                color = Color(0xFF8B949E),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        // Offline Meaning Card (Revealed on Subtitle Tap)
                        AnimatedVisibility(
                            visible = isMeaningOpen,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xEB11151D),
                                border = BorderStroke(1.dp, Color(0xFF00E676).copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        revealedMeaningId = null
                                        isPausedByUser = false
                                        player.play()
                                    }
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "“${moment.targetPhrase}”",
                                            color = Color(0xFF00E676),
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "OFFLINE ✓",
                                            color = Color(0xFF8B949E),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = moment.meaning,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        lineHeight = 19.sp
                                    )
                                    if (moment.sceneNuance.isNotBlank()) {
                                        Text(
                                            text = "Scene: ${moment.sceneNuance}",
                                            color = Color(0xFF58A6FF),
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        )
                                    }
                                }
                            }
                        }

                        // Tappable Subtitle Box with Highlighted Target Phrase
                        val highlightedLine = remember(moment.subtitleText, moment.targetPhrase) {
                            buildHighlightedSubtitle(moment.subtitleText, moment.targetPhrase)
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color.Black.copy(alpha = 0.78f),
                            border = BorderStroke(
                                1.dp,
                                if (isMeaningOpen) Color(0xFF00E676) else Color.White.copy(alpha = 0.2f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    bridge.vibrate(25L)
                                    if (isMeaningOpen) {
                                        revealedMeaningId = null
                                        isPausedByUser = false
                                        player.play()
                                    } else {
                                        revealedMeaningId = moment.id
                                        isPausedByUser = true
                                        player.pause()
                                    }
                                }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Text(
                                    text = highlightedLine,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 23.sp
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (isMeaningOpen) "Tap to hide & resume" else "Tap subtitle for offline meaning • ${moment.targetPhrase}",
                                    color = Color(0xFF00E676).copy(alpha = 0.9f),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Bottom Clip Progress Bar
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color.White.copy(alpha = 0.18f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(if (isCurrentPage) clipProgress else 0f)
                                .background(Color(0xFF00E676))
                        )
                    }
                }
            }
        }

        // Top Floating Header (Back, Title, Filter Pills, Export)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text(
                            text = currentDeck.title,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val counterText = if (activeMoments.isEmpty()) "0 / 0" else "${pagerState.currentPage + 1} / ${activeMoments.size}"
                        Text(
                            text = if (currentDeck.isExportedBundle) "$counterText • EXPORTED" else counterText,
                            color = Color(0xFF00E676),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Export Study Pack Button
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF00E676).copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, Color(0xFF00E676)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showExportDialog = true }
                ) {
                    Text(
                        text = "⬇ Export",
                        color = Color(0xFF00E676),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Filter Pills
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 6.dp)) {
                listOf(
                    "ALL" to "All (${currentDeck.moments.size})",
                    "TO_LEARN" to "To Learn (${currentDeck.moments.count { !it.mastered }})",
                    "STARRED" to "★ Starred (${currentDeck.moments.count { it.starred }})"
                ).forEach { (key, label) ->
                    val sel = filterMode == key
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (sel) Color.White else Color.Black.copy(alpha = 0.55f),
                        border = BorderStroke(0.8.dp, if (sel) Color.White else Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { filterMode = key }
                    ) {
                        Text(
                            text = label,
                            color = if (sel) Color.Black else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Export Dialog
        if (showExportDialog) {
            AlertDialog(
                onDismissRequest = { if (!isExporting) showExportDialog = false },
                containerColor = Color(0xFF161B22),
                shape = RoundedCornerShape(16.dp),
                title = {
                    Column {
                        Text("Export Study Clips", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Save clips before deleting the movie", color = Color(0xFF00E676), fontSize = 11.sp)
                    }
                },
                text = {
                    if (isExporting) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            LinearProgressIndicator(
                                progress = { exportProgressFraction.coerceIn(0f, 1f) },
                                color = Color(0xFF00E676),
                                trackColor = Color.White.copy(alpha = 0.15f),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(exportProgressText, color = Color.White, fontSize = 12.sp)
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val exportPool = if (activeMoments.isNotEmpty()) activeMoments else currentDeck.moments
                            Text(
                                text = "Ready to export ${exportPool.size} clips from \"${currentDeck.title}\".",
                                color = Color(0xFFC9D1D9),
                                fontSize = 13.sp
                            )

                            // Mode 1: Stitched Study Pack
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0D1117),
                                border = BorderStroke(1.dp, Color(0xFF00E676)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        player.pause()
                                        isExporting = true
                                        exportProgressFraction = 0f
                                        exportProgressText = "Starting stitched export..."
                                        exportJob = scope.launch {
                                            val res = StudyClipExporter.exportStitchedStudyPack(
                                                context = context,
                                                deck = currentDeck,
                                                momentsToExport = exportPool,
                                                onProgress = { cur, tot, phrase ->
                                                    exportProgressFraction = cur.toFloat() / tot.coerceAtLeast(1)
                                                    exportProgressText = "Stitching $cur/$tot: $phrase"
                                                }
                                            )
                                            isExporting = false
                                            showExportDialog = false
                                            bridge.showToast(res.message)
                                            if (res.success && res.updatedDeck != null) {
                                                currentDeck = res.updatedDeck
                                                onDeckUpdated(res.updatedDeck)
                                            }
                                        }
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("1. Stitched Study Pack (Recommended)", color = Color(0xFF00E676), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        "Merges all clips into 1 MP4 in Movies/OmniReels and re-links this TikTok deck so you can safely Nuke the 4GB movie.",
                                        color = Color(0xFF8B949E),
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            // Mode 2: Individual Named Clips
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0D1117),
                                border = BorderStroke(1.dp, Color(0xFF58A6FF).copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        player.pause()
                                        isExporting = true
                                        exportProgressFraction = 0f
                                        exportProgressText = "Starting clip export..."
                                        exportJob = scope.launch {
                                            val res = StudyClipExporter.exportIndividualNamedClips(
                                                context = context,
                                                deck = currentDeck,
                                                momentsToExport = exportPool,
                                                onProgress = { cur, tot, phrase ->
                                                    exportProgressFraction = cur.toFloat() / tot.coerceAtLeast(1)
                                                    exportProgressText = "Saving $cur/$tot: $phrase"
                                                }
                                            )
                                            isExporting = false
                                            showExportDialog = false
                                            bridge.showToast(res.message)
                                        }
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("2. Separate Named MP4 Clips", color = Color(0xFF58A6FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        "Saves each moment as its own named MP4 (e.g. 01_bite_the_bullet.mp4) inside Movies/OmniReels for easy sharing.",
                                        color = Color(0xFF8B949E),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        if (isExporting) {
                            exportJob?.cancel()
                            isExporting = false
                        }
                        showExportDialog = false
                    }) {
                        Text(if (isExporting) "Cancel Export" else "Close", color = Color(0xFF8B949E))
                    }
                }
            )
        }
    }
}

@Composable
private fun ReelRailButton(
    iconText: String,
    label: String,
    isActive: Boolean,
    activeColor: Color = Color(0xFF00E676),
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = if (isActive) activeColor.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.55f),
            border = BorderStroke(1.dp, if (isActive) activeColor else Color.White.copy(alpha = 0.25f)),
            modifier = Modifier.size(42.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = iconText,
                    color = if (isActive) activeColor else Color.White,
                    fontSize = if (iconText.length > 2) 11.sp else 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = if (isActive) activeColor else Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

private fun buildHighlightedSubtitle(fullLine: String, targetPhrase: String): AnnotatedString {
    if (targetPhrase.isBlank()) return AnnotatedString(fullLine)
    val startIdx = fullLine.indexOf(targetPhrase, ignoreCase = true)
    if (startIdx < 0) return AnnotatedString(fullLine)
    val endIdx = (startIdx + targetPhrase.length).coerceAtMost(fullLine.length)
    return buildAnnotatedString {
        append(fullLine.substring(0, startIdx))
        withStyle(
            SpanStyle(
                color = Color(0xFF00E676),
                fontWeight = FontWeight.Bold,
                background = Color(0x3300E676)
            )
        ) {
            append(fullLine.substring(startIdx, endIdx))
        }
        append(fullLine.substring(endIdx))
    }
}