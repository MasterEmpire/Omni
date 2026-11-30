package com.omni.plugin.browser.ui.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

private val PRESET_VOCAB_TOPICS = listOf(
    "Everyday Idioms",
    "Phrasal Verbs",
    "Sharp & Persuasive",
    "Tech & Coding",
    "Natural Slang",
    "Custom..."
)

@Composable
fun VocabDeckDialog(
    bridge: HostBridge,
    cards: List<VocabCard>,
    selectedTopic: String,
    isFetching: Boolean,
    errorText: String?,
    hasApiKey: Boolean,
    isAiGenerating: Boolean,
    isAiReadyNotice: Boolean,
    onSelectTopic: (String) -> Unit,
    onFetchFresh: (String) -> Unit,
    onMarkCard: (cardId: String, nextStatus: String) -> Unit,
    onToggleFavorite: (cardId: String) -> Unit,
    onSaveToNotes: (VocabCard) -> Unit,
    onOpenSettings: () -> Unit,
    onReturnToAi: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember { mutableStateOf("cards") } // "cards", "quiz", "saved"
    var showCustomTopicInput by remember { mutableStateOf(selectedTopic !in PRESET_VOCAB_TOPICS) }
    var customTopicText by remember(selectedTopic) {
        mutableStateOf(if (selectedTopic !in PRESET_VOCAB_TOPICS) selectedTopic else "")
    }
    var isFlipped by remember { mutableStateOf(false) }

    // Active learning deck: NEW and LEARNING first; if user finished all, recycle MASTERED
    val activeQueue = remember(cards) {
        val pending = cards.filter { it.status != "MASTERED" }
        if (pending.isNotEmpty()) pending else cards
    }
    val currentCard = activeQueue.firstOrNull()
    val savedCards = remember(cards) { cards.filter { it.isFavorite } }
    val masteredCount = remember(cards) { cards.count { it.status == "MASTERED" } }
    val pendingCount = remember(cards) { cards.count { it.status != "MASTERED" } }

    // Quiz state
    var quizIndex by remember { mutableIntStateOf(0) }
    var quizStreak by remember { mutableIntStateOf(0) }
    var selectedAnswer by remember { mutableStateOf<String?>(null) }

    val quizCard = remember(activeQueue, quizIndex) {
        if (activeQueue.isEmpty()) null else activeQueue[quizIndex % activeQueue.size]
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
                .padding(horizontal = 14.dp, vertical = 28.dp)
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
                    .heightIn(max = 620.dp)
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("✨", fontSize = 18.sp)
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text("Vocab Spark", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
                                        val topicToUse = if (showCustomTopicInput && customTopicText.isNotBlank()) customTopicText.trim() else selectedTopic
                                        onFetchFresh(topicToUse)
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
                                        if (isFetching) "Loading..." else "Fresh 18",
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

                    // 3-Mode Switcher: Cards | Quiz | Saved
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
                            Triple("saved", "Saved (${savedCards.size})", Color(0xFFFFD600))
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

                    // Topic / Vibe Chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PRESET_VOCAB_TOPICS.forEach { chip ->
                            val isSel = if (chip == "Custom...") showCustomTopicInput else (!showCustomTopicInput && selectedTopic == chip)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSel) Color(0xFFBC8CFF) else Color(0xFF21262D),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (chip == "Custom...") {
                                            showCustomTopicInput = true
                                        } else {
                                            showCustomTopicInput = false
                                            onSelectTopic(chip)
                                        }
                                    }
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
                    }

                    if (showCustomTopicInput) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = customTopicText,
                                onValueChange = { customTopicText = it },
                                placeholder = { Text("Any topic (e.g. Funny comebacks, Startups)...", color = Color(0xFF6E7681), fontSize = 11.sp) },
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
                                        onSelectTopic(t)
                                        onFetchFresh(t)
                                    }
                                },
                                enabled = customTopicText.trim().isNotEmpty() && !isFetching,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBC8CFF)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Go", color = Color(0xFF0D1117), fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
                                            Text("No cards loaded yet", color = Color(0xFFE8EAED), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                            Spacer(Modifier.height(8.dp))
                                            Button(
                                                onClick = { onFetchFresh(selectedTopic) },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBC8CFF))
                                            ) {
                                                Text("Generate 18 Cards", color = Color(0xFF0D1117), fontWeight = FontWeight.Bold)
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
                                        .heightIn(min = 210.dp, max = 280.dp)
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
                                                    text = currentCard.tone,
                                                    color = Color(0xFFBC8CFF),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }

                                            Row(verticalAlignment = Alignment.CenterVertically) {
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
                            if (quizCard == null || quizOptions.size < 2) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(220.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Generate a batch first to unlock Quick Quiz!", color = Color(0xFF9AA0A6), fontSize = 12.sp)
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color(0xFF12151C),
                                        border = BorderStroke(1.dp, Color(0xFF30363D)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text("WHAT DOES THIS MEAN?", color = Color(0xFF00E5FF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            Spacer(Modifier.height(4.dp))
                                            Text(quizCard.phrase, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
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
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (quizCard.example1.isNotEmpty()) {
                                                Text(
                                                    text = "\"${quizCard.example1}\"",
                                                    color = Color(0xFF8AB4F8),
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                )
                                            } else {
                                                Spacer(Modifier.weight(1f))
                                            }
                                            Button(
                                                onClick = {
                                                    val wasRight = selectedAnswer == quizCard.meaning
                                                    selectedAnswer = null
                                                    if (wasRight) {
                                                        onMarkCard(quizCard.id, "MASTERED")
                                                    } else {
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

                        "saved" -> {
                            if (savedCards.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(220.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Tap ☆ on any card to save favorite expressions here.", color = Color(0xFF8B949E), fontSize = 12.sp, textAlign = TextAlign.Center)
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(savedCards, key = { it.id }) { card ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF12151C),
                                            border = BorderStroke(1.dp, Color(0xFF30363D)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(card.phrase, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                                    Row {
                                                        IconButton(onClick = { onSaveToNotes(card) }, modifier = Modifier.size(26.dp)) {
                                                            Text("📝", fontSize = 13.sp)
                                                        }
                                                        IconButton(onClick = { onToggleFavorite(card.id) }, modifier = Modifier.size(26.dp)) {
                                                            Text("★", color = Color(0xFFFFD600), fontSize = 15.sp)
                                                        }
                                                    }
                                                }
                                                Text(card.meaning, color = Color(0xFF9AA0A6), fontSize = 11.sp)
                                                if (card.example1.isNotEmpty()) {
                                                    Spacer(Modifier.height(3.dp))
                                                    Text("\"${card.example1}\"", color = Color(0xFF8AB4F8), fontSize = 11.sp)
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