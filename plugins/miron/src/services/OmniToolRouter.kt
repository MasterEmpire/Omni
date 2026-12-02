package com.omni.plugin.miron.services

import android.os.Handler
import android.os.Looper
import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.HudCardItem
import com.omni.plugin.miron.model.HudCardKind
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
    private val bridge: HostBridge,
    private val onSpawnHudCard: ((HudCardItem) -> Unit)? = null,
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

        // 0. Stark HUD Visuals (Native A2UI + Freeform Holo-Canvas)
        if (config.starkHudEnabled) {
            declarations.put(fnDecl(
                "render_native_hud",
                "Spawn an interactive draggable native HUD card on the user's Stark Workspace. blocks_json must be a JSON array string of blocks: {\"type\":\"metric\",\"label\":\"...\",\"value\":\"...\",\"delta\":\"...\"}, {\"type\":\"progress\",\"label\":\"...\",\"value\":75}, {\"type\":\"bars\",\"title\":\"...\",\"items\":[{\"label\":\"...\",\"value\":10,\"display\":\"10\"}]}, {\"type\":\"checklist\",\"items\":[{\"text\":\"...\",\"checked\":false}]}, {\"type\":\"button_row\",\"buttons\":[{\"label\":\"...\",\"action_id\":\"...\"}]}, {\"type\":\"kv\",\"key\":\"...\",\"value\":\"...\"}, {\"type\":\"code\",\"text\":\"...\"}, {\"type\":\"text\",\"text\":\"...\"}, {\"type\":\"divider\"}.",
                props = JSONObject()
                    .put("title", strProp("Card title"))
                    .put("subtitle", strProp("Short status subtitle"))
                    .put("accent_color", strProp("cyan, emerald, violet, amber, or red"))
                    .put("blocks_json", strProp("JSON array string of UI blocks")),
                required = listOf("title", "blocks_json")
            ))
            declarations.put(fnDecl(
                "render_holo_canvas",
                "Spawn a freeform draggable interactive HTML/CSS/SVG/JS Holo-Canvas card on the Stark Workspace for bespoke dashboards, custom charts, diagrams, or mini-apps. Inside JS, you can call window.MironHUD.sendEvent('action_id', JSON.stringify(data)) to notify Miron when the user taps something.",
                props = JSONObject()
                    .put("title", strProp("Holo-Canvas title"))
                    .put("subtitle", strProp("Short subtitle"))
                    .put("accent_color", strProp("cyan, emerald, violet, amber, or red"))
                    .put("html", strProp("Self-contained HTML/CSS/SVG/JS snippet with dark #060B12 Stark aesthetic")),
                required = listOf("title", "html")
            ))
            declarations.put(fnDecl(
                "clear_hud",
                "Clear all spawned cards from the Stark HUD workspace.",
                props = JSONObject()
            ))
        }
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

        // 5. Nexus Python Engine
        if (config.nexusPythonEnabled && bridge.isPythonEngineAvailable()) {
            declarations.put(fnDecl(
                "run_python_code",
                "Execute Python code locally via the Nexus Python Microkernel for math, data processing, or scripting.",
                props = JSONObject().put("code", strProp("Valid Python 3 code to run")),
                required = listOf("code")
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
        return toolsArr
    }

    suspend fun executeToolCall(
        name: String,
        args: JSONObject,
        config: MironConfig
    ): ToolExecutionOutcome {
        return when (name) {
            "render_native_hud" -> execNativeHud(args)
            "render_holo_canvas" -> execHoloCanvas(args)
            "clear_hud" -> {
                mainHandler.post { onClearHud?.invoke() }
                wrapOutcome(name, """{"status":"cleared"}""")
            }
            "omni_notes_search" -> execNotesSearch(args.optString("query", ""))
            "omni_notes_create" -> execNotesCreate(args.optString("title", "Miron Note"), args.optString("content", ""))
            "ethiopian_calendar_list_reminders" -> execCalendarList()
            "ethiopian_calendar_add_reminder" -> execCalendarAdd(args)
            "device_get_status" -> execDeviceStatus()
            "device_set_control" -> execDeviceControl(args)
            "device_read_clipboard" -> execReadClipboard()
            "device_launch_app" -> execLaunchApp(args.optString("package_name", ""))
            "web_fetch_url" -> execWebFetch(args.optString("url", ""))
            "run_python_code" -> execPython(args.optString("code", ""))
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
    }

    private fun execNativeHud(args: JSONObject): ToolExecutionOutcome {
        val title = args.optString("title", "Stark HUD")
        val subtitle = args.optString("subtitle", "")
        val accent = args.optString("accent_color", "cyan")
        val rawBlocks = when (val b = args.opt("blocks_json")) {
            is JSONArray -> b.toString()
            else -> args.optString("blocks_json", "[]")
        }
        val card = HudCardItem(
            id = "hud_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
            title = title,
            subtitle = subtitle,
            kind = HudCardKind.NATIVE_A2UI,
            accentColor = accent,
            blocksJson = rawBlocks
        )
        MironLogBuffer.log(bridge, "HUD_NATIVE", "Spawned '$title'")
        mainHandler.post { onSpawnHudCard?.invoke(card) }
        return wrapOutcome("render_native_hud", """{"status":"displayed","card_id":"${card.id}","title":"$title"}""")
    }

    private fun execHoloCanvas(args: JSONObject): ToolExecutionOutcome {
        val title = args.optString("title", "Holo-Canvas")
        val subtitle = args.optString("subtitle", "")
        val accent = args.optString("accent_color", "cyan")
        val html = args.optString("html", "")
        val card = HudCardItem(
            id = "holo_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
            title = title,
            subtitle = subtitle,
            kind = HudCardKind.HOLO_WEB,
            accentColor = accent,
            htmlContent = html
        )
        MironLogBuffer.log(bridge, "HUD_HOLO", "Spawned '$title' (${html.length} chars)")
        mainHandler.post { onSpawnHudCard?.invoke(card) }
        return wrapOutcome("render_holo_canvas", """{"status":"displayed","card_id":"${card.id}","title":"$title"}""")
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
}