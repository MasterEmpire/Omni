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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.HudCardItem
import com.omni.plugin.miron.model.HudCardKind
import com.omni.plugin.miron.model.HudInteractionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
fun MironHudWorkspace(
    bridge: HostBridge,
    cards: List<HudCardItem>,
    onMoveCard: (id: String, dx: Float, dy: Float, maxW: Float, maxH: Float) -> Unit,
    onBringToFront: (id: String) -> Unit,
    onToggleExpand: (id: String) -> Unit,
    onDismissCard: (id: String) -> Unit,
    onClearAll: () -> Unit,
    onInteract: (HudInteractionEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    var workspaceSize by remember { mutableStateOf(IntSize.Zero) }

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
                        Text("💠 STARK HUD WORKSPACE", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 1.2.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Ask Miron to visualize stats, create an interactive checklist, show emails, or build a custom Holo-Canvas graphic. Drag any spawned card anywhere on this deck.",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        } else {
            val sortedCards = remember(cards.toList()) { cards.sortedBy { it.zOrder } }
            sortedCards.forEach { card ->
                val accent = resolveHudAccent(card.accentColor)
                val maxW = workspaceSize.width.toFloat().coerceAtLeast(360f)
                val maxH = workspaceSize.height.toFloat().coerceAtLeast(360f)

                val cardModifier = if (card.isExpanded) {
                    Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                        .zIndex(card.zOrder.toFloat())
                } else {
                    Modifier
                        .offset { IntOffset(card.offsetX.roundToInt(), card.offsetY.roundToInt()) }
                        .widthIn(min = 250.dp, max = 330.dp)
                        .heightIn(max = 390.dp)
                        .zIndex(card.zOrder.toFloat())
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xEE0B1320),
                    border = BorderStroke(1.2.dp, accent.copy(alpha = 0.72f)),
                    shadowElevation = 14.dp,
                    modifier = cardModifier
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Draggable Stark HUD Header
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(accent.copy(alpha = 0.16f))
                                .pointerInput(card.id, maxW, maxH, card.isExpanded) {
                                    if (!card.isExpanded) {
                                        detectDragGestures(
                                            onDragStart = { onBringToFront(card.id) },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                onMoveCard(card.id, dragAmount.x, dragAmount.y, maxW, maxH)
                                            }
                                        )
                                    }
                                }
                                .clickable { onBringToFront(card.id) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = card.title,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                                if (card.subtitle.isNotBlank()) {
                                    Text(
                                        text = card.subtitle,
                                        color = accent,
                                        fontSize = 10.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                            Text(
                                text = if (card.isExpanded) "⤡" else "⤢",
                                color = Color(0xFFCBD5E1),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onToggleExpand(card.id) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            IconButton(
                                onClick = { onDismissCard(card.id) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF94A3B8), modifier = Modifier.size(15.dp))
                            }
                        }

                        // Card Content Body
                        when (card.kind) {
                            HudCardKind.NATIVE_A2UI -> {
                                A2uiCardBody(
                                    card = card,
                                    accent = accent,
                                    onInteract = onInteract
                                )
                            }
                            HudCardKind.HOLO_WEB -> {
                                HoloWebCardBody(
                                    bridge = bridge,
                                    card = card,
                                    isExpanded = card.isExpanded,
                                    onInteract = onInteract
                                )
                            }
                        }
                    }
                }
            }

            // Clear All HUD Pill
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC0F1622),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .zIndex(Float.MAX_VALUE)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onClearAll() }
            ) {
                Text(
                    "Clear HUD (${cards.size})",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun A2uiCardBody(
    card: HudCardItem,
    accent: Color,
    onInteract: (HudInteractionEvent) -> Unit
) {
    val blocks = remember(card.blocksJson) {
        runCatching { JSONArray(card.blocksJson) }.getOrElse { JSONArray() }
    }
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(scroll)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (blocks.length() == 0) {
            Text("(Empty HUD block)", color = Color(0xFF64748B), fontSize = 11.sp)
        }
        for (i in 0 until blocks.length()) {
            val blk = blocks.optJSONObject(i) ?: continue
            val type = blk.optString("type", "text").lowercase()
            when (type) {
                "metric" -> {
                    val label = blk.optString("label", "Metric")
                    val value = blk.optString("value", "—")
                    val delta = blk.optString("delta", "")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0F1928), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(label.uppercase(), color = Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        if (delta.isNotBlank()) {
                            Surface(shape = RoundedCornerShape(6.dp), color = accent.copy(alpha = 0.2f)) {
                                Text(delta, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                    }
                }
                "progress", "gauge" -> {
                    val label = blk.optString("label", "")
                    val pct = blk.optDouble("value", 0.0).toFloat().coerceIn(0f, 100f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, color = Color(0xFFCBD5E1), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text("${pct.roundToInt()}%", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFF1E293B))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(pct / 100f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(accent)
                            )
                        }
                    }
                }
                "bars", "chart" -> {
                    val title = blk.optString("title", "")
                    val itemsArr = blk.optJSONArray("items") ?: JSONArray()
                    var maxVal = 1.0
                    for (j in 0 until itemsArr.length()) {
                        val v = itemsArr.optJSONObject(j)?.optDouble("value", 0.0) ?: 0.0
                        if (v > maxVal) maxVal = v
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0F1928), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (title.isNotBlank()) {
                            Text(title, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        for (j in 0 until itemsArr.length()) {
                            val item = itemsArr.optJSONObject(j) ?: continue
                            val lbl = item.optString("label", "")
                            val valNum = item.optDouble("value", 0.0)
                            val frac = (valNum / maxVal).toFloat().coerceIn(0.02f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(lbl, color = Color(0xFFCBD5E1), fontSize = 10.sp)
                                    Text(item.optString("display", valNum.toString()), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color(0xFF1E293B))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .fillMaxHeight()
                                            .background(accent)
                                    )
                                }
                            }
                        }
                    }
                }
                "checklist" -> {
                    val itemsArr = blk.optJSONArray("items") ?: JSONArray()
                    val checkedMap = remember(card.id, card.blocksJson) {
                        mutableStateMapOf<Int, Boolean>().apply {
                            for (j in 0 until itemsArr.length()) {
                                put(j, itemsArr.optJSONObject(j)?.optBoolean("checked", false) ?: false)
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (j in 0 until itemsArr.length()) {
                            val item = itemsArr.optJSONObject(j) ?: continue
                            val txt = item.optString("text", "")
                            val isChk = checkedMap[j] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF0F1928))
                                    .clickable {
                                        val next = !isChk
                                        checkedMap[j] = next
                                        onInteract(
                                            HudInteractionEvent(
                                                cardId = card.id,
                                                cardTitle = card.title,
                                                actionId = "checklist_toggle",
                                                payloadJson = JSONObject().put("item", txt).put("checked", next).toString()
                                            )
                                        )
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(if (isChk) "☑️" else "⬜", fontSize = 13.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(txt, color = if (isChk) Color(0xFF64748B) else Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
                "button_row", "buttons" -> {
                    val btns = blk.optJSONArray("buttons") ?: JSONArray()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (j in 0 until btns.length()) {
                            val b = btns.optJSONObject(j) ?: continue
                            val lbl = b.optString("label", "Action")
                            val actId = b.optString("action_id", lbl)
                            Button(
                                onClick = {
                                    onInteract(
                                        HudInteractionEvent(
                                            cardId = card.id,
                                            cardTitle = card.title,
                                            actionId = actId,
                                            payloadJson = JSONObject().put("label", lbl).toString()
                                        )
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = accent.copy(alpha = 0.25f)),
                                border = BorderStroke(1.dp, accent),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(lbl, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
                "kv" -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(blk.optString("key", ""), color = Color(0xFF94A3B8), fontSize = 11.sp)
                        Text(blk.optString("value", ""), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                "code" -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF04070C),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = blk.optString("text", ""),
                            color = Color(0xFF93C5FD),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                "divider" -> {
                    HorizontalDivider(color = accent.copy(alpha = 0.25f))
                }
                else -> {
                    Text(
                        text = blk.optString("text", ""),
                        color = Color(0xFFE2E8F0),
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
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
    isExpanded: Boolean,
    onInteract: (HudInteractionEvent) -> Unit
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
              body { margin: 0; padding: 10px; background: #060B12; color: #E2E8F0; font-family: system-ui, -apple-system, sans-serif; }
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
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isExpanded) Modifier.fillMaxHeight() else Modifier.height(270.dp))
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