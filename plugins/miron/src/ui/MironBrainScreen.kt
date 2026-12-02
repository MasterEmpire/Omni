package com.omni.plugin.miron.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.plugin.miron.model.MemoryType
import com.omni.plugin.miron.model.MironConfig
import com.omni.plugin.miron.model.MironMemoryItem
import com.omni.plugin.miron.model.MironSessionSummary
import com.omni.plugin.miron.services.MironMemoryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MironBrainScreen(
    config: MironConfig,
    memoryManager: MironMemoryManager,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var memories by remember { mutableStateOf<List<MironMemoryItem>>(emptyList()) }
    var sessions by remember { mutableStateOf<List<MironSessionSummary>>(emptyList()) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            isLoading = true
            val (m, s) = withContext(Dispatchers.IO) {
                memoryManager.fetchAllMemories(config) to memoryManager.fetchAllSessions(config)
            }
            memories = m
            sessions = s
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Scaffold(
        containerColor = Color(0xFF090D14),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Miron Brain Vault", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("${memories.size} Memories • ${sessions.size} Sessions", color = Color(0xFFA855F7), fontSize = 11.sp)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Teach Memory", tint = Color(0xFF34D399))
                    }
                    IconButton(onClick = { reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color(0xFF38BDF8))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0F1622))
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color(0xFF090D14))
        ) {
            val tabs = listOf("💬 Sessions", "⚡ Working", "🧠 Semantic", "🛠️ Shortcuts", "📖 Episodic")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F1622))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                tabs.forEachIndexed { idx, lbl ->
                    val sel = activeTab == idx
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (sel) Color(0xFFA855F7).copy(alpha = 0.22f) else Color(0xFF161F2E),
                        border = BorderStroke(1.dp, if (sel) Color(0xFFA855F7) else Color.White.copy(alpha = 0.06f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { activeTab = idx }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp)) {
                            Text(lbl, color = if (sel) Color(0xFFE9D5FF) else Color(0xFF94A3B8), fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }

            if (isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFFA855F7))
                }
            } else if (activeTab == 0) {
                if (sessions.isEmpty()) {
                    EmptyBrainState("No session summaries yet. Have a live chat with Miron and end the link to generate one.")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(sessions, key = { it.id }) { sess ->
                            SessionCard(sess)
                        }
                    }
                }
            } else {
                val filterType = when (activeTab) {
                    1 -> MemoryType.WORKING
                    2 -> MemoryType.SEMANTIC
                    3 -> MemoryType.PROCEDURAL
                    else -> MemoryType.EPISODIC
                }
                val filtered = remember(memories, filterType) { memories.filter { it.type == filterType } }
                if (filtered.isEmpty()) {
                    EmptyBrainState("No ${filterType.label} memories stored yet.")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filtered, key = { it.id }) { mem ->
                            MemoryCard(
                                item = mem,
                                onTogglePin = {
                                    scope.launch(Dispatchers.IO) {
                                        memoryManager.setMemoryPinned(config, mem.id, !mem.pinned)
                                        reload()
                                    }
                                },
                                onDelete = {
                                    scope.launch(Dispatchers.IO) {
                                        memoryManager.deleteMemory(config, mem.id)
                                        reload()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var title by remember { mutableStateOf("") }
        var content by remember { mutableStateOf("") }
        var pinned by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = Color(0xFF0F1622),
            title = { Text("Teach Miron a Fact or Rule", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Short Title (e.g. Preferred Morning Brief)") }, singleLine = true)
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Details") }, minLines = 3)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Pin to Always Remember", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                        Switch(checked = pinned, onCheckedChange = { pinned = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (title.isNotBlank()) {
                            scope.launch(Dispatchers.IO) {
                                memoryManager.manageMemory(
                                    config,
                                    JSONObject()
                                        .put("action", "save")
                                        .put("memory_type", "semantic")
                                        .put("title", title.trim())
                                        .put("content", content.trim())
                                        .put("importance", 9)
                                        .put("pinned", pinned)
                                )
                                reload()
                            }
                            showAddDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel", color = Color(0xFF94A3B8)) }
            }
        )
    }
}

@Composable
private fun EmptyBrainState(msg: String) {
    Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Text(msg, color = Color(0xFF64748B), fontSize = 13.sp)
    }
}

@Composable
private fun SessionCard(sess: MironSessionSummary) {
    val dateStr = remember(sess.startedAtMs) {
        SimpleDateFormat("MMM d • h:mm a", Locale.US).format(Date(sess.startedAtMs))
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0F1622),
        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(dateStr, color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("${sess.turnCount} turns", color = Color(0xFF64748B), fontSize = 10.sp)
            }
            Text(sess.rollingSummary.ifBlank { "(Active or empty session)" }, color = Color.White, fontSize = 12.sp, lineHeight = 17.sp)
            if (sess.completedActions.isNotEmpty()) {
                Text("✅ Done: ${sess.completedActions.joinToString("; ")}", color = Color(0xFF34D399), fontSize = 11.sp)
            }
            if (sess.openLoops.isNotEmpty()) {
                Text("⏳ Open: ${sess.openLoops.joinToString("; ")}", color = Color(0xFFFBBF24), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun MemoryCard(
    item: MironMemoryItem,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val accent = when (item.type) {
        MemoryType.WORKING -> Color(0xFFF59E0B)
        MemoryType.SEMANTIC -> Color(0xFF38BDF8)
        MemoryType.PROCEDURAL -> Color(0xFF34D399)
        MemoryType.EPISODIC -> Color(0xFFA855F7)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0F1622),
        border = BorderStroke(1.dp, if (item.pinned) accent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("${item.id} • imp ${item.importance}/10 • used ${item.useCount}x", color = accent, fontSize = 10.sp)
                }
                Text(
                    text = if (item.pinned) "★" else "☆",
                    color = if (item.pinned) Color(0xFFFBBF24) else Color(0xFF64748B),
                    fontSize = 18.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onTogglePin() }
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                }
            }
            if (item.content.isNotBlank()) {
                Text(item.content, color = Color(0xFFCBD5E1), fontSize = 12.sp, lineHeight = 16.sp)
            }
            if (item.type == MemoryType.PROCEDURAL && item.stepsJson.length > 2) {
                Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF060B12), modifier = Modifier.fillMaxWidth()) {
                    Text(item.stepsJson, color = Color(0xFF93C5FD), fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }
}