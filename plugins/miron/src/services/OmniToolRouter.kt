package com.omni.plugin.miron.services

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.hub.api.HostBridge
import com.omni.hub.api.NotificationDispatcher
import com.omni.plugin.miron.model.HudCardItem
import com.omni.plugin.miron.model.McpToolSchema
import com.omni.plugin.miron.model.MironConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ToolExecutionOutcome(
    val toolName: String,
    val responseJson: JSONObject,
    val summaryText: String,
    val connectUrl: String? = null
)

class OmniToolRouter(
    private val context: Context,
    private val bridge: HostBridge,
    private val memoryManager: MironMemoryManager? = null,
    private val screenCaptureEngine: ScreenCaptureEngine? = null,
    private val onEndSessionRequested: (() -> Unit)? = null,
    private val onToggleScreenStream: ((Boolean) -> Unit)? = null,
    private val onPushVideoFrame: ((ByteArray) -> Unit)? = null,
    private val onSpawnHudCards: ((List<HudCardItem>) -> Unit)? = null,
    private val onClearHud: (() -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile var cachedMcpTools: List<McpToolSchema> = emptyList()
        private set

    @Volatile private var activeEndpoints: Map<String, McpEndpointConfig> = emptyMap()

    fun buildActiveEndpoints(config: MironConfig): List<McpEndpointConfig> {
        val list = mutableListOf<McpEndpointConfig>()
        if (config.composioEnabled && config.composioConsumerKey.isNotBlank()) {
            list.add(
                McpEndpointConfig(
                    serverId = "composio",
                    serverName = "Composio",
                    url = config.composioMcpUrl.ifBlank { "https://connect.composio.dev/mcp" },
                    headerName = "x-consumer-api-key",
                    headerValue = config.composioConsumerKey.trim(),
                    isComposioConsumer = true
                )
            )
        }
        config.customMcpServers.filter { it.enabled && it.url.isNotBlank() }.forEach { custom ->
            list.add(
                McpEndpointConfig(
                    serverId = custom.id,
                    serverName = custom.name.ifBlank { "MCP" },
                    url = custom.url.trim(),
                    headerName = custom.authHeaderName.trim(),
                    headerValue = custom.authHeaderValue.trim(),
                    isComposioConsumer = false
                )
            )
        }
        activeEndpoints = list.associateBy { it.serverId }
        return list
    }

    fun syncAllMcpServers(config: MironConfig): Pair<List<McpToolSchema>, List<String>> {
        val endpoints = buildActiveEndpoints(config)
        val allTools = mutableListOf<McpToolSchema>()
        val statusLogs = mutableListOf<String>()
        endpoints.forEach { ep ->
            val res = McpClient.syncTools(ep)
            allTools.addAll(res.tools)
            statusLogs.add(if (res.success) "✅ ${res.message}" else "⚠️ ${ep.serverName}: ${res.message}")
        }
        cachedMcpTools = allTools
        return allTools to statusLogs
    }

    fun buildGeminiToolsArray(config: MironConfig): JSONArray {
        val declarations = JSONArray()

        // 0. Stark Holo-Canvas Visual Engine (Single Fullscreen or Multi-Panel Connected)
        if (config.starkHudEnabled) {
            declarations.put(fnDecl(
                "render_holo_canvas",
                "Render one or multiple connected bespoke dark-mode Tony Stark HTML/CSS/SVG/JS Holo-Canvas panels. For 1 visual pass title+html (renders fullscreen). For multiple connected visuals pass panels_json as a JSON array of objects: [{\"id\":\"p1\",\"title\":\"...\",\"subtitle\":\"...\",\"accent_color\":\"cyan\",\"html\":\"...\",\"connects_to\":[\"p2\"],\"connection_label\":\"feeds into\"}]. Inside JS call window.MironHUD.sendEvent('action_id', JSON.stringify(data)) when user taps buttons.",
                props = JSONObject()
                    .put("title", strProp("Visual title (required for single panel)"))
                    .put("subtitle", strProp("Short status subtitle"))
                    .put("accent_color", strProp("cyan, emerald, violet, amber, or red"))
                    .put("html", strProp("Self-contained HTML/CSS/SVG/JS for single panel (#060B12 Stark theme)"))
                    .put("panels_json", strProp("Optional JSON array string of multiple connected Holo-Canvas panels"))
                    .put("replace_existing", strProp("true to replace current HUD panels, false to append (default true)"))
            ))
            declarations.put(fnDecl(
                "clear_hud",
                "Clear all spawned Holo-Canvas panels from the workspace.",
                props = JSONObject()
            ))
        }
        // Disconnect Session Tool
        declarations.put(fnDecl(
            "end_session",
            "Disconnect and hang up the live voice session when the user asks to disconnect, hang up, stop listening, end the call/conversation, or says goodbye.",
            props = JSONObject().put("farewell_message", strProp("Short natural parting remark before disconnecting"))
        ))
        // 1. Omni Notes Connector
        if (config.omniNotesEnabled) {
            declarations.put(fnDecl(
                "omni_notes_search",
                "Search or list user's saved notes in Omni Notes.",
                props = JSONObject().put("query", strProp("Optional search keyword (leave blank to list recent notes)"))
            ))
            declarations.put(fnDecl(
                "omni_notes_create",
                "Create and save a new note inside Omni Notes.",
                props = JSONObject()
                    .put("title", strProp("Note title"))
                    .put("content", strProp("Body text of the note")),
                required = listOf("title", "content")
            ))
        }

        // 2. Ethiopian Calendar Connector
        if (config.ethiopianCalendarEnabled) {
            declarations.put(fnDecl(
                "ethiopian_calendar_list_reminders",
                "List scheduled reminders from the Ethiopian Calendar plugin.",
                props = JSONObject()
            ))
            declarations.put(fnDecl(
                "ethiopian_calendar_add_reminder",
                "Add a reminder to Ethiopian Calendar (uses Ethiopian year/month/day).",
                props = JSONObject()
                    .put("title", strProp("Reminder title"))
                    .put("note", strProp("Optional details"))
                    .put("eth_year", intProp("Ethiopian year (e.g. 2019)"))
                    .put("eth_month", intProp("Ethiopian month 1-13"))
                    .put("eth_day", intProp("Ethiopian day 1-30"))
                    .put("hour_24", intProp("24-hour Gregorian hour 0-23"))
                    .put("minute", intProp("Minute 0-59")),
                required = listOf("title", "eth_year", "eth_month", "eth_day")
            ))
        }

        // 3. Device & OS Control Connector
        if (config.deviceControlEnabled) {
            declarations.put(fnDecl(
                "device_get_status",
                "Get phone battery level, charging state, network status, storage, and hardware info.",
                props = JSONObject()
            ))
            declarations.put(fnDecl(
                "device_set_control",
                "Adjust screen brightness (0-100), media/ring/alarm volume (0-100), or vibrate.",
                props = JSONObject()
                    .put("brightness", intProp("Optional screen brightness 0-100"))
                    .put("volume_stream", strProp("Optional stream: MEDIA, RING, ALARM, NOTIFICATION"))
                    .put("volume_level", intProp("Optional volume 0-100"))
                    .put("clipboard_copy", strProp("Optional text to copy to device clipboard"))
            ))
            declarations.put(fnDecl(
                "device_read_clipboard",
                "Read current text stored in the device clipboard.",
                props = JSONObject()
            ))
            declarations.put(fnDecl(
                "device_launch_app",
                "Launch an Android app on the user's phone by package name (e.g. com.whatsapp, com.spotify.music, com.google.android.youtube).",
                props = JSONObject().put("package_name", strProp("Android package name")),
                required = listOf("package_name")
            ))
        }

        // 4. Web Fetch
        if (config.webFetchEnabled) {
            declarations.put(fnDecl(
                "web_fetch_url",
                "Fetch plain text or JSON content from a public HTTPS URL.",
                props = JSONObject().put("url", strProp("Full https:// URL to fetch")),
                required = listOf("url")
            ))
        }

        // 5. Nexus Python Engine & Phone Data Analytics
        if (config.nexusPythonEnabled && bridge.isPythonEngineAvailable()) {
            declarations.put(fnDecl(
                "run_python_code",
                "Execute Python code locally via the Nexus Python Microkernel for math, data processing, or scripting.",
                props = JSONObject().put("code", strProp("Valid Python 3 code to run")),
                required = listOf("code")
            ))
            declarations.put(fnDecl(
                "python_phone_analytics",
                "Run real Python 3 analytics over the user's phone dataset (`sms`, `calls`, `contacts`, `apps`, or `notifications`). The variable `data` (a Python list of dicts) is pre-loaded automatically at the top of your script! Use print() to output results.",
                props = JSONObject()
                    .put("dataset", strProp("sms, calls, contacts, apps, or notifications"))
                    .put("python_code", strProp("Python 3 script analyzing `data` and printing JSON or summary text"))
                    .put("days_ago", intProp("Optional filter for last N days (for sms/calls)"))
                    .put("limit", intProp("Max rows to load into Python (default 400, max 1200)")),
                required = listOf("dataset", "python_code")
            ))
        }

        // 5B. SMS, Call Logs, Contacts, Notifications & Apps Manager
        if (config.smsEnabled) {
            declarations.put(fnDecl(
                "sms_manage",
                "Query/filter SMS messages or send an SMS.",
                props = JSONObject()
                    .put("action", strProp("query or send"))
                    .put("folder", strProp("all, inbox, or sent"))
                    .put("query", strProp("Keyword in body or sender"))
                    .put("sender", strProp("Filter by sender name or phone number"))
                    .put("unread_only", boolProp("true to return only unread SMS"))
                    .put("days_ago", intProp("Optional lookback days"))
                    .put("limit", intProp("Max SMS to return (default 35)"))
                    .put("to", strProp("Recipient contact name or phone number (for send)"))
                    .put("message", strProp("SMS message text (for send)"))
                    .put("direct", boolProp("true to send directly via SmsManager, false to open SMS app")),
                required = listOf("action")
            ))
        }

        if (config.phoneCallsEnabled) {
            declarations.put(fnDecl(
                "calls_manage",
                "Filter/inspect call logs or place/dial a phone call.",
                props = JSONObject()
                    .put("action", strProp("query or call"))
                    .put("call_type", strProp("all, incoming, outgoing, missed, or rejected"))
                    .put("query", strProp("Filter by contact name or phone number"))
                    .put("days_ago", intProp("Optional lookback days"))
                    .put("min_duration_sec", intProp("Minimum call duration in seconds"))
                    .put("limit", intProp("Max call records (default 40)"))
                    .put("target", strProp("Contact name or number (for call)"))
                    .put("direct", boolProp("true to dial immediately, false to open dialer")),
                required = listOf("action")
            ))
        }

        if (config.contactsEnabled) {
            declarations.put(fnDecl(
                "contacts_manage",
                "Search device contacts or create a new contact.",
                props = JSONObject()
                    .put("action", strProp("query or add"))
                    .put("query", strProp("Search by name or phone digits"))
                    .put("starred_only", boolProp("true for favorite/starred contacts only"))
                    .put("limit", intProp("Max contacts (default 60)"))
                    .put("name", strProp("New contact name (for add)"))
                    .put("phone", strProp("New contact phone (for add)"))
                    .put("email", strProp("Optional email (for add)")),
                required = listOf("action")
            ))
        }

        if (config.appsManagerEnabled) {
            declarations.put(fnDecl(
                "apps_manage",
                "Search installed Android apps by real name or launch any app by name or package ID.",
                props = JSONObject()
                    .put("action", strProp("list or launch"))
                    .put("query", strProp("Optional app name filter"))
                    .put("include_system", boolProp("true to include system apps"))
                    .put("limit", intProp("Max apps to list (default 80)"))
                    .put("target", strProp("App name or package name to launch")),
                required = listOf("action")
            ))
        }

        if (config.notificationsEnabled) {
            declarations.put(fnDecl(
                "notifications_manage",
                "Read live or recent notifications (Telegram, WhatsApp, Gmail, Bank alerts), reply directly to messages, or dismiss notifications.",
                props = JSONObject()
                    .put("action", strProp("query, reply, dismiss, or dismiss_all"))
                    .put("active_only", boolProp("true for currently active status-bar notifications only"))
                    .put("app_query", strProp("Filter by app name or package (e.g. telegram, whatsapp)"))
                    .put("keyword", strProp("Filter by keyword in title or text"))
                    .put("limit", intProp("Max notifications (default 40)"))
                    .put("key", strProp("Notification key (required for reply or dismiss)"))
                    .put("message", strProp("Reply text (required for reply)")),
                required = listOf("action")
            ))
        }
        // 5C. Personal Telegram MTProto Connector
        if (config.telegramEnabled && config.telegramSession.isNotBlank()) {
            declarations.put(fnDecl(
                "telegram_manage",
                "Access the user's personal Telegram account via MTProto: list recent/unread chats & channels, read chat history, search across all Telegram messages, or send/reply to messages.",
                props = JSONObject()
                    .put("action", strProp("list_chats, read_chat, search, send, or me"))
                    .put("chat_id", strProp("Chat name, @username, 'me', or numeric chat ID (for read_chat or send)"))
                    .put("query", strProp("Keyword filter (for list_chats, read_chat, or global search)"))
                    .put("unread_only", boolProp("true to list only chats with unread messages"))
                    .put("limit", intProp("Max chats or messages to return (default 25)"))
                    .put("text", strProp("Message text to send (for send)"))
                    .put("reply_to_id", intProp("Optional message ID to reply to (for send)")),
                required = listOf("action")
            ))
        }
        // 5D. Android Agent Vision & Gesture Operator
        if (config.agentVisionEnabled) {
            declarations.put(fnDecl(
                "agent_toggle_screen_stream",
                "Turn real-time 1 FPS screen streaming to Miron ON or OFF.",
                props = JSONObject().put("enable", boolProp("true to start live screen streaming, false to stop")),
                required = listOf("enable")
            ))
            declarations.put(fnDecl(
                "agent_inspect_screen",
                "Capture the current screen screenshot AND simplified numbered UI button/element tree (with short IDs n1, n2... and center coordinates) to inspect the screen before tapping or typing.",
                props = JSONObject()
                    .put("include_screenshot", boolProp("true to capture & send a fresh screenshot frame (default true)"))
                    .put("include_tree", boolProp("true to include simplified interactive UI elements (default true)"))
            ))
            declarations.put(fnDecl(
                "agent_act",
                "Execute physical Android gestures or UI actions on the screen: tap, long_press, swipe, drag, draw, type, back, home, recents, or notifications.",
                props = JSONObject()
                    .put("action", strProp("tap, long_press, swipe, drag, draw, type, back, home, recents, or notifications"))
                    .put("node_id", strProp("Optional element ID from agent_inspect_screen e.g. 'n3' (for tap, long_press, or type)"))
                    .put("x", intProp("Start X coordinate in pixels"))
                    .put("y", intProp("Start Y coordinate in pixels"))
                    .put("end_x", intProp("End X coordinate in pixels (for swipe or drag)"))
                    .put("end_y", intProp("End Y coordinate in pixels (for swipe or drag)"))
                    .put("direction", strProp("Optional swipe shortcut: up, down, left, right"))
                    .put("points_json", strProp("JSON array of [x,y] points for multi-point 'draw' gesture e.g. [[200,500],[500,500],[500,900]]"))
                    .put("text", strProp("Text to type into node_id or focused input (for 'type')"))
                    .put("submit", boolProp("true to press Enter after typing"))
                    .put("duration_ms", intProp("Optional gesture duration in ms")),
                required = listOf("action")
            ))
        }
        // 5E. Cognitive Memory & Session Continuity Tools
        if (config.memoryEnabled && memoryManager != null) {
            declarations.put(fnDecl(
                "memory_recall",
                "Retrieve full details from Miron's memory: pass `id` from the Procedural or Episodic catalog to get full playbook steps/story, or search by `query` and `type` ('all', 'semantic', 'episodic', 'procedural', 'working', 'sessions').",
                props = JSONObject()
                    .put("id", strProp("Exact memory ID from boot catalog e.g. 'p_1234'"))
                    .put("query", strProp("Keyword search query"))
                    .put("type", strProp("all, semantic, episodic, procedural, working, or sessions"))
                    .put("limit", intProp("Max results (default 10)"))
            ))
            declarations.put(fnDecl(
                "memory_manage",
                "Save, update, pin, or delete cognitive memories. STRICT WORTHINESS RULE: only save reusable multi-step shortcuts ('procedural' with verified steps_json + worthiness_reason), meaningful milestones ('episodic'), user facts/preferences ('semantic'), or active task state ('working'). Never save trivial chatter.",
                props = JSONObject()
                    .put("action", strProp("save, update, delete, pin, unpin, or clear_working"))
                    .put("id", strProp("Optional memory ID (required for delete/pin)"))
                    .put("memory_type", strProp("working, semantic, episodic, or procedural"))
                    .put("title", strProp("Concise title"))
                    .put("content", strProp("Detailed summary, preference, or task state"))
                    .put("steps_json", strProp("JSON array string of verified ordered steps (required for procedural shortcuts)"))
                    .put("tags", strProp("Comma-separated tags e.g. 'telegram,contacts'"))
                    .put("importance", intProp("1 to 10 (episodic/procedural < 4 rejected)"))
                    .put("pinned", boolProp("true for permanent high-priority semantic rules"))
                    .put("worthiness_reason", strProp("Why this is genuinely worth remembering long-term")),
                required = listOf("action")
            ))
            declarations.put(fnDecl(
                "session_checkpoint",
                "Update the current session's rolling summary, completed actions, and open loops mid-conversation.",
                props = JSONObject()
                    .put("summary", strProp("Concise rolling summary of progress so far"))
                    .put("completed_actions", strProp("Comma-separated list of checks/tasks already done"))
                    .put("open_loops", strProp("Comma-separated list of pending items")),
                required = listOf("summary")
            ))
        }

        // 6. Supabase Direct Connector
        if (config.supabaseDirectEnabled && config.supabaseUrl.isNotBlank() && config.supabaseAnonKey.isNotBlank()) {
            declarations.put(fnDecl(
                "supabase_query_table",
                "Query rows from a Supabase Postgres table via PostgREST.",
                props = JSONObject()
                    .put("table", strProp("Table name"))
                    .put("select", strProp("Columns to select, default '*'"))
                    .put("filter_query", strProp("Optional PostgREST filter e.g. 'is_active=eq.true'"))
                    .put("limit", intProp("Max rows to return (default 20)")),
                required = listOf("table")
            ))
            declarations.put(fnDecl(
                "supabase_insert_row",
                "Insert a JSON row object into a Supabase table.",
                props = JSONObject()
                    .put("table", strProp("Table name"))
                    .put("row_json", strProp("JSON object string representing the row")),
                required = listOf("table", "row_json")
            ))
            declarations.put(fnDecl(
                "supabase_call_rpc",
                "Invoke a Supabase SQL RPC function.",
                props = JSONObject()
                    .put("function_name", strProp("RPC function name"))
                    .put("params_json", strProp("JSON object string of arguments")),
                required = listOf("function_name")
            ))
        }

        // 7. Synced MCP Tools (Composio + Custom MCP)
        cachedMcpTools.forEach { mcpTool ->
            val decl = JSONObject().apply {
                put("name", mcpTool.geminiName)
                put("description", mcpTool.description)
                put("behavior", "NON_BLOCKING")
                put("parametersJsonSchema", JSONObject(mcpTool.parametersJson))
            }
            declarations.put(decl)
        }

        // 8. User's Custom Tool Definitions JSON
        if (config.customToolsEnabled && config.customToolsJson.isNotBlank()) {
            try {
                val arr = JSONArray(config.customToolsJson.trim())
                for (i in 0 until arr.length()) {
                    val rawObj = arr.optJSONObject(i) ?: continue
                    if (rawObj.optString("name").isNotBlank()) {
                        val copy = JSONObject(rawObj.toString())
                        if (!copy.has("behavior")) copy.put("behavior", "NON_BLOCKING")
                        declarations.put(copy)
                    }
                }
            } catch (_: Exception) {}
        }

        val toolsArr = JSONArray()
        if (declarations.length() > 0) {
            toolsArr.put(JSONObject().put("functionDeclarations", declarations))
        }
        if (config.googleSearchEnabled && config.modelId != "gemini-4-live-translate") {
            toolsArr.put(JSONObject().put("googleSearch", JSONObject()))
        }
        return toolsArr
    }

    suspend fun executeToolCall(
        name: String,
        args: JSONObject,
        config: MironConfig
    ): ToolExecutionOutcome {
        val outcome = when (name) {
            "render_holo_canvas" -> execHoloCanvas(args)
            "clear_hud" -> {
                mainHandler.post { onClearHud?.invoke() }
                wrapOutcome(name, """{"status":"cleared"}""")
            }
            "end_session" -> {
                val farewell = args.optString("farewell_message", "Goodbye! Disconnecting now.")
                mainHandler.postDelayed({
                    onEndSessionRequested?.invoke()
                }, 1400L)
                wrapOutcome(name, JSONObject().put("status", "session_ended").put("farewell", farewell).toString())
            }
            "omni_notes_search" -> execNotesSearch(args.optString("query", ""))
            "omni_notes_create" -> execNotesCreate(args.optString("title", "Miron Note"), args.optString("content", ""))
            "ethiopian_calendar_list_reminders" -> execCalendarList()
            "ethiopian_calendar_add_reminder" -> execCalendarAdd(args)
            "device_get_status" -> execDeviceStatus()
            "device_set_control" -> execDeviceControl(args)
            "device_read_clipboard" -> execReadClipboard()
            "device_launch_app" -> wrapOutcome(name, PhoneDataBridge.launchAppSmart(context, bridge, args.optString("package_name", "")))
            "web_fetch_url" -> execWebFetch(args.optString("url", ""))
            "run_python_code" -> execPython(args.optString("code", ""))
            "python_phone_analytics" -> {
                val res = PhoneDataBridge.runPythonAnalytics(
                    context,
                    bridge,
                    args.optString("dataset", ""),
                    args.optString("python_code", ""),
                    args.optInt("days_ago", 0),
                    args.optInt("limit", 400)
                )
                wrapOutcome(name, res)
            }
            "sms_manage" -> {
                val act = args.optString("action", "query").lowercase()
                val res = if (act == "send") {
                    PhoneDataBridge.sendSms(context, bridge, args.optString("to", ""), args.optString("message", ""), args.optBoolean("direct", false))
                } else {
                    PhoneDataBridge.querySms(
                        context,
                        bridge,
                        args.optString("folder", "all"),
                        args.optString("query", ""),
                        args.optString("sender", ""),
                        args.optBoolean("unread_only", false),
                        args.optInt("days_ago", 0),
                        args.optInt("limit", 35)
                    )
                }
                wrapOutcome(name, res)
            }
            "calls_manage" -> {
                val act = args.optString("action", "query").lowercase()
                val res = if (act == "call") {
                    PhoneDataBridge.placeOrDialCall(context, bridge, args.optString("target", ""), args.optBoolean("direct", false))
                } else {
                    PhoneDataBridge.queryCallLogs(
                        context,
                        bridge,
                        args.optString("call_type", "all"),
                        args.optString("query", ""),
                        args.optInt("days_ago", 0),
                        args.optInt("min_duration_sec", 0),
                        args.optInt("limit", 40)
                    )
                }
                wrapOutcome(name, res)
            }
            "contacts_manage" -> {
                val act = args.optString("action", "query").lowercase()
                val res = if (act == "add") {
                    PhoneDataBridge.addContact(context, bridge, args.optString("name", ""), args.optString("phone", ""), args.optString("email", ""))
                } else {
                    PhoneDataBridge.queryContacts(context, bridge, args.optString("query", ""), args.optBoolean("starred_only", false), args.optInt("limit", 60))
                }
                wrapOutcome(name, res)
            }
            "apps_manage" -> {
                val act = args.optString("action", "list").lowercase()
                val res = if (act == "launch") {
                    PhoneDataBridge.launchAppSmart(context, bridge, args.optString("target", ""))
                } else {
                    PhoneDataBridge.queryInstalledApps(context, args.optString("query", ""), args.optBoolean("include_system", false), args.optInt("limit", 80))
                }
                wrapOutcome(name, res)
            }
            "notifications_manage" -> {
                val act = args.optString("action", "query").lowercase()
                when (act) {
                    "reply" -> {
                        val ok = NotificationDispatcher.replyToNotification(context, args.optString("key", ""), args.optString("message", ""))
                        wrapOutcome(name, JSONObject().put("replied", ok).toString())
                    }
                    "dismiss" -> {
                        val ok = NotificationDispatcher.dismissNotification(args.optString("key", ""))
                        wrapOutcome(name, JSONObject().put("dismissed", ok).toString())
                    }
                    "dismiss_all" -> {
                        val ok = NotificationDispatcher.dismissAllNotifications()
                        wrapOutcome(name, JSONObject().put("dismissed_all", ok).toString())
                    }
                    else -> {
                        val (res, settingsUri) = PhoneDataBridge.queryNotifications(
                            context,
                            args.optBoolean("active_only", false),
                            args.optString("app_query", ""),
                            args.optString("keyword", ""),
                            args.optInt("limit", 40)
                        )
                        ToolExecutionOutcome(
                            toolName = name,
                            responseJson = JSONObject().put("output", res.take(14000)),
                            summaryText = res.take(260),
                            connectUrl = settingsUri
                        )
                    }
                }
            }
            "telegram_manage" -> {
                val act = args.optString("action", "list_chats").lowercase()
                val reqObj = JSONObject().apply {
                    when (act) {
                        "me" -> put("action", "get_me")
                        "read_chat" -> {
                            put("action", "get_history")
                            put("chatId", args.optString("chat_id", "me"))
                            put("query", args.optString("query", ""))
                            put("limit", args.optInt("limit", 25))
                        }
                        "search" -> {
                            put("action", "search_messages")
                            put("query", args.optString("query", ""))
                            put("limit", args.optInt("limit", 25))
                        }
                        "send" -> {
                            put("action", "send_message")
                            put("chatId", args.optString("chat_id", "me"))
                            put("text", args.optString("text", ""))
                            if (args.has("reply_to_id")) put("replyToMessageId", args.optInt("reply_to_id"))
                        }
                        else -> {
                            put("action", "list_dialogs")
                            put("query", args.optString("query", ""))
                            put("unreadOnly", args.optBoolean("unread_only", false))
                            put("limit", args.optInt("limit", 25))
                        }
                    }
                }
                val res = TelegramMtprotoClient.invoke(bridge, config, reqObj)
                wrapOutcome(name, res.toString())
            }
            "agent_toggle_screen_stream" -> {
                val enable = args.optBoolean("enable", true)
                mainHandler.post { onToggleScreenStream?.invoke(enable) }
                wrapOutcome(name, JSONObject().put("screen_stream_requested", enable).toString())
            }
            "agent_inspect_screen" -> execAgentInspectScreen(
                includeShot = args.optBoolean("include_screenshot", true),
                includeTree = args.optBoolean("include_tree", true)
            )
            "agent_act" -> execAgentAct(args)
            "memory_recall" -> {
                val res = memoryManager?.recall(
                    config,
                    args.optString("query", ""),
                    args.optString("type", "all"),
                    args.optString("id", ""),
                    args.optInt("limit", 10)
                ) ?: """{"error":"Memory manager unavailable"}"""
                wrapOutcome(name, res)
            }
            "memory_manage" -> {
                val res = memoryManager?.manageMemory(config, args) ?: """{"error":"Memory manager unavailable"}"""
                wrapOutcome(name, res)
            }
            "session_checkpoint" -> {
                val comp = args.optString("completed_actions", "").split(',').map { it.trim() }.filter { it.isNotBlank() }
                val loops = args.optString("open_loops", "").split(',').map { it.trim() }.filter { it.isNotBlank() }
                val res = memoryManager?.updateCheckpoint(config, args.optString("summary", ""), comp, loops) ?: """{"error":"Unavailable"}"""
                wrapOutcome(name, res)
            }
            "supabase_query_table" -> {
                val res = SupabaseKeyVault.executeQuery(
                    config,
                    args.optString("table"),
                    args.optString("select", "*").ifBlank { "*" },
                    args.optString("filter_query", ""),
                    args.optInt("limit", 20)
                )
                wrapOutcome(name, res)
            }
            "supabase_insert_row" -> {
                val res = SupabaseKeyVault.executeInsert(config, args.optString("table"), args.optString("row_json", "{}"))
                wrapOutcome(name, res)
            }
            "supabase_call_rpc" -> {
                val res = SupabaseKeyVault.executeCustomRpc(config, args.optString("function_name"), args.optString("params_json", "{}"))
                wrapOutcome(name, res)
            }
            "trigger_home_webhook" -> {
                val url = args.optString("webhook_url", "")
                val cmd = args.optString("command", "")
                val res = if (url.startsWith("https://")) {
                    bridge.httpPost(url, JSONObject().put("command", cmd).toString()) ?: """{"status":"failed"}"""
                } else {
                    """{"error":"Invalid HTTPS webhook_url"}"""
                }
                wrapOutcome(name, res)
            }
            else -> {
                val mcpMatch = cachedMcpTools.find { it.geminiName == name }
                if (mcpMatch != null) {
                    val endpoint = activeEndpoints[mcpMatch.serverId]
                    if (endpoint == null) {
                        wrapOutcome(name, """{"error":"MCP server '${mcpMatch.serverName}' is not active"}""")
                    } else {
                        val augmentedArgs = if (endpoint.isComposioConsumer && config.composioAppsEnabled.isNotEmpty() && mcpMatch.originalName == "COMPOSIO_SEARCH_TOOLS") {
                            JSONObject(args.toString()).apply {
                                if (!has("session")) {
                                    put("preferred_toolkits", JSONArray(config.composioAppsEnabled.toList()))
                                }
                            }
                        } else args

                        val rawResult = McpClient.callTool(endpoint, mcpMatch.originalName, augmentedArgs)
                        val connectUrl = McpClient.extractConnectUrl(rawResult)
                        ToolExecutionOutcome(
                            toolName = name,
                            responseJson = JSONObject().put("output", rawResult.take(14000)),
                            summaryText = rawResult.take(260),
                            connectUrl = connectUrl
                        )
                    }
                } else {
                    // Custom user-declared function without local handler: acknowledge cleanly
                    val ack = JSONObject()
                        .put("status", "custom_tool_dispatched")
                        .put("tool", name)
                        .put("received_args", args)
                        .toString()
                    wrapOutcome(name, ack)
                }
            }
        }
        memoryManager?.recordToolAction(name, outcome.summaryText)
        return outcome
    }

    private fun execHoloCanvas(args: JSONObject): ToolExecutionOutcome {
        val replaceExisting = args.optString("replace_existing", "true") != "false" && args.optBoolean("replace_existing", true)
        val spawned = mutableListOf<HudCardItem>()

        val rawPanels = args.opt("panels_json")
        val panelsArr = when (rawPanels) {
            is JSONArray -> rawPanels
            is String -> runCatching { if (rawPanels.trim().startsWith("[")) JSONArray(rawPanels) else null }.getOrNull()
            else -> null
        }

        if (panelsArr != null && panelsArr.length() > 0) {
            for (i in 0 until panelsArr.length()) {
                val p = panelsArr.optJSONObject(i) ?: continue
                val connArr = p.optJSONArray("connects_to")
                val connList = if (connArr != null) {
                    (0 until connArr.length()).mapNotNull { connArr.optString(it).takeIf { s -> s.isNotBlank() } }
                } else emptyList()

                spawned.add(
                    HudCardItem(
                        id = p.optString("id", "holo_${System.currentTimeMillis()}_$i").ifBlank { "holo_${System.currentTimeMillis()}_$i" },
                        title = p.optString("title", "Holo Panel ${i + 1}"),
                        subtitle = p.optString("subtitle", ""),
                        accentColor = p.optString("accent_color", "cyan"),
                        htmlContent = p.optString("html", ""),
                        connectsTo = connList,
                        connectionLabel = p.optString("connection_label", "")
                    )
                )
            }
        } else {
            val title = args.optString("title", "Holo-Canvas")
            val html = args.optString("html", "")
            spawned.add(
                HudCardItem(
                    id = "holo_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
                    title = title,
                    subtitle = args.optString("subtitle", ""),
                    accentColor = args.optString("accent_color", "cyan"),
                    htmlContent = html
                )
            )
        }

        MironLogBuffer.log(bridge, "HUD_HOLO", "Rendered ${spawned.size} panel(s) replace=$replaceExisting")
        mainHandler.post {
            if (replaceExisting) onClearHud?.invoke()
            onSpawnHudCards?.invoke(spawned)
        }
        return wrapOutcome("render_holo_canvas", """{"status":"displayed","panel_count":${spawned.size}}""")
    }
    private suspend fun execAgentInspectScreen(includeShot: Boolean, includeTree: Boolean): ToolExecutionOutcome {
        val result = JSONObject()
        var actionUrl: String? = null

        if (includeTree) {
            val treeStr = AccessibilityDispatcher.captureSimplifiedUiTreeJson(context)
            val treeJson = runCatching { JSONObject(treeStr) }.getOrNull()
            if (treeJson != null) {
                result.put("ui_tree", treeJson)
                if (treeJson.optBoolean("needs_accessibility", false)) {
                    actionUrl = "omni://accessibility_settings"
                }
            } else {
                result.put("ui_tree", treeStr)
            }
        }

        if (includeShot && screenCaptureEngine != null) {
            val ready = screenCaptureEngine.ensureProjection()
            if (ready) {
                val jpeg = screenCaptureEngine.captureJpegBytes(quality = 74)
                if (jpeg != null && jpeg.isNotEmpty()) {
                    result.put("screenshot_sent", true)
                    result.put("screenshot_bytes", jpeg.size)
                    // Defer frame dispatch slightly so toolResponse sends first without triggering 1008
                    mainHandler.postDelayed({ onPushVideoFrame?.invoke(jpeg) }, 140L)
                } else {
                    result.put("screenshot_sent", false)
                }
            } else {
                result.put("screenshot_sent", false)
                result.put("screenshot_error", "Screen capture permission not granted")
            }
        }

        return ToolExecutionOutcome(
            toolName = "agent_inspect_screen",
            responseJson = JSONObject().put("output", result.toString().take(14000)),
            summaryText = result.toString().take(260),
            connectUrl = actionUrl
        )
    }

    private fun execAgentAct(args: JSONObject): ToolExecutionOutcome {
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            return ToolExecutionOutcome(
                toolName = "agent_act",
                responseJson = JSONObject().put("output", """{"error":"Omni Accessibility Service is disabled. Tell user to tap Enable Accessibility."}"""),
                summaryText = "Needs Accessibility Service",
                connectUrl = "omni://accessibility_settings"
            )
        }

        val act = args.optString("action", "tap").lowercase()
        val nodeId = args.optString("node_id", "").trim()
        val nodeCenter = if (nodeId.isNotEmpty()) AccessibilityDispatcher.getNodeCenter(nodeId) else null

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)

        val x = nodeCenter?.first ?: args.optDouble("x", dm.widthPixels / 2.0).toFloat()
        val y = nodeCenter?.second ?: args.optDouble("y", dm.heightPixels / 2.0).toFloat()
        val dur = args.optLong("duration_ms", 0L)

        val ok = when (act) {
            "tap", "click" -> AccessibilityDispatcher.dispatchTap(x, y, if (dur > 0) dur else 70L)
            "long_press", "hold" -> AccessibilityDispatcher.dispatchLongPress(x, y, if (dur > 0) dur else 750L)
            "swipe", "drag", "scroll" -> {
                val dir = args.optString("direction", "").lowercase()
                val (sx, sy, ex, ey) = when (dir) {
                    "up" -> listOf(dm.widthPixels * 0.5f, dm.heightPixels * 0.72f, dm.widthPixels * 0.5f, dm.heightPixels * 0.25f)
                    "down" -> listOf(dm.widthPixels * 0.5f, dm.heightPixels * 0.28f, dm.widthPixels * 0.5f, dm.heightPixels * 0.75f)
                    "left" -> listOf(dm.widthPixels * 0.82f, dm.heightPixels * 0.5f, dm.widthPixels * 0.18f, dm.heightPixels * 0.5f)
                    "right" -> listOf(dm.widthPixels * 0.18f, dm.heightPixels * 0.5f, dm.widthPixels * 0.82f, dm.heightPixels * 0.5f)
                    else -> listOf(
                        args.optDouble("x", dm.widthPixels * 0.5).toFloat(),
                        args.optDouble("y", dm.heightPixels * 0.7).toFloat(),
                        args.optDouble("end_x", dm.widthPixels * 0.5).toFloat(),
                        args.optDouble("end_y", dm.heightPixels * 0.3).toFloat()
                    )
                }
                AccessibilityDispatcher.dispatchSwipe(sx, sy, ex, ey, if (dur > 0) dur else if (act == "drag") 650L else 320L)
            }
            "draw" -> {
                val ptsArr = runCatching { JSONArray(args.optString("points_json", "[]")) }.getOrNull() ?: JSONArray()
                val pts = mutableListOf<Pair<Float, Float>>()
                for (i in 0 until ptsArr.length()) {
                    val pair = ptsArr.optJSONArray(i) ?: continue
                    if (pair.length() >= 2) {
                        pts.add(Pair(pair.optDouble(0).toFloat(), pair.optDouble(1).toFloat()))
                    }
                }
                AccessibilityDispatcher.dispatchDrawPath(pts, if (dur > 0) dur else 700L)
            }
            "type" -> AccessibilityDispatcher.typeTextIntoTarget(
                nodeId.ifEmpty { null },
                args.optString("text", ""),
                args.optBoolean("submit", false)
            )
            "back" -> AccessibilityDispatcher.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> AccessibilityDispatcher.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> AccessibilityDispatcher.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notifications" -> AccessibilityDispatcher.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            else -> false
        }

        val out = JSONObject().put("action", act).put("success", ok)
        if (nodeId.isNotEmpty()) out.put("node_id", nodeId)
        MironLogBuffer.log(bridge, "AGENT_ACT", out.toString())
        return wrapOutcome("agent_act", out.toString())
    }
    private fun wrapOutcome(name: String, raw: String): ToolExecutionOutcome {
        return ToolExecutionOutcome(
            toolName = name,
            responseJson = JSONObject().put("output", raw.take(14000)),
            summaryText = raw.take(260)
        )
    }

    private fun getPluginsDataRoot(): File? = File(bridge.getPluginDir()).parentFile

    private fun execNotesSearch(query: String): ToolExecutionOutcome {
        return try {
            val notesFile = File(getPluginsDataRoot(), "omni_notes/notes_db.json")
            if (!notesFile.exists()) {
                return wrapOutcome("omni_notes_search", """{"notes":[],"info":"No notes database found yet"}""")
            }
            val arr = JSONArray(notesFile.readText(Charsets.UTF_8))
            val q = query.trim().lowercase()
            val matches = JSONArray()
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i) ?: continue
                if (n.optString("status") == "TRASH") continue
                if (n.optBoolean("isLocked", false)) continue
                val title = n.optString("title", "")
                val content = n.optString("content", "")
                if (q.isEmpty() || title.lowercase().contains(q) || content.lowercase().contains(q)) {
                    matches.put(JSONObject().apply {
                        put("id", n.optString("id"))
                        put("title", title)
                        put("content", content.take(500))
                        put("isPinned", n.optBoolean("isPinned", false))
                    })
                    if (matches.length() >= 15) break
                }
            }
            wrapOutcome("omni_notes_search", JSONObject().put("count", matches.length()).put("notes", matches).toString())
        } catch (e: Exception) {
            wrapOutcome("omni_notes_search", JSONObject().put("error", e.message).toString())
        }
    }

    private fun execNotesCreate(title: String, content: String): ToolExecutionOutcome {
        return try {
            val notesDir = File(getPluginsDataRoot(), "omni_notes").apply { mkdirs() }
            val notesFile = File(notesDir, "notes_db.json")
            val arr = if (notesFile.exists() && notesFile.length() > 0) {
                JSONArray(notesFile.readText(Charsets.UTF_8))
            } else JSONArray()

            val now = System.currentTimeMillis()
            val newId = "miron_note_${UUID.randomUUID().toString().take(8)}"
            val newNote = JSONObject().apply {
                put("id", newId)
                put("title", title)
                put("content", content)
                put("type", "TEXT")
                put("checklist", JSONArray())
                put("colorId", "blue")
                put("isPinned", false)
                put("isLocked", false)
                put("sortIndex", 0)
                put("status", "ACTIVE")
                put("reminderTriggered", false)
                put("createdAtMs", now)
                put("updatedAtMs", now)
            }
            val updated = JSONArray().apply {
                put(newNote)
                for (i in 0 until arr.length()) put(arr.get(i))
            }
            notesFile.writeText(updated.toString(), Charsets.UTF_8)
            wrapOutcome("omni_notes_create", JSONObject().put("status", "created").put("id", newId).put("title", title).toString())
        } catch (e: Exception) {
            wrapOutcome("omni_notes_create", JSONObject().put("error", e.message).toString())
        }
    }

    private fun execCalendarList(): ToolExecutionOutcome {
        return try {
            val calFile = File(getPluginsDataRoot(), "ethiopian_calendar/calendar_reminders.json")
            if (!calFile.exists()) {
                return wrapOutcome("ethiopian_calendar_list_reminders", """{"reminders":[]}""")
            }
            val content = calFile.readText(Charsets.UTF_8)
            wrapOutcome("ethiopian_calendar_list_reminders", content)
        } catch (e: Exception) {
            wrapOutcome("ethiopian_calendar_list_reminders", JSONObject().put("error", e.message).toString())
        }
    }

    private fun execCalendarAdd(args: JSONObject): ToolExecutionOutcome {
        return try {
            val calDir = File(getPluginsDataRoot(), "ethiopian_calendar").apply { mkdirs() }
            val calFile = File(calDir, "calendar_reminders.json")
            val arr = if (calFile.exists() && calFile.length() > 0) {
                JSONArray(calFile.readText(Charsets.UTF_8))
            } else JSONArray()

            val cal = Calendar.getInstance()
            val remId = "rem_miron_${System.currentTimeMillis()}"
            val obj = JSONObject().apply {
                put("id", remId)
                put("title", args.optString("title", "Miron Reminder"))
                put("note", args.optString("note", ""))
                put("ethYear", args.optInt("eth_year", 2019))
                put("ethMonth", args.optInt("eth_month", 1).coerceIn(1, 13))
                put("ethDay", args.optInt("eth_day", 1).coerceIn(1, 30))
                put("hour", args.optInt("hour_24", cal.get(Calendar.HOUR_OF_DAY)).coerceIn(0, 23))
                put("minute", args.optInt("minute", 0).coerceIn(0, 59))
                put("repeatMode", "NONE")
                put("lastNotifiedDate", "")
                put("isNotified", false)
                put("createdAt", System.currentTimeMillis())
            }
            val updated = JSONArray().apply {
                put(obj)
                for (i in 0 until arr.length()) put(arr.get(i))
            }
            calFile.writeText(updated.toString(2), Charsets.UTF_8)
            wrapOutcome("ethiopian_calendar_add_reminder", JSONObject().put("status", "scheduled").put("reminder", obj).toString())
        } catch (e: Exception) {
            wrapOutcome("ethiopian_calendar_add_reminder", JSONObject().put("error", e.message).toString())
        }
    }

    private fun execDeviceStatus(): ToolExecutionOutcome {
        val status = JSONObject().apply {
            put("battery_percent", bridge.getBatteryLevel())
            put("is_charging", bridge.isCharging())
            put("network", bridge.getWifiStatus())
            put("storage", JSONObject(bridge.getStorageStats()))
            put("system", JSONObject(bridge.getSystemInfo()))
        }
        return wrapOutcome("device_get_status", status.toString())
    }

    private fun execDeviceControl(args: JSONObject): ToolExecutionOutcome {
        val actions = mutableListOf<String>()
        if (args.has("brightness")) {
            val b = args.optInt("brightness", 50).coerceIn(0, 100)
            bridge.setScreenBrightness(b)
            actions.add("brightness=$b%")
        }
        if (args.has("volume_level")) {
            val stream = args.optString("volume_stream", "MEDIA")
            val level = args.optInt("volume_level", 50).coerceIn(0, 100)
            bridge.setVolume(stream, level)
            actions.add("$stream=$level%")
        }
        if (args.has("clipboard_copy")) {
            val txt = args.optString("clipboard_copy", "")
            if (txt.isNotEmpty()) {
                bridge.copyToClipboard(txt)
                actions.add("copied_to_clipboard")
            }
        }
        bridge.vibrate(40L)
        return wrapOutcome("device_set_control", JSONObject().put("applied", JSONArray(actions)).toString())
    }

    private fun execReadClipboard(): ToolExecutionOutcome {
        val clip = bridge.getClipboardText() ?: ""
        return wrapOutcome("device_read_clipboard", JSONObject().put("clipboard_text", clip).toString())
    }

    private fun execLaunchApp(pkg: String): ToolExecutionOutcome {
        val ok = bridge.launchApp(pkg.trim())
        return wrapOutcome("device_launch_app", JSONObject().put("package", pkg).put("launched", ok).toString())
    }

    private fun execWebFetch(url: String): ToolExecutionOutcome {
        return try {
            if (!url.startsWith("https://") && !url.startsWith("http://")) {
                return wrapOutcome("web_fetch_url", """{"error":"URL must start with https:// or http://"}""")
            }
            val req = Request.Builder().url(url).addHeader("User-Agent", "Miron-OmniHub/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val stripped = raw.replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                wrapOutcome("web_fetch_url", JSONObject().put("code", resp.code).put("content", stripped.take(8000)).toString())
            }
        } catch (e: Exception) {
            wrapOutcome("web_fetch_url", JSONObject().put("error", e.message).toString())
        }
    }

    private suspend fun execPython(code: String): ToolExecutionOutcome {
        val deferred = CompletableDeferred<String>()
        val outputBuf = StringBuilder()
        bridge.executePython(
            code = code,
            onOutput = { chunk -> outputBuf.append(chunk) },
            onInputRequested = { _, provide -> provide("") },
            onComplete = { success, finalOut ->
                val combined = (outputBuf.toString() + "\n" + finalOut).trim()
                deferred.complete(JSONObject().put("success", success).put("output", combined).toString())
            }
        )
        val result = withTimeoutOrNull(25_000L) { deferred.await() }
            ?: """{"error":"Python execution timed out after 25s"}"""
        return wrapOutcome("run_python_code", result)
    }

    private fun fnDecl(
        name: String,
        description: String,
        props: JSONObject,
        required: List<String> = emptyList()
    ): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("description", description)
            put("behavior", "NON_BLOCKING")
            if (props.length() > 0) {
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", props)
                    if (required.isNotEmpty()) put("required", JSONArray(required))
                })
            }
        }
    }

    private fun strProp(desc: String) = JSONObject().put("type", "STRING").put("description", desc)
    private fun intProp(desc: String) = JSONObject().put("type", "INTEGER").put("description", desc)
    private fun boolProp(desc: String) = JSONObject().put("type", "BOOLEAN").put("description", desc)
}