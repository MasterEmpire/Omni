package com.omni.plugin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.view.View
import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.viewinterop.AndroidView
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import java.net.SocketTimeoutException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val PREFS_NAME = "zero_chat_prefs"
private const val ACTION_EVENT = "com.omni.hub.ZERO_CHAT_EVENT"
private const val ACTION_REFRESH_TOKEN = "com.omni.hub.action.ZERO_CHAT_REFRESH_TOKEN"
private const val DEFAULT_SUPABASE_URL = "https://srcynzxpodjfvcydqipt.supabase.co"
private const val MAX_FCM_SAFE_BYTES = 3400

private data class ZeroInboxItem(
    val id: String,
    val senderName: String,
    val senderDeviceId: String,
    val body: String,
    val transport: String,
    val ts: Long,
    val receivedAt: Long,
    val isTruncated: Boolean,
    val byteSize: Int
)

private data class ZeroDeviceItem(
    val deviceId: String,
    val displayName: String,
    val lastSeenAt: String
)

private data class ZeroServerMessage(
    val id: String,
    val senderDeviceId: String,
    val recipientDeviceId: String,
    val body: String,
    val transport: String,
    val status: String,
    val fcmMessageId: String,
    val errorMessage: String,
    val createdAt: String,
    val createdAtMs: Long,
    val byteSize: Int
)

private data class ChatBubbleModel(
    val id: String,
    val senderLabel: String,
    val roleTag: String, // "sender" | "receiver" | "meta" | "other"
    val body: String,
    val transportLabel: String, // "FCM" | "FETCH" | "META" | "DB" | "FAILED"
    val statusColor: Color,
    val timestampMs: Long,
    val transitMs: Long?,
    val byteSize: Int,
    val isTruncated: Boolean,
    val errorMessage: String,
    val fcmTail: String
)

private fun JSONObject.optClean(key: String): String {
    if (isNull(key)) return ""
    val value = optString(key, "")
    return if (value == "null") "" else value
}

private fun formatBytes(bytes: Int): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    return String.format(Locale.US, "%.2f MB", kb / 1024.0)
}

private fun parseIsoToMillis(iso: String): Long {
    if (iso.isBlank()) return System.currentTimeMillis()
    val cleaned = iso.replace(Regex("\\.(\\d{3})\\d*"), ".$1")
        .replace(Regex("\\+00:00$"), "Z")
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
        "yyyy-MM-dd'T'HH:mm:ssZ"
    )
    for (p in patterns) {
        try {
            val fmt = SimpleDateFormat(p, Locale.US)
            if (p.endsWith("'Z'")) fmt.timeZone = TimeZone.getTimeZone("UTC")
            val parsed = fmt.parse(cleaned)
            if (parsed != null) return parsed.time
        } catch (_: Exception) {
        }
    }
    return System.currentTimeMillis()
}

private fun buildStressText(targetBytes: Int, roleLabel: String): String {
    val header = "[START $roleLabel ${formatBytes(targetBytes)} TEST]\n"
    val footer = "\n[END ${formatBytes(targetBytes)} TEST - INTACT]"
    val sb = StringBuilder(header)
    var line = 1
    while (sb.length + footer.length + 72 < targetBytes) {
        sb.append(
            String.format(
                Locale.US,
                "Line %04d: Zero-balance stress test payload verifying lossless transfer.\n",
                line
            )
        )
        line++
    }
    sb.append(footer)
    return sb.toString()
}

private fun resolveRoleTag(senderDeviceId: String, senderName: String, transport: String, myDeviceId: String): String {
    if (transport == "meta_webhook" || senderDeviceId.startsWith("meta:")) return "meta"
    if (senderDeviceId == "$myDeviceId:sender" || senderName.contains("(Sender)", ignoreCase = true)) return "sender"
    if (senderDeviceId == "$myDeviceId:receiver" || senderName.contains("(Receiver)", ignoreCase = true)) return "receiver"
    if (senderDeviceId == myDeviceId || senderDeviceId.isBlank()) return "sender"
    return "other"
}

