package com.omni.plugin.miron.services

import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.MemoryCatalogEntry
import com.omni.plugin.miron.model.MemoryType
import com.omni.plugin.miron.model.MironBootContext
import com.omni.plugin.miron.model.MironConfig
import com.omni.plugin.miron.model.MironMemoryItem
import com.omni.plugin.miron.model.MironSessionSummary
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class MironMemoryManager(private val bridge: HostBridge) {

    companion object {
        private const val LOCAL_MEM_FILE = "miron_memories_cache.json"
        private const val LOCAL_SESS_FILE = "miron_sessions_cache.json"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val isoUtcFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    private val localDisplayFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("EEE, MMM d yyyy • h:mm a", Locale.US)
    }

    // Active Live Session Tracking
    @Volatile var currentSessionId: String? = null
        private set
    @Volatile private var currentSessionStartMs: Long = 0L
    private val sessionTurns = CopyOnWriteArrayList<String>()
    private val sessionToolActions = CopyOnWriteArrayList<String>()
    @Volatile private var manualCheckpointSummary: String = ""
    private val manualOpenLoops = CopyOnWriteArrayList<String>()

    private fun hasSupabase(config: MironConfig): Boolean {
        return config.supabaseUrl.isNotBlank() && config.supabaseAnonKey.isNotBlank()
    }

    private fun supaUrl(config: MironConfig, path: String): String {
        return "${config.supabaseUrl.trim().trimEnd('/')}/rest/v1/$path"
    }

    private fun supaReq(config: MironConfig, url: String): Request.Builder {
        val key = config.supabaseAnonKey.trim()
        return Request.Builder()
            .url(url)
            .addHeader("apikey", key)
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
    }

    // --- Session Lifecycle & Rolling Summaries ---

    fun beginSession(config: MironConfig): String {
        val sid = "sess_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}"
        currentSessionId = sid
        currentSessionStartMs = System.currentTimeMillis()
        sessionTurns.clear()
        sessionToolActions.clear()
        manualCheckpointSummary = ""
        manualOpenLoops.clear()

        if (hasSupabase(config)) {
            runCatching {
                val obj = JSONObject().apply {
                    put("id", sid)
                    put("started_at", isoUtcFmt.get()?.format(Date(currentSessionStartMs)))
                    put("rolling_summary", "")
                    put("completed_actions", JSONArray())
                    put("open_loops", JSONArray())
                    put("turn_count", 0)
                }
                val req = supaReq(config, supaUrl(config, "miron_sessions"))
                    .post(obj.toString().toRequestBody(JSON_MEDIA))
                    .addHeader("Prefer", "resolution=merge-duplicates")
                    .build()
                httpClient.newCall(req).execute().close()
            }
        }
        return sid
    }

    fun recordTurn(role: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        sessionTurns.add("$role: ${clean.take(320)}")
        if (sessionTurns.size > 40) {
            sessionTurns.removeAt(0)
        }
    }

    fun recordToolAction(toolName: String, summary: String) {
        if (toolName == "session_checkpoint" || toolName == "memory_recall") return
        val entry = "$toolName -> ${summary.take(120)}"
        sessionToolActions.add(entry)
        if (sessionToolActions.size > 25) {
            sessionToolActions.removeAt(0)
        }
    }

    fun updateCheckpoint(
        config: MironConfig,
        summary: String,
        completed: List<String>,
        openLoops: List<String>
    ): String {
        manualCheckpointSummary = summary.trim()
        if (completed.isNotEmpty()) {
            completed.forEach { if (!sessionToolActions.contains(it)) sessionToolActions.add(it) }
        }
        manualOpenLoops.clear()
        manualOpenLoops.addAll(openLoops)

        val sid = currentSessionId ?: beginSession(config)
        val record = MironSessionSummary(
            id = sid,
            startedAtMs = currentSessionStartMs,
            endedAtMs = null,
            rollingSummary = manualCheckpointSummary,
            completedActions = sessionToolActions.toList(),
            openLoops = manualOpenLoops.toList(),
            turnCount = sessionTurns.size
        )
        persistSessionRecord(config, record)
        return JSONObject().put("status", "checkpoint_saved").put("session_id", sid).toString()
    }

    fun finalizeSessionSummary(config: MironConfig, leasedGeminiKey: String?) {
        val sid = currentSessionId ?: return
        currentSessionId = null

        if (sessionTurns.isEmpty() && sessionToolActions.isEmpty() && manualCheckpointSummary.isBlank()) {
            return
        }

        val endMs = System.currentTimeMillis()
        var finalSummary = manualCheckpointSummary
        var completedList = sessionToolActions.toList()
        var loopsList = manualOpenLoops.toList()

        // Generate crisp AI rolling summary via Gemini Flash REST if key available
        if (!leasedGeminiKey.isNullOrBlank() && (sessionTurns.isNotEmpty() || sessionToolActions.isNotEmpty())) {
            val aiResult = summarizeViaGeminiRest(leasedGeminiKey.trim())
            if (aiResult != null) {
                finalSummary = aiResult.optString("rolling_summary", finalSummary).ifBlank { finalSummary }
                val cArr = aiResult.optJSONArray("completed_actions")
                if (cArr != null && cArr.length() > 0) {
                    completedList = (0 until cArr.length()).mapNotNull { cArr.optString(it).takeIf { s -> s.isNotBlank() } }
                }
                val oArr = aiResult.optJSONArray("open_loops")
                if (oArr != null) {
                    loopsList = (0 until oArr.length()).mapNotNull { oArr.optString(it).takeIf { s -> s.isNotBlank() } }
                }
            }
        }

        if (finalSummary.isBlank()) {
            finalSummary = buildString {
                if (sessionTurns.isNotEmpty()) {
                    append("Discussed: ").append(sessionTurns.takeLast(3).joinToString(" | ").take(240))
                }
                if (completedList.isNotEmpty()) {
                    if (isNotEmpty()) append(". ")
                    append("Checked/ran: ").append(completedList.take(4).joinToString("; "))
                }
            }.ifBlank { "Brief voice check-in." }
        }

        val record = MironSessionSummary(
            id = sid,
            startedAtMs = currentSessionStartMs,
            endedAtMs = endMs,
            rollingSummary = finalSummary,
            completedActions = completedList.take(10),
            openLoops = loopsList.take(6),
            turnCount = sessionTurns.size
        )
        persistSessionRecord(config, record)
        MironLogBuffer.log(bridge, "MEMORY", "Saved rolling summary for $sid: ${finalSummary.take(140)}")
    }

    private fun summarizeViaGeminiRest(apiKey: String): JSONObject? {
        return try {
            val transcript = sessionTurns.takeLast(24).joinToString("\n")
            val tools = sessionToolActions.joinToString("\n")
            val prompt = """
                Summarize this voice assistant session cleanly as JSON with keys:
                "rolling_summary" (2-4 natural sentences of what happened & key answers),
                "completed_actions" (array of short strings of checks/tasks already completed so Miron doesn't repeat them next session),
                "open_loops" (array of pending items or follow-ups left unfinished, empty array if none).
                Return ONLY valid JSON.

                TOOLS EXECUTED:
                $tools

                CONVERSATION:
                $transcript
            """.trimIndent()

            val body = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                ))
                put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
            }

            val models = listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-2.5-flash")
            for (model in models) {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                val req = Request.Builder().url(url).post(body.toString().toRequestBody(JSON_MEDIA)).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string().orEmpty()
                        val root = JSONObject(raw)
                        val text = root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text", "")
                            .orEmpty()
                        if (text.isNotBlank()) {
                            return JSONObject(text.trim())
                        }
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun persistSessionRecord(config: MironConfig, sess: MironSessionSummary) {
        val localList = loadLocalSessions().filterNot { it.id == sess.id }.toMutableList()
        localList.add(0, sess)
        saveLocalSessions(localList.take(30))

        if (hasSupabase(config)) {
            runCatching {
                val obj = JSONObject().apply {
                    put("id", sess.id)
                    put("started_at", isoUtcFmt.get()?.format(Date(sess.startedAtMs)))
                    if (sess.endedAtMs != null) put("ended_at", isoUtcFmt.get()?.format(Date(sess.endedAtMs)))
                    put("rolling_summary", sess.rollingSummary)
                    put("completed_actions", JSONArray(sess.completedActions))
                    put("open_loops", JSONArray(sess.openLoops))
                    put("turn_count", sess.turnCount)
                    put("updated_at", isoUtcFmt.get()?.format(Date()))
                }
                val req = supaReq(config, supaUrl(config, "miron_sessions?on_conflict=id"))
                    .post(obj.toString().toRequestBody(JSON_MEDIA))
                    .addHeader("Prefer", "resolution=merge-duplicates")
                    .build()
                httpClient.newCall(req).execute().close()
            }
        }
    }

    // --- Boot Briefing Retrieval ---

    fun loadBootContext(config: MironConfig): MironBootContext {
        if (hasSupabase(config)) {
            try {
                val req = supaReq(config, supaUrl(config, "rpc/get_miron_boot_context"))
                    .post("{}".toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string().orEmpty()
                        val obj = JSONObject(raw)
                        return parseBootJson(obj)
                    }
                }
            } catch (e: Exception) {
                MironLogBuffer.log(bridge, "MEM_WARN", "Supabase boot load failed, using local cache: ${e.message}")
            }
        }
        return buildLocalBootContext()
    }

    private fun parseBootJson(obj: JSONObject): MironBootContext {
        val working = parseMemoryArray(obj.optJSONArray("working"), MemoryType.WORKING)
        val semantic = parseMemoryArray(obj.optJSONArray("semantic"), MemoryType.SEMANTIC)
        val procCat = parseCatalogArray(obj.optJSONArray("procedural_catalog"), MemoryType.PROCEDURAL)
        val epCat = parseCatalogArray(obj.optJSONArray("episodic_catalog"), MemoryType.EPISODIC)
        val sessions = parseSessionsArray(obj.optJSONArray("recent_sessions"))
        return MironBootContext(working, semantic, procCat, epCat, sessions)
    }

    fun formatBootContextForPrompt(ctx: MironBootContext): String {
        val nowStr = localDisplayFmt.get()?.format(Date()) ?: ""
        return buildString {
            append("\n\n=== MIRON LIVE MEMORY & SESSION CONTINUITY ===\n")
            append("Current Local Date/Time: $nowStr\n")

            if (ctx.recentSessions.isNotEmpty()) {
                append("\n[RECENT SESSIONS - CONTINUITY]\n")
                ctx.recentSessions.forEach { s ->
                    val ago = formatRelativeAgo(s.endedAtMs ?: s.startedAtMs)
                    append("- Session ($ago): ${s.rollingSummary}\n")
                    if (s.completedActions.isNotEmpty()) {
                        append("  Already Done/Checked: ${s.completedActions.joinToString("; ")}\n")
                    }
                    if (s.openLoops.isNotEmpty()) {
                        append("  Open Loops: ${s.openLoops.joinToString("; ")}\n")
                    }
                }
            }

            if (ctx.working.isNotEmpty()) {
                append("\n[WORKING MEMORY - CURRENTLY IN PROGRESS]\n")
                ctx.working.forEach { m ->
                    append("- [${m.id}] ${m.title}: ${m.content}\n")
                }
            }

            if (ctx.semantic.isNotEmpty()) {
                append("\n[SEMANTIC MEMORY - LEARNED FACTS & PREFERENCES]\n")
                ctx.semantic.forEach { m ->
                    val pin = if (m.pinned) "★ " else ""
                    append("- $pin[${m.id}] ${m.title}: ${m.content}\n")
                }
            }

            if (ctx.proceduralCatalog.isNotEmpty()) {
                append("\n[PROCEDURAL SHORTCUTS CATALOG (call memory_recall(id=...) for full steps)]\n")
                ctx.proceduralCatalog.forEach { c ->
                    append("- [${c.id}] ${c.title} (used ${c.useCount}x)\n")
                }
            }

            if (ctx.episodicCatalog.isNotEmpty()) {
                append("\n[EPISODIC MILESTONES CATALOG (call memory_recall(id=...) if relevant)]\n")
                ctx.episodicCatalog.forEach { c ->
                    append("- [${c.id}] ${c.title}\n")
                }
            }
            append("=== END MEMORY CONTEXT ===")
        }
    }

    // --- Tool Handlers: recall & manage ---

    fun recall(
        config: MironConfig,
        query: String = "",
        type: String = "all",
        id: String = "",
        limit: Int = 12
    ): String {
        if (id.isNotBlank()) {
            if (hasSupabase(config)) {
                runCatching {
                    val getReq = supaReq(config, supaUrl(config, "miron_memories?id=eq.${id.trim()}&select=*")).get().build()
                    httpClient.newCall(getReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val arr = JSONArray(resp.body?.string().orEmpty())
                            if (arr.length() > 0) {
                                // Increment usage counter asynchronously
                                runCatching {
                                    val touchReq = supaReq(config, supaUrl(config, "rpc/touch_miron_memory"))
                                        .post(JSONObject().put("p_id", id.trim()).toString().toRequestBody(JSON_MEDIA))
                                        .build()
                                    httpClient.newCall(touchReq).execute().close()
                                }
                                return arr.getJSONObject(0).toString()
                            }
                        }
                    }
                }
            }
            val local = loadLocalMemories().find { it.id == id.trim() }
            return if (local != null) memoryToJson(local).toString()
            else JSONObject().put("error", "Memory '$id' not found").toString()
        }

        if (type.equals("sessions", ignoreCase = true)) {
            val sessions = fetchAllSessions(config, limit)
            val arr = JSONArray()
            sessions.forEach { arr.put(sessionToJson(it)) }
            return JSONObject().put("count", arr.length()).put("sessions", arr).toString()
        }

        if (hasSupabase(config)) {
            runCatching {
                val body = JSONObject()
                    .put("p_query", query)
                    .put("p_type", type.lowercase())
                    .put("p_limit", limit.coerceIn(1, 40))
                val req = supaReq(config, supaUrl(config, "rpc/search_miron_memories"))
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string().orEmpty()
                        val arr = JSONArray(raw)
                        return JSONObject().put("count", arr.length()).put("memories", arr).toString()
                    }
                }
            }
        }

        val q = query.trim().lowercase()
        val matches = loadLocalMemories()
            .filter { type == "all" || it.type.wireName.equals(type, ignoreCase = true) }
            .filter {
                q.isEmpty() || it.title.lowercase().contains(q) ||
                    it.content.lowercase().contains(q) ||
                    it.tags.any { t -> t.lowercase().contains(q) }
            }
            .take(limit.coerceIn(1, 40))

        val arr = JSONArray()
        matches.forEach { arr.put(memoryToJson(it)) }
        return JSONObject().put("count", arr.length()).put("memories", arr).toString()
    }

    fun manageMemory(config: MironConfig, args: JSONObject): String {
        val action = args.optString("action", "save").lowercase()

        if (action == "clear_working") {
            val kept = loadLocalMemories().filter { it.type != MemoryType.WORKING }
            saveLocalMemories(kept)
            if (hasSupabase(config)) {
                runCatching {
                    val req = supaReq(config, supaUrl(config, "miron_memories?memory_type=eq.working")).delete().build()
                    httpClient.newCall(req).execute().close()
                }
            }
            return JSONObject().put("status", "working_memory_cleared").toString()
        }

        if (action == "delete") {
            val id = args.optString("id", "").trim()
            if (id.isEmpty()) return JSONObject().put("error", "id required to delete").toString()
            deleteMemory(config, id)
            return JSONObject().put("status", "deleted").put("id", id).toString()
        }

        if (action == "pin" || action == "unpin") {
            val id = args.optString("id", "").trim()
            if (id.isEmpty()) return JSONObject().put("error", "id required").toString()
            setMemoryPinned(config, id, action == "pin")
            return JSONObject().put("status", action).put("id", id).toString()
        }

        // save or update
        val type = MemoryType.fromWire(args.optString("memory_type", "semantic"))
        val title = args.optString("title", "").trim()
        val content = args.optString("content", "").trim()
        val importance = args.optInt("importance", 6).coerceIn(1, 10)
        val worthiness = args.optString("worthiness_reason", "").trim()
        val pinned = args.optBoolean("pinned", false)

        if (title.isEmpty()) return JSONObject().put("error", "title is required").toString()

        // Worthiness Gatekeeper: block trivial fluff for episodic & procedural
        if ((type == MemoryType.EPISODIC || type == MemoryType.PROCEDURAL) && importance < 4) {
            return JSONObject()
                .put("rejected", true)
                .put("reason", "Importance below threshold (<4) for ${type.wireName} memory. Only save worthy milestones or reusable shortcuts.")
                .toString()
        }
        if (type == MemoryType.PROCEDURAL && worthiness.isBlank()) {
            return JSONObject()
                .put("rejected", true)
                .put("reason", "Procedural shortcuts require a clear worthiness_reason explaining why it is reusable.")
                .toString()
        }

        val stepsStr = when (val raw = args.opt("steps_json")) {
            is JSONArray -> raw.toString()
            is String -> raw.trim().ifBlank { "[]" }
            else -> "[]"
        }
        val tagsList = when (val rawTags = args.opt("tags")) {
            is JSONArray -> (0 until rawTags.length()).mapNotNull { rawTags.optString(it).takeIf { s -> s.isNotBlank() } }
            is String -> rawTags.split(',').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }

        val existingLocal = loadLocalMemories()
        var targetId = args.optString("id", "").trim()
        if (targetId.isEmpty() && type == MemoryType.SEMANTIC) {
            targetId = existingLocal.firstOrNull {
                it.type == MemoryType.SEMANTIC && it.title.equals(title, ignoreCase = true)
            }?.id.orEmpty()
        }
        if (targetId.isEmpty()) {
            val prefix = when (type) {
                MemoryType.WORKING -> "w"
                MemoryType.SEMANTIC -> "s"
                MemoryType.EPISODIC -> "e"
                MemoryType.PROCEDURAL -> "p"
            }
            targetId = "${prefix}_${System.currentTimeMillis().toString().takeLast(6)}_${UUID.randomUUID().toString().take(3)}"
        }

        val now = System.currentTimeMillis()
        val expiresMs = if (type == MemoryType.WORKING) now + 12 * 3600_000L else null
        val item = MironMemoryItem(
            id = targetId,
            type = type,
            title = title,
            content = content,
            stepsJson = stepsStr,
            tags = tagsList,
            importance = importance,
            pinned = pinned,
            useCount = existingLocal.find { it.id == targetId }?.useCount ?: 0,
            worthinessReason = worthiness,
            expiresAtMs = expiresMs,
            lastUsedAtMs = now,
            createdAtMs = existingLocal.find { it.id == targetId }?.createdAtMs ?: now,
            updatedAtMs = now
        )

        upsertMemory(config, item)
        MironLogBuffer.log(bridge, "MEMORY", "Saved [${type.wireName}] '$title' ($targetId)")
        return JSONObject()
            .put("status", "saved")
            .put("id", targetId)
            .put("memory_type", type.wireName)
            .put("title", title)
            .toString()
    }

    // --- UI Vault Helpers ---

    fun fetchAllMemories(config: MironConfig): List<MironMemoryItem> {
        if (hasSupabase(config)) {
            try {
                val req = supaReq(config, supaUrl(config, "miron_memories?select=*&order=pinned.desc,updated_at.desc&limit=150")).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val list = parseMemoryArray(arr, null)
                        saveLocalMemories(list)
                        return list
                    }
                }
            } catch (_: Exception) {}
        }
        return loadLocalMemories()
    }

    fun fetchAllSessions(config: MironConfig, limit: Int = 25): List<MironSessionSummary> {
        if (hasSupabase(config)) {
            try {
                val req = supaReq(config, supaUrl(config, "miron_sessions?select=*&order=started_at.desc&limit=$limit")).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val list = parseSessionsArray(arr)
                        saveLocalSessions(list)
                        return list
                    }
                }
            } catch (_: Exception) {}
        }
        return loadLocalSessions().take(limit)
    }

    fun upsertMemory(config: MironConfig, item: MironMemoryItem) {
        val local = loadLocalMemories().filterNot { it.id == item.id }.toMutableList()
        local.add(0, item)
        saveLocalMemories(local)

        if (hasSupabase(config)) {
            runCatching {
                val stepsArr = runCatching { JSONArray(item.stepsJson) }.getOrElse { JSONArray() }
                val obj = JSONObject().apply {
                    put("id", item.id)
                    put("memory_type", item.type.wireName)
                    put("title", item.title)
                    put("content", item.content)
                    put("steps_json", stepsArr)
                    put("tags", JSONArray(item.tags))
                    put("importance", item.importance)
                    put("pinned", item.pinned)
                    put("use_count", item.useCount)
                    put("worthiness_reason", item.worthinessReason)
                    if (item.expiresAtMs != null) put("expires_at", isoUtcFmt.get()?.format(Date(item.expiresAtMs)))
                    put("updated_at", isoUtcFmt.get()?.format(Date()))
                }
                val req = supaReq(config, supaUrl(config, "miron_memories?on_conflict=id"))
                    .post(obj.toString().toRequestBody(JSON_MEDIA))
                    .addHeader("Prefer", "resolution=merge-duplicates")
                    .build()
                httpClient.newCall(req).execute().close()
            }
        }
    }

    fun setMemoryPinned(config: MironConfig, id: String, pinned: Boolean) {
        val local = loadLocalMemories().map { if (it.id == id) it.copy(pinned = pinned) else it }
        saveLocalMemories(local)
        if (hasSupabase(config)) {
            runCatching {
                val req = supaReq(config, supaUrl(config, "miron_memories?id=eq.$id"))
                    .patch(JSONObject().put("pinned", pinned).toString().toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().close()
            }
        }
    }

    fun deleteMemory(config: MironConfig, id: String) {
        val local = loadLocalMemories().filterNot { it.id == id }
        saveLocalMemories(local)
        if (hasSupabase(config)) {
            runCatching {
                val req = supaReq(config, supaUrl(config, "miron_memories?id=eq.$id")).delete().build()
                httpClient.newCall(req).execute().close()
            }
        }
    }

    // --- Serialization & Local Mirror ---

    private fun buildLocalBootContext(): MironBootContext {
        val now = System.currentTimeMillis()
        val mems = loadLocalMemories().filter { it.expiresAtMs == null || it.expiresAtMs > now }
        val working = mems.filter { it.type == MemoryType.WORKING }.take(12)
        val semantic = mems.filter { it.type == MemoryType.SEMANTIC }
            .sortedWith(compareByDescending<MironMemoryItem> { it.pinned }.thenByDescending { it.importance })
            .take(35)
        val procCat = mems.filter { it.type == MemoryType.PROCEDURAL }
            .map { MemoryCatalogEntry(it.id, MemoryType.PROCEDURAL, it.title, it.tags, it.useCount) }
            .take(40)
        val epCat = mems.filter { it.type == MemoryType.EPISODIC }
            .map { MemoryCatalogEntry(it.id, MemoryType.EPISODIC, it.title, it.tags, it.useCount) }
            .take(25)
        val sessions = loadLocalSessions().filter { it.rollingSummary.isNotBlank() }.take(3)
        return MironBootContext(working, semantic, procCat, epCat, sessions)
    }

    private fun parseMemoryArray(arr: JSONArray?, forcedType: MemoryType?): List<MironMemoryItem> {
        if (arr == null) return emptyList()
        val out = mutableListOf<MironMemoryItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tArr = o.optJSONArray("tags")
            val tags = if (tArr != null) (0 until tArr.length()).mapNotNull { tArr.optString(it).takeIf { s -> s.isNotBlank() } } else emptyList()
            val mType = forcedType ?: MemoryType.fromWire(o.optString("memory_type", "semantic"))
            val steps = when (val s = o.opt("steps_json")) {
                is JSONArray -> s.toString()
                is String -> s
                else -> "[]"
            }
            out.add(
                MironMemoryItem(
                    id = o.optString("id"),
                    type = mType,
                    title = o.optString("title", ""),
                    content = o.optString("content", ""),
                    stepsJson = steps,
                    tags = tags,
                    importance = o.optInt("importance", 5),
                    pinned = o.optBoolean("pinned", false),
                    useCount = o.optInt("use_count", 0),
                    worthinessReason = o.optString("worthiness_reason", ""),
                    createdAtMs = parseIsoOrLong(o, "created_at", "createdAtMs"),
                    updatedAtMs = parseIsoOrLong(o, "updated_at", "updatedAtMs")
                )
            )
        }
        return out
    }

    private fun parseCatalogArray(arr: JSONArray?, type: MemoryType): List<MemoryCatalogEntry> {
        if (arr == null) return emptyList()
        val out = mutableListOf<MemoryCatalogEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tArr = o.optJSONArray("tags")
            val tags = if (tArr != null) (0 until tArr.length()).mapNotNull { tArr.optString(it).takeIf { s -> s.isNotBlank() } } else emptyList()
            out.add(
                MemoryCatalogEntry(
                    id = o.optString("id"),
                    type = type,
                    title = o.optString("title", ""),
                    tags = tags,
                    useCount = o.optInt("use_count", 0),
                    createdAtIso = o.optString("created_at", "")
                )
            )
        }
        return out
    }

    private fun parseSessionsArray(arr: JSONArray?): List<MironSessionSummary> {
        if (arr == null) return emptyList()
        val out = mutableListOf<MironSessionSummary>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val cArr = o.optJSONArray("completed_actions") ?: o.optJSONArray("completedActions")
            val oArr = o.optJSONArray("open_loops") ?: o.optJSONArray("openLoops")
            val completed = if (cArr != null) (0 until cArr.length()).mapNotNull { cArr.optString(it).takeIf { s -> s.isNotBlank() } } else emptyList()
            val loops = if (oArr != null) (0 until oArr.length()).mapNotNull { oArr.optString(it).takeIf { s -> s.isNotBlank() } } else emptyList()
            val endVal = if (o.has("ended_at") && !o.isNull("ended_at")) parseIsoOrLong(o, "ended_at", "endedAtMs")
            else if (o.has("endedAtMs") && !o.isNull("endedAtMs")) o.optLong("endedAtMs") else null

            out.add(
                MironSessionSummary(
                    id = o.optString("id"),
                    startedAtMs = parseIsoOrLong(o, "started_at", "startedAtMs"),
                    endedAtMs = endVal,
                    rollingSummary = o.optString("rolling_summary", o.optString("rollingSummary", "")),
                    completedActions = completed,
                    openLoops = loops,
                    turnCount = o.optInt("turn_count", o.optInt("turnCount", 0))
                )
            )
        }
        return out
    }

    private fun parseIsoOrLong(o: JSONObject, isoKey: String, longKey: String): Long {
        if (o.has(longKey)) return o.optLong(longKey, System.currentTimeMillis())
        val raw = o.optString(isoKey, "")
        if (raw.isNotBlank()) {
            runCatching {
                val clean = raw.replace(Regex("\\.\\d+"), "").replace("+00:00", "Z")
                isoUtcFmt.get()?.parse(clean)?.time?.let { return it }
            }
        }
        return System.currentTimeMillis()
    }

    private fun formatRelativeAgo(tsMs: Long): String {
        val diffMin = ((System.currentTimeMillis() - tsMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 2 -> "just now"
            diffMin < 60 -> "$diffMin mins ago"
            diffMin < 1440 -> "${diffMin / 60}h ago"
            else -> "${diffMin / 1440}d ago"
        }
    }

    private fun loadLocalMemories(): List<MironMemoryItem> {
        return try {
            val bytes = bridge.readFile(LOCAL_MEM_FILE) ?: return emptyList()
            parseMemoryArray(JSONArray(String(bytes, Charsets.UTF_8)), null)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveLocalMemories(list: List<MironMemoryItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(memoryToJson(it)) }
        bridge.saveFile(LOCAL_MEM_FILE, arr.toString().toByteArray(Charsets.UTF_8))
    }

    private fun loadLocalSessions(): List<MironSessionSummary> {
        return try {
            val bytes = bridge.readFile(LOCAL_SESS_FILE) ?: return emptyList()
            parseSessionsArray(JSONArray(String(bytes, Charsets.UTF_8)))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveLocalSessions(list: List<MironSessionSummary>) {
        val arr = JSONArray()
        list.forEach { arr.put(sessionToJson(it)) }
        bridge.saveFile(LOCAL_SESS_FILE, arr.toString().toByteArray(Charsets.UTF_8))
    }

    private fun memoryToJson(m: MironMemoryItem) = JSONObject().apply {
        put("id", m.id)
        put("memory_type", m.type.wireName)
        put("title", m.title)
        put("content", m.content)
        put("steps_json", runCatching { JSONArray(m.stepsJson) }.getOrElse { JSONArray() })
        put("tags", JSONArray(m.tags))
        put("importance", m.importance)
        put("pinned", m.pinned)
        put("use_count", m.useCount)
        put("worthiness_reason", m.worthinessReason)
        put("createdAtMs", m.createdAtMs)
        put("updatedAtMs", m.updatedAtMs)
    }

    private fun sessionToJson(s: MironSessionSummary) = JSONObject().apply {
        put("id", s.id)
        put("startedAtMs", s.startedAtMs)
        if (s.endedAtMs != null) put("endedAtMs", s.endedAtMs)
        put("rollingSummary", s.rollingSummary)
        put("completedActions", JSONArray(s.completedActions))
        put("openLoops", JSONArray(s.openLoops))
        put("turnCount", s.turnCount)
    }
}