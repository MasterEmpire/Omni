package com.omni.plugin.miron.ui

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.HudCardItem
import com.omni.plugin.miron.model.HudInteractionEvent
import kotlin.math.roundToInt

@Composable
fun MironHudWorkspace(
    bridge: HostBridge,
    cards: List<HudCardItem>,
    isFreeDragMode: Boolean,
    onToggleFreeDrag: () -> Unit,
    onMoveCard: (id: String, dx: Float, dy: Float, maxW: Float, maxH: Float) -> Unit,
    onBringToFront: (id: String) -> Unit,
    onToggleExpand: (id: String) -> Unit,
    onDismissCard: (id: String) -> Unit,
    onClearAll: () -> Unit,
    onInteract: (HudInteractionEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    var workspaceSize by remember { mutableStateOf(IntSize.Zero) }
    val expandedCard = remember(cards.toList()) { cards.firstOrNull { it.isExpanded } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { workspaceSize = it }
            .background(Color(0xFF060B12))
    ) {
        // Stark Tactical Blueprint Grid
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 34.dp.toPx()
            val gridColor = Color(0xFF38BDF8).copy(alpha = 0.07f)
            var x = 0f
            while (x < size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                x += step
            }
            var y = 0f
            while (y < size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += step
            }
        }

        if (cards.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF0B1320).copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.3f)),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text("💠 HOLO-CANVAS WORKSPACE", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 1.2.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Every tool response spawns a bespoke Tony Stark Holo-Canvas here—full screen for single visuals, or split/bento layout for connected multi-panel dashboards.",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        } else if (expandedCard != null) {
            // Fullscreen Focus View for any single card or expanded panel
            HoloPanelFrame(
                bridge = bridge,
                card = expandedCard,
                allCards = cards,
                isFullscreen = true,
                isDraggable = false,
                onDrag = { _, _ -> },
                onBringToFront = { onBringToFront(expandedCard.id) },
                onToggleExpand = { onToggleExpand(expandedCard.id) },
                onDismiss = { onDismissCard(expandedCard.id) },
                onInteract = onInteract,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp)
            )
        } else if (cards.size == 1 && !isFreeDragMode) {
            // Single Visual -> Auto Full Screen
            val single = cards[0]
            HoloPanelFrame(
                bridge = bridge,
                card = single,
                allCards = cards,
                isFullscreen = true,
                isDraggable = false,
                onDrag = { _, _ -> },
                onBringToFront = { onBringToFront(single.id) },
                onToggleExpand = { onToggleExpand(single.id) },
                onDismiss = { onDismissCard(single.id) },
                onInteract = onInteract,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp)
            )
        } else if (!isFreeDragMode) {
            // Multi-Panel Space-Efficient Adaptive Split / Bento Layout
            val scroll = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 46.dp)
                    .then(if (cards.size > 2) Modifier.verticalScroll(scroll) else Modifier),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (cards.size == 2) {
                    cards.forEachIndexed { idx, card ->
                        HoloPanelFrame(
                            bridge = bridge,
                            card = card,
                            allCards = cards,
                            isFullscreen = false,
                            isDraggable = false,
                            onDrag = { _, _ -> },
                            onBringToFront = { onBringToFront(card.id) },
                            onToggleExpand = { onToggleExpand(card.id) },
                            onDismiss = { onDismissCard(card.id) },
                            onInteract = onInteract,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                        if (idx == 0 && (card.connectsTo.isNotEmpty() || card.connectionLabel.isNotBlank())) {
                            ConnectionConnectorBar(card, cards)
                        }
                    }
                } else {
                    val rows = cards.chunked(2)
                    rows.forEach { rowCards ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(255.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowCards.forEach { card ->
                                HoloPanelFrame(
                                    bridge = bridge,
                                    card = card,
                                    allCards = cards,
                                    isFullscreen = false,
                                    isDraggable = false,
                                    onDrag = { _, _ -> },
                                    onBringToFront = { onBringToFront(card.id) },
                                    onToggleExpand = { onToggleExpand(card.id) },
                                    onDismiss = { onDismissCard(card.id) },
                                    onInteract = onInteract,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Free Drag Tony Stark Desk Mode
            val maxW = workspaceSize.width.toFloat().coerceAtLeast(360f)
            val maxH = workspaceSize.height.toFloat().coerceAtLeast(360f)
            val sortedCards = remember(cards.toList()) { cards.sortedBy { it.zOrder } }
            sortedCards.forEach { card ->
                HoloPanelFrame(
                    bridge = bridge,
                    card = card,
                    allCards = cards,
                    isFullscreen = false,
                    isDraggable = true,
                    onDrag = { dx, dy -> onMoveCard(card.id, dx, dy, maxW, maxH) },
                    onBringToFront = { onBringToFront(card.id) },
                    onToggleExpand = { onToggleExpand(card.id) },
                    onDismiss = { onDismissCard(card.id) },
                    onInteract = onInteract,
                    modifier = Modifier
                        .offset { IntOffset(card.offsetX.roundToInt(), card.offsetY.roundToInt()) }
                        .widthIn(min = 270.dp, max = 340.dp)
                        .height(290.dp)
                        .zIndex(card.zOrder.toFloat())
                )
            }
        }

        // Bottom HUD Controls (Layout Mode + Clear)
        if (cards.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .zIndex(Float.MAX_VALUE),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xDD0F1622),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onToggleFreeDrag() }
                ) {
                    Text(
                        text = if (isFreeDragMode) "✋ Drag Mode" else "📐 Smart Fit",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xDD0F1622),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onClearAll() }
                ) {
                    Text(
                        "Clear (${cards.size})",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionConnectorBar(source: HudCardItem, allCards: List<HudCardItem>) {
    val targetNames = source.connectsTo.mapNotNull { tid ->
        allCards.find { it.id == tid || it.title.equals(tid, ignoreCase = true) }?.title ?: tid
    }
    val label = buildString {
        append("🔗 ")
        if (source.connectionLabel.isNotBlank()) {
            append(source.connectionLabel)
        } else {
            append("Connected")
        }
        if (targetNames.isNotEmpty()) {
            append(" → ").append(targetNames.joinToString(", "))
        }
    }
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0EA5E9).copy(alpha = 0.14f),
            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.4f))
        ) {
            Text(
                text = label,
                color = Color(0xFF38BDF8),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun HoloPanelFrame(
    bridge: HostBridge,
    card: HudCardItem,
    allCards: List<HudCardItem>,
    isFullscreen: Boolean,
    isDraggable: Boolean,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onBringToFront: () -> Unit,
    onToggleExpand: () -> Unit,
    onDismiss: () -> Unit,
    onInteract: (HudInteractionEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = resolveHudAccent(card.accentColor)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xF2080E18),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.72f)),
        shadowElevation = 12.dp,
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(accent.copy(alpha = 0.15f))
                    .then(
                        if (isDraggable) {
                            Modifier.pointerInput(card.id) {
                                detectDragGestures(
                                    onDragStart = { onBringToFront() },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        onDrag(dragAmount.x, dragAmount.y)
                                    }
                                )
                            }
                        } else Modifier
                    )
                    .clickable { onBringToFront() }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(7.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = card.title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                    val sub = buildString {
                        if (card.subtitle.isNotBlank()) append(card.subtitle)
                        if (card.connectsTo.isNotEmpty()) {
                            if (isNotEmpty()) append(" • ")
                            val targets = card.connectsTo.map { t -> allCards.find { it.id == t }?.title ?: t }
                            append("🔗 ${targets.joinToString(", ")}")
                        }
                    }
                    if (sub.isNotBlank()) {
                        Text(text = sub, color = accent, fontSize = 10.sp, maxLines = 1)
                    }
                }
                Text(
                    text = if (card.isExpanded) "⤡" else if (isFullscreen) "" else "⤢",
                    color = Color(0xFFCBD5E1),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onToggleExpand() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF94A3B8), modifier = Modifier.size(14.dp))
                }
            }

            HoloWebCardBody(
                bridge = bridge,
                card = card,
                onInteract = onInteract,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }
}

