package com.omni.plugin.miron.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.hub.api.HostBridge
import com.omni.hub.api.NotificationDispatcher
import com.omni.plugin.miron.model.CustomMcpServer
import com.omni.plugin.miron.model.GeminiVoiceSpec
import com.omni.plugin.miron.model.McpToolSchema
import com.omni.plugin.miron.model.MironCatalog
import com.omni.plugin.miron.model.MironConfig
import com.omni.plugin.miron.services.OmniToolRouter
import com.omni.plugin.miron.services.SupabaseKeyVault
import com.omni.plugin.miron.services.TelegramMtprotoClient
import com.omni.plugin.miron.storage.MironConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MironSettingsScreen(
    bridge: HostBridge,
    config: MironConfig,
    toolRouter: OmniToolRouter,
    isLiveConnected: Boolean = false,
    onApplyLiveContext: (MironConfig) -> Unit = {},
    onConfigUpdated: (MironConfig) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }
    var draft by remember(config) { mutableStateOf(config) }

    var showSecrets by remember { mutableStateOf(false) }
    var isTestingVault by remember { mutableStateOf(false) }
    var vaultTestStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var isSyncingMcp by remember { mutableStateOf(false) }
    var mcpSyncLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var syncedTools by remember { mutableStateOf<List<McpToolSchema>>(toolRouter.cachedMcpTools) }

    var showAddMcpDialog by remember { mutableStateOf(false) }
    var showVoiceBrowser by remember { mutableStateOf(false) }
    var isStandaloneWindow by remember { mutableStateOf(bridge.isStandaloneWindowEnabled()) }

    fun saveDraft(updated: MironConfig) {
        draft = updated
        MironConfigStore.save(bridge, updated)
        onConfigUpdated(updated)
    }

    val isTranslate = draft.modelId == "gemini-4-live-translate"
    val isGemini4 = draft.modelId.startsWith("gemini-4-live")

    Scaffold(
        containerColor = Color(0xFF070B12),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Control Center", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(
                            "${draft.modelId} • ${draft.voiceName}",
                            color = Color(0xFF38BDF8),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                actions = {
                    if (isLiveConnected && !isTranslate) {
                        TextButton(onClick = {
                            saveDraft(draft)
                            onApplyLiveContext(draft)
                        }) {
                            Text("⚡ Apply Live", color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                    TextButton(onClick = {
                        saveDraft(draft)
                        bridge.showToast("Settings saved")
                        onBack()
                    }) {
                        Text("Done", color = Color(0xFF34D399), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0C121D))
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color(0xFF070B12))
        ) {
            // Sleek 4-Tab Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0C121D))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabs = listOf("⚡ Live 4.0", "🔐 Vault", "🧠 Brain", "🔌 Apps")
                tabs.forEachIndexed { idx, label ->
                    val selected = activeTab == idx
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.22f) else Color(0xFF131C2B),
                        border = BorderStroke(1.dp, if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.06f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { activeTab = idx }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp)) {
                            Text(
                                text = label,
                                color = if (selected) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 14.dp, bottom = 36.dp)
            ) {
                when (activeTab) {
                    // TAB 0: GEMINI 4 LIVE ENGINE & VOICE
                    0 -> {
                        item {
                            SectionCard(
                                title = "Gemini Live Model",
                                subtitle = "Gemini 4 unifies ultra-fast chat & simultaneous background reasoning"
                            ) {
                                MironCatalog.MODELS.forEach { (id, label) ->
                                    val selected = draft.modelId == id
                                    Surface(
                                        shape = RoundedCornerShape(11.dp),
                                        color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.16f) else Color(0xFF080C14),
                                        border = BorderStroke(1.dp, if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.07f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(11.dp))
                                            .clickable { saveDraft(draft.copy(modelId = id)) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                Text(id, color = Color(0xFF64748B), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                            }
                                            if (selected) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (isTranslate) {
                            item {
                                SectionCard(
                                    title = "Live Speech Translator Settings",
                                    subtitle = "Translates continuously across 70+ languages with sub-2s latency"
                                ) {
                                    Text("Target Language", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        MironCatalog.TRANSLATE_LANGUAGES.forEach { (code, name) ->
                                            val sel = draft.translateTargetLanguage == code
                                            PillChip("$name ($code)", sel, Color(0xFF34D399)) {
                                                saveDraft(draft.copy(translateTargetLanguage = code))
                                            }
                                        }
                                    }

                                    SwitchSettingRow(
                                        title = "Echo Target Language",
                                        subtitle = "Also speak back if speaker is already talking in target language",
                                        checked = draft.translateEchoTarget,
                                        onCheckedChange = { saveDraft(draft.copy(translateEchoTarget = it)) }
                                    )

                                    OutlinedTextField(
                                        value = draft.translateHint,
                                        onValueChange = { saveDraft(draft.copy(translateHint = it)) },
                                        label = { Text("Optional Terminology / Tone Hint") },
                                        placeholder = { Text("e.g. Keep tech terms in English") },
                                        minLines = 2,
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        } else {
                            item {
                                SectionCard(
                                    title = "Simultaneous Thinking & Speed",
                                    subtitle = "LOW/MEDIUM/HIGH lets Miron talk while running tools in the background"
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        MironCatalog.THINKING_LEVELS.forEach { level ->
                                            val sel = draft.thinkingLevel == level
                                            Surface(
                                                shape = RoundedCornerShape(9.dp),
                                                color = if (sel) Color(0xFFA855F7).copy(alpha = 0.24f) else Color(0xFF080C14),
                                                border = BorderStroke(1.dp, if (sel) Color(0xFFA855F7) else Color.White.copy(alpha = 0.08f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .clickable { saveDraft(draft.copy(thinkingLevel = level)) }
                                            ) {
                                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 9.dp)) {
                                                    Text(level, color = if (sel) Color(0xFFE9D5FF) else Color(0xFF94A3B8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }

                                    val modeHint = when (draft.thinkingLevel) {
                                        "MINIMAL" -> "Fastest reply (~0.39s). Best for pure quick banter without background reasoning."
                                        "LOW" -> "Light background thinking + spoken progress updates while tools run."
                                        "HIGH" -> "Maximum reasoning depth + spoken progress updates while multi-step tools run."
                                        else -> "Sweet spot: talks naturally while planning & executing tools simultaneously."
                                    }
                                    Text(modeHint, color = Color(0xFFC084FC), fontSize = 11.sp)

                                    if (draft.thinkingLevel != "MINIMAL") {
                                        SwitchSettingRow(
                                            title = "Show Thought Traces",
                                            subtitle = "Display Miron's live reasoning steps in the telemetry feed",
                                            checked = draft.includeThoughts,
                                            onCheckedChange = { saveDraft(draft.copy(includeThoughts = it)) }
                                        )
                                    }
                                }
                            }

                            item {
                                SectionCard(
                                    title = "Proactivity, Vision & Web Search",
                                    subtitle = "Gemini 4 real-time screen awareness and live Google Search"
                                ) {
                                    if (isGemini4) {
                                        SwitchSettingRow(
                                            title = "👁️ Proactive Video",
                                            subtitle = "Let Miron speak up automatically when important things appear on screen",
                                            checked = draft.proactiveVideo,
                                            onCheckedChange = { saveDraft(draft.copy(proactiveVideo = it)) }
                                        )

                                        Text("Screen / Video Resolution", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                            MironCatalog.MEDIA_RESOLUTIONS.forEach { (resVal, label) ->
                                                val sel = draft.mediaResolution == resVal
                                                val shortLbl = label.substringBefore(" (")
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (sel) Color(0xFF38BDF8).copy(alpha = 0.2f) else Color(0xFF080C14),
                                                    border = BorderStroke(1.dp, if (sel) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.08f)),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .clickable { saveDraft(draft.copy(mediaResolution = resVal)) }
                                                ) {
                                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                                        Text(shortLbl, color = if (sel) Color(0xFF38BDF8) else Color(0xFF94A3B8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    SwitchSettingRow(
                                        title = "🔍 Live Google Search Grounding",
                                        subtitle = "Let Miron search Google natively mid-conversation",
                                        checked = draft.googleSearchEnabled,
                                        onCheckedChange = { saveDraft(draft.copy(googleSearchEnabled = it)) }
                                    )
                                }
                            }

                            item {
                                SectionCard(
                                    title = "Mic & Interruption Tuning (VAD)",
                                    subtitle = "Control how sensitive Miron is to room noise and interruptions"
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        MironCatalog.VAD_MODES.forEach { (id, label) ->
                                            PillChip(label, draft.vadMode == id, Color(0xFF38BDF8)) {
                                                saveDraft(draft.copy(vadMode = id))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            SectionCard(
                                title = "Voice & Language",
                                subtitle = "Pick a quick voice or browse all 2,000+ Gemini 4 voices"
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text("Active Voice", color = Color(0xFF94A3B8), fontSize = 10.sp)
                                        Text(
                                            if (isTranslate && draft.voiceName == "AUTO") "Instant Voice Clone (Auto)" else draft.voiceName,
                                            color = Color(0xFF34D399),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                    }
                                    Button(
                                        onClick = { showVoiceBrowser = true },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                    ) {
                                        Text("🎙️ Browse 2,000+ Voices", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isTranslate) {
                                        PillChip("Auto Clone", draft.voiceName == "AUTO", Color(0xFF34D399)) {
                                            saveDraft(draft.copy(voiceName = "AUTO"))
                                        }
                                    }
                                    MironCatalog.VOICES.forEach { v ->
                                        PillChip(v, draft.voiceName == v, Color(0xFF34D399)) {
                                            saveDraft(draft.copy(voiceName = v))
                                        }
                                    }
                                }

                                if (!isTranslate) {
                                    Text("Spoken Language / Accent Hint", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        MironCatalog.LANGUAGE_CODES.forEach { (code, label) ->
                                            PillChip(label, draft.languageCode == code, Color(0xFF38BDF8)) {
                                                saveDraft(draft.copy(languageCode = code))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // TAB 1: VAULT & SESSION
                    1 -> {
                        item {
                            SectionCard(title = "Supabase Key Vault", subtitle = "Leases rotating Gemini API keys securely via RPC") {
                                OutlinedTextField(
                                    value = draft.supabaseUrl,
                                    onValueChange = { saveDraft(draft.copy(supabaseUrl = it)) },
                                    label = { Text("Supabase Project URL") },
                                    placeholder = { Text("https://xxxxx.supabase.co") },
                                    singleLine = true,
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = draft.supabaseAnonKey,
                                    onValueChange = { saveDraft(draft.copy(supabaseAnonKey = it)) },
                                    label = { Text("Publishable / Anon Key") },
                                    singleLine = true,
                                    visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = draft.leaseRpcName,
                                    onValueChange = { saveDraft(draft.copy(leaseRpcName = it)) },
                                    label = { Text("Key Lease RPC Function") },
                                    singleLine = true,
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = draft.fallbackGeminiKey,
                                    onValueChange = { saveDraft(draft.copy(fallbackGeminiKey = it)) },
                                    label = { Text("Optional Manual Gemini Key Fallback") },
                                    singleLine = true,
                                    visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { showSecrets = !showSecrets }) {
                                        Text(if (showSecrets) "🙈 Hide Keys" else "👁️ Reveal Keys", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                    }

                                    Button(
                                        onClick = {
                                            if (!isTestingVault) {
                                                isTestingVault = true
                                                vaultTestStatus = null
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) { SupabaseKeyVault.leaseGeminiKey(draft) }
                                                    vaultTestStatus = res.success to res.message
                                                    isTestingVault = false
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        if (isTestingVault) {
                                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Text("Test Lease RPC", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                vaultTestStatus?.let { (ok, msg) ->
                                    StatusBanner(ok, msg)
                                }
                            }
                        }

                        item {
                            SectionCard(title = "Reliability & Window Mode", subtitle = "Long-call continuity, background audio & Omni Hub slot") {
                                SwitchSettingRow(
                                    title = "🔄 Seamless Session Resumption",
                                    subtitle = "Auto-reconnect silently when 10–15 min session limits hit",
                                    checked = draft.sessionResumptionEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(sessionResumptionEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "Foreground Keep-Alive",
                                    subtitle = "Keep Miron voice channel alive when screen locks",
                                    checked = draft.backgroundKeepAlive,
                                    onCheckedChange = { saveDraft(draft.copy(backgroundKeepAlive = it)) }
                                )
                                SwitchSettingRow(
                                    title = "Stark Interactive HUD & Holo-Canvas",
                                    subtitle = "Let Miron spawn bespoke interactive HTML visuals",
                                    checked = draft.starkHudEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(starkHudEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "Standalone OS Window",
                                    subtitle = "Run Miron in its own Android Recents task card",
                                    checked = isStandaloneWindow,
                                    onCheckedChange = {
                                        isStandaloneWindow = it
                                        bridge.setStandaloneWindowEnabled(it)
                                    }
                                )
                            }
                        }
                    }

                    // TAB 2: BRAIN & CUSTOM TOOLS
                    2 -> {
                        item {
                            SectionCard(
                                title = "System Instruction & Persona",
                                subtitle = if (isLiveConnected) "Live session active — tap ⚡ Apply Live to swap mid-call!" else "Shapes Miron's tone, proactivity, and Jarvis personality"
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    MironCatalog.PERSONA_PRESETS.forEach { (pName, pPrompt) ->
                                        val sel = draft.activePresetName == pName
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (sel) Color(0xFF0EA5E9).copy(alpha = 0.22f) else Color(0xFF080C14),
                                            border = BorderStroke(1.dp, if (sel) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.08f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { saveDraft(draft.copy(activePresetName = pName, systemInstruction = pPrompt)) }
                                        ) {
                                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)) {
                                                Text(pName, color = if (sel) Color(0xFF38BDF8) else Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = draft.systemInstruction,
                                    onValueChange = { saveDraft(draft.copy(systemInstruction = it, activePresetName = "Custom")) },
                                    label = { Text("System Instruction") },
                                    minLines = 6,
                                    maxLines = 12,
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        item {
                            val (isValidJson, validationMsg) = remember(draft.customToolsJson) {
                                MironConfigStore.validateCustomToolsJson(draft.customToolsJson)
                            }
                            SectionCard(title = "Custom Tool Calls (JSON)", subtitle = "Paste Gemini functionDeclarations JSON array for custom actions") {
                                SwitchSettingRow(
                                    title = "Enable Custom Tool JSON",
                                    subtitle = "Merge these declarations into live sessions",
                                    checked = draft.customToolsEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(customToolsEnabled = it)) }
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (isValidJson) Color(0xFF064E3B).copy(alpha = 0.45f) else Color(0xFF7F1D1D).copy(alpha = 0.45f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isValidJson) Icons.Default.Check else Icons.Default.Warning,
                                                contentDescription = null,
                                                tint = if (isValidJson) Color(0xFF34D399) else Color(0xFFEF4444),
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(validationMsg, color = Color.White, fontSize = 11.sp)
                                        }
                                    }

                                    TextButton(onClick = {
                                        saveDraft(draft.copy(customToolsJson = MironCatalog.SAMPLE_CUSTOM_TOOLS_TEMPLATE))
                                    }) {
                                        Text("Load Webhook Template", color = Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                OutlinedTextField(
                                    value = draft.customToolsJson,
                                    onValueChange = { saveDraft(draft.copy(customToolsJson = it)) },
                                    label = { Text("Function Declarations JSON Array") },
                                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                    minLines = 6,
                                    maxLines = 12,
                                    isError = !isValidJson,
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    // TAB 3: APPS & CONNECTORS
                    3 -> {
                        item {
                            SectionCard(
                                title = "Permissions & System Access",
                                subtitle = "One-tap Android permissions for calls, SMS, notifications & gestures"
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            bridge.requestPermissions(
                                                arrayOf(
                                                    Manifest.permission.RECORD_AUDIO,
                                                    Manifest.permission.READ_SMS,
                                                    Manifest.permission.SEND_SMS,
                                                    Manifest.permission.READ_CONTACTS,
                                                    Manifest.permission.WRITE_CONTACTS,
                                                    Manifest.permission.READ_CALL_LOG,
                                                    Manifest.permission.CALL_PHONE,
                                                    Manifest.permission.READ_PHONE_STATE
                                                )
                                            ) { res ->
                                                val granted = res.values.count { it }
                                                bridge.showToast("Granted $granted/${res.size} permissions")
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("🛡️ Phone Perms", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }

                                    OutlinedButton(
                                        onClick = { NotificationDispatcher.openNotificationListenerSettings(context) },
                                        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            if (NotificationDispatcher.isServiceActive(context)) "🔔 Notifs ✅" else "🔔 Enable Notifs",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = { AccessibilityDispatcher.openAccessibilitySettings(context) },
                                    border = BorderStroke(1.dp, Color(0xFF34D399)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (AccessibilityDispatcher.isServiceActive(context)) "♿ Accessibility Agent Active ✅" else "♿ Enable Accessibility (Screen Tap & Swipe)",
                                        color = Color(0xFF34D399),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        item {
                            SectionCard(
                                title = "Cloud App Hub (Composio MCP)",
                                subtitle = "Gmail, Drive, Calendar, Notion, GitHub & more"
                            ) {
                                SwitchSettingRow(
                                    title = "Connect Composio MCP Hub",
                                    subtitle = "Sync cloud app tools into Miron",
                                    checked = draft.composioEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(composioEnabled = it)) }
                                )

                                if (draft.composioEnabled) {
                                    OutlinedTextField(
                                        value = draft.composioMcpUrl,
                                        onValueChange = { saveDraft(draft.copy(composioMcpUrl = it)) },
                                        label = { Text("Composio MCP URL") },
                                        singleLine = true,
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = draft.composioConsumerKey,
                                        onValueChange = { saveDraft(draft.copy(composioConsumerKey = it)) },
                                        label = { Text("Composio Consumer API Key") },
                                        placeholder = { Text("ck_...") },
                                        singleLine = true,
                                        visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    // Compact 2-Column App Grid
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MironCatalog.COMPOSIO_APPS.chunked(2).forEach { pair ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                pair.forEach { app ->
                                                    val enabled = draft.composioAppsEnabled.contains(app.id)
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (enabled) Color(0xFF0EA5E9).copy(alpha = 0.16f) else Color(0xFF080C14),
                                                        border = BorderStroke(1.dp, if (enabled) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.07f)),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .clickable {
                                                                val next = if (enabled) draft.composioAppsEnabled - app.id else draft.composioAppsEnabled + app.id
                                                                saveDraft(draft.copy(composioAppsEnabled = next))
                                                            }
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Text(app.badge, fontSize = 14.sp)
                                                            Text(
                                                                app.name,
                                                                color = if (enabled) Color.White else Color(0xFF94A3B8),
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.weight(1f),
                                                                maxLines = 1
                                                            )
                                                            if (enabled) {
                                                                Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF38BDF8)))
                                                            }
                                                        }
                                                    }
                                                }
                                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.composio.dev"))
                                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                }
                                            },
                                            border = BorderStroke(1.dp, Color(0xFF334155)),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Open Composio", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                        }

                                        Button(
                                            onClick = {
                                                if (!isSyncingMcp) {
                                                    isSyncingMcp = true
                                                    scope.launch {
                                                        val (tools, logs) = withContext(Dispatchers.IO) {
                                                            toolRouter.syncAllMcpServers(draft)
                                                        }
                                                        syncedTools = tools
                                                        mcpSyncLogs = logs
                                                        isSyncingMcp = false
                                                    }
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            if (isSyncingMcp) {
                                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            } else {
                                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(5.dp))
                                                Text("Sync (${syncedTools.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }

                                    if (mcpSyncLogs.isNotEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0xFF080C14),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                mcpSyncLogs.forEach { Text(it, color = Color(0xFFE2E8F0), fontSize = 11.sp) }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            var tgCodeSent by remember { mutableStateOf(false) }
                            var tgNeedsPassword by remember { mutableStateOf(false) }
                            var tgPhoneCodeHash by remember { mutableStateOf("") }
                            var tgPendingSession by remember { mutableStateOf("") }
                            var tgOtpInput by remember { mutableStateOf("") }
                            var tgPasswordInput by remember { mutableStateOf("") }
                            var tgShowPassword by remember { mutableStateOf(false) }
                            var tgPasswordHint by remember { mutableStateOf("") }
                            var tgBusy by remember { mutableStateOf(false) }
                            var tgStatusMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
                            val isTgConnected = draft.telegramSession.isNotBlank()

                            SectionCard(
                                title = "✈️ Telegram MTProto",
                                subtitle = if (isTgConnected) "Connected${if (draft.telegramUserLabel.isNotBlank()) " as ${draft.telegramUserLabel}" else ""}" else "Personal Telegram chats, channels & DMs"
                            ) {
                                SwitchSettingRow(
                                    title = "Enable Telegram MTProto",
                                    subtitle = if (isTgConnected) "🟢 Session active on device" else "⚪ Not logged in yet",
                                    checked = draft.telegramEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(telegramEnabled = it)) }
                                )

                                if (draft.telegramEnabled) {
                                    OutlinedTextField(
                                        value = draft.telegramApiId,
                                        onValueChange = { saveDraft(draft.copy(telegramApiId = it.filter { c -> c.isDigit() })) },
                                        label = { Text("Telegram API ID") },
                                        singleLine = true,
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = draft.telegramApiHash,
                                        onValueChange = { saveDraft(draft.copy(telegramApiHash = it)) },
                                        label = { Text("Telegram API Hash") },
                                        singleLine = true,
                                        visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = draft.telegramPhone,
                                        onValueChange = { saveDraft(draft.copy(telegramPhone = it)) },
                                        label = { Text("Phone Number (e.g. +2519...)") },
                                        singleLine = true,
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = draft.telegramEdgeUrl,
                                        onValueChange = { saveDraft(draft.copy(telegramEdgeUrl = it)) },
                                        label = { Text("Edge Function URL (Optional)") },
                                        singleLine = true,
                                        colors = mironFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    if (!isTgConnected) {
                                        if (!tgCodeSent) {
                                            Button(
                                                onClick = {
                                                    if (!tgBusy) {
                                                        tgBusy = true
                                                        tgStatusMsg = null
                                                        scope.launch {
                                                            val res = withContext(Dispatchers.IO) {
                                                                TelegramMtprotoClient.invoke(
                                                                    bridge,
                                                                    draft,
                                                                    JSONObject().put("action", "send_code").put("phone", draft.telegramPhone.trim())
                                                                )
                                                            }
                                                            if (res.optBoolean("ok", false)) {
                                                                tgPhoneCodeHash = res.optString("phoneCodeHash", "")
                                                                tgPendingSession = res.optString("pendingSession", "")
                                                                tgCodeSent = true
                                                                tgStatusMsg = true to "Code sent! Check your Telegram app messages."
                                                            } else {
                                                                tgStatusMsg = false to res.optString("error", "Failed sending code")
                                                            }
                                                            tgBusy = false
                                                        }
                                                    }
                                                },
                                                enabled = !tgBusy && draft.telegramApiId.isNotBlank() && draft.telegramApiHash.isNotBlank() && draft.telegramPhone.isNotBlank(),
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                if (tgBusy) {
                                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                } else {
                                                    Text("Send Telegram Login Code", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                            }
                                        } else if (!tgNeedsPassword) {
                                            OutlinedTextField(
                                                value = tgOtpInput,
                                                onValueChange = { tgOtpInput = it.filter { c -> c.isDigit() } },
                                                label = { Text("Enter 5-digit Telegram Code") },
                                                singleLine = true,
                                                colors = mironFieldColors(),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                                OutlinedButton(
                                                    onClick = { tgCodeSent = false; tgOtpInput = "" },
                                                    border = BorderStroke(1.dp, Color(0xFF334155)),
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Reset", color = Color(0xFF94A3B8), fontSize = 12.sp) }

                                                Button(
                                                    onClick = {
                                                        if (!tgBusy && tgOtpInput.isNotBlank()) {
                                                            tgBusy = true
                                                            tgStatusMsg = null
                                                            scope.launch {
                                                                val res = withContext(Dispatchers.IO) {
                                                                    TelegramMtprotoClient.invoke(
                                                                        bridge,
                                                                        draft,
                                                                        JSONObject()
                                                                            .put("action", "sign_in")
                                                                            .put("phone", draft.telegramPhone.trim())
                                                                            .put("phoneCodeHash", tgPhoneCodeHash)
                                                                            .put("phoneCode", tgOtpInput.trim())
                                                                            .put("pendingSession", tgPendingSession)
                                                                    )
                                                                }
                                                                if (res.optBoolean("ok", false)) {
                                                                    val status = res.optString("status", "")
                                                                    if (status == "need_password") {
                                                                        tgPendingSession = res.optString("pendingSession", tgPendingSession)
                                                                        tgPasswordHint = res.optString("passwordHint", "")
                                                                        tgNeedsPassword = true
                                                                        tgStatusMsg = true to "2FA enabled—enter your Telegram cloud password."
                                                                    } else {
                                                                        val sess = res.optString("sessionString", "")
                                                                        val u = res.optJSONObject("user")
                                                                        val label = u?.optString("displayName").orEmpty().ifBlank { u?.optString("username").orEmpty() }
                                                                        saveDraft(draft.copy(telegramSession = sess, telegramUserLabel = label, telegramEnabled = true))
                                                                        tgCodeSent = false
                                                                        tgOtpInput = ""
                                                                        tgStatusMsg = true to "Authenticated as $label!"
                                                                    }
                                                                } else {
                                                                    tgStatusMsg = false to res.optString("error", "Sign in failed")
                                                                }
                                                                tgBusy = false
                                                            }
                                                        }
                                                    },
                                                    enabled = !tgBusy && tgOtpInput.isNotBlank(),
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    if (tgBusy) {
                                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                    } else {
                                                        Text("Verify & Sign In", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = tgPasswordInput,
                                                    onValueChange = { tgPasswordInput = it },
                                                    label = { Text("Telegram 2FA Cloud Password") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                                                    visualTransformation = if (tgShowPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                                    colors = mironFieldColors(),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                TextButton(onClick = { tgShowPassword = !tgShowPassword }) {
                                                    Text(if (tgShowPassword) "🙈" else "👁️", fontSize = 18.sp)
                                                }
                                            }
                                            if (tgPasswordHint.isNotBlank()) {
                                                Text("Password Hint: $tgPasswordHint", color = Color(0xFF38BDF8), fontSize = 11.sp)
                                            }
                                            Button(
                                                onClick = {
                                                    if (!tgBusy && tgPasswordInput.isNotEmpty()) {
                                                        tgBusy = true
                                                        tgStatusMsg = null
                                                        scope.launch {
                                                            val res = withContext(Dispatchers.IO) {
                                                                TelegramMtprotoClient.invoke(
                                                                    bridge,
                                                                    draft,
                                                                    JSONObject()
                                                                        .put("action", "check_password")
                                                                        .put("password", tgPasswordInput)
                                                                        .put("pendingSession", tgPendingSession)
                                                                )
                                                            }
                                                            if (res.optBoolean("ok", false)) {
                                                                val sess = res.optString("sessionString", "")
                                                                val u = res.optJSONObject("user")
                                                                val label = u?.optString("displayName").orEmpty().ifBlank { u?.optString("username").orEmpty() }
                                                                saveDraft(draft.copy(telegramSession = sess, telegramUserLabel = label, telegramEnabled = true))
                                                                tgCodeSent = false
                                                                tgNeedsPassword = false
                                                                tgPasswordInput = ""
                                                                tgStatusMsg = true to "Authenticated as $label!"
                                                            } else {
                                                                tgStatusMsg = false to res.optString("error", "2FA check failed")
                                                            }
                                                            tgBusy = false
                                                        }
                                                    }
                                                },
                                                enabled = !tgBusy && tgPasswordInput.isNotEmpty(),
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                if (tgBusy) {
                                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                } else {
                                                    Text("Unlock 2FA & Save Session", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            Button(
                                                onClick = {
                                                    if (!tgBusy) {
                                                        tgBusy = true
                                                        scope.launch {
                                                            val res = withContext(Dispatchers.IO) {
                                                                TelegramMtprotoClient.invoke(bridge, draft, JSONObject().put("action", "get_me"))
                                                            }
                                                            tgStatusMsg = if (res.optBoolean("ok", false)) {
                                                                val u = res.optJSONObject("user")
                                                                true to "Live: ${u?.optString("displayName")} (@${u?.optString("username")})"
                                                            } else {
                                                                false to res.optString("error", "Session check failed")
                                                            }
                                                            tgBusy = false
                                                        }
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(if (tgBusy) "Testing..." else "Test Session", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    saveDraft(draft.copy(telegramSession = "", telegramUserLabel = ""))
                                                    tgStatusMsg = null
                                                },
                                                border = BorderStroke(1.dp, Color(0xFFEF4444)),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Disconnect", color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }

                                    tgStatusMsg?.let { (ok, msg) -> StatusBanner(ok, msg) }
                                }
                            }
                        }

                        item {
                            SectionCard(title = "Device & Omni Superpowers", subtitle = "Built-in phone, memory, agent & database capabilities") {
                                SwitchSettingRow("📝 Omni Notes", "Search & create notes in your Omni Notes vault", draft.omniNotesEnabled) {
                                    saveDraft(draft.copy(omniNotesEnabled = it))
                                }
                                SwitchSettingRow("🇪🇹 Ethiopian Calendar", "Read & schedule Ethiopian calendar reminders", draft.ethiopianCalendarEnabled) {
                                    saveDraft(draft.copy(ethiopianCalendarEnabled = it))
                                }
                                SwitchSettingRow("📱 Device & OS Control", "Battery, brightness, volume, clipboard & app launcher", draft.deviceControlEnabled) {
                                    saveDraft(draft.copy(deviceControlEnabled = it))
                                }
                                SwitchSettingRow("🗄️ Supabase Direct Data", "Query, insert & run RPCs on your Supabase tables", draft.supabaseDirectEnabled) {
                                    saveDraft(draft.copy(supabaseDirectEnabled = it))
                                }
                                SwitchSettingRow("🌐 Web Fetch", "Read public web pages & JSON APIs", draft.webFetchEnabled) {
                                    saveDraft(draft.copy(webFetchEnabled = it))
                                }
                                SwitchSettingRow("🐍 Nexus Python Engine", "Run local Python analytics over phone data", draft.nexusPythonEnabled) {
                                    saveDraft(draft.copy(nexusPythonEnabled = it))
                                }
                                SwitchSettingRow("💬 SMS Manager", "Search, filter, read & send text messages", draft.smsEnabled) {
                                    saveDraft(draft.copy(smsEnabled = it))
                                }
                                SwitchSettingRow("📞 Phone & Call Logs", "Inspect missed/recent calls & dial contacts", draft.phoneCallsEnabled) {
                                    saveDraft(draft.copy(phoneCallsEnabled = it))
                                }
                                SwitchSettingRow("👤 Contacts", "Search & add contacts on your device", draft.contactsEnabled) {
                                    saveDraft(draft.copy(contactsEnabled = it))
                                }
                                SwitchSettingRow("🔔 Live Notifications", "Read & reply to Telegram, WhatsApp & app alerts", draft.notificationsEnabled) {
                                    saveDraft(draft.copy(notificationsEnabled = it))
                                }
                                SwitchSettingRow("📦 Installed Apps", "Discover & launch installed apps by real name", draft.appsManagerEnabled) {
                                    saveDraft(draft.copy(appsManagerEnabled = it))
                                }
                                SwitchSettingRow("🤖 Android Agent (Vision + Gestures)", "Screen vision, UI map & tap/swipe/drag/draw automation", draft.agentVisionEnabled) {
                                    saveDraft(draft.copy(agentVisionEnabled = it))
                                }
                                SwitchSettingRow("🧠 Cognitive Memory & Sessions", "Working/Semantic boot recall & rolling summaries", draft.memoryEnabled) {
                                    saveDraft(draft.copy(memoryEnabled = it))
                                }
                            }
                        }

                        item {
                            SectionCard(title = "Custom MCP Servers", subtitle = "Plug in any remote MCP endpoint") {
                                if (draft.customMcpServers.isEmpty()) {
                                    Text("No custom MCP servers added.", color = Color(0xFF64748B), fontSize = 12.sp)
                                } else {
                                    draft.customMcpServers.forEach { srv ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF080C14),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(srv.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                    Text(srv.url, color = Color(0xFF64748B), fontSize = 11.sp, maxLines = 1)
                                                }
                                                Switch(
                                                    checked = srv.enabled,
                                                    onCheckedChange = { chk ->
                                                        val updated = draft.customMcpServers.map { if (it.id == srv.id) it.copy(enabled = chk) else it }
                                                        saveDraft(draft.copy(customMcpServers = updated))
                                                    }
                                                )
                                                IconButton(onClick = {
                                                    saveDraft(draft.copy(customMcpServers = draft.customMcpServers.filterNot { it.id == srv.id }))
                                                }) {
                                                    Icon(Icons.Default.Delete, contentDescription = "Remove", tint = Color(0xFFEF4444))
                                                }
                                            }
                                        }
                                    }
                                }

                                OutlinedButton(
                                    onClick = { showAddMcpDialog = true },
                                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add Custom MCP Server", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMcpDialog) {
        AddCustomMcpDialog(
            onDismiss = { showAddMcpDialog = false },
            onAdd = { srv ->
                saveDraft(draft.copy(customMcpServers = draft.customMcpServers + srv))
                showAddMcpDialog = false
            }
        )
    }

    if (showVoiceBrowser) {
        VoiceLibraryBrowserDialog(
            config = draft,
            selectedVoice = draft.voiceName,
            onSelectVoice = { voiceId ->
                saveDraft(draft.copy(voiceName = voiceId))
                showVoiceBrowser = false
                bridge.showToast("Voice set to $voiceId")
            },
            onDismiss = { showVoiceBrowser = false }
        )
    }
}

@Composable
private fun VoiceLibraryBrowserDialog(
    config: MironConfig,
    selectedVoice: String,
    onSelectVoice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var genderFilter by remember { mutableStateOf("") }
    var voices by remember { mutableStateOf<List<GeminiVoiceSpec>>(emptyList()) }
    var nextToken by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun loadVoices(append: Boolean = false) {
        scope.launch {
            isLoading = true
            errorMsg = null
            val page = withContext(Dispatchers.IO) {
                SupabaseKeyVault.fetchPrebuiltVoices(
                    config = config,
                    search = search,
                    gender = genderFilter,
                    pageSize = 60,
                    pageToken = if (append) nextToken else ""
                )
            }
            if (page.success) {
                voices = if (append) voices + page.voices else page.voices
                nextToken = page.nextPageToken
            } else {
                errorMsg = page.message
            }
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { loadVoices(append = false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0C121D),
        title = {
            Column {
                Text("Gemini 4 Voice Library", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Search 2,000+ preset voices by name, accent, or style", color = Color(0xFF38BDF8), fontSize = 11.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("e.g. british, warm, deep", fontSize = 12.sp) },
                        singleLine = true,
                        colors = mironFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { loadVoices(append = false) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Go", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("" to "All", "female" to "Female", "male" to "Male", "neutral" to "Neutral").forEach { (g, lbl) ->
                        PillChip(lbl, genderFilter == g, Color(0xFFA855F7)) {
                            genderFilter = g
                            loadVoices(append = false)
                        }
                    }
                }

                errorMsg?.let { err ->
                    StatusBanner(false, err)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(310.dp)
                        .background(Color(0xFF070B12), RoundedCornerShape(10.dp))
                        .padding(6.dp)
                ) {
                    if (isLoading && voices.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color(0xFF38BDF8))
                        }
                    } else if (voices.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No voices matched your search.", color = Color(0xFF64748B), fontSize = 12.sp)
                        }
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(voices, key = { it.id }) { v ->
                                val sel = v.id.equals(selectedVoice, ignoreCase = true)
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (sel) Color(0xFF059669).copy(alpha = 0.22f) else Color(0xFF0E1624),
                                    border = BorderStroke(1.dp, if (sel) Color(0xFF34D399) else Color.White.copy(alpha = 0.06f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable { onSelectVoice(v.id) }
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(v.displayName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            val meta = listOf(v.gender, v.accent.ifBlank { v.languageCode }, v.pitch)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" • ")
                                            if (meta.isNotBlank()) {
                                                Text(meta, color = Color(0xFF38BDF8), fontSize = 10.sp)
                                            }
                                        }
                                        if (v.description.isNotBlank()) {
                                            Text(v.description, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            if (nextToken.isNotBlank()) {
                                item {
                                    TextButton(
                                        onClick = { if (!isLoading) loadVoices(append = true) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(if (isLoading) "Loading..." else "Load More Voices ↓", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
private fun StatusBanner(ok: Boolean, msg: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (ok) Color(0xFF064E3B).copy(alpha = 0.5f) else Color(0xFF7F1D1D).copy(alpha = 0.5f),
        border = BorderStroke(1.dp, if (ok) Color(0xFF34D399) else Color(0xFFEF4444)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = if (ok) "✅ $msg" else "⚠️ $msg",
            color = Color.White,
            fontSize = 11.sp,
            modifier = Modifier.padding(10.dp)
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0C121D),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = {
                Column {
                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                content()
            }
        )
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PillChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) accent.copy(alpha = 0.2f) else Color(0xFF080C14),
        border = BorderStroke(1.dp, if (selected) accent else Color.White.copy(alpha = 0.1f)),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) accent else Color(0xFFCBD5E1),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun AddCustomMcpDialog(
    onDismiss: () -> Unit,
    onAdd: (CustomMcpServer) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var headerName by remember { mutableStateOf("Authorization") }
    var headerVal by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0C121D),
        title = { Text("Add Remote MCP Server", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Server Label") }, singleLine = true, colors = mironFieldColors())
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("MCP HTTPS Endpoint") }, singleLine = true, colors = mironFieldColors())
                OutlinedTextField(value = headerName, onValueChange = { headerName = it }, label = { Text("Auth Header Name") }, singleLine = true, colors = mironFieldColors())
                OutlinedTextField(value = headerVal, onValueChange = { headerVal = it }, label = { Text("Auth Token / Header Value (Optional)") }, singleLine = true, colors = mironFieldColors())
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank() && url.startsWith("https://")) {
                        onAdd(
                            CustomMcpServer(
                                id = "mcp_${System.currentTimeMillis()}",
                                name = name.trim(),
                                url = url.trim(),
                                authHeaderName = headerName.trim(),
                                authHeaderValue = headerVal.trim(),
                                enabled = true
                            )
                        )
                    }
                },
                enabled = name.isNotBlank() && url.startsWith("https://"),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
            ) {
                Text("Add Server")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
private fun mironFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedBorderColor = Color(0xFF38BDF8),
    unfocusedBorderColor = Color(0xFF334155),
    focusedLabelColor = Color(0xFF38BDF8),
    unfocusedLabelColor = Color(0xFF94A3B8)
)