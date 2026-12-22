package com.omni.plugin.browser.ui.dialogs

import android.speech.tts.TextToSpeech
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.models.VocabCard
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VocabDeckDialog(
    bridge: HostBridge,
    cards: List<VocabCard>,
    topics: List<String>,
    selectedTopic: String,
    nextRotatedTopic: String = selectedTopic,
    reviewsToday: Int,
    isFetching: Boolean,
    errorText: String?,
    hasApiKey: Boolean,
    isAiGenerating: Boolean,
    isAiReadyNotice: Boolean,
    onSelectTopic: (String) -> Unit,
    onAddCustomTopic: (String) -> Unit,
    onRemoveTopic: (String) -> Unit,
    onFetchFresh: (String) -> Unit,
    onGenerateRotated: () -> Unit = { onFetchFresh(nextRotatedTopic) },
    onMarkCard: (cardId: String, nextStatus: String) -> Unit,
    onRecordQuizAttempt: () -> Unit,
    onToggleFavorite: (cardId: String) -> Unit,
    onSaveToNotes: (VocabCard) -> Unit,
    onOpenSettings: () -> Unit,
    onReturnToAi: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val ttsReady = remember { mutableStateOf(false) }
    val ttsRef = remember { arrayOfNulls<TextToSpeech>(1) }

    DisposableEffect(context) {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                try {
                    instance?.language = Locale.US
                } catch (_: Exception) {}
                ttsReady.value = true
            }
        }
        ttsRef[0] = instance
        onDispose {
            try {
                instance?.stop()
                instance?.shutdown()
            } catch (_: Exception) {}
            ttsRef[0] = null
        }
    }

    fun speakText(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) return
        val engine = ttsRef[0]
        if (engine != null && ttsReady.value) {
            try {
                engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "vocab_${System.currentTimeMillis()}")
            } catch (_: Exception) {
                bridge.showToast("Audio unavailable")
            }
        } else {
            bridge.showToast("Voice warming up—tap again in a second")
        }
    }

    var activeTab by remember { mutableStateOf("cards") } // "cards", "quiz", "all"
    var showAddTopicInput by remember { mutableStateOf(false) }
    var customTopicText by remember { mutableStateOf("") }
    var isFlipped by remember { mutableStateOf(false) }

    val isAllSelected = selectedTopic.equals("All", ignoreCase = true)
    val scopedCards = remember(cards, selectedTopic) {
        if (selectedTopic.equals("All", ignoreCase = true)) {
            cards
        } else {
            cards.filter { it.topic.equals(selectedTopic, ignoreCase = true) }
        }
    }
    val allTopicOrderSeed = remember(cards.map { it.id }, selectedTopic) {
        if (selectedTopic.equals("All", ignoreCase = true)) cards.shuffled() else scopedCards
    }
    val trainingSourceCards = if (isAllSelected) allTopicOrderSeed else scopedCards

    val pendingCards = remember(trainingSourceCards) { trainingSourceCards.filter { it.status != "MASTERED" } }
    val masteredCards = remember(trainingSourceCards) { trainingSourceCards.filter { it.status == "MASTERED" } }
    val savedCards = remember(cards) { cards.filter { it.isFavorite } }

    // Active learning deck: NEW and LEARNING first; if user finished all, recycle MASTERED
    val activeQueue = remember(pendingCards, trainingSourceCards) {
        if (pendingCards.isNotEmpty()) pendingCards else trainingSourceCards
    }
    val currentCard = activeQueue.firstOrNull()
    val masteredCount = masteredCards.size
    val pendingCount = pendingCards.size
    val globalPendingCount = remember(cards) { cards.count { it.status != "MASTERED" } }
    val globalMasteredCount = remember(cards) { cards.count { it.status == "MASTERED" } }

    // Quiz state
    var quizDeckMode by remember { mutableStateOf("PENDING") } // "PENDING", "MASTERED", "MIX"
    var quizIndex by remember { mutableIntStateOf(0) }
    var quizStreak by remember { mutableIntStateOf(0) }
    var selectedAnswer by remember { mutableStateOf<String?>(null) }

    val quizSourceCards = remember(quizDeckMode, pendingCards, masteredCards, trainingSourceCards) {
        when (quizDeckMode) {
            "MASTERED" -> masteredCards
            "MIX" -> trainingSourceCards
            else -> if (pendingCards.isNotEmpty()) pendingCards else trainingSourceCards
        }
    }
    val quizCard = remember(quizSourceCards, quizIndex) {
        if (quizSourceCards.isEmpty()) null else quizSourceCards[quizIndex % quizSourceCards.size]
    }
    val quizOptions = remember(quizCard?.id, cards.size) {
        if (quizCard == null) emptyList()
        else {
            val pool = quizCard.distractors.toMutableList()
            if (pool.size < 3) {
                cards.filter { it.id != quizCard.id && !it.meaning.equals(quizCard.meaning, true) }
                    .shuffled()
                    .take(3 - pool.size)
                    .forEach { pool.add(it.meaning) }
            }
            (listOf(quizCard.meaning) + pool.take(3)).distinct().shuffled()
        }
    }

    // All / Library tab state
    var libraryFilter by remember { mutableStateOf("ALL") } // "ALL", "PENDING", "MASTERED", "STARRED"
    var librarySearch by remember { mutableStateOf("") }
    val libraryCards = remember(cards, libraryFilter, librarySearch) {
        val base = when (libraryFilter) {
            "PENDING" -> cards.filter { it.status != "MASTERED" }
            "MASTERED" -> cards.filter { it.status == "MASTERED" }
            "STARRED" -> cards.filter { it.isFavorite }
            else -> cards
        }
        val q = librarySearch.trim()
        if (q.isEmpty()) base
        else base.filter {
            it.phrase.contains(q, ignoreCase = true) ||
                it.meaning.contains(q, ignoreCase = true) ||
                it.topic.contains(q, ignoreCase = true) ||
                it.tone.contains(q, ignoreCase = true)
        }
    }

    LaunchedEffect(currentCard?.id) {
        isFlipped = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 14.dp, vertical = 24.dp)
                .imePadding(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFF181B22),
                border = BorderStroke(1.2.dp, Color(0xFFBC8CFF).copy(alpha = 0.45f)),
                shadowElevation = 20.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 660.dp)
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Live AI Ready / Thinking Banner
                    AnimatedVisibility(
                        visible = isAiReadyNotice || isAiGenerating,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isAiReadyNotice) Color(0xFF238636) else Color(0xFF1F242D),
                            border = BorderStroke(
                                1.dp,
                                if (isAiReadyNotice) Color(0xFF3FB950) else Color(0xFF58A6FF).copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = isAiReadyNotice) { onReturnToAi() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    if (isAiReadyNotice) {
                                        Text("✅", fontSize = 14.sp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "AI Response Ready — Tap to Return",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    } else {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                            color = Color(0xFF58A6FF)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "AI Studio is thinking behind this card...",
                                            color = Color(0xFF8AB4F8),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                if (isAiReadyNotice) {
                                    Text("Return →", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }

                    // Header Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Text("✨", fontSize = 18.sp)
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Vocab Spark", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color(0xFFFF6D00).copy(alpha = 0.18f),
                                        border = BorderStroke(1.dp, Color(0xFFFF9100).copy(alpha = 0.55f))
                                    ) {
                                        Text(
                                            text = "🔥 $reviewsToday today",
                                            color = Color(0xFFFFAB40),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    "$pendingCount left • $masteredCount mastered",
                                    color = Color(0xFF8B949E),
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFBC8CFF).copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, Color(0xFFBC8CFF).copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !isFetching) {
                                        onFetchFresh(selectedTopic)
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    if (isFetching) {
                                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = Color(0xFFBC8CFF))
                                    } else {
                                        Icon(Icons.Default.Refresh, contentDescription = "Fresh Pack", tint = Color(0xFFBC8CFF), modifier = Modifier.size(13.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        if (isFetching) "Loading..." else "Generate 18",
                                        color = Color(0xFFBC8CFF),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF9AA0A6), modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // 3-Mode Switcher: Cards | Quiz | All (Library)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF11141A))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            Triple("cards", "Cards", Color(0xFFBC8CFF)),
                            Triple("quiz", if (quizStreak > 0) "Quiz 🔥$quizStreak" else "Quick Quiz", Color(0xFF00E5FF)),
                            Triple("all", "All (${cards.size})", Color(0xFF3FB950))
                        ).forEach { (key, label, col) ->
                            val isSel = activeTab == key
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSel) col.copy(alpha = 0.2f) else Color.Transparent,
                                border = if (isSel) BorderStroke(1.dp, col) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { activeTab = key }
                            ) {
                                Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        color = if (isSel) col else Color(0xFF8B949E),
                                        fontSize = 11.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Topic / Vibe Chips (Equal Permanent Chips + Long-Press to Remove)
                    if (activeTab != "all") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val isAllChipSel = selectedTopic.equals("All", ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isAllChipSel) Color(0xFF00E5FF) else Color(0xFF21262D),
                                border = if (!isAllChipSel) BorderStroke(1.dp, Color(0xFF00E5FF).copy(alpha = 0.45f)) else null,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onSelectTopic("All") }
                            ) {
                                Text(
                                    text = "🎲 All",
                                    color = if (isAllChipSel) Color(0xFF0D1117) else Color(0xFF00E5FF),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                            topics.forEach { chip ->
                                val isSel = selectedTopic.equals(chip, ignoreCase = true)
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSel) Color(0xFFBC8CFF) else Color(0xFF21262D),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = { onSelectTopic(chip) },
                                            onLongClick = {
                                                bridge.vibrate(25L)
                                                onRemoveTopic(chip)
                                            }
                                        )
                                ) {
                                    Text(
                                        text = chip,
                                        color = if (isSel) Color(0xFF0D1117) else Color(0xFFE8EAED),
                                        fontSize = 10.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (showAddTopicInput) Color(0xFFBC8CFF).copy(alpha = 0.25f) else Color(0xFF21262D),
                                border = BorderStroke(1.dp, Color(0xFFBC8CFF).copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { showAddTopicInput = !showAddTopicInput }
                            ) {
                                Text(
                                    text = if (showAddTopicInput) "✕ Cancel" else "+ Topic",
                                    color = Color(0xFFBC8CFF),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }

                        if (showAddTopicInput) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = customTopicText,
                                    onValueChange = { customTopicText = it },
                                    placeholder = { Text("Add section (e.g. Funny comebacks, Startups)...", color = Color(0xFF6E7681), fontSize = 11.sp) },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = Color(0xFFBC8CFF),
                                        unfocusedBorderColor = Color(0xFF30363D)
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        val t = customTopicText.trim()
                                        if (t.isNotEmpty()) {
                                            onAddCustomTopic(t)
                                            customTopicText = ""
                                            showAddTopicInput = false
                                        }
                                    },
                                    enabled = customTopicText.trim().isNotEmpty() && !isFetching,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBC8CFF)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Add", color = Color(0xFF0D1117), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // Key Missing / Error Notice
                    if (!hasApiKey) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF2D2316),
                            border = BorderStroke(1.dp, Color(0xFFD29922).copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Starter sample loaded. Paste your Groq key for infinite packs!",
                                    color = Color(0xFFFDD663),
                                    fontSize = 10.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        onDismiss()
                                        onOpenSettings()
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("Add Key", color = Color(0xFF00E5FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else if (!errorText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF3B1B1E),
                            border = BorderStroke(1.dp, Color(0xFFF85149).copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorText,
                                color = Color(0xFFF28B82),
                                fontSize = 10.sp,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                    val realPendingCount = cards.count { it.status != "MASTERED" && !it.id.startsWith("starter_") }
                    if (hasApiKey && (realPendingCount < 5 || cards.all { it.id.startsWith("starter_") })) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF3B1B1E),
                            border = BorderStroke(1.dp, Color(0xFFF85149).copy(alpha = 0.78f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = if (realPendingCount == 0) "⚠️ Deck empty — 0 new cards left" else "⚠️ Low deck — only $realPendingCount card${if (realPendingCount == 1) "" else "s"} left",
                                        color = Color(0xFFFF7B72),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Next rotation: $nextRotatedTopic",
                                        color = Color(0xFFF28B82),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = onGenerateRotated,
                                    enabled = !isFetching,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF85149)),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    if (isFetching) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 2.dp,
                                            color = Color.White
                                        )
                                    } else {
                                        Text("⚡ Generate", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    // MAIN BODY
                    when (activeTab) {
                        "cards" -> {
                            if (currentCard == null) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(220.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        if (isFetching) {
                                            CircularProgressIndicator(color = Color(0xFFBC8CFF))
                                            Spacer(Modifier.height(10.dp))
                                            Text("Generating fresh expressions via Groq...", color = Color(0xFF9AA0A6), fontSize = 12.sp)
                                        } else {
                                            Text("✨", fontSize = 32.sp)
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                if (isAllSelected) "No cards loaded yet" else "No cards in '$selectedTopic' yet",
                                                color = Color(0xFFE8EAED),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Button(
                                                onClick = { onFetchFresh(selectedTopic) },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBC8CFF))
                                            ) {
                                                Text(
                                                    if (isAllSelected) "Generate Random Pack" else "Generate 18 Cards",
                                                    color = Color(0xFF0D1117),
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color(0xFF12151C),
                                    border = BorderStroke(1.dp, Color(0xFF30363D)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 210.dp, max = 275.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { isFlipped = !isFlipped }
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color(0xFFBC8CFF).copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = "${currentCard.topic} • ${currentCard.tone}",
                                                    color = Color(0xFFBC8CFF),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }

                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                IconButton(
                                                    onClick = {
                                                        val toSpeak = if (isFlipped && currentCard.example1.isNotEmpty()) {
                                                            "${currentCard.phrase}. ${currentCard.example1}"
                                                        } else {
                                                            currentCard.phrase
                                                        }
                                                        speakText(toSpeak)
                                                    },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Text("🔊", fontSize = 14.sp)
                                                }
                                                IconButton(
                                                    onClick = { onSaveToNotes(currentCard) },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Text("📝", fontSize = 14.sp)
                                                }
                                                IconButton(
                                                    onClick = { onToggleFavorite(currentCard.id) },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Text(
                                                        text = if (currentCard.isFavorite) "★" else "☆",
                                                        color = if (currentCard.isFavorite) Color(0xFFFFD600) else Color(0xFF8B949E),
                                                        fontSize = 17.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }

                                        Spacer(Modifier.height(10.dp))

                                        Text(
                                            text = currentCard.phrase,
                                            color = Color.White,
                                            fontSize = 21.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            lineHeight = 26.sp
                                        )

                                        Spacer(Modifier.height(10.dp))

                                        if (!isFlipped) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 18.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    "Tap card to reveal meaning & examples",
                                                    color = Color(0xFF6E7681),
                                                    fontSize = 12.sp,
                                                    fontStyle = FontStyle.Italic
                                                )
                                            }
                                        } else {
                                            HorizontalDivider(color = Color(0xFF262B35))
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                text = currentCard.meaning,
                                                color = Color(0xFFE8EAED),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                lineHeight = 18.sp
                                            )
                                            if (currentCard.example1.isNotEmpty()) {
                                                Spacer(Modifier.height(8.dp))
                                                Text(
                                                    text = "• \"${currentCard.example1}\"",
                                                    color = Color(0xFF8AB4F8),
                                                    fontSize = 12.sp,
                                                    lineHeight = 16.sp
                                                )
                                            }
                                            if (currentCard.example2.isNotEmpty()) {
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    text = "• \"${currentCard.example2}\"",
                                                    color = Color(0xFF9AA0A6),
                                                    fontSize = 12.sp,
                                                    lineHeight = 16.sp
                                                )
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onMarkCard(currentCard.id, "LEARNING") },
                                        border = BorderStroke(1.dp, Color(0xFFD29922).copy(alpha = 0.7f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFD29922)),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f).height(42.dp)
                                    ) {
                                        Text("Practice Again", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }

                                    Button(
                                        onClick = { onMarkCard(currentCard.id, "MASTERED") },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF238636)),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f).height(42.dp)
                                    ) {
                                        Text("Got It ✓", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        "quiz" -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                // Quiz Deck Mode Switcher: Pending | Review Mastered | Mix
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        Triple("PENDING", "Pending ($pendingCount)", Color(0xFF00E5FF)),
                                        Triple("MASTERED", "Mastered ($masteredCount)", Color(0xFF3FB950)),
                                        Triple("MIX", "Mix (${cards.size})", Color(0xFFBC8CFF))
                                    ).forEach { (mKey, mLabel, mCol) ->
                                        val isSel = quizDeckMode == mKey
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (isSel) mCol.copy(alpha = 0.2f) else Color(0xFF12151C),
                                            border = BorderStroke(1.dp, if (isSel) mCol else Color(0xFF30363D)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    quizDeckMode = mKey
                                                    quizIndex = 0
                                                    selectedAnswer = null
                                                }
                                        ) {
                                            Box(modifier = Modifier.padding(vertical = 5.dp), contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = mLabel,
                                                    color = if (isSel) mCol else Color(0xFF8B949E),
                                                    fontSize = 10.sp,
                                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                if (quizCard == null || quizOptions.size < 2) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().height(200.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (quizDeckMode == "MASTERED" && masteredCount == 0) {
                                                "No mastered words to review yet—master some in Cards or Pending Quiz!"
                                            } else {
                                                "Need at least 2 cards to start Quick Quiz!"
                                            },
                                            color = Color(0xFF9AA0A6),
                                            fontSize = 12.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color(0xFF12151C),
                                        border = BorderStroke(1.dp, Color(0xFF30363D)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("WHAT DOES THIS MEAN?", color = Color(0xFF00E5FF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                Spacer(Modifier.height(4.dp))
                                                Text(quizCard.phrase, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                                            }
                                            IconButton(
                                                onClick = { speakText(quizCard.phrase) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Text("🔊", fontSize = 16.sp)
                                            }
                                        }
                                    }

                                    quizOptions.forEach { opt ->
                                        val isPicked = selectedAnswer == opt
                                        val isRight = opt == quizCard.meaning
                                        val bg = when {
                                            selectedAnswer == null -> Color(0xFF21262D)
                                            isRight -> Color(0xFF238636).copy(alpha = 0.28f)
                                            isPicked && !isRight -> Color(0xFFDA3633).copy(alpha = 0.28f)
                                            else -> Color(0xFF16181D)
                                        }
                                        val borderCol = when {
                                            selectedAnswer == null -> Color(0xFF30363D)
                                            isRight -> Color(0xFF3FB950)
                                            isPicked && !isRight -> Color(0xFFF85149)
                                            else -> Color(0xFF262B35)
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = bg,
                                            border = BorderStroke(1.dp, borderCol),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = selectedAnswer == null) {
                                                    selectedAnswer = opt
                                                    if (opt == quizCard.meaning) {
                                                        quizStreak++
                                                        bridge.vibrate(20L)
                                                    } else {
                                                        quizStreak = 0
                                                        bridge.vibrate(45L)
                                                    }
                                                }
                                        ) {
                                            Text(
                                                text = opt,
                                                color = Color(0xFFE8EAED),
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                            )
                                        }
                                    }

                                    if (selectedAnswer != null) {
                                        val wasRight = selectedAnswer == quizCard.meaning
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                if (!wasRight) {
                                                    Text(
                                                        "Moved back to Practice Again",
                                                        color = Color(0xFFD29922),
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                if (quizCard.example1.isNotEmpty()) {
                                                    Text(
                                                        text = "\"${quizCard.example1}\"",
                                                        color = Color(0xFF8AB4F8),
                                                        fontSize = 11.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Button(
                                                onClick = {
                                                    selectedAnswer = null
                                                    if (wasRight) {
                                                        if (quizCard.status != "MASTERED") {
                                                            onMarkCard(quizCard.id, "MASTERED")
                                                        } else {
                                                            onRecordQuizAttempt()
                                                            quizIndex++
                                                        }
                                                    } else {
                                                        onMarkCard(quizCard.id, "LEARNING")
                                                        quizIndex++
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF)),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.height(34.dp)
                                            ) {
                                                Text("Next →", color = Color(0xFF0D1117), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        "all" -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = librarySearch,
                                    onValueChange = { librarySearch = it },
                                    placeholder = { Text("Search all expressions, meanings, or topics...", color = Color(0xFF6E7681), fontSize = 11.sp) },
                                    leadingIcon = {
                                        Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF8AB4F8), modifier = Modifier.size(16.dp))
                                    },
                                    trailingIcon = {
                                        if (librarySearch.isNotEmpty()) {
                                            IconButton(onClick = { librarySearch = "" }, modifier = Modifier.size(24.dp)) {
                                                Icon(Icons.Default.Close, contentDescription = "Clear", tint = Color(0xFF8B949E), modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = Color(0xFF3FB950),
                                        unfocusedBorderColor = Color(0xFF30363D)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        Triple("ALL", "All (${cards.size})", Color(0xFFE8EAED)),
                                        Triple("PENDING", "Pending ($globalPendingCount)", Color(0xFF58A6FF)),
                                        Triple("MASTERED", "Mastered ($globalMasteredCount)", Color(0xFF3FB950)),
                                        Triple("STARRED", "Starred (${savedCards.size})", Color(0xFFFFD600))
                                    ).forEach { (fKey, fLabel, fCol) ->
                                        val isSel = libraryFilter == fKey
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSel) fCol.copy(alpha = 0.22f) else Color(0xFF21262D),
                                            border = BorderStroke(1.dp, if (isSel) fCol else Color(0xFF30363D)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { libraryFilter = fKey }
                                        ) {
                                            Text(
                                                text = fLabel,
                                                color = if (isSel) fCol else Color(0xFF9AA0A6),
                                                fontSize = 10.sp,
                                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }

                                if (libraryCards.isEmpty()) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().height(210.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (librarySearch.isNotBlank()) "No vocab cards match \"$librarySearch\"" else "No cards in this filter yet.",
                                            color = Color(0xFF8B949E),
                                            fontSize = 12.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(libraryCards, key = { it.id }) { card ->
                                            val isMastered = card.status == "MASTERED"
                                            val statusColor = when (card.status) {
                                                "MASTERED" -> Color(0xFF3FB950)
                                                "LEARNING" -> Color(0xFFD29922)
                                                else -> Color(0xFF58A6FF)
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = Color(0xFF12151C),
                                                border = BorderStroke(1.dp, if (isMastered) Color(0xFF3FB950).copy(alpha = 0.35f) else Color(0xFF30363D)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                                Text(
                                                                    text = card.phrase,
                                                                    color = Color.White,
                                                                    fontWeight = FontWeight.Bold,
                                                                    fontSize = 13.sp,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.weight(1f, fill = false)
                                                                )
                                                                Surface(
                                                                    shape = RoundedCornerShape(6.dp),
                                                                    color = statusColor.copy(alpha = 0.16f)
                                                                ) {
                                                                    Text(
                                                                        text = card.status,
                                                                        color = statusColor,
                                                                        fontSize = 8.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                                    )
                                                                }
                                                            }
                                                            Text(
                                                                text = "${card.topic} • ${card.tone}",
                                                                color = Color(0xFF8B949E),
                                                                fontSize = 9.sp,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }

                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            IconButton(
                                                                onClick = { speakText("${card.phrase}. ${card.example1}") },
                                                                modifier = Modifier.size(26.dp)
                                                            ) {
                                                                Text("🔊", fontSize = 13.sp)
                                                            }
                                                            IconButton(
                                                                onClick = { onSaveToNotes(card) },
                                                                modifier = Modifier.size(26.dp)
                                                            ) {
                                                                Text("📝", fontSize = 13.sp)
                                                            }
                                                            IconButton(
                                                                onClick = { onToggleFavorite(card.id) },
                                                                modifier = Modifier.size(26.dp)
                                                            ) {
                                                                Text(
                                                                    text = if (card.isFavorite) "★" else "☆",
                                                                    color = if (card.isFavorite) Color(0xFFFFD600) else Color(0xFF8B949E),
                                                                    fontSize = 15.sp
                                                                )
                                                            }
                                                        }
                                                    }

                                                    Spacer(Modifier.height(4.dp))
                                                    Text(card.meaning, color = Color(0xFFC9D1D9), fontSize = 11.sp, lineHeight = 15.sp)
                                                    if (card.example1.isNotEmpty()) {
                                                        Spacer(Modifier.height(3.dp))
                                                        Text("• \"${card.example1}\"", color = Color(0xFF8AB4F8), fontSize = 10.sp)
                                                    }
                                                    if (card.example2.isNotEmpty()) {
                                                        Spacer(Modifier.height(2.dp))
                                                        Text("• \"${card.example2}\"", color = Color(0xFF8B949E), fontSize = 10.sp)
                                                    }

                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                                        horizontalArrangement = Arrangement.End
                                                    ) {
                                                        TextButton(
                                                            onClick = {
                                                                onMarkCard(card.id, if (isMastered) "LEARNING" else "MASTERED")
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                            modifier = Modifier.height(26.dp)
                                                        ) {
                                                            Text(
                                                                text = if (isMastered) "↺ Practice Again" else "✓ Mark Mastered",
                                                                color = if (isMastered) Color(0xFFD29922) else Color(0xFF3FB950),
                                                                fontSize = 10.sp,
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
                        }
                    }
                }
            }
        }
    }
}