private class MironHoloJsBridge(
    private val bridge: HostBridge,
    private val cardId: String,
    private val cardTitle: String,
    private val onInteract: (HudInteractionEvent) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun sendEvent(actionId: String, payloadJson: String?) {
        mainHandler.post {
            bridge.vibrate(15L)
            onInteract(
                HudInteractionEvent(
                    cardId = cardId,
                    cardTitle = cardTitle,
                    actionId = actionId.ifBlank { "web_action" },
                    payloadJson = payloadJson?.takeIf { it.isNotBlank() } ?: "{}"
                )
            )
        }
    }

    @JavascriptInterface
    fun copyText(text: String) {
        bridge.copyToClipboard(text)
    }

    @JavascriptInterface
    fun toast(message: String) {
        bridge.showToast(message)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HoloWebCardBody(
    bridge: HostBridge,
    card: HudCardItem,
    onInteract: (HudInteractionEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val wrappedHtml = remember(card.htmlContent) {
        val raw = card.htmlContent.trim()
        if (raw.contains("<html", ignoreCase = true)) {
            raw
        } else {
            """
            <!DOCTYPE html>
            <html>
            <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
            <style>
              * { box-sizing: border-box; }
              body { margin: 0; padding: 12px; background: #060B12; color: #E2E8F0; font-family: system-ui, -apple-system, sans-serif; }
            </style>
            </head>
            <body>$raw</body>
            </html>
            """.trimIndent()
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.parseColor("#060B12"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = WebViewClient()
                webChromeClient = WebChromeClient()
                addJavascriptInterface(
                    MironHoloJsBridge(bridge, card.id, card.title, onInteract),
                    "MironHUD"
                )
                loadDataWithBaseURL("https://miron.local/", wrappedHtml, "text/html", "UTF-8", null)
                tag = wrappedHtml
            }
        },
        update = { wv ->
            if (wv.tag != wrappedHtml) {
                wv.tag = wrappedHtml
                wv.loadDataWithBaseURL("https://miron.local/", wrappedHtml, "text/html", "UTF-8", null)
            }
        },
        modifier = modifier
    )
}

private fun resolveHudAccent(name: String): Color {
    return when (name.lowercase()) {
        "emerald", "green" -> Color(0xFF34D399)
        "violet", "purple" -> Color(0xFFA855F7)
        "amber", "gold", "orange" -> Color(0xFFF59E0B)
        "red", "crimson" -> Color(0xFFEF4444)
        else -> Color(0xFF38BDF8)
    }
}