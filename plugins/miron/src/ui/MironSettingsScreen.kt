package com.omni.plugin.miron.ui

import android.content.Intent
import android.net.Uri
import android.Manifest
import com.omni.hub.api.NotificationDispatcher
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.omni.hub.api.AccessibilityDispatcher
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.CustomMcpServer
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MironSettingsScreen(
    bridge: HostBridge,
    config: MironConfig,
    toolRouter: OmniToolRouter,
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
    var isStandaloneWindow by remember { mutableStateOf(bridge.isStandaloneWindowEnabled()) }

    fun saveDraft(updated: MironConfig) {
        draft = updated
        MironConfigStore.save(bridge, updated)
        onConfigUpdated(updated)
    }

    Scaffold(
        containerColor = Color(0xFF090D14),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Miron Control Center", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Vault • Brain • Connectors", color = Color(0xFF38BDF8), fontSize = 11.sp)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                actions = {
                    TextButton(onClick = {
                        saveDraft(draft)
                        bridge.showToast("Settings saved")
                        onBack()
                    }) {
                        Text("Save", color = Color(0xFF34D399), fontWeight = FontWeight.Bold)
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
            // Segmented Category Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F1622))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tabs = listOf("🔐 Vault & Model", "🧠 Brain & Tools", "🔌 Connectors")
                tabs.forEachIndexed { idx, label ->
                    val selected = activeTab == idx
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.22f) else Color(0xFF161F2E),
                        border = BorderStroke(1.dp, if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.06f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { activeTab = idx }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp)
                        ) {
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
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(top = 16.dp, bottom = 36.dp)
            ) {
                when (activeTab) {
                    // TAB 0: VAULT & MODEL
                    0 -> {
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
                                    placeholder = { Text("sb_publishable_... or eyJ...") },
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
                                                    val res = withContext(Dispatchers.IO) {
                                                        SupabaseKeyVault.leaseGeminiKey(draft)
                                                    }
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
                            }
                        }

                        item {
                            SectionCard(title = "Gemini Live Model & Voice", subtitle = "Configure real-time extended thinking & voice synthesis") {
                                MironCatalog.MODELS.forEach { (id, label) ->
                                    val selected = draft.modelId == id
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.16f) else Color(0xFF090D14),
                                        border = BorderStroke(1.dp, if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.08f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { saveDraft(draft.copy(modelId = id)) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                Text(id, color = Color(0xFF64748B), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                            }
                                            if (selected) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF38BDF8))
                                            }
                                        }
                                    }
                                }

                                if (draft.modelId.contains("extended-thinking")) {
                                    Text("Extended Thinking Depth", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        MironCatalog.THINKING_LEVELS.forEach { level ->
                                            val sel = draft.thinkingLevel == level
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (sel) Color(0xFFA855F7).copy(alpha = 0.25f) else Color(0xFF090D14),
                                                border = BorderStroke(1.dp, if (sel) Color(0xFFA855F7) else Color.White.copy(alpha = 0.08f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable { saveDraft(draft.copy(thinkingLevel = level)) }
                                            ) {
                                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                                    Text(level, color = if (sel) Color(0xFFE9D5FF) else Color(0xFF94A3B8), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }
                                }

                                Text("Voice Persona", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MironCatalog.VOICES.take(4).forEach { v ->
                                        VoiceChip(v, draft.voiceName == v, Modifier.weight(1f)) {
                                            saveDraft(draft.copy(voiceName = v))
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MironCatalog.VOICES.drop(4).forEach { v ->
                                        VoiceChip(v, draft.voiceName == v, Modifier.weight(1f)) {
                                            saveDraft(draft.copy(voiceName = v))
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }

                        item {
                            SectionCard(title = "Execution & Window Mode", subtitle = "Background audio protection & Omni Hub slot behavior") {
                                SwitchSettingRow(
                                    title = "Foreground Keep-Alive",
                                    subtitle = "Keep Miron voice channel alive when screen locks",
                                    checked = draft.backgroundKeepAlive,
                                    onCheckedChange = { saveDraft(draft.copy(backgroundKeepAlive = it)) }
                                )
                                SwitchSettingRow(
                                    title = "Stark Interactive HUD & Holo-Canvas",
                                    subtitle = "Let Miron spawn draggable native cards & custom HTML visuals",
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

                    // TAB 1: BRAIN & TOOLS
                    1 -> {
                        item {
                            SectionCard(title = "System Instruction & Persona", subtitle = "Shapes Miron's tone, proactivity, and Jarvis personality") {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    MironCatalog.PERSONA_PRESETS.forEach { (pName, pPrompt) ->
                                        val sel = draft.activePresetName == pName
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (sel) Color(0xFF0EA5E9).copy(alpha = 0.22f) else Color(0xFF090D14),
                                            border = BorderStroke(1.dp, if (sel) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.08f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    saveDraft(draft.copy(activePresetName = pName, systemInstruction = pPrompt))
                                                }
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
                            SectionCard(title = "Custom Tool Calls Definition (JSON)", subtitle = "Paste Gemini functionDeclarations JSON array for custom actions") {
                                SwitchSettingRow(
                                    title = "Enable Custom Tool JSON",
                                    subtitle = "Merge these function declarations into live sessions",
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
                                    minLines = 7,
                                    maxLines = 14,
                                    isError = !isValidJson,
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    // TAB 2: CONNECTORS HUB
                    2 -> {
                        item {
                            SectionCard(
                                title = "Cloud App Hub (Composio For You)",
                                subtitle = "One-tap ChatGPT/Claude-style access to Gmail, Drive, Calendar, Notion, GitHub & more"
                            ) {
                                SwitchSettingRow(
                                    title = "Connect Composio MCP Hub",
                                    subtitle = "Uses https://connect.composio.dev/mcp",
                                    checked = draft.composioEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(composioEnabled = it)) }
                                )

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
                                    label = { Text("Composio Consumer API Key (x-consumer-api-key)") },
                                    placeholder = { Text("ck_...") },
                                    singleLine = true,
                                    visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                    colors = mironFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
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
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Sync Tools (${syncedTools.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                if (mcpSyncLogs.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color(0xFF090D14),
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            mcpSyncLogs.forEach { logLine ->
                                                Text(logLine, color = Color(0xFFE2E8F0), fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Text(
                                "APP CONNECTORS (PRIORITIZED FOR MIRON)",
                                color = Color(0xFF64748B),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                            )
                        }

                        items(MironCatalog.COMPOSIO_APPS, key = { it.id }) { app ->
                            val enabled = draft.composioAppsEnabled.contains(app.id)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0F1622),
                                border = BorderStroke(1.dp, if (enabled && draft.composioEnabled) Color(0xFF38BDF8).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.06f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF162032)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(app.badge, fontSize = 18.sp)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(app.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(app.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = enabled,
                                        onCheckedChange = { isChecked ->
                                            val next = if (isChecked) draft.composioAppsEnabled + app.id else draft.composioAppsEnabled - app.id
                                            saveDraft(draft.copy(composioAppsEnabled = next))
                                        }
                                    )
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
                                title = "✈️ Telegram MTProto (Personal Account)",
                                subtitle = if (isTgConnected) "Connected${if (draft.telegramUserLabel.isNotBlank()) " as ${draft.telegramUserLabel}" else ""}" else "Connect your real Telegram chats, channels & DMs via Edge Function"
                            ) {
                                SwitchSettingRow(
                                    title = "Enable Telegram MTProto",
                                    subtitle = if (isTgConnected) "🟢 Session active on device" else "⚪ Not logged in yet",
                                    checked = draft.telegramEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(telegramEnabled = it)) }
                                )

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
                                    label = { Text("Edge Function URL (Optional — auto-uses Vault URL)") },
                                    placeholder = { Text("https://.../functions/v1/telegram-mtproto") },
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
                                                                org.json.JSONObject()
                                                                    .put("action", "send_code")
                                                                    .put("phone", draft.telegramPhone.trim())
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
                                                                    org.json.JSONObject()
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
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Password,
                                                    autoCorrect = false
                                                ),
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
                                                                org.json.JSONObject()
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
                                                            TelegramMtprotoClient.invoke(bridge, draft, org.json.JSONObject().put("action", "get_me"))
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

                                tgStatusMsg?.let { (ok, msg) ->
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
                            }
                        }
item {
                            SectionCard(title = "Omni Hub & Direct Connectors", subtitle = "Built-in phone & database superpowers") {
                                SwitchSettingRow(
                                    title = "📝 Omni Notes",
                                    subtitle = "Search & create notes in your Omni Notes vault",
                                    checked = draft.omniNotesEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(omniNotesEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🇪🇹 Ethiopian Calendar",
                                    subtitle = "Read & schedule Ethiopian calendar reminders",
                                    checked = draft.ethiopianCalendarEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(ethiopianCalendarEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "📱 Device & OS Control",
                                    subtitle = "Battery, brightness, volume, clipboard & app launcher",
                                    checked = draft.deviceControlEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(deviceControlEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🗄️ Supabase Direct Data",
                                    subtitle = "Query, insert & run RPCs on your Supabase tables",
                                    checked = draft.supabaseDirectEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(supabaseDirectEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🌐 Web Fetch",
                                    subtitle = "Read public web pages & JSON APIs",
                                    checked = draft.webFetchEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(webFetchEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🐍 Nexus Python Engine",
                                    subtitle = "Run local Python scripts via Nexus microkernel",
                                    checked = draft.nexusPythonEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(nexusPythonEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "💬 SMS Manager",
                                    subtitle = "Search, filter, read & send text messages",
                                    checked = draft.smsEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(smsEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "📞 Phone & Call Logs",
                                    subtitle = "Inspect missed/recent calls & dial contacts",
                                    checked = draft.phoneCallsEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(phoneCallsEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "👤 Contacts",
                                    subtitle = "Search & add contacts on your device",
                                    checked = draft.contactsEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(contactsEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🔔 Live Notifications",
                                    subtitle = "Read & reply to Telegram, WhatsApp & app alerts",
                                    checked = draft.notificationsEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(notificationsEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "📦 Installed Apps",
                                    subtitle = "Discover & launch installed apps by real name",
                                    checked = draft.appsManagerEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(appsManagerEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🤖 Android Agent (Vision + Gestures)",
                                    subtitle = "Screen vision, UI map & tap/swipe/drag/draw automation",
                                    checked = draft.agentVisionEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(agentVisionEnabled = it)) }
                                )
                                SwitchSettingRow(
                                    title = "🧠 Cognitive Memory & Sessions",
                                    subtitle = "Working/Semantic boot recall, Shortcuts catalog & rolling summaries",
                                    checked = draft.memoryEnabled,
                                    onCheckedChange = { saveDraft(draft.copy(memoryEnabled = it)) }
                                )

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
                                        Text("🛡️ Grant Phone Perms", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            NotificationDispatcher.openNotificationListenerSettings(context)
                                        },
                                        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            if (NotificationDispatcher.isServiceActive(context)) "🔔 Notif Active ✅" else "🔔 Enable Notifs",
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
                                        if (AccessibilityDispatcher.isServiceActive(context)) "♿ Accessibility Agent Active ✅" else "♿ Enable Accessibility Service (For Taps & Swipes)",
                                        color = Color(0xFF34D399),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        item {
                            SectionCard(title = "Custom MCP Servers", subtitle = "Plug in any remote MCP endpoint (Pipedream, Cloudflare, self-hosted)") {
                                if (draft.customMcpServers.isEmpty()) {
                                    Text("No custom MCP servers added.", color = Color(0xFF64748B), fontSize = 12.sp)
                                } else {
                                    draft.customMcpServers.forEach { srv ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF090D14),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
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
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0F1622),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = {
                Column {
                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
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
private fun VoiceChip(
    name: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) Color(0xFF34D399).copy(alpha = 0.2f) else Color(0xFF090D14),
        border = BorderStroke(1.dp, if (selected) Color(0xFF34D399) else Color.White.copy(alpha = 0.08f)),
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
            Text(name, color = if (selected) Color(0xFF34D399) else Color(0xFFCBD5E1), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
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
        containerColor = Color(0xFF0F1622),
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