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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import com.omni.hub.api.HostBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
                        text = "Extract B2+ idioms, slang & full-line gems into TikTok feed",
                        color = Color(0xFF00E676),
                        fontSize = 11.sp
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF8B949E))
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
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
                            placeholder = { Text("[{\"start\":\"00:12:04.2\",\"end\":\"00:12:07.8\",\"line\":\"...\",\"items\":[{\"phrase\":\"...\",\"meaning\":\"...\"}]}]", fontSize = 11.sp) },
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
// 2. DEDICATED VIRTUAL FOLDER SCREEN FOR ALL STUDY REELS
// ========================================================

@Composable
fun StudyReelsLibraryScreen(
    context: Context,
    refreshKey: Int = 0,
    onBack: () -> Unit,
    onOpenDeck: (StudyReelDeck) -> Unit
) {
    var decks by remember { mutableStateOf<List<StudyReelDeck>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingDeleteDeck by remember { mutableStateOf<StudyReelDeck?>(null) }

    BackHandler {
        if (isSearchOpen) {
            isSearchOpen = false
            searchQuery = ""
        } else {
            onBack()
        }
    }

    LaunchedEffect(refreshKey) {
        if (decks.isEmpty()) isLoading = true
        decks = withContext(Dispatchers.IO) { StudyReelStore.getAllDecks(context) }
        isLoading = false
    }

    val filteredDecks = remember(decks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) decks else {
            decks.filter { d ->
                d.title.contains(q, ignoreCase = true) ||
                    d.moments.any { m ->
                        m.targetPhrase.contains(q, ignoreCase = true) ||
                            m.subtitleText.contains(q, ignoreCase = true)
                    }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07090E))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = "Study Reels",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp
                    )
                    val totalClips = decks.sumOf { it.moments.size }
                    Text(
                        text = "${decks.size} movie decks • $totalClips clips",
                        color = Color(0xFF58A6FF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            IconButton(onClick = {
                isSearchOpen = !isSearchOpen
                if (!isSearchOpen) searchQuery = ""
            }) {
                Icon(
                    if (isSearchOpen) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = "Search Reels",
                    tint = if (isSearchOpen) Color(0xFF00E676) else Color.White
                )
            }
        }

        if (isSearchOpen) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search movies, idioms, or words...", color = Color(0xFF8B949E), fontSize = 13.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = Color(0xFF00E676),
                    unfocusedBorderColor = Color.White.copy(alpha = 0.2f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(14.dp))

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(0xFF00E676), strokeWidth = 2.dp)
            }
        } else if (filteredDecks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🎬", fontSize = 42.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (decks.isEmpty()) "No Study Reels yet" else "No matching decks",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Open any subtitled movie and tap 'Reels' to extract clips.",
                        color = Color(0xFF8B949E),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredDecks, key = { it.id }) { deck ->
                    val total = deck.moments.size.coerceAtLeast(1)
                    val masteredCount = deck.moments.count { it.mastered }
                    val starredCount = deck.moments.count { it.starred }
                    val frac = (masteredCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    val lastIdx = deck.lastMomentId?.let { lid ->
                        deck.moments.indexOfFirst { it.id == lid }
                    }?.takeIf { it >= 0 }

                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF11151D)),
                        border = BorderStroke(
                            1.dp,
                            if (deck.isExportedBundle) Color(0xFF00E676).copy(alpha = 0.45f)
                            else Color(0xFF58A6FF).copy(alpha = 0.3f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenDeck(deck) }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = if (deck.isExportedBundle) Color(0xFF00E676).copy(alpha = 0.16f) else Color(0xFF58A6FF).copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = if (deck.isExportedBundle) "EXPORTED MP4" else "MOVIE LINKED",
                                            color = if (deck.isExportedBundle) Color(0xFF00E676) else Color(0xFF58A6FF),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (starredCount > 0) {
                                        Text(
                                            text = "★ $starredCount",
                                            color = Color(0xFFFFD600),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = { pendingDeleteDeck = deck },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Delete Reel",
                                        tint = Color(0xFF8B949E),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.height(6.dp))

                            Text(
                                text = deck.title,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(Modifier.height(4.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${deck.moments.size} clips • $masteredCount mastered",
                                    color = Color(0xFF8B949E),
                                    fontSize = 12.sp
                                )
                                if (lastIdx != null) {
                                    Text(
                                        text = "Resume #${lastIdx + 1}",
                                        color = Color(0xFF00E676),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color.White.copy(alpha = 0.1f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(frac)
                                        .background(Color(0xFF00E676))
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingDeleteDeck != null) {
        val target = pendingDeleteDeck!!
        AlertDialog(
            onDismissRequest = { pendingDeleteDeck = null },
            containerColor = Color(0xFF161B22),
            title = { Text("Delete Study Reel?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Remove \"${target.title}\" (${target.moments.size} clips) from your Study Reels folder?",
                    color = Color(0xFFC9D1D9),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        StudyReelStore.deleteDeck(context, target.id)
                        decks = decks.filterNot { it.id == target.id }
                        pendingDeleteDeck = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDA3633))
                ) {
                    Text("Delete", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDeck = null }) {
                    Text("Cancel", color = Color(0xFF8B949E))
                }
            }
        )
    }
}

// ========================================================
// 3. TIKTOK VERTICAL SWIPE REEL PLAYER (2-PLAYER PING-PONG)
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
    var isLoopCurrent by remember { mutableStateOf(false) } // Default: AUTO-SCROLL
    var isSlowMo by remember { mutableStateOf(false) }
    var isZoomFill by remember { mutableStateOf(false) }
    var isPausedByUser by remember { mutableStateOf(false) }
    var revealedMeaningId by remember { mutableStateOf<String?>(null) }
    var isPlayingState by remember { mutableStateOf(true) }

    // Live AI Double-Tap Word Inspector State
    var inspectingCueText by remember { mutableStateOf<String?>(null) }
    var inlineTranslationText by remember { mutableStateOf("") }
    var inlineTranslationStatus by remember { mutableStateOf("") }
    var inlineIsLoading by remember { mutableStateOf(false) }
    var inlineError by remember { mutableStateOf<String?>(null) }
    var showAiKeyDialog by remember { mutableStateOf(false) }

    // Clips Index Drawer State
    var showClipsListSheet by remember { mutableStateOf(false) }

    // Export Dialog State
    var showExportDialog by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgressText by remember { mutableStateOf("") }
    var exportProgressFraction by remember { mutableFloatStateOf(0f) }
    var exportJob by remember { mutableStateOf<Job?>(null) }

    val scope = rememberCoroutineScope()

    BackHandler {
        when {
            isExporting -> {
                exportJob?.cancel()
                isExporting = false
            }
            showExportDialog -> showExportDialog = false
            showAiKeyDialog -> showAiKeyDialog = false
            inspectingCueText != null -> inspectingCueText = null
            showClipsListSheet -> showClipsListSheet = false
            else -> onClose()
        }
    }

    val activeMoments = remember(currentDeck.moments, filterMode) {
        when (filterMode) {
            "TO_LEARN" -> currentDeck.moments.filter { !it.mastered }
            "STARRED" -> currentDeck.moments.filter { it.starred }
            else -> currentDeck.moments
        }
    }

    val initialPageIndex = remember(deck.id) {
        val savedId = deck.lastMomentId
        if (savedId.isNullOrEmpty()) 0
        else deck.moments.indexOfFirst { it.id == savedId }.coerceAtLeast(0)
    }

    val pagerState = rememberPagerState(
        initialPage = initialPageIndex,
        pageCount = { activeMoments.size.coerceAtLeast(1) }
    )

    var prevFilterMode by remember { mutableStateOf(filterMode) }
    LaunchedEffect(filterMode) {
        if (filterMode != prevFilterMode) {
            prevFilterMode = filterMode
            pagerState.scrollToPage(0)
            revealedMeaningId = null
            isPausedByUser = false
        }
    }

    // Dual Ping-Pong Players for seamless physical card-by-card video sliding
    val player0 = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = false
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    val player1 = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = false
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }

    var isMediaPrepared by remember { mutableStateOf(false) }

    LaunchedEffect(currentDeck.sourceVideoUri, currentDeck.sourceVideoPath) {
        isMediaPrepared = false
        val uri = runCatching { Uri.parse(currentDeck.sourceVideoUri) }.getOrNull()
            ?: if (currentDeck.sourceVideoPath.isNotEmpty()) Uri.fromFile(java.io.File(currentDeck.sourceVideoPath)) else null
        if (uri != null) {
            val initMoment = activeMoments.getOrNull(pagerState.currentPage)
            val initStart = initMoment?.resolveClipStart(currentDeck) ?: 0L
            val nextMoment = activeMoments.getOrNull(pagerState.currentPage + 1)
            val nextStart = nextMoment?.resolveClipStart(currentDeck) ?: 0L

            val initPlayer = if (pagerState.currentPage % 2 == 0) player0 else player1
            val prePlayer = if (pagerState.currentPage % 2 == 0) player1 else player0

            initPlayer.setMediaItem(MediaItem.fromUri(uri), initStart)
            initPlayer.prepare()
            initPlayer.playWhenReady = true

            prePlayer.setMediaItem(MediaItem.fromUri(uri), nextStart)
            prePlayer.prepare()
            prePlayer.playWhenReady = false

            isMediaPrepared = true
        }
    }

    LaunchedEffect(isSlowMo) {
        val params = PlaybackParameters(if (isSlowMo) 0.75f else 1.0f)
        player0.playbackParameters = params
        player1.playbackParameters = params
    }

    DisposableEffect(player0, player1) {
        val l0 = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                if (pagerState.settledPage % 2 == 0) isPlayingState = playing
            }
        }
        val l1 = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                if (pagerState.settledPage % 2 != 0) isPlayingState = playing
            }
        }
        player0.addListener(l0)
        player1.addListener(l1)
        onDispose {
            player0.removeListener(l0)
            player1.removeListener(l1)
            player0.release()
            player1.release()
        }
    }

    // Track last settled page + pre-buffer next page cleanly
    var seekGraceUntilWallMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(pagerState.settledPage, activeMoments.size, isMediaPrepared) {
        if (!isMediaPrepared) return@LaunchedEffect
        val curIdx = pagerState.settledPage
        val curMoment = activeMoments.getOrNull(curIdx) ?: return@LaunchedEffect
        revealedMeaningId = null
        isPausedByUser = false
        seekGraceUntilWallMs = System.currentTimeMillis() + 450L

        val curPlayer = if (curIdx % 2 == 0) player0 else player1
        val otherPlayer = if (curIdx % 2 == 0) player1 else player0

        otherPlayer.pause()

        val curStart = curMoment.resolveClipStart(currentDeck)
        if (kotlin.math.abs(curPlayer.currentPosition - curStart) > 450L) {
            curPlayer.seekTo(curStart)
        }
        curPlayer.playbackParameters = PlaybackParameters(if (isSlowMo) 0.75f else 1.0f)
        curPlayer.play()
        isPlayingState = true

        // Pre-buffer NEXT clip on otherPlayer so upward swipe / auto-scroll shows real frame instantly
        val nextMoment = activeMoments.getOrNull(curIdx + 1)
        if (nextMoment != null) {
            val nextStart = nextMoment.resolveClipStart(currentDeck)
            if (kotlin.math.abs(otherPlayer.currentPosition - nextStart) > 450L) {
                otherPlayer.seekTo(nextStart)
            }
        }

        if (currentDeck.lastMomentId != curMoment.id) {
            val updated = currentDeck.copy(lastMomentId = curMoment.id)
            currentDeck = updated
            StudyReelStore.saveDeckAsync(context, updated)
        }
    }

    // If user starts swiping DOWN to previous page, pre-seek otherPlayer to curIdx - 1
    val isSwipingDown by remember {
        derivedStateOf { pagerState.currentPageOffsetFraction < -0.02f }
    }
    LaunchedEffect(isSwipingDown, pagerState.settledPage, isMediaPrepared) {
        if (!isMediaPrepared || !isSwipingDown) return@LaunchedEffect
        val prevIdx = pagerState.settledPage - 1
        val prevMoment = activeMoments.getOrNull(prevIdx) ?: return@LaunchedEffect
        val otherPlayer = if (pagerState.settledPage % 2 == 0) player1 else player0
        val prevStart = prevMoment.resolveClipStart(currentDeck)
        if (kotlin.math.abs(otherPlayer.currentPosition - prevStart) > 450L) {
            otherPlayer.seekTo(prevStart)
        }
    }

    // UNKILLABLE Auto-Advance & Loop Monitor (NOT keyed on currentPage -> never cancels mid-scroll!)
    val currentDeckState by rememberUpdatedState(currentDeck)
    val activeMomentsState by rememberUpdatedState(activeMoments)
    val isLoopState by rememberUpdatedState(isLoopCurrent)
    val isPausedState by rememberUpdatedState(isPausedByUser)

    LaunchedEffect(currentDeck.id, filterMode, isMediaPrepared) {
        if (!isMediaPrepared) return@LaunchedEffect
        var handledEndForPage = -1
        while (isActive) {
            val list = activeMomentsState
            val curIdx = pagerState.settledPage
            val isSettled = !pagerState.isScrollInProgress && curIdx == pagerState.currentPage
            val moment = list.getOrNull(curIdx)

            if (moment != null && isSettled) {
                if (handledEndForPage != curIdx) {
                    val activeP = if (curIdx % 2 == 0) player0 else player1
                    val clipStart = moment.resolveClipStart(currentDeckState)
                    val clipEnd = moment.resolveClipEnd(currentDeckState)
                    val pos = activeP.currentPosition
                    val pastGrace = System.currentTimeMillis() > seekGraceUntilWallMs
                    val validInClip = pos >= (clipStart - 500L) && pos <= (clipEnd + 8000L)

                    if (!isPausedState && pastGrace && validInClip && pos >= clipEnd) {
                        if (isLoopState) {
                            seekGraceUntilWallMs = System.currentTimeMillis() + 450L
                            activeP.seekTo(clipStart)
                            if (!activeP.isPlaying) activeP.play()
                        } else if (curIdx < list.lastIndex) {
                            handledEndForPage = curIdx
                            activeP.pause()
                            pagerState.animateScrollToPage(curIdx + 1)
                        } else {
                            handledEndForPage = curIdx
                            isPausedByUser = true
                            activeP.pause()
                            activeP.seekTo(clipStart)
                        }
                    }
                }
            } else if (!pagerState.isScrollInProgress) {
                handledEndForPage = -1
            }
            delay(50L)
        }
    }

    fun updateMoment(targetId: String, transform: (StudyMoment) -> StudyMoment) {
        val updatedList = currentDeck.moments.map { if (it.id == targetId) transform(it) else it }
        val updatedDeck = currentDeck.copy(moments = updatedList)
        currentDeck = updatedDeck
        StudyReelStore.saveDeckAsync(context, updatedDeck)
        onDeckUpdated(updatedDeck)
    }

    fun openLiveAiInspector(cueText: String) {
        isPausedByUser = true
        player0.pause()
        player1.pause()
        bridge.vibrate(35L)
        val provider = OmniAiBridgeClient.getProvider(context)
        if (provider == OmniAiBridgeClient.PROVIDER_GROQ && !GroqAiService.isKeyConfigured(context)) {
            inspectingCueText = cueText
            showAiKeyDialog = true
            return
        }
        inspectingCueText = cueText
        inlineTranslationText = ""
        inlineError = null
        inlineIsLoading = true
        inlineTranslationStatus = if (provider == OmniAiBridgeClient.PROVIDER_OMNI_BROWSER) {
            if (OmniAiBridgeClient.warmState == "WARM") "Translating..." else "Warming AI Studio..."
        } else "Thinking..."

        if (provider == OmniAiBridgeClient.PROVIDER_OMNI_BROWSER) {
            val prompt = "Subtitle line: \"$cueText\"\nState directly and plainly what this exact line means."
            OmniAiBridgeClient.askStreaming(
                context = context,
                bridge = bridge,
                prompt = prompt,
                label = "Reel Inspect",
                onStatus = { inlineTranslationStatus = it },
                onDelta = { inlineTranslationText += it },
                onComplete = { finalOut ->
                    inlineTranslationText = finalOut
                    inlineIsLoading = false
                },
                onError = { err ->
                    inlineError = err
                    inlineIsLoading = false
                }
            )
        } else {
            scope.launch {
                try {
                    inlineTranslationText = GroqAiService.explainDialogue(context, cueText)
                    inlineIsLoading = false
                } catch (e: Exception) {
                    inlineError = e.message ?: "Failed to explain"
                    inlineIsLoading = false
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (activeMoments.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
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
                beyondViewportPageCount = 1,
                key = { idx -> activeMoments.getOrNull(idx)?.id ?: "empty_$idx" },
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val moment = activeMoments.getOrNull(pageIndex) ?: return@VerticalPager
                val pagePlayer = if (pageIndex % 2 == 0) player0 else player1
                val isCurrentPage = pagerState.settledPage == pageIndex && pagerState.currentPage == pageIndex
                val isMeaningOpen = revealedMeaningId == moment.id
                val terms = remember(moment.id, moment.terms.size) { moment.effectiveTerms }

                // Ensure player0 / player1 ONLY binds to one active page per parity slot
                val settled = pagerState.settledPage
                val slotTargetPage = if (pageIndex % 2 == settled % 2) {
                    settled
                } else if (isSwipingDown) {
                    (settled - 1).coerceAtLeast(0)
                } else {
                    (settled + 1).coerceAtMost(activeMoments.lastIndex)
                }
                val shouldAttachSurface = pageIndex == slotTargetPage

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .pointerInput(moment.id, isMeaningOpen, isCurrentPage) {
                            detectTapGestures(
                                onTap = {
                                    if (!isCurrentPage) return@detectTapGestures
                                    if (isMeaningOpen) {
                                        revealedMeaningId = null
                                        isPausedByUser = false
                                        pagePlayer.play()
                                    } else {
                                        if (pagePlayer.isPlaying) {
                                            isPausedByUser = true
                                            pagePlayer.pause()
                                        } else {
                                            isPausedByUser = false
                                            pagePlayer.play()
                                        }
                                    }
                                }
                            )
                        }
                ) {
                    // Video Surface per card (physically slides with the card!)
                    if (shouldAttachSurface) {
                        var cardTexView by remember { mutableStateOf<TextureView?>(null) }
                        var cardAspectLayout by remember { mutableStateOf<AspectRatioFrameLayout?>(null) }

                        DisposableEffect(pagePlayer) {
                            val sizeListener = object : Player.Listener {
                                override fun onVideoSizeChanged(videoSize: VideoSize) {
                                    val layout = cardAspectLayout ?: return
                                    if (videoSize.width > 0 && videoSize.height > 0) {
                                        layout.setAspectRatio((videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat())
                                    }
                                }
                            }
                            pagePlayer.addListener(sizeListener)
                            onDispose {
                                pagePlayer.removeListener(sizeListener)
                                cardTexView?.let { pagePlayer.clearVideoTextureView(it) }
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
                                    val vs = pagePlayer.videoSize
                                    if (vs.width > 0 && vs.height > 0) {
                                        setAspectRatio((vs.width * vs.pixelWidthHeightRatio) / vs.height.toFloat())
                                    }
                                }
                                cardTexView = tv
                                cardAspectLayout = layout
                                pagePlayer.setVideoTextureView(tv)
                                layout
                            },
                            update = { layout ->
                                layout.resizeMode = if (isZoomFill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                                val vs = pagePlayer.videoSize
                                if (vs.width > 0 && vs.height > 0) {
                                    layout.setAspectRatio((vs.width * vs.pixelWidthHeightRatio) / vs.height.toFloat())
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Bottom Gradient Scrim
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(290.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.6f),
                                        Color.Black.copy(alpha = 0.92f)
                                    )
                                )
                            )
                    )

                    // Center Pause Indicator
                    if (isCurrentPage && !isPlayingState && !isMeaningOpen && inspectingCueText == null) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.6f),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(58.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                CinePlayPauseIcon(isPlaying = false, tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                    }

                    // Compact 5-Button Right-Side Action Rail (Never collides with top bar!)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 10.dp, bottom = 24.dp)
                    ) {
                        ReelRailButton(
                            iconText = "↺",
                            label = "Replay",
                            isActive = false,
                            onClick = {
                                bridge.vibrate(20L)
                                seekGraceUntilWallMs = System.currentTimeMillis() + 450L
                                isPausedByUser = false
                                pagePlayer.seekTo(moment.resolveClipStart(currentDeck))
                                pagePlayer.play()
                            }
                        )

                        ReelRailButton(
                            iconText = if (isLoopCurrent) "🔁" else "⏭",
                            label = if (isLoopCurrent) "Loop" else "Auto",
                            isActive = isLoopCurrent,
                            onClick = {
                                isLoopCurrent = !isLoopCurrent
                                bridge.showToast(if (isLoopCurrent) "Looping clip" else "Auto-scroll next clip")
                            }
                        )

                        ReelRailButton(
                            iconText = if (moment.starred) "★" else "☆",
                            label = "Star",
                            isActive = moment.starred,
                            activeColor = Color(0xFFFFD600),
                            onClick = {
                                bridge.vibrate(20L)
                                updateMoment(moment.id) { it.copy(starred = !it.starred) }
                            }
                        )

                        ReelRailButton(
                            iconText = "✓",
                            label = if (moment.mastered) "Done" else "Learn",
                            isActive = moment.mastered,
                            onClick = {
                                bridge.vibrate(25L)
                                updateMoment(moment.id) { it.copy(mastered = !it.mastered) }
                            }
                        )

                        if (!currentDeck.isExportedBundle) {
                            ReelRailButton(
                                iconText = "🎬",
                                label = "Movie",
                                isActive = false,
                                onClick = {
                                    player0.pause()
                                    player1.pause()
                                    val savedDeck = currentDeck.copy(lastMomentId = moment.id)
                                    StudyReelStore.saveDeck(context, savedDeck)
                                    onJumpToMovie(
                                        savedDeck.sourceVideoId,
                                        savedDeck.sourceVideoPath,
                                        savedDeck.sourceVideoUri,
                                        moment.startMs
                                    )
                                }
                            )
                        }
                    }

                    // Bottom-Left Subtitle + Offline Multi-Term Breakdown
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(start = 14.dp, end = 74.dp, bottom = 22.dp)
                    ) {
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
                                    text = if (terms.size > 1) "${terms.size} GEMS" else moment.category.uppercase(),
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
                                    .heightIn(max = 220.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "OFFLINE BREAKDOWN ✓",
                                            color = Color(0xFF8B949E),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color(0xFF58A6FF).copy(alpha = 0.2f),
                                            border = BorderStroke(0.8.dp, Color(0xFF58A6FF)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    revealedMeaningId = null
                                                    openLiveAiInspector(moment.subtitleText)
                                                }
                                        ) {
                                            Text(
                                                text = "🔍 Ask AI (Words)",
                                                color = Color(0xFF58A6FF),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    terms.forEachIndexed { tIdx, term ->
                                        if (tIdx > 0) {
                                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = Color(0xFF00E676).copy(alpha = 0.16f)
                                                ) {
                                                    Text(
                                                        text = term.category.uppercase(),
                                                        color = Color(0xFF00E676),
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                                Text(
                                                    text = "“${term.phrase}”",
                                                    color = Color(0xFF00E676),
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            Text(
                                                text = term.meaning,
                                                color = Color.White,
                                                fontSize = 13.5.sp,
                                                lineHeight = 18.sp
                                            )
                                            if (term.nuance.isNotBlank()) {
                                                Text(
                                                    text = "Scene: ${term.nuance}",
                                                    color = Color(0xFF58A6FF),
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 16.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val highlightedLine = remember(moment.id, terms) {
                            buildHighlightedSubtitle(moment.subtitleText, terms)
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
                                .pointerInput(moment.id, isMeaningOpen) {
                                    detectTapGestures(
                                        onTap = {
                                            bridge.vibrate(20L)
                                            if (isMeaningOpen) {
                                                revealedMeaningId = null
                                                isPausedByUser = false
                                                pagePlayer.play()
                                            } else {
                                                revealedMeaningId = moment.id
                                                isPausedByUser = true
                                                pagePlayer.pause()
                                            }
                                        },
                                        onDoubleTap = {
                                            revealedMeaningId = null
                                            openLiveAiInspector(moment.subtitleText)
                                        }
                                    )
                                }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Text(
                                    text = highlightedLine,
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 22.sp
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (isMeaningOpen) "Tap to resume • 2x Tap for live word AI"
                                    else "Tap: offline meaning • 2x Tap: inspect any word",
                                    color = Color(0xFF00E676).copy(alpha = 0.9f),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Isolated Progress Hairline (Read-only UI tick; zero scroll logic inside!)
            val activeMoment = activeMoments.getOrNull(pagerState.settledPage)
            if (activeMoment != null) {
                val activeP = if (pagerState.settledPage % 2 == 0) player0 else player1
                IsolatedClipProgressLine(
                    player = activeP,
                    clipStartMs = activeMoment.resolveClipStart(currentDeck),
                    clipEndMs = activeMoment.resolveClipEnd(currentDeck),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                )
            }
        }

        // Top Floating Header (Compact & pinned cleanly above everything)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.88f), Color.Black.copy(alpha = 0.45f), Color.Transparent)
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
                    IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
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
                        val counterText = if (activeMoments.isEmpty()) "0 / 0" else "${pagerState.settledPage + 1} / ${activeMoments.size}"
                        Text(
                            text = if (currentDeck.isExportedBundle) "$counterText • EXPORTED" else counterText,
                            color = Color(0xFF00E676),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!currentDeck.isExportedBundle) {
                        val padLabel = when {
                            currentDeck.padBeforeMs <= 400L -> "0.35s"
                            currentDeck.padBeforeMs <= 800L -> "0.75s"
                            else -> "1.2s"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color.Black.copy(alpha = 0.6f),
                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val (nb, na) = when {
                                        currentDeck.padBeforeMs <= 400L -> 750L to 850L
                                        currentDeck.padBeforeMs <= 800L -> 1200L to 1300L
                                        else -> 350L to 450L
                                    }
                                    val updated = currentDeck.copy(padBeforeMs = nb, padAfterMs = na)
                                    currentDeck = updated
                                    StudyReelStore.saveDeckAsync(context, updated)
                                    bridge.showToast("Clip buffer: ${nb / 1000f}s")
                                }
                        ) {
                            Text(
                                text = "±$padLabel",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF58A6FF).copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, Color(0xFF58A6FF)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                isPausedByUser = true
                                player0.pause()
                                player1.pause()
                                showClipsListSheet = true
                            }
                    ) {
                        Text(
                            text = "☰ Clips",
                            color = Color(0xFF58A6FF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }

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
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Scrollable Filter + Speed + Fit Pill Row
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 6.dp)
            ) {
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

                // 0.75x Speed Pill
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSlowMo) Color(0xFF00E676).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.55f),
                    border = BorderStroke(0.8.dp, if (isSlowMo) Color(0xFF00E676) else Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { isSlowMo = !isSlowMo }
                ) {
                    Text(
                        text = if (isSlowMo) "0.75x" else "1.0x",
                        color = if (isSlowMo) Color(0xFF00E676) else Color.White,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                // Fit / Fill Pill
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isZoomFill) Color(0xFF00E676).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.55f),
                    border = BorderStroke(0.8.dp, if (isZoomFill) Color(0xFF00E676) else Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { isZoomFill = !isZoomFill }
                ) {
                    Text(
                        text = if (isZoomFill) "Fill" else "Fit",
                        color = if (isZoomFill) Color(0xFF00E676) else Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Clips Index Sheet
        if (showClipsListSheet) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .clickable {
                        showClipsListSheet = false
                        isPausedByUser = false
                        val curP = if (pagerState.settledPage % 2 == 0) player0 else player1
                        curP.play()
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 560.dp)
                        .align(Alignment.BottomCenter)
                        .background(Color(0xFF0D1117), RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                        .navigationBarsPadding()
                        .clickable(enabled = false) {}
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Clips in This Reel", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text("${activeMoments.size} moments • Tap any clip to jump", color = Color(0xFF00E676), fontSize = 11.sp)
                        }
                        IconButton(
                            onClick = {
                                showClipsListSheet = false
                                isPausedByUser = false
                                val curP = if (pagerState.settledPage % 2 == 0) player0 else player1
                                curP.play()
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF8B949E))
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(activeMoments, key = { _, m -> m.id }) { idx, item ->
                            val isCurrent = idx == pagerState.settledPage
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isCurrent) Color(0xFF00E676).copy(alpha = 0.14f) else Color(0xFF161B22),
                                border = BorderStroke(
                                    1.dp,
                                    if (isCurrent) Color(0xFF00E676) else Color.White.copy(alpha = 0.08f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        showClipsListSheet = false
                                        scope.launch {
                                            pagerState.scrollToPage(idx)
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "#${idx + 1}",
                                        color = if (isCurrent) Color(0xFF00E676) else Color(0xFF8B949E),
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(34.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.targetPhrase,
                                            color = if (isCurrent) Color(0xFF00E676) else Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.subtitleText,
                                            color = Color(0xFF8B949E),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (item.starred) Text("★", color = Color(0xFFFFD600), fontSize = 13.sp)
                                        if (item.mastered) Text("✓", color = Color(0xFF00E676), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = StudyPromptBuilder.formatCompactTime(item.startMs),
                                            color = Color(0xFF8B949E),
                                            fontSize = 10.sp,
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

        // Live Double-Tap Word Inspector Sheet
        if (inspectingCueText != null && !showAiKeyDialog) {
            AiDialogueInspectorSheet(
                context = context,
                bridge = bridge,
                currentCue = inspectingCueText!!,
                lineText = inlineTranslationText,
                lineStatus = inlineTranslationStatus,
                lineIsLoading = inlineIsLoading,
                lineError = inlineError,
                onRetryLine = {
                    val cue = inspectingCueText
                    if (!cue.isNullOrBlank()) openLiveAiInspector(cue)
                },
                onConfigureKey = { showAiKeyDialog = true },
                onResumeMovie = {
                    inspectingCueText = null
                    isPausedByUser = false
                    val curP = if (pagerState.settledPage % 2 == 0) player0 else player1
                    curP.play()
                },
                onClose = {
                    inspectingCueText = null
                }
            )
        }

        if (showAiKeyDialog) {
            GroqKeyConfigDialog(
                context = context,
                bridge = bridge,
                onKeySaved = {
                    showAiKeyDialog = false
                    val cue = inspectingCueText
                    if (!cue.isNullOrBlank()) openLiveAiInspector(cue)
                },
                onDismiss = { showAiKeyDialog = false }
            )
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
                            val exportPool = (if (activeMoments.isNotEmpty()) activeMoments else currentDeck.moments).map {
                                it.copy(
                                    clipStartMs = it.resolveClipStart(currentDeck),
                                    clipEndMs = it.resolveClipEnd(currentDeck)
                                )
                            }
                            Text(
                                text = "Ready to export ${exportPool.size} clips from \"${currentDeck.title}\".",
                                color = Color(0xFFC9D1D9),
                                fontSize = 13.sp
                            )

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0D1117),
                                border = BorderStroke(1.dp, Color(0xFF00E676)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        player0.pause()
                                        player1.pause()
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

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0D1117),
                                border = BorderStroke(1.dp, Color(0xFF58A6FF).copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        player0.pause()
                                        player1.pause()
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
private fun IsolatedClipProgressLine(
    player: ExoPlayer,
    clipStartMs: Long,
    clipEndMs: Long,
    modifier: Modifier = Modifier
) {
    var progressFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(player, clipStartMs, clipEndMs) {
        val span = (clipEndMs - clipStartMs).coerceAtLeast(400L)
        while (isActive) {
            val cur = player.currentPosition
            progressFraction = ((cur - clipStartMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
            delay(80L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(Color.White.copy(alpha = 0.18f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progressFraction)
                .background(Color(0xFF00E676))
        )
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
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = iconText,
                    color = if (isActive) activeColor else Color.White,
                    fontSize = if (iconText.length > 2) 11.sp else 15.sp,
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

private fun buildHighlightedSubtitle(fullLine: String, terms: List<StudyTermEntry>): AnnotatedString {
    val ranges = mutableListOf<Pair<Int, Int>>()
    for (t in terms) {
        val phrase = t.phrase.trim()
        if (phrase.isEmpty() || phrase.equals("FULL SENTENCE", ignoreCase = true) || phrase.equals("Full Line", ignoreCase = true)) {
            continue
        }
        var searchFrom = 0
        while (searchFrom < fullLine.length) {
            val idx = fullLine.indexOf(phrase, startIndex = searchFrom, ignoreCase = true)
            if (idx < 0) break
            ranges.add(idx to (idx + phrase.length).coerceAtMost(fullLine.length))
            searchFrom = idx + phrase.length
        }
    }

    if (ranges.isEmpty()) {
        val isFullSentence = terms.any {
            it.phrase.equals("FULL SENTENCE", true) || it.phrase.equals("Full Line", true) || it.category.equals("Full Line", true)
        }
        return if (isFullSentence) {
            buildAnnotatedString {
                withStyle(SpanStyle(color = Color(0xFF00E676), fontWeight = FontWeight.SemiBold)) {
                    append(fullLine)
                }
            }
        } else {
            AnnotatedString(fullLine)
        }
    }

    val sorted = ranges.sortedBy { it.first }
    val merged = mutableListOf<Pair<Int, Int>>()
    for (r in sorted) {
        if (merged.isEmpty() || r.first >= merged.last().second) {
            merged.add(r)
        } else {
            val prev = merged.removeAt(merged.lastIndex)
            merged.add(prev.first to maxOf(prev.second, r.second))
        }
    }

    return buildAnnotatedString {
        var cursor = 0
        for ((start, end) in merged) {
            if (start > cursor) append(fullLine.substring(cursor, start))
            withStyle(
                SpanStyle(
                    color = Color(0xFF00E676),
                    fontWeight = FontWeight.Bold,
                    background = Color(0x3300E676)
                )
            ) {
                append(fullLine.substring(start, end))
            }
            cursor = end
        }
        if (cursor < fullLine.length) append(fullLine.substring(cursor))
    }
}