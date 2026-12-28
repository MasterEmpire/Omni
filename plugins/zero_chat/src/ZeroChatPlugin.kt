package com.omni.plugin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val PREFS_NAME = "zero_chat_prefs"
private const val ACTION_EVENT = "com.omni.hub.ZERO_CHAT_EVENT"
private const val ACTION_REFRESH_TOKEN = "com.omni.hub.action.ZERO_CHAT_REFRESH_TOKEN"
private const val DEFAULT_SUPABASE_URL = "https://srcynzxpodjfvcydqipt.supabase.co"

private data class ZeroInboxItem(
    val id: String,
    val senderName: String,
    val body: String,
    val transport: String,
    val ts: Long,
    val receivedAt: Long = 0L
)

private data class ZeroDeviceItem(
    val deviceId: String,
    val displayName: String,
    val lastSeenAt: String
)

private data class ZeroServerMessage(
    val id: String,
    val body: String,
    val transport: String,
    val status: String,
    val fcmMessageId: String,
    val errorMessage: String,
    val createdAt: String
)

class ZeroChatPlugin : PluginEntry() {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF090F1A),
                        surface = Color(0xFF111B2E),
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
                    add(
                        ZeroInboxItem(
                            id = obj.optString("id"),
                            senderName = obj.optString("sender_name", "Zero Chat"),
                            body = obj.optString("body"),
                            transport = obj.optString("transport", "fcm_direct"),
                            ts = obj.optLong("ts", System.currentTimeMillis()),
                            receivedAt = obj.optLong("received_at", 0L)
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
            return@withContext Result.failure(IllegalArgumentException("Fill Supabase URL, Anon Key, and Passcode in Setup first."))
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
                    val err = json.optString("error", "HTTP ${resp.code}: ${raw.take(180)}")
                    Result.failure(RuntimeException(err))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Composable
    private fun ZeroChatScreen(appCtx: Context, bridge: HostBridge) {
        val prefs = remember { appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
        val scope = rememberCoroutineScope()

        var selectedTab by remember { mutableIntStateOf(0) }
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
        var devices by remember { mutableStateOf<List<ZeroDeviceItem>>(emptyList()) }
        var targetDeviceId by remember { mutableStateOf(deviceId) }
        var outgoingText by remember { mutableStateOf("Zero-balance test ping!") }
        var serverMessages by remember { mutableStateOf<List<ZeroServerMessage>>(emptyList()) }
        var lastFetchReport by remember { mutableStateOf("Not fetched yet") }
        var selectedDelaySec by remember { mutableIntStateOf(30) }
        var lastLoopbackId by remember { mutableStateOf("") }
        var statusBanner by remember { mutableStateOf("Ready. Tap Setup or Test Send.") }
        var isBusy by remember { mutableStateOf(false) }

        val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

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
                .apply()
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

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF090F1A))
                .statusBarsPadding()
                .imePadding()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Zero Chat",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        if (fcmToken.isNotBlank()) "FCM Ready • mtalk:5228" else "Waiting for FCM Token...",
                        fontSize = 12.sp,
                        color = if (fcmToken.isNotBlank()) Color(0xFF34D399) else Color(0xFFFBBF24)
                    )
                }
                Button(
                    onClick = { bridge.close() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Exit", color = Color.White, fontSize = 13.sp)
                }
            }

            // Status Bar
            Surface(
                color = Color(0xFF111B2E),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = statusBanner,
                    color = Color(0xFFBAE6FD),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            Spacer(Modifier.height(10.dp))

            // Tabs
            val tabs = listOf("Inbox (${inbox.size})", "Test Send", "Setup")
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color(0xFF0F172A),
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
                                color = if (selectedTab == idx) Color(0xFF22D3EE) else Color(0xFF94A3B8)
                            )
                        }
                    )
                }
            }

            // Body
            when (selectedTab) {
                // TAB 0: INBOX
                0 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    requestTokenRefresh(appCtx)
                                    reloadLocalState()
                                    statusBanner = "Refreshed local inbox & requested FCM token."
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Refresh", color = Color.White, fontSize = 13.sp)
                            }
                            Button(
                                onClick = {
                                    prefs.edit().putString("inbox_json", "[]").apply()
                                    reloadLocalState()
                                    statusBanner = "Local inbox cleared."
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3F1D2E)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Clear", color = Color(0xFFFDA4AF), fontSize = 13.sp)
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        if (inbox.isEmpty()) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        "No incoming pushes yet",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "1. Configure Setup & register this phone.\n2. Send a Test Push on Wi-Fi or from another phone.\n3. Switch to 0-balance mobile data and watch pushes land here!",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(inbox, key = { "${it.id}_${it.ts}" }) { msg ->
                                    val badgeColor = when (msg.transport) {
                                        "meta_webhook" -> Color(0xFF1D4ED8)
                                        "fcm_direct" -> Color(0xFF047857)
                                        else -> Color(0xFF6D28D9)
                                    }
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    msg.senderName,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp
                                                )
                                                Surface(
                                                    color = badgeColor,
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        msg.transport,
                                                        color = Color.White,
                                                        fontSize = 10.sp,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Text(msg.body, color = Color(0xFFE2E8F0), fontSize = 14.sp)
                                            Spacer(Modifier.height(6.dp))
                                            val transitLabel = if (msg.receivedAt >= msg.ts && msg.ts > 0L && (msg.receivedAt - msg.ts) < 300_000L) {
                                                val sec = (msg.receivedAt - msg.ts) / 1000.0
                                                " • FCM transit ${String.format(Locale.US, "%.1fs", sec)}"
                                            } else {
                                                ""
                                            }
                                            Text(
                                                timeFmt.format(Date(msg.ts)) + transitLabel + if (msg.id.isNotBlank()) " • #${msg.id.take(6)}" else "",
                                                color = Color(0xFF64748B),
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 1: TEST SEND
                1 -> {
                    fun runServerFetch() {
                        saveSettings()
                        isBusy = true
                        lastFetchReport = "Fetching from Supabase..."
                        statusBanner = "Running real HTTPS fetch to Supabase..."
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
                            val elapsedMs = System.currentTimeMillis() - startedAt
                            isBusy = false
                            res.onSuccess { json ->
                                val arr = json.optJSONArray("messages") ?: JSONArray()
                                val parsed = buildList {
                                    for (i in 0 until arr.length()) {
                                        val o = arr.optJSONObject(i) ?: continue
                                        add(
                                            ZeroServerMessage(
                                                id = o.optString("id"),
                                                body = o.optString("body"),
                                                transport = o.optString("transport"),
                                                status = o.optString("status"),
                                                fcmMessageId = o.optString("fcm_message_id"),
                                                errorMessage = o.optString("error_message"),
                                                createdAt = o.optString("created_at")
                                            )
                                        )
                                    }
                                }
                                serverMessages = parsed
                                lastFetchReport = "OK • ${elapsedMs}ms • ${parsed.size} row(s) fetched from Supabase"
                                statusBanner = "Fetch succeeded in ${elapsedMs}ms (${parsed.size} server message(s))."
                                bridge.vibrate(40L)
                            }.onFailure { err ->
                                lastFetchReport = "FAILED • ${elapsedMs}ms • ${err.message}"
                                statusBanner = "Fetch failed: ${err.message}"
                            }
                        }
                    }

                    fun runPush(recipient: String, text: String, delaySec: Int, isLoopback: Boolean) {
                        if (text.isBlank()) {
                            statusBanner = "Type a message first."
                            return
                        }
                        saveSettings()
                        isBusy = true
                        statusBanner = if (delaySec > 0) {
                            "Scheduling real FCM push (${delaySec}s server delay)..."
                        } else {
                            "Sending FCM push via Supabase..."
                        }
                        scope.launch {
                            val payload = JSONObject()
                                .put("action", "send_push")
                                .put("sender_device_id", deviceId)
                                .put("sender_name", displayName.trim().ifEmpty { "Omni Device" })
                                .put("recipient_device_id", recipient)
                                .put("body", text)
                                .put("delay_seconds", delaySec)
                            if (isLoopback) {
                                payload.put("test_mode", "self_loopback")
                            }
                            val res = callEdgeFunction(supabaseUrl, anonKey, passcode, payload)
                            isBusy = false
                            res.onSuccess {
                                val msgId = it.optString("message_id")
                                if (isLoopback && msgId.isNotBlank()) {
                                    lastLoopbackId = msgId
                                }
                                bridge.vibrate(60L)
                                if (it.optBoolean("queued", false)) {
                                    statusBanner = "QUEUED #${msgId.take(6)}! Turn Wi-Fi OFF now—server fires real FCM in ${it.optInt("delay_seconds", delaySec)}s!"
                                    bridge.showToast("Queued! Switch to 0-balance SIM now!")
                                } else {
                                    statusBanner = "Push dispatched #${msgId.take(6)} • FCM: ${it.optString("fcm_message_id").takeLast(12)}"
                                    bridge.showToast("FCM Push Sent!")
                                }
                            }.onFailure { err ->
                                statusBanner = "Send failed: ${err.message}"
                            }
                        }
                    }

                    val loopbackServerRow = if (lastLoopbackId.isNotBlank()) {
                        serverMessages.find { it.id == lastLoopbackId }
                    } else null
                    val loopbackArrivedLocal = lastLoopbackId.isNotBlank() && inbox.any { it.id == lastLoopbackId }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Single-Phone Real Loopback Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "1-Phone Real Loopback Test (You → You)",
                                    color = Color(0xFFFBBF24),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    "1. Pick a server delay below and tap Queue Loopback Push while online.\n2. Immediately turn Wi-Fi OFF and leave only your 0-balance SIM data ON.\n3. Wait for Supabase to fire a REAL FCM push down mtalk:5228.",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(0, 15, 30, 60).forEach { sec ->
                                        val selected = selectedDelaySec == sec
                                        Surface(
                                            color = if (selected) Color(0xFFD97706) else Color(0xFF0F172A),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { selectedDelaySec = sec }
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(vertical = 8.dp)
                                            ) {
                                                Text(
                                                    "${sec}s",
                                                    color = Color.White,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                                )
                                            }
                                        }
                                    }
                                }

                                Button(
                                    enabled = !isBusy,
                                    onClick = {
                                        val stamp = timeFmt.format(Date())
                                        val text = "Loopback test ($stamp, ${selectedDelaySec}s delay) — real FCM via Supabase"
                                        runPush(deviceId, text, selectedDelaySec, isLoopback = true)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        if (selectedDelaySec == 0) "Send Real Self-Push Now" else "Queue Real Self-Push (${selectedDelaySec}s Delay)",
                                        color = Color.White
                                    )
                                }

                                if (lastLoopbackId.isNotBlank()) {
                                    HorizontalDivider(color = Color(0xFF1E293B))
                                    Text(
                                        "Proof Tracker • #${lastLoopbackId.take(6)}",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val serverStatusText = when {
                                            loopbackServerRow?.status == "pushed" -> "SERVER: PUSHED"
                                            loopbackServerRow?.status == "failed" -> "SERVER: FAILED"
                                            loopbackServerRow?.status == "queued" -> "SERVER: QUEUED"
                                            else -> "SERVER: TAP FETCH"
                                        }
                                        val serverColor = when (loopbackServerRow?.status) {
                                            "pushed" -> Color(0xFF047857)
                                            "failed" -> Color(0xFF991B1B)
                                            "queued" -> Color(0xFF92400E)
                                            else -> Color(0xFF334155)
                                        }
                                        Surface(
                                            color = serverColor,
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                serverStatusText,
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                        Surface(
                                            color = if (loopbackArrivedLocal) Color(0xFF047857) else Color(0xFF334155),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                if (loopbackArrivedLocal) "PHONE: RECEIVED" else "PHONE: WAITING",
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Real Server Fetch Diagnostic Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "Real Server Fetch Test (Pull from Supabase)",
                                    color = Color(0xFF22D3EE),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    "Tries a real HTTPS pull right now on whichever network is active. Run this on 0-balance SIM data to verify if fetching works too!",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                                Button(
                                    enabled = !isBusy,
                                    onClick = { runServerFetch() },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7490)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Fetch Server Messages", color = Color.White)
                                }
                                Surface(
                                    color = Color(0xFF0F172A),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        lastFetchReport,
                                        color = if (lastFetchReport.startsWith("OK")) Color(0xFF34D399)
                                        else if (lastFetchReport.startsWith("FAILED")) Color(0xFFFCA5A5)
                                        else Color(0xFF94A3B8),
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                                if (serverMessages.isNotEmpty()) {
                                    HorizontalDivider(color = Color(0xFF1E293B))
                                    serverMessages.take(8).forEach { sMsg ->
                                        val sBadgeColor = when (sMsg.status) {
                                            "pushed" -> Color(0xFF047857)
                                            "failed" -> Color(0xFF991B1B)
                                            else -> Color(0xFF92400E)
                                        }
                                        Surface(
                                            color = Color(0xFF0F172A),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        "#${sMsg.id.take(6)} • ${sMsg.transport}",
                                                        color = Color(0xFFCBD5E1),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Surface(
                                                        color = sBadgeColor,
                                                        shape = RoundedCornerShape(4.dp)
                                                    ) {
                                                        Text(
                                                            sMsg.status.uppercase(Locale.US),
                                                            color = Color.White,
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    sMsg.body,
                                                    color = Color(0xFFE2E8F0),
                                                    fontSize = 12.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (sMsg.errorMessage.isNotBlank()) {
                                                    Text(
                                                        "Error: ${sMsg.errorMessage}",
                                                        color = Color(0xFFFCA5A5),
                                                        fontSize = 10.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                } else if (sMsg.fcmMessageId.isNotBlank()) {
                                                    Text(
                                                        "FCM: ${sMsg.fcmMessageId.takeLast(18)}",
                                                        color = Color(0xFF64748B),
                                                        fontSize = 10.sp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Standard Custom Send Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "Send Custom FCM Push",
                                    color = Color(0xFF22D3EE),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    "Target: " + (devices.find { it.deviceId == targetDeviceId }?.displayName ?: "This Phone (Self-Test)"),
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 12.sp
                                )

                                OutlinedTextField(
                                    value = outgoingText,
                                    onValueChange = { outgoingText = it },
                                    label = { Text("Message Text") },
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = 4
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = { runPush(targetDeviceId, outgoingText.trim(), selectedDelaySec, isLoopback = (targetDeviceId == deviceId)) },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0891B2)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Send Push", color = Color.White)
                                    }

                                    Button(
                                        enabled = !isBusy,
                                        onClick = {
                                            saveSettings()
                                            isBusy = true
                                            statusBanner = "Loading registered devices..."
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
                                                    val parsed = buildList {
                                                        for (i in 0 until arr.length()) {
                                                            val o = arr.optJSONObject(i) ?: continue
                                                            add(
                                                                ZeroDeviceItem(
                                                                    deviceId = o.optString("device_id"),
                                                                    displayName = o.optString("display_name", "Device"),
                                                                    lastSeenAt = o.optString("last_seen_at")
                                                                )
                                                            )
                                                        }
                                                    }
                                                    devices = parsed
                                                    statusBanner = "Loaded ${parsed.size} registered device(s)."
                                                }.onFailure { err ->
                                                    statusBanner = "Device load failed: ${err.message}"
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Devices", color = Color.White)
                                    }
                                }

                                if (devices.isNotEmpty()) {
                                    HorizontalDivider(color = Color(0xFF1E293B))
                                    Text("Pick Target Device:", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                    devices.forEach { dev ->
                                        val isSelected = dev.deviceId == targetDeviceId
                                        Surface(
                                            color = if (isSelected) Color(0xFF0E7490) else Color(0xFF0F172A),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { targetDeviceId = dev.deviceId }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    dev.displayName + if (dev.deviceId == deviceId) " (You)" else "",
                                                    color = Color.White,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                                )
                                                Text(
                                                    dev.deviceId.take(6),
                                                    color = Color(0xFFCBD5E1),
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Meta Free Mode Outbound Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "Zero-Balance Outbound Reply Test",
                                    color = Color(0xFF34D399),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    "Tap below on 0-balance mobile data to open your Facebook Page bot on free.facebook.com. Message the Page—Meta forwards it to Supabase, which pushes it right back to this Inbox via FCM!",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                                Button(
                                    onClick = {
                                        try {
                                            val url = fbPageUrl.trim().ifEmpty { "https://free.facebook.com/" }
                                            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                            }
                                            appCtx.startActivity(i)
                                        } catch (e: Exception) {
                                            bridge.showToast("Could not open browser: ${e.message}")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Open free.facebook.com Bot", color = Color.White)
                                }
                            }
                        }
                    }
                }
                // TAB 2: SETUP
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "Client Credentials (Safe for App)",
                                    color = Color(0xFF22D3EE),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    "Never paste service_role, Firebase private key, or Meta page tokens here—keep those inside Supabase Edge Function Secrets.",
                                    color = Color(0xFFFBBF24),
                                    fontSize = 11.sp
                                )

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

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Checkbox(
                                        checked = showSecrets,
                                        onCheckedChange = { showSecrets = it }
                                    )
                                    Text("Show hidden keys", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                }

                                Button(
                                    enabled = !isBusy,
                                    onClick = {
                                        saveSettings()
                                        if (fcmToken.isBlank()) {
                                            requestTokenRefresh(appCtx)
                                            statusBanner = "Settings saved. Waiting for FCM token—tap Refresh Token and try Register again."
                                            return@Button
                                        }
                                        isBusy = true
                                        statusBanner = "Registering device in Supabase..."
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
                                                bridge.vibrate(60L)
                                                statusBanner = "Device registered! Ready to receive FCM pushes."
                                                bridge.showToast("Registered!")
                                            }.onFailure { err ->
                                                statusBanner = "Register failed: ${err.message}"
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

                        // Token Status Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111B2E)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "Device Identity & FCM Token",
                                    color = Color(0xFF22D3EE),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text("Device ID: $deviceId", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Text(
                                    if (fcmToken.isNotBlank()) "Token: ${fcmToken.take(28)}...${fcmToken.takeLast(10)}"
                                    else if (tokenError.isNotBlank()) "Token error: $tokenError"
                                    else "Token: Not fetched yet",
                                    color = if (fcmToken.isNotBlank()) Color(0xFF34D399) else Color(0xFFFCA5A5),
                                    fontSize = 12.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            requestTokenRefresh(appCtx)
                                            reloadLocalState()
                                            statusBanner = "Requested fresh FCM token from host."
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
}