class ZeroChatPlugin : PluginEntry() {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF070D17),
                        surface = Color(0xFF10192A),
                        primary = Color(0xFF22D3EE),
                        secondary = Color(0xFF34D399)
                    )
                ) {
                    ZeroChatScreen(context.applicationContext, bridge)
                }
            }
        }
    }

    private fun readInbox(context: Context): List<ZeroInboxItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("inbox_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val body = obj.optClean("body")
                    val bytes = obj.optInt("byte_size", 0).let {
                        if (it > 0) it else body.toByteArray(Charsets.UTF_8).size
                    }
                    add(
                        ZeroInboxItem(
                            id = obj.optClean("id"),
                            senderName = obj.optClean("sender_name").ifEmpty { "Zero Chat" },
                            senderDeviceId = obj.optClean("sender_device_id"),
                            body = body,
                            transport = obj.optClean("transport").ifEmpty { "fcm_direct" },
                            ts = obj.optLong("ts", System.currentTimeMillis()),
                            receivedAt = obj.optLong("received_at", 0L),
                            isTruncated = obj.optBoolean("is_truncated", false),
                            byteSize = bytes
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun requestTokenRefresh(context: Context) {
        val intent = Intent(ACTION_REFRESH_TOKEN).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }

    private suspend fun callEdgeFunction(
        supabaseUrl: String,
        anonKey: String,
        passcode: String,
        payload: JSONObject
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        val cleanUrl = supabaseUrl.trim().trimEnd('/')
        if (cleanUrl.isEmpty() || anonKey.trim().isEmpty() || passcode.trim().isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Add Supabase URL, Anon Key, and Passcode in Settings first.")
            )
        }
        val endpoint = "$cleanUrl/functions/v1/zero-chat"
        val reqBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(endpoint)
            .addHeader("apikey", anonKey.trim())
            .addHeader("Authorization", "Bearer ${anonKey.trim()}")
            .addHeader("x-zero-passcode", passcode.trim())
            .addHeader("Content-Type", "application/json")
            .post(reqBody)
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = try {
                    if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
                } catch (_: Exception) {
                    JSONObject().put("raw", raw)
                }
                if (resp.isSuccessful && json.optBoolean("ok", true)) {
                    Result.success(json)
                } else {
                    val err = json.optClean("error").ifEmpty { "HTTP ${resp.code}: ${raw.take(160)}" }
                    Result.failure(RuntimeException(err))
                }
            }
        } catch (_: SocketTimeoutException) {
            Result.failure(RuntimeException("Supabase blocked/timed out — use the Free FB tab on 0-balance SIM!"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Composable
    private fun ZeroChatScreen(appCtx: Context, bridge: HostBridge) {
        val prefs = remember { appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
        val scope = rememberCoroutineScope()
        val listState = rememberLazyListState()

        var selectedTab by remember { mutableIntStateOf(0) }
        var activeRole by remember { mutableStateOf(prefs.getString("active_role", "sender") ?: "sender") }
        var fcmEnabled by remember { mutableStateOf(prefs.getBoolean("fcm_enabled_send", true)) }
        var metaReplyEnabled by remember { mutableStateOf(prefs.getBoolean("meta_reply_send", false)) }
        var delaySeconds by remember { mutableIntStateOf(0) }
        var showSizeMenu by remember { mutableStateOf(false) }

        var supabaseUrl by remember { mutableStateOf(prefs.getString("supabase_url", DEFAULT_SUPABASE_URL) ?: DEFAULT_SUPABASE_URL) }
        var anonKey by remember { mutableStateOf(prefs.getString("supabase_anon_key", "") ?: "") }
        var passcode by remember { mutableStateOf(prefs.getString("passcode", "") ?: "") }
        var displayName by remember { mutableStateOf(prefs.getString("display_name", "Mister X Phone") ?: "Mister X Phone") }
        var fbPageUrl by remember { mutableStateOf(prefs.getString("fb_page_url", "https://free.facebook.com/") ?: "https://free.facebook.com/") }
        var showSecrets by remember { mutableStateOf(false) }

        val deviceId = remember {
            val saved = prefs.getString("device_id", null)
            if (!saved.isNullOrBlank()) saved
            else UUID.randomUUID().toString().also {
                prefs.edit().putString("device_id", it).apply()
            }
        }

        var fcmToken by remember { mutableStateOf(prefs.getString("fcm_token", "") ?: "") }
        var tokenError by remember { mutableStateOf(prefs.getString("token_error", "") ?: "") }
        var inbox by remember { mutableStateOf(readInbox(appCtx)) }
        var serverMessages by remember { mutableStateOf<List<ZeroServerMessage>>(emptyList()) }
        var devices by remember { mutableStateOf<List<ZeroDeviceItem>>(emptyList()) }
        var targetDeviceId by remember { mutableStateOf(deviceId) }
        var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

        var composerText by remember { mutableStateOf("") }
        var isBusy by remember { mutableStateOf(false) }
        var bannerText by remember { mutableStateOf("") }
        var bannerIsError by remember { mutableStateOf(false) }
        var lastFetchStats by remember { mutableStateOf("No manual fetch yet") }

        val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

        fun setBanner(msg: String, isError: Boolean = false) {
            bannerText = msg
            bannerIsError = isError
        }

        fun reloadLocalState() {
            fcmToken = prefs.getString("fcm_token", "") ?: ""
            tokenError = prefs.getString("token_error", "") ?: ""
            inbox = readInbox(appCtx)
        }

        fun saveSettings() {
            prefs.edit()
                .putString("supabase_url", supabaseUrl.trim())
                .putString("supabase_anon_key", anonKey.trim())
                .putString("passcode", passcode.trim())
                .putString("display_name", displayName.trim().ifEmpty { "Omni Device" })
                .putString("fb_page_url", fbPageUrl.trim().ifEmpty { "https://free.facebook.com/" })
                .putString("active_role", activeRole)
                .putBoolean("fcm_enabled_send", fcmEnabled)
                .apply()
        }

        fun runFetch() {
            saveSettings()
            isBusy = true
            setBanner("Fetching from Supabase...")
            val startedAt = System.currentTimeMillis()
            scope.launch {
                val res = callEdgeFunction(
                    supabaseUrl,
                    anonKey,
                    passcode,
                    JSONObject()
                        .put("action", "list_messages")
                        .put("device_id", deviceId)
                )
                val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                isBusy = false
                res.onSuccess { json ->
                    val arr = json.optJSONArray("messages") ?: JSONArray()
                    var totalBytes = 0
                    val parsed = buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val body = o.optClean("body")
                            val bSize = o.optInt("byte_size", 0).let {
                                if (it > 0) it else body.toByteArray(Charsets.UTF_8).size
                            }
                            totalBytes += bSize
                            val createdIso = o.optClean("created_at")
                            add(
                                ZeroServerMessage(
                                    id = o.optClean("id"),
                                    senderDeviceId = o.optClean("sender_device_id"),
                                    recipientDeviceId = o.optClean("recipient_device_id"),
                                    body = body,
                                    transport = o.optClean("transport").ifEmpty { "fcm_direct" },
                                    status = o.optClean("status").ifEmpty { "queued" },
                                    fcmMessageId = o.optClean("fcm_message_id"),
                                    errorMessage = o.optClean("error_message"),
                                    createdAt = createdIso,
                                    createdAtMs = parseIsoToMillis(createdIso),
                                    byteSize = bSize
                                )
                            )
                        }
                    }
                    serverMessages = parsed
                    val metaSynced = json.optJSONObject("meta_sync")?.optInt("synced", 0) ?: 0
                    val metaTag = if (metaSynced > 0) " • +$metaSynced Meta" else ""
                    val kbps = (totalBytes / 1024.0) / (elapsedMs / 1000.0)
                    val summary = "Fetched ${parsed.size} msgs$metaTag • ${formatBytes(totalBytes)} in ${elapsedMs}ms (${String.format(Locale.US, "%.1f", kbps)} KB/s)"
                    lastFetchStats = summary
                    setBanner(summary, false)
                    bridge.vibrate(35L)
                }.onFailure { err ->
                    val msg = "Fetch failed (${elapsedMs}ms): ${err.message}"
                    lastFetchStats = msg
                    setBanner(msg, true)
                }
            }
        }

        fun runSend(textToSend: String) {
            val clean = textToSend.trim()
            if (clean.isEmpty()) return
            saveSettings()
            val bytes = clean.toByteArray(Charsets.UTF_8).size
            val roleLabel = if (activeRole == "sender") "Sender" else "Receiver"
            val senderVirtualId = "$deviceId:$activeRole"
            val activeDelay = if (fcmEnabled) delaySeconds else 0

            isBusy = true
            setBanner(
                when {
                    metaReplyEnabled -> "Sending ${formatBytes(bytes)} to Messenger (free.facebook.com)..."
                    !fcmEnabled -> "Saving ${formatBytes(bytes)} to DB (FCM OFF)..."
                    activeDelay > 0 -> "Queueing ${formatBytes(bytes)} push (${activeDelay}s delay)..."
                    else -> "Sending ${formatBytes(bytes)} via FCM..."
                }
            )
            val startedAt = System.currentTimeMillis()
            scope.launch {
                val payload = if (metaReplyEnabled) {
                    JSONObject()
                        .put("action", "send_meta")
                        .put("sender_device_id", senderVirtualId)
                        .put("recipient_device_id", targetDeviceId)
                        .put("body", clean)
                } else {
                    JSONObject()
                        .put("action", "send_push")
                        .put("sender_device_id", senderVirtualId)
                        .put("sender_name", "${displayName.trim().ifEmpty { "Omni" }} ($roleLabel)")
                        .put("recipient_device_id", targetDeviceId)
                        .put("body", clean)
                        .put("fcm_enabled", fcmEnabled)
                        .put("delay_seconds", activeDelay).apply {
                            if (targetDeviceId == deviceId) put("test_mode", "role_chat")
                        }
                }

                val res = callEdgeFunction(supabaseUrl, anonKey, passcode, payload)
                val elapsedMs = System.currentTimeMillis() - startedAt
                isBusy = false
                res.onSuccess { json ->
                    composerText = ""
                    val msgId = json.optClean("message_id").take(6)
                    val previewOnly = json.optBoolean("preview_only", false)
                    bridge.vibrate(50L)
                    when {
                        metaReplyEnabled -> {
                            setBanner("Delivered #$msgId into Messenger (${elapsedMs}ms) — check Free FB tab!", false)
                        }
                        json.optBoolean("db_only", false) -> {
                            setBanner("Saved #$msgId in DB (${formatBytes(bytes)}, ${elapsedMs}ms) — switch mode & tap Fetch!", false)
                        }
                        json.optBoolean("queued", false) -> {
                            val sec = json.optInt("delay_seconds", activeDelay)
                            setBanner("Queued #$msgId! Turn Wi-Fi OFF now — real FCM fires in ${sec}s" + if (previewOnly) " (preview)" else "", false)
                        }
                        previewOnly -> {
                            setBanner("Pushed #$msgId preview (${formatBytes(bytes)} > 3.4 KB) in ${elapsedMs}ms — tap Fetch for full text!", false)
                        }
                        else -> {
                            setBanner("Pushed #$msgId (${formatBytes(bytes)}) via FCM in ${elapsedMs}ms!", false)
                        }
                    }
                }.onFailure { err ->
                    setBanner("Send failed (${elapsedMs}ms): ${err.message}", true)
                }
            }
        }

        // Merge real FCM arrivals + real Supabase fetched rows by message ID (zero fake messages)
        val chatMessages = remember(inbox, serverMessages, deviceId) {
            val fcmById = LinkedHashMap<String, ZeroInboxItem>()
            for (item in inbox) {
                val key = item.id.ifBlank { "local_${item.ts}_${item.body.hashCode()}" }
                fcmById[key] = item
            }

            val merged = LinkedHashMap<String, ChatBubbleModel>()

            for (srv in serverMessages) {
                val fcm = fcmById.remove(srv.id)
                val role = resolveRoleTag(srv.senderDeviceId, fcm?.senderName ?: "", srv.transport, deviceId)
                val senderLabel = when (role) {
                    "sender" -> "Sender"
                    "receiver" -> "Receiver"
                    "meta" -> "Meta Bot"
                    else -> fcm?.senderName ?: "Remote"
                }
                val transit = if (fcm != null && fcm.receivedAt >= fcm.ts && fcm.ts > 0L && (fcm.receivedAt - fcm.ts) < 300_000L) {
                    fcm.receivedAt - fcm.ts
                } else null

                val (tLabel, tColor) = when {
                    srv.status == "failed" -> "FAILED" to Color(0xFFDC2626)
                    srv.transport == "meta_reply" -> "META OUT" to Color(0xFF1D4ED8)
                    srv.transport == "meta_webhook" || srv.transport == "meta_sync" -> "META" to Color(0xFF2563EB)
                    srv.status == "db_only" -> "DB" to Color(0xFF475569)
                    fcm != null -> "FCM+DB" to Color(0xFF059669)
                    srv.status == "pushed" -> "FETCH" to Color(0xFF0891B2)
                    else -> "QUEUED" to Color(0xFFD97706)
                }

                merged[srv.id] = ChatBubbleModel(
                    id = srv.id,
                    senderLabel = senderLabel,
                    roleTag = role,
                    body = srv.body,
                    transportLabel = tLabel,
                    statusColor = tColor,
                    timestampMs = srv.createdAtMs,
                    transitMs = transit,
                    byteSize = srv.byteSize,
                    isTruncated = false,
                    errorMessage = srv.errorMessage,
                    fcmTail = srv.fcmMessageId.takeLast(8)
                )
            }

            // Remaining real FCM pushes not yet fetched from server
            for ((key, fcm) in fcmById) {
                val role = resolveRoleTag(fcm.senderDeviceId, fcm.senderName, fcm.transport, deviceId)
                val senderLabel = when (role) {
                    "sender" -> "Sender"
                    "receiver" -> "Receiver"
                    "meta" -> "Meta Bot"
                    else -> fcm.senderName
                }
                val transit = if (fcm.receivedAt >= fcm.ts && fcm.ts > 0L && (fcm.receivedAt - fcm.ts) < 300_000L) {
                    fcm.receivedAt - fcm.ts
                } else null

                val (tLabel, tColor) = if (fcm.transport == "meta_webhook") {
                    "META" to Color(0xFF2563EB)
                } else {
                    "FCM" to Color(0xFF059669)
                }

                merged[key] = ChatBubbleModel(
                    id = key,
                    senderLabel = senderLabel,
                    roleTag = role,
                    body = fcm.body,
                    transportLabel = tLabel,
                    statusColor = tColor,
                    timestampMs = fcm.ts,
                    transitMs = transit,
                    byteSize = fcm.byteSize,
                    isTruncated = fcm.isTruncated,
                    errorMessage = "",
                    fcmTail = ""
                )
            }

            merged.values.sortedBy { it.timestampMs }
        }

        DisposableEffect(appCtx) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    reloadLocalState()
                }
            }
            val filter = IntentFilter(ACTION_EVENT)
            ContextCompat.registerReceiver(appCtx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose {
                try {
                    appCtx.unregisterReceiver(receiver)
                } catch (_: Exception) {
                }
            }
        }

        LaunchedEffect(Unit) {
            requestTokenRefresh(appCtx)
            reloadLocalState()
        }

        LaunchedEffect(chatMessages.size, selectedTab) {
            if (selectedTab == 0 && chatMessages.isNotEmpty()) {
                listState.animateScrollToItem(chatMessages.lastIndex)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF070D17))
                .statusBarsPadding()
                .imePadding()
        ) {
            // Compact App Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0B1322))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Zero Chat",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        if (fcmToken.isNotBlank()) "● FCM ready • mtalk:5228" else "○ Waiting for FCM token",
                        fontSize = 11.sp,
                        color = if (fcmToken.isNotBlank()) Color(0xFF34D399) else Color(0xFFFBBF24)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = if (isBusy) Color(0xFF1E293B) else Color(0xFF0E7490),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.clickable(enabled = !isBusy) { runFetch() }
                    ) {
                        Text(
                            if (isBusy) "…" else "↻ Fetch",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        color = Color(0xFF1E293B),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.clickable { bridge.close() }
                    ) {
                        Text(
                            "Exit",
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Sleek Tab Bar
            val tabs = listOf("Chat", "Free FB", "Tools", "Settings")
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color(0xFF0B1322),
                contentColor = Color(0xFF22D3EE)
            ) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = {
                            Text(
                                label,
                                fontSize = 13.sp,
                                fontWeight = if (selectedTab == idx) FontWeight.Bold else FontWeight.Normal,
                                color = if (selectedTab == idx) Color(0xFF22D3EE) else Color(0xFF64748B)
                            )
                        }
                    )
                }
            }

            when (selectedTab) {
                // TAB 0: CLEAN MESSAGING APP
                0 -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Mode Switcher (Sender <-> Receiver)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0A111F))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("sender" to "Sender", "receiver" to "Receiver").forEach { (key, label) ->
                                val selected = activeRole == key
                                Surface(
                                    color = if (selected) Color(0xFF0E7490) else Color(0xFF131F33),
                                    shape = RoundedCornerShape(20.dp),
                                    border = if (selected) null else BorderStroke(1.dp, Color(0xFF1E2D45)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            activeRole = key
                                            prefs.edit().putString("active_role", key).apply()
                                        }
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(vertical = 7.dp)
                                    ) {
                                        Text(
                                            if (selected) "● $label" else label,
                                            color = if (selected) Color.White else Color(0xFF94A3B8),
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                }
                            }
                        }

                        // Compact feedback banner (only visible when active)
                        if (bannerText.isNotBlank()) {
                            Surface(
                                color = if (bannerIsError) Color(0xFF3F1A22) else Color(0xFF0E2235),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        bannerText,
                                        color = if (bannerIsError) Color(0xFFFCA5A5) else Color(0xFFBAE6FD),
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        "✕",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 12.sp,
                                        modifier = Modifier
                                            .clickable { bannerText = "" }
                                            .padding(start = 10.dp)
                                    )
                                }
                            }
                        }

                        // Chat Thread
                        if (chatMessages.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        "No messages yet",
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Send as Sender or Receiver, toggle FCM off to test manual Fetch, or tap ↻ Fetch above.",
                                        color = Color(0xFF64748B),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp),
                                contentPadding = PaddingValues(vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(chatMessages, key = { it.id }) { msg ->
                                    val isMine = msg.roleTag == activeRole
                                    val isLong = msg.body.length > 700
                                    val isExpanded = expandedIds.contains(msg.id)
                                    val displayBody = if (isLong && !isExpanded) {
                                        msg.body.take(360) + "\n… [collapsed] …\n" + msg.body.takeLast(140)
                                    } else {
                                        msg.body
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
                                    ) {
                                        Surface(
                                            color = if (isMine) Color(0xFF0E4F66) else Color(0xFF162133),
                                            shape = RoundedCornerShape(
                                                topStart = 16.dp,
                                                topEnd = 16.dp,
                                                bottomStart = if (isMine) 16.dp else 4.dp,
                                                bottomEnd = if (isMine) 4.dp else 16.dp
                                            ),
                                            modifier = Modifier
                                                .widthIn(max = 310.dp)
                                                .clickable {
                                                    if (isLong) {
                                                        expandedIds = if (isExpanded) expandedIds - msg.id else expandedIds + msg.id
                                                    } else {
                                                        bridge.copyToClipboard(msg.body)
                                                        bridge.showToast("Copied")
                                                    }
                                                }
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                                if (!isMine) {
                                                    Text(
                                                        msg.senderLabel,
                                                        color = Color(0xFF38BDF8),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Spacer(Modifier.height(2.dp))
                                                }

                                                Text(
                                                    displayBody,
                                                    color = Color(0xFFF1F5F9),
                                                    fontSize = 14.sp,
                                                    lineHeight = 19.sp
                                                )

                                                if (isLong) {
                                                    Spacer(Modifier.height(4.dp))
                                                    Text(
                                                        if (isExpanded) "Tap to collapse" else "Tap to expand (${formatBytes(msg.byteSize)})",
                                                        color = Color(0xFF7DD3FC),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }

                                                if (msg.isTruncated) {
                                                    Spacer(Modifier.height(5.dp))
                                                    Surface(
                                                        color = Color(0xFF78350F),
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) {
                                                        Text(
                                                            "Preview only (${formatBytes(msg.byteSize)}) • Tap ↻ Fetch for full text",
                                                            color = Color(0xFFFDE68A),
                                                            fontSize = 10.sp,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                                        )
                                                    }
                                                }

                                                if (msg.errorMessage.isNotBlank()) {
                                                    Spacer(Modifier.height(4.dp))
                                                    Text(
                                                        msg.errorMessage,
                                                        color = Color(0xFFFCA5A5),
                                                        fontSize = 10.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }

                                                Spacer(Modifier.height(5.dp))
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Surface(
                                                        color = msg.statusColor,
                                                        shape = RoundedCornerShape(4.dp)
                                                    ) {
                                                        Text(
                                                            msg.transportLabel,
                                                            color = Color.White,
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                    val metaParts = buildList {
                                                        add(timeFmt.format(Date(msg.timestampMs)))
                                                        if (msg.byteSize >= 512) add(formatBytes(msg.byteSize))
                                                        if (msg.transitMs != null) {
                                                            add(String.format(Locale.US, "%.1fs", msg.transitMs / 1000.0))
                                                        }
                                                    }
                                                    Text(
                                                        metaParts.joinToString(" • "),
                                                        color = Color(0xFF94A3B8),
                                                        fontSize = 10.sp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Inline Size Generator Drawer (optional)
                        if (showSizeMenu) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF0E1729))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Fill:", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                listOf(2048 to "2 KB", 10240 to "10 KB", 51200 to "50 KB").forEach { (sz, lbl) ->
                                    Surface(
                                        color = Color(0xFF1E293B),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.clickable {
                                            composerText = buildStressText(sz, activeRole.uppercase(Locale.US))
                                            showSizeMenu = false
                                        }
                                    ) {
                                        Text(
                                            lbl,
                                            color = Color(0xFF7DD3FC),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Slim Control Strip (FCM Toggle + Delay + Size Tool)
                        val draftBytes = composerText.toByteArray(Charsets.UTF_8).size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0B1322))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = if (fcmEnabled) Color(0xFF065F46) else Color(0xFF334155),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.clickable {
                                    fcmEnabled = !fcmEnabled
                                    prefs.edit().putBoolean("fcm_enabled_send", fcmEnabled).apply()
                                    setBanner(
                                        if (fcmEnabled) "FCM ON — sends save to DB and fire Google Push."
                                        else "FCM OFF — sends save to DB only (test manual Fetch!)."
                                    )
                                }
                            ) {
                                Text(
                                    if (fcmEnabled) "⚡ FCM: ON" else "○ FCM: OFF",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }

                            if (fcmEnabled) {
                                Surface(
                                    color = if (delaySeconds > 0) Color(0xFFB45309) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.clickable {
                                        delaySeconds = when (delaySeconds) {
                                            0 -> 15
                                            15 -> 30
                                            30 -> 60
                                            else -> 0
                                        }
                                    }
                                ) {
                                    Text(
                                        "⏱ ${delaySeconds}s",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Surface(
                                color = if (showSizeMenu) Color(0xFF0E7490) else Color(0xFF1E293B),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.clickable { showSizeMenu = !showSizeMenu }
                            ) {
                                Text(
                                    "+Text",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                color = if (metaReplyEnabled) Color(0xFF1D4ED8) else Color(0xFF1E293B),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.clickable {
                                    metaReplyEnabled = !metaReplyEnabled
                                    prefs.edit().putBoolean("meta_reply_send", metaReplyEnabled).apply()
                                    setBanner(
                                        if (metaReplyEnabled) "Meta Reply ON — sends go straight to Messenger (visible in Free FB!)."
                                        else "Meta Reply OFF — sends use normal FCM / DB test mode."
                                    )
                                }
                            ) {
                                Text(
                                    if (metaReplyEnabled) "💬 Meta: ON" else "💬 Meta",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = if (metaReplyEnabled) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }

                            Spacer(Modifier.weight(1f))

                            if (draftBytes > 0) {
                                Text(
                                    formatBytes(draftBytes) + if (fcmEnabled && draftBytes > MAX_FCM_SAFE_BYTES) " ⚠" else "",
                                    color = if (fcmEnabled && draftBytes > MAX_FCM_SAFE_BYTES) Color(0xFFFBBF24) else Color(0xFF64748B),
                                    fontSize = 10.sp
                                )
                            }
                        }

                        // Chat Composer
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0B1322))
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 2.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = composerText,
                                onValueChange = { composerText = it },
                                placeholder = {
                                    Text(
                                        "Message as ${if (activeRole == "sender") "Sender" else "Receiver"}…",
                                        color = Color(0xFF64748B),
                                        fontSize = 14.sp
                                    )
                                },
                                shape = RoundedCornerShape(22.dp),
                                maxLines = 4,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color(0xFF131F33),
                                    unfocusedContainerColor = Color(0xFF131F33),
                                    focusedBorderColor = Color(0xFF22D3EE),
                                    unfocusedBorderColor = Color(0xFF1E2D45),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )

                            Surface(
                                color = if (composerText.isNotBlank() && !isBusy) Color(0xFF0891B2) else Color(0xFF1E293B),
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable(enabled = composerText.isNotBlank() && !isBusy) {
                                        runSend(composerText)
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("➤", color = Color.White, fontSize = 18.sp)
                                }
                            }
                        }
                    }
                }

                // TAB 1: BUILT-IN FREE FACEBOOK WEBVIEW
                1 -> {
                    FreeFacebookTab(
                        initialUrl = fbPageUrl.trim().ifEmpty { "https://free.facebook.com/" },
                        onOpenToolsSync = {
                            selectedTab = 0
                            runFetch()
                        }
                    )
                }

                // TAB 2: CLEAN TOOLS & SPEED LAB
                2 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Throughput & Fetch Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192A)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Speed & Sync Metrics", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Last Fetch: $lastFetchStats", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                Text("Local FCM Cache: ${inbox.size} msg(s) • Server Loaded: ${serverMessages.size} msg(s)", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                Text("FCM Safe Limit: 3.4 KB inline (larger messages send an instant preview + full DB fetch).", color = Color(0xFF64748B), fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = { runFetch() },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7490)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Fetch Now", color = Color.White, fontSize = 12.sp)
                                    }
                                    Button(
                                        onClick = {
                                            prefs.edit().putString("inbox_json", "[]").apply()
                                            serverMessages = emptyList()
                                            reloadLocalState()
                                            setBanner("Cleared local FCM cache & loaded view.")
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3F1D2E)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Clear Local View", color = Color(0xFFFDA4AF), fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        // Massive Text Stress Generator
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192A)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Large Text Stress Test", color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Drops a numbered test payload into Chat so you can verify start + end intactness, FCM preview fallback, and fetch KB/s.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf(2048 to "2 KB", 10240 to "10 KB", 51200 to "50 KB").forEach { (sz, lbl) ->
                                        Button(
                                            onClick = {
                                                composerText = buildStressText(sz, activeRole.uppercase(Locale.US))
                                                selectedTab = 0
                                            },
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text(lbl, color = Color.White, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // Meta Free Mode Outbound Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192A)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Zero-Balance Outbound (Meta Relay)", color = Color(0xFF34D399), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Opens your Facebook Page on free.facebook.com. Messages you send there hit Supabase's webhook and bounce into Chat via FCM.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                Button(
                                    onClick = { selectedTab = 1 },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Open Built-In Free FB Browser", color = Color.White)
                                }
                            }
                        }

                        // Target Device Picker
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192A)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Target Device", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(
                                        "↻ Load",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable(enabled = !isBusy) {
                                            saveSettings()
                                            isBusy = true
                                            scope.launch {
                                                val res = callEdgeFunction(
                                                    supabaseUrl,
                                                    anonKey,
                                                    passcode,
                                                    JSONObject().put("action", "list_devices")
                                                )
                                                isBusy = false
                                                res.onSuccess { json ->
                                                    val arr = json.optJSONArray("devices") ?: JSONArray()
                                                    devices = buildList {
                                                        for (i in 0 until arr.length()) {
                                                            val o = arr.optJSONObject(i) ?: continue
                                                            add(
                                                                ZeroDeviceItem(
                                                                    deviceId = o.optClean("device_id"),
                                                                    displayName = o.optClean("display_name").ifEmpty { "Device" },
                                                                    lastSeenAt = o.optClean("last_seen_at")
                                                                )
                                                            )
                                                        }
                                                    }
                                                    setBanner("Loaded ${devices.size} registered device(s).")
                                                }.onFailure { err ->
                                                    setBanner("Load devices failed: ${err.message}", true)
                                                }
                                            }
                                        }
                                    )
                                }
                                Text(
                                    "Current: " + (devices.find { it.deviceId == targetDeviceId }?.displayName ?: "This Phone (Self)"),
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 12.sp
                                )
                                devices.forEach { dev ->
                                    val selected = dev.deviceId == targetDeviceId
                                    Surface(
                                        color = if (selected) Color(0xFF0E7490) else Color(0xFF0A111F),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { targetDeviceId = dev.deviceId }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                dev.displayName + if (dev.deviceId == deviceId) " (You)" else "",
                                                color = Color.White,
                                                fontSize = 13.sp
                                            )
                                            Text(dev.deviceId.take(6), color = Color(0xFF94A3B8), fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 2: SETTINGS
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192A)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Connection Settings", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Keep service_role, Firebase private key, and Meta page tokens in Supabase Secrets only.", color = Color(0xFFFBBF24), fontSize = 11.sp)

                                OutlinedTextField(
                                    value = supabaseUrl,
                                    onValueChange = { supabaseUrl = it },
                                    label = { Text("Supabase Project URL") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = anonKey,
                                    onValueChange = { anonKey = it },
                                    label = { Text("Supabase Anon / Publishable Key") },
                                    singleLine = true,
                                    visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = passcode,
                                    onValueChange = { passcode = it },
                                    label = { Text("Zero Chat Passcode") },
                                    singleLine = true,
                                    visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = displayName,
                                    onValueChange = { displayName = it },
                                    label = { Text("Device Display Name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = fbPageUrl,
                                    onValueChange = { fbPageUrl = it },
                                    label = { Text("Free Facebook Page URL") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = showSecrets, onCheckedChange = { showSecrets = it })
                                    Text("Show hidden keys", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                }
                                Button(
                                    enabled = !isBusy,
                                    onClick = {
                                        saveSettings()
                                        if (fcmToken.isBlank()) {
                                            requestTokenRefresh(appCtx)
                                            setBanner("Saved. Waiting for FCM token — tap Refresh Token then Register.", true)
                                            return@Button
                                        }
                                        isBusy = true
                                        setBanner("Registering device...")
                                        scope.launch {
                                            val res = callEdgeFunction(
                                                supabaseUrl,
                                                anonKey,
                                                passcode,
                                                JSONObject()
                                                    .put("action", "register")
                                                    .put("device_id", deviceId)
                                                    .put("display_name", displayName.trim().ifEmpty { "Omni Device" })
                                                    .put("fcm_token", fcmToken)
                                            )
                                            isBusy = false
                                            res.onSuccess {
                                                bridge.vibrate(50L)
                                                setBanner("Device registered!")
                                                bridge.showToast("Registered!")
                                            }.onFailure { err ->
                                                setBanner("Register failed: ${err.message}", true)
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0891B2)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Save & Register Device", color = Color.White)
                                }
                            }
                        }

                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192A)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("FCM Identity", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Device ID: $deviceId", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Text(
                                    if (fcmToken.isNotBlank()) "Token: ${fcmToken.take(26)}…${fcmToken.takeLast(10)}"
                                    else if (tokenError.isNotBlank()) "Error: $tokenError"
                                    else "Token: Not fetched yet",
                                    color = if (fcmToken.isNotBlank()) Color(0xFF34D399) else Color(0xFFFCA5A5),
                                    fontSize = 12.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            requestTokenRefresh(appCtx)
                                            reloadLocalState()
                                            setBanner("Requested fresh FCM token.")
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Refresh Token", color = Color.White, fontSize = 12.sp)
                                    }
                                    Button(
                                        enabled = fcmToken.isNotBlank(),
                                        onClick = {
                                            bridge.copyToClipboard(fcmToken)
                                            bridge.showToast("FCM Token Copied")
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Copy Token", color = Color.White, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun FreeFacebookTab(
        initialUrl: String,
        onOpenToolsSync: () -> Unit
    ) {
        var webViewRef by remember { mutableStateOf<WebView?>(null) }
        var currentUrl by remember { mutableStateOf(initialUrl) }
        var loadProgress by remember { mutableIntStateOf(0) }
        var isLoading by remember { mutableStateOf(true) }
        var webError by remember { mutableStateOf("") }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF070D17))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0B1322))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable {
                        if (webViewRef?.canGoBack() == true) webViewRef?.goBack()
                    }
                ) {
                    Text("←", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                }
                Surface(
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable {
                        webError = ""
                        webViewRef?.reload()
                    }
                ) {
                    Text("↻", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                }
                Surface(
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable {
                        webError = ""
                        webViewRef?.loadUrl(initialUrl)
                    }
                ) {
                    Text("Home", color = Color(0xFF7DD3FC), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                }
                Text(
                    currentUrl.removePrefix("https://").removePrefix("http://"),
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = Color(0xFF059669),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable { onOpenToolsSync() }
                ) {
                    Text("Sync Chat", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                }
            }

            if (isLoading) {
                LinearProgressIndicator(
                    progress = { (loadProgress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = Color(0xFF22D3EE),
                    trackColor = Color(0xFF0B1322)
                )
            }

            if (webError.isNotBlank()) {
                Surface(
                    color = Color(0xFF3F1A22),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            webError,
                            color = Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "Retry",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable {
                                    webError = ""
                                    webViewRef?.loadUrl(currentUrl)
                                }
                                .padding(start = 10.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(android.graphics.Color.WHITE)
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.userAgentString = settings.userAgentString.replace("; wv", "")
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                    isLoading = newProgress in 1..99
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val u = request?.url?.toString().orEmpty()
                                    return !(u.startsWith("http://") || u.startsWith("https://"))
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: android.graphics.Bitmap?
                                ) {
                                    isLoading = true
                                    webError = ""
                                    if (!url.isNullOrBlank()) currentUrl = url
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    if (!url.isNullOrBlank()) currentUrl = url
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        isLoading = false
                                        webError = "Load error (${error?.errorCode}): ${error?.description}"
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?
                                ) {
                                    if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                                        webError = "HTTP ${errorResponse?.statusCode}: ${errorResponse?.reasonPhrase}"
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    isLoading = false
                                    webError = "SSL error (${error?.primaryError})"
                                }
                            }
                            loadUrl(initialUrl)
                            webViewRef = this
                        }
                    }
                )
            }
        }
    }
}