package com.omni.plugin.miron

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.plugin.miron.services.ScreenCaptureEngine
import com.omni.plugin.miron.services.MironMemoryManager
import com.omni.plugin.miron.ui.MironBrainScreen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.plugin.miron.engine.MironLiveEngine
import com.omni.plugin.miron.model.FeedItemType
import com.omni.plugin.miron.model.LiveFeedItem
import com.omni.plugin.miron.model.MironConfig
import com.omni.plugin.miron.model.MironSessionState
import com.omni.plugin.miron.services.OmniToolRouter
import com.omni.plugin.miron.services.MironLogBuffer
import com.omni.plugin.miron.model.HudCardItem
import com.omni.plugin.miron.ui.MironHudWorkspace
import com.omni.plugin.miron.storage.MironConfigStore
import com.omni.plugin.miron.ui.MironOrbCanvas
import com.omni.plugin.miron.ui.MironSettingsScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MironPlugin : PluginEntry() {

    private val pluginScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var liveEngine: MironLiveEngine? = null
    private var activeBridge: HostBridge? = null

    private val sessionState = mutableStateOf(MironSessionState.IDLE)
    private val statusSubtitle = mutableStateOf("Tap orb to initialize live link")
    private val micAmp = mutableFloatStateOf(0f)
    private val speakerAmp = mutableFloatStateOf(0f)
    private val isMuted = mutableStateOf(false)
    private val feedItems = mutableStateListOf<LiveFeedItem>()
    private val hudCards = mutableStateListOf<HudCardItem>()
    private val isHudMode = mutableStateOf(false)
    private val isFreeDragMode = mutableStateOf(false)
    private val isScreenStreaming = mutableStateOf(false)
    private var screenCaptureEngine: ScreenCaptureEngine? = null
    private var memoryManager: MironMemoryManager? = null

    companion object {
        private const val FLOATING_ORB_TAG = "miron_floating_orb"
    }

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        activeBridge = bridge
        val initialConfig = MironConfigStore.load(bridge)
        val memMgr = memoryManager ?: MironMemoryManager(bridge).also {
            memoryManager = it
        }
        val captureEngine = screenCaptureEngine ?: ScreenCaptureEngine(context.applicationContext, bridge).also {
            screenCaptureEngine = it
        }
        val router = OmniToolRouter(
            context = context,
            bridge = bridge,
            memoryManager = memMgr,
            screenCaptureEngine = captureEngine,
            onEndSessionRequested = {
                liveEngine?.stopSession()
                bridge.showToast("Miron disconnected")
            },
            onToggleScreenStream = { enable ->
                if (enable) {
                    liveEngine?.startScreenStream(captureEngine) { active -> isScreenStreaming.value = active }
                } else {
                    liveEngine?.stopScreenStream(captureEngine) { active -> isScreenStreaming.value = active }
                }
            },
            onPushVideoFrame = { jpeg ->
                liveEngine?.sendVideoFrame(jpeg)
            },
            onSpawnHudCards = { cards ->
                cards.forEach { card ->
                    val offsetStep = (hudCards.size % 5) * 28f
                    hudCards.add(card.copy(offsetX = 24f + offsetStep, offsetY = 24f + offsetStep))
                }
                if (cards.isNotEmpty()) {
                    isHudMode.value = true
                    bridge.vibrate(25L)
                }
            },
            onClearHud = {
                hudCards.clear()
            }
        )

        if (liveEngine == null) {
            liveEngine = MironLiveEngine(
                context = context,
                bridge = bridge,
                scope = pluginScope,
                toolRouter = router,
                memoryManager = memMgr,
                onStateChanged = { st, msg ->
                    sessionState.value = st
                    statusSubtitle.value = msg
                },
                onAmplitudeChanged = { m, s ->
                    micAmp.floatValue = m
                    speakerAmp.floatValue = s
                },
                onFeedEvent = { item ->
                    feedItems.add(0, item)
                    if (feedItems.size > 120) {
                        feedItems.removeAt(feedItems.lastIndex)
                    }
                }
            )
        }

        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF090D14),
                        surface = Color(0xFF0F1622),
                        primary = Color(0xFF38BDF8)
                    )
                ) {
                    MironApp(context, bridge, initialConfig, router, memMgr)
                }
            }
        }
    }

    override fun onStop(context: Context) {
        liveEngine?.stopSession()
        screenCaptureEngine?.stop()
        activeBridge?.dismissOverlay(FLOATING_ORB_TAG)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun MironApp(
        context: Context,
        bridge: HostBridge,
        initialConfig: MironConfig,
        router: OmniToolRouter,
        memMgr: MironMemoryManager
    ) {
        var config by remember { mutableStateOf(initialConfig) }
        var showSettings by remember { mutableStateOf(false) }
        var showBrainVault by remember { mutableStateOf(false) }
        var showLogsDialog by remember { mutableStateOf(false) }
        var showThoughts by remember { mutableStateOf(true) }
        var textInput by remember { mutableStateOf("") }
        val feedListState = rememberLazyListState()

        val curState by sessionState
        val curStatus by statusSubtitle
        val curMic by micAmp
        val curSpk by speakerAmp
        val muted by isMuted
        val hudMode by isHudMode
        val freeDrag by isFreeDragMode
        val screenStreaming by isScreenStreaming

        DisposableEffect(showSettings, showBrainVault) {
            bridge.setOnBackPressedHandler {
                when {
                    showSettings -> { showSettings = false; true }
                    showBrainVault -> { showBrainVault = false; true }
                    else -> false
                }
            }
            onDispose {
                bridge.setOnBackPressedHandler(null)
            }
        }

        fun toggleLiveLink() {
            if (curState == MironSessionState.IDLE || curState == MironSessionState.ERROR) {
                if (config.supabaseUrl.isBlank() && config.fallbackGeminiKey.isBlank()) {
                    bridge.showToast("Configure Supabase Vault or Gemini Key first")
                    showSettings = true
                    return
                }
                if (!bridge.hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    bridge.requestPermission(Manifest.permission.RECORD_AUDIO) { granted ->
                        if (granted) {
                            bridge.vibrate(35L)
                            liveEngine?.startSession(config)
                        } else {
                            bridge.showToast("Microphone permission required for live voice")
                        }
                    }
                } else {
                    bridge.vibrate(35L)
                    liveEngine?.startSession(config)
                }
            } else {
                bridge.vibrate(25L)
                liveEngine?.stopSession()
            }
        }

        if (showSettings) {
            MironSettingsScreen(
                bridge = bridge,
                config = config,
                toolRouter = router,
                onConfigUpdated = { config = it },
                onBack = { showSettings = false }
            )
            return
        }
        if (showBrainVault) {
            MironBrainScreen(
                config = config,
                memoryManager = memMgr,
                onBack = { showBrainVault = false }
            )
            return
        }

        val isConnected = curState != MironSessionState.IDLE && curState != MironSessionState.ERROR
        val visibleFeed = remember(feedItems.size, showThoughts) {
            if (showThoughts) feedItems.toList()
            else feedItems.filter { it.type != FeedItemType.THOUGHT }
        }

        Scaffold(
            containerColor = Color(0xFF090D14),
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (curState) {
                                            MironSessionState.SPEAKING -> Color(0xFF34D399)
                                            MironSessionState.THINKING -> Color(0xFFA855F7)
                                            MironSessionState.LISTENING -> Color(0xFF22D3EE)
                                            MironSessionState.CONNECTING, MironSessionState.LEASING_KEY -> Color(0xFFF59E0B)
                                            MironSessionState.ERROR -> Color(0xFFEF4444)
                                            MironSessionState.IDLE -> Color(0xFF475569)
                                        }
                                    )
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("MIRON", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, letterSpacing = 2.sp)
                                Text(
                                    if (config.modelId.contains("extended-thinking")) "3.8 Live • Extended Thinking" else "3.8 Live",
                                    color = Color(0xFF64748B),
                                    fontSize = 10.sp
                                )
                            }
                        }
                    },
                    actions = {
                        // Floating Mini-Orb button
                        TextButton(onClick = {
                            mountFloatingOrb(context, bridge) { toggleLiveLink() }
                        }) {
                            Text("🫧 Float", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { isHudMode.value = !hudMode }) {
                            Text(
                                text = if (hudMode) "💬 Feed" else "💠 HUD(${hudCards.size})",
                                color = if (hudMode || hudCards.isNotEmpty()) Color(0xFF34D399) else Color(0xFF94A3B8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(onClick = { showLogsDialog = true }) {
                            Text("📋", fontSize = 16.sp)
                        }
                        IconButton(onClick = { showBrainVault = true }) {
                            Text("🧠", fontSize = 16.sp)
                        }

                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFFE2E8F0))
                        }

                        IconButton(onClick = { bridge.close() }) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF94A3B8))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF090D14))
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF090D14), Color(0xFF0D1522), Color(0xFF090D14))
                        )
                    )
            ) {
                if (hudMode) {
                    // Compact Live Orb Control Bar above Stark HUD Workspace
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0B111B))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MironOrbCanvas(
                            state = curState,
                            micAmplitude = curMic,
                            speakerAmplitude = curSpk,
                            isMuted = muted,
                            size = 44.dp,
                            onTap = { toggleLiveLink() }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(curStatus, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text("Drag cards by header • Tap ⤢ to expand", color = Color(0xFF64748B), fontSize = 10.sp)
                        }
                        if (curState == MironSessionState.SPEAKING) {
                            TextButton(onClick = { liveEngine?.interruptSpeech() }) {
                                Text("✋", fontSize = 14.sp)
                            }
                        }
                        if (isConnected) {
                            TextButton(onClick = {
                                isMuted.value = liveEngine?.toggleMute() ?: false
                            }) {
                                Text(if (muted) "🔇" else "🎙️", fontSize = 14.sp)
                            }
                        }
                        TextButton(onClick = {
                            val nextSpk = !config.useLoudspeaker
                            val updated = config.copy(useLoudspeaker = nextSpk)
                            config = updated
                            MironConfigStore.save(bridge, updated)
                            liveEngine?.setLoudspeaker(nextSpk)
                        }) {
                            Text(if (config.useLoudspeaker) "🔊" else "📞", fontSize = 14.sp)
                        }
                        if (isConnected) {
                            TextButton(onClick = {
                                val eng = screenCaptureEngine ?: return@TextButton
                                if (screenStreaming) {
                                    liveEngine?.stopScreenStream(eng) { isScreenStreaming.value = it }
                                } else {
                                    liveEngine?.startScreenStream(eng) { isScreenStreaming.value = it }
                                }
                            }) {
                                Text(if (screenStreaming) "👁️🔴" else "👁️", fontSize = 14.sp)
                            }
                        }
                    }

                    MironHudWorkspace(
                        bridge = bridge,
                        cards = hudCards,
                        isFreeDragMode = freeDrag,
                        onToggleFreeDrag = { isFreeDragMode.value = !freeDrag },
                        onMoveCard = { id, dx, dy, maxW, maxH ->
                            val idx = hudCards.indexOfFirst { it.id == id }
                            if (idx >= 0) {
                                val c = hudCards[idx]
                                hudCards[idx] = c.copy(
                                    offsetX = (c.offsetX + dx).coerceIn(0f, (maxW - 220f).coerceAtLeast(0f)),
                                    offsetY = (c.offsetY + dy).coerceIn(0f, (maxH - 140f).coerceAtLeast(0f))
                                )
                            }
                        },
                        onBringToFront = { id ->
                            val idx = hudCards.indexOfFirst { it.id == id }
                            if (idx >= 0) {
                                hudCards[idx] = hudCards[idx].copy(zOrder = System.currentTimeMillis())
                            }
                        },
                        onToggleExpand = { id ->
                            val idx = hudCards.indexOfFirst { it.id == id }
                            if (idx >= 0) {
                                hudCards[idx] = hudCards[idx].copy(
                                    isExpanded = !hudCards[idx].isExpanded,
                                    zOrder = System.currentTimeMillis()
                                )
                            }
                        },
                        onDismissCard = { id -> hudCards.removeAll { it.id == id } },
                        onClearAll = { hudCards.clear() },
                        onInteract = { evt ->
                            MironLogBuffer.log(bridge, "HUD_EVT", "${evt.cardTitle} -> ${evt.actionId}: ${evt.payloadJson}")
                            if (isConnected) {
                                liveEngine?.sendTextMessage("[HUD Interaction on '${evt.cardTitle}'] action=${evt.actionId} data=${evt.payloadJson}")
                            } else {
                                bridge.showToast("${evt.actionId} triggered")
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                } else {
                    // Hero Jarvis Orb Stage
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        MironOrbCanvas(
                            state = curState,
                            micAmplitude = curMic,
                            speakerAmplitude = curSpk,
                            isMuted = muted,
                            size = 188.dp,
                            onTap = { toggleLiveLink() }
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = curStatus,
                            color = Color(0xFFE2E8F0),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(Modifier.height(10.dp))

                        // Action Pills
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { toggleLiveLink() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isConnected) Color(0xFFDC2626) else Color(0xFF0284C7)
                                ),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (isConnected) "End Link" else "Connect Live",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }

                            if (isConnected) {
                                OutlinedButton(
                                    onClick = {
                                        val nextMute = liveEngine?.toggleMute() ?: false
                                        isMuted.value = nextMute
                                        bridge.vibrate(20L)
                                    },
                                    border = BorderStroke(1.dp, if (muted) Color(0xFFF59E0B) else Color(0xFF334155)),
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = if (muted) "🔇 Muted" else "🎙️ Live",
                                        color = if (muted) Color(0xFFF59E0B) else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (curState == MironSessionState.SPEAKING) {
                                OutlinedButton(
                                    onClick = { liveEngine?.interruptSpeech() },
                                    border = BorderStroke(1.dp, Color(0xFFEF4444)),
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text("✋ Stop", color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (isConnected) {
                                OutlinedButton(
                                    onClick = {
                                        val eng = screenCaptureEngine ?: return@OutlinedButton
                                        if (screenStreaming) {
                                            liveEngine?.stopScreenStream(eng) { isScreenStreaming.value = it }
                                        } else {
                                            liveEngine?.startScreenStream(eng) { isScreenStreaming.value = it }
                                        }
                                    },
                                    border = BorderStroke(1.dp, if (screenStreaming) Color(0xFF34D399) else Color(0xFF334155)),
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = if (screenStreaming) "👁️ Live" else "👁️ Screen",
                                        color = if (screenStreaming) Color(0xFF34D399) else Color(0xFFCBD5E1),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val nextSpk = !config.useLoudspeaker
                                    val updated = config.copy(useLoudspeaker = nextSpk)
                                    config = updated
                                    MironConfigStore.save(bridge, updated)
                                    liveEngine?.setLoudspeaker(nextSpk)
                                    bridge.vibrate(15L)
                                },
                                border = BorderStroke(1.dp, if (config.useLoudspeaker) Color(0xFF38BDF8) else Color(0xFF334155)),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (config.useLoudspeaker) "🔊 Speaker" else "📞 Earpiece",
                                    color = if (config.useLoudspeaker) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (showThoughts) Color(0xFFA855F7).copy(alpha = 0.2f) else Color(0xFF161F2E),
                                border = BorderStroke(1.dp, if (showThoughts) Color(0xFFA855F7) else Color(0xFF334155)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable { showThoughts = !showThoughts }
                            ) {
                                Text(
                                    text = "🧠",
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    // Active Connector Status Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val activeCount = listOf(
                            config.omniNotesEnabled,
                            config.ethiopianCalendarEnabled,
                            config.deviceControlEnabled,
                            config.webFetchEnabled,
                            config.supabaseDirectEnabled,
                            config.composioEnabled,
                            config.starkHudEnabled
                        ).count { it } + config.customMcpServers.count { it.enabled }

                        Text(
                            text = "LIVE TELEMETRY & TRANSCRIPT",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (feedItems.isNotEmpty()) {
                                Text(
                                    text = "🗑️ Clear",
                                    color = Color(0xFFF87171),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        feedItems.clear()
                                        bridge.showToast("Chat cleared")
                                    }
                                )
                            }
                            Text(
                                text = "$activeCount Connectors Armed",
                                color = Color(0xFF38BDF8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { showSettings = true }
                            )
                        }
                    }

                    // Live Feed (Transcripts, Thoughts, Tool Calls)
                    LazyColumn(
                        state = feedListState,
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        if (visibleFeed.isEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFF0F1622).copy(alpha = 0.7f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Ready when you are.", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            "Tap the orb to start a live voice session, or switch to 💠 HUD to explore Miron's draggable Tony Stark workspace.",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                            }
                        } else {
                            items(visibleFeed, key = { it.id }) { item ->
                                FeedCard(item) { url ->
                                    when (url) {
                                        "omni://notification_settings" -> com.omni.hub.api.NotificationDispatcher.openNotificationListenerSettings(context)
                                        "omni://accessibility_settings" -> AccessibilityDispatcher.openAccessibilitySettings(context)
                                        else -> runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Silent Text Input Fallback Bar
                Surface(
                    color = Color(0xFF0F1622),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = textInput,
                            onValueChange = { textInput = it },
                            placeholder = {
                                Text(
                                    if (isConnected) "Type silently to Miron..." else "Connect live link to send messages...",
                                    color = Color(0xFF64748B),
                                    fontSize = 13.sp
                                )
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF38BDF8),
                                unfocusedBorderColor = Color(0xFF1E293B)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                if (isConnected && textInput.isNotBlank()) {
                                    liveEngine?.sendTextMessage(textInput)
                                    textInput = ""
                                } else if (!isConnected) {
                                    bridge.showToast("Tap Connect Live first")
                                }
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (isConnected && textInput.isNotBlank()) Color(0xFF0284C7) else Color(0xFF1E293B))
                        ) {
                            Icon(Icons.Default.Send, contentDescription = "Send", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        if (showLogsDialog) {
            var logLines by remember { mutableStateOf(MironLogBuffer.snapshot()) }
            AlertDialog(
                onDismissRequest = { showLogsDialog = false },
                containerColor = Color(0xFF0F1622),
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Miron Live Logs", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Row {
                            TextButton(onClick = {
                                MironLogBuffer.clear()
                                logLines = emptyList()
                            }) { Text("Clear", color = Color(0xFFEF4444), fontSize = 12.sp) }
                            TextButton(onClick = {
                                bridge.copyToClipboard(MironLogBuffer.asText())
                            }) { Text("Copy", color = Color(0xFF34D399), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                },
                text = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .background(Color(0xFF090D14), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        if (logLines.isEmpty()) {
                            Text("No logs yet. Connect or sync tools first.", color = Color(0xFF64748B), fontSize = 12.sp)
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                items(logLines) { line ->
                                    Text(line, color = Color(0xFFCBD5E1), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { showLogsDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B))
                    ) { Text("Close") }
                }
            )
        }
    }

    @Composable
    private fun FeedCard(item: LiveFeedItem, onOpenUrl: (String) -> Unit) {
        val (bgColor, borderColor, badgeColor) = when (item.type) {
            FeedItemType.USER -> Triple(Color(0xFF0F2942), Color(0xFF38BDF8).copy(alpha = 0.4f), Color(0xFF38BDF8))
            FeedItemType.MIRON -> Triple(Color(0xFF0D2824), Color(0xFF34D399).copy(alpha = 0.45f), Color(0xFF34D399))
            FeedItemType.THOUGHT -> Triple(Color(0xFF1E132E), Color(0xFFA855F7).copy(alpha = 0.45f), Color(0xFFD8B4FE))
            FeedItemType.TOOL_CALL -> Triple(Color(0xFF1E1B12), Color(0xFFF59E0B).copy(alpha = 0.4f), Color(0xFFFBBF24))
            FeedItemType.TOOL_RESULT -> Triple(Color(0xFF111927), Color(0xFF38BDF8).copy(alpha = 0.25f), Color(0xFF93C5FD))
            FeedItemType.SYSTEM -> Triple(Color(0xFF0F1622), Color.White.copy(alpha = 0.08f), Color(0xFF94A3B8))
            FeedItemType.ERROR -> Triple(Color(0xFF2B1215), Color(0xFFEF4444).copy(alpha = 0.55f), Color(0xFFF87171))
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = bgColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.title.uppercase(),
                    color = badgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = item.body,
                    color = Color(0xFFF1F5F9),
                    fontSize = 12.sp,
                    fontFamily = if (item.type == FeedItemType.TOOL_CALL || item.type == FeedItemType.TOOL_RESULT) FontFamily.Monospace else FontFamily.Default,
                    lineHeight = 17.sp
                )
                if (!item.actionUrl.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { onOpenUrl(item.actionUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(item.actionLabel ?: "Connect App", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    private fun mountFloatingOrb(context: Context, bridge: HostBridge, onToggle: () -> Unit) {
        if (!bridge.canDrawOverlays()) {
            bridge.showToast("Enable 'Display over other apps' to float Miron")
            bridge.requestOverlayPermission()
            return
        }
        val appCtx = context.applicationContext
        val density = appCtx.resources.displayMetrics.density
        val screenWidth = appCtx.resources.displayMetrics.widthPixels
        fun dp(v: Float) = (v * density).toInt()

        var posX = dp(24f)
        var posY = dp(180f)
        var keyboardExpanded = false

        fun renderOverlayWindow() {
            val container = LinearLayout(appCtx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                background = GradientDrawable().apply {
                    setColor(AndroidColor.parseColor("#F20F1622"))
                    cornerRadius = dp(22f).toFloat()
                    setStroke(dp(1.5f), AndroidColor.parseColor("#38BDF8"))
                }
                elevation = dp(14f).toFloat()
            }

            val topRow = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val orbDot = TextView(appCtx).apply {
                text = "🌀"
                textSize = 18f
                setPadding(0, 0, dp(8f), 0)
            }
            val label = TextView(appCtx).apply {
                text = "Miron"
                textSize = 13f
                setTextColor(AndroidColor.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, 0, dp(10f), 0)
            }
            val kbBtn = TextView(appCtx).apply {
                text = "⌨️"
                textSize = 16f
                setPadding(dp(6f), dp(2f), dp(10f), dp(2f))
                setOnClickListener {
                    keyboardExpanded = !keyboardExpanded
                    renderOverlayWindow()
                }
            }
            val close = TextView(appCtx).apply {
                text = "✕"
                textSize = 14f
                setTextColor(AndroidColor.parseColor("#94A3B8"))
                setPadding(dp(4f), dp(2f), dp(2f), dp(2f))
                setOnClickListener { bridge.dismissOverlay(FLOATING_ORB_TAG) }
            }

            topRow.addView(orbDot)
            topRow.addView(label)
            topRow.addView(kbBtn)
            topRow.addView(close)
            container.addView(topRow)

            var downX = 0f
            var downY = 0f
            var startX = 0
            var startY = 0
            var moved = false

            val dragHandler = View.OnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = posX
                        startY = posY
                        downX = event.rawX
                        downY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downX).toInt()
                        val dy = (event.rawY - downY).toInt()
                        if (kotlin.math.abs(dx) > dp(4f) || kotlin.math.abs(dy) > dp(4f)) moved = true
                        posX = (startX + dx).coerceIn(0, (screenWidth - dp(120f)).coerceAtLeast(0))
                        posY = (startY + dy).coerceAtLeast(0)
                        bridge.updateOverlay(FLOATING_ORB_TAG, posX, posY)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            onToggle()
                        }
                        true
                    }
                    else -> false
                }
            }
            orbDot.setOnTouchListener(dragHandler)
            label.setOnTouchListener(dragHandler)

            if (keyboardExpanded) {
                val inputRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8f), 0, dp(2f))
                }

                val editText = EditText(appCtx).apply {
                    hint = "Message Miron..."
                    setHintTextColor(AndroidColor.parseColor("#64748B"))
                    setTextColor(AndroidColor.WHITE)
                    textSize = 13f
                    maxLines = 2
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    imeOptions = EditorInfo.IME_ACTION_SEND
                    background = GradientDrawable().apply {
                        setColor(AndroidColor.parseColor("#090D14"))
                        cornerRadius = dp(10f).toFloat()
                        setStroke(dp(1f), AndroidColor.parseColor("#334155"))
                    }
                    setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                    layoutParams = LinearLayout.LayoutParams(dp(200f), ViewGroup.LayoutParams.WRAP_CONTENT)
                }

                fun submitText() {
                    val txt = editText.text?.toString()?.trim().orEmpty()
                    if (txt.isEmpty()) return
                    val state = sessionState.value
                    if (state != MironSessionState.IDLE && state != MironSessionState.ERROR) {
                        liveEngine?.sendTextMessage(txt)
                    } else {
                        bridge.showToast("Tap orb to connect Miron first")
                    }
                    keyboardExpanded = false
                    renderOverlayWindow()
                }

                editText.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEND) {
                        submitText()
                        true
                    } else false
                }

                val sendBtn = TextView(appCtx).apply {
                    text = "➤"
                    textSize = 16f
                    setTextColor(AndroidColor.WHITE)
                    background = GradientDrawable().apply {
                        setColor(AndroidColor.parseColor("#0284C7"))
                        cornerRadius = dp(10f).toFloat()
                    }
                    setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(6f), 0, 0, 0) }
                    setOnClickListener { submitText() }
                }

                inputRow.addView(editText)
                inputRow.addView(sendBtn)
                container.addView(inputRow)

                editText.post {
                    editText.requestFocus()
                    val imm = appCtx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
                }
            }

            bridge.showOverlay(
                tag = FLOATING_ORB_TAG,
                view = container,
                width = ViewGroup.LayoutParams.WRAP_CONTENT,
                height = ViewGroup.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.TOP or Gravity.START,
                x = posX,
                y = posY,
                focusable = keyboardExpanded,
                touchable = true
            )
        }

        renderOverlayWindow()
        bridge.showToast("🫧 Floated! Tap ⌨️ to type from anywhere")
    }
}