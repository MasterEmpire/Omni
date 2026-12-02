package com.omni.plugin.miron.services

import com.omni.plugin.miron.model.McpToolSchema
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class McpEndpointConfig(
    val serverId: String,
    val serverName: String,
    val url: String,
    val headerName: String,
    val headerValue: String,
    val isComposioConsumer: Boolean = false
)

data class McpSyncResult(
    val success: Boolean,
    val tools: List<McpToolSchema>,
    val message: String
)

object McpClient {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val reqIdCounter = AtomicInteger(1)
    private val sessionIds = ConcurrentHashMap<String, String>()

    fun syncTools(endpoint: McpEndpointConfig): McpSyncResult {
        if (endpoint.url.isBlank()) {
            return McpSyncResult(false, emptyList(), "Empty MCP URL")
        }
        return try {
            ensureInitialized(endpoint)
            val listResp = sendRpc(endpoint, "tools/list", JSONObject())
            if (listResp.has("error")) {
                val err = listResp.optJSONObject("error")?.optString("message") ?: listResp.optString("error")
                return McpSyncResult(false, emptyList(), "MCP tools/list error: $err")
            }

            val resultObj = listResp.optJSONObject("result") ?: JSONObject()
            val rawTools = resultObj.optJSONArray("tools") ?: JSONArray()
            val parsed = mutableListOf<McpToolSchema>()

            for (i in 0 until rawTools.length()) {
                val t = rawTools.optJSONObject(i) ?: continue
                val origName = t.optString("name", "").trim()
                if (origName.isEmpty()) continue
                val desc = t.optString("description", "MCP tool $origName").take(600)
                val inputSchema = t.optJSONObject("inputSchema")
                val sanitizedSchema = cleanRawJsonSchema(inputSchema)

                val safePrefix = endpoint.serverId.replace(Regex("[^a-zA-Z0-9_]"), "_")
                val safeTool = origName.replace(Regex("[^a-zA-Z0-9_]"), "_")
                val geminiName = if (endpoint.isComposioConsumer && origName.startsWith("COMPOSIO_")) {
                    origName.take(60)
                } else {
                    "mcp_${safePrefix}_$safeTool".take(60)
                }

                parsed.add(
                    McpToolSchema(
                        serverId = endpoint.serverId,
                        serverName = endpoint.serverName,
                        originalName = origName,
                        geminiName = geminiName,
                        description = "[${endpoint.serverName}] $desc",
                        parametersJson = sanitizedSchema.toString()
                    )
                )
            }

            McpSyncResult(true, parsed, "Synced ${parsed.size} tool(s) from ${endpoint.serverName}")
        } catch (e: Exception) {
            MironLogBuffer.log(null, "MCP_ERR", "Sync failed (${endpoint.serverName}): ${e.message}")
            McpSyncResult(false, emptyList(), e.message ?: "MCP sync failed")
        }
    }

    fun callTool(endpoint: McpEndpointConfig, toolName: String, arguments: JSONObject): String {
        MironLogBuffer.log(null, "MCP_CALL", "${endpoint.serverName} -> $toolName args=${arguments.toString().take(300)}")
        return try {
            ensureInitialized(endpoint)
            val params = JSONObject().apply {
                put("name", toolName)
                put("arguments", arguments)
            }
            var resp = sendRpc(endpoint, "tools/call", params)

            // Retry once with fresh session if session expired
            if (resp.has("error")) {
                val msg = resp.optJSONObject("error")?.optString("message", "") ?: ""
                if (msg.contains("session", ignoreCase = true) || msg.contains("initialized", ignoreCase = true)) {
                    sessionIds.remove(endpoint.serverId)
                    ensureInitialized(endpoint)
                    resp = sendRpc(endpoint, "tools/call", params)
                }
            }

            if (resp.has("error")) {
                return JSONObject().put("error", resp.optJSONObject("error") ?: resp.opt("error")).toString()
            }
            MironLogBuffer.log(null, "MCP_RES", "$toolName -> ${resp.toString().take(350)}")

            val resultObj = resp.optJSONObject("result")
            if (resultObj != null) {
                val contentArr = resultObj.optJSONArray("content")
                if (contentArr != null && contentArr.length() > 0) {
                    val texts = mutableListOf<String>()
                    for (i in 0 until contentArr.length()) {
                        val c = contentArr.optJSONObject(i) ?: continue
                        if (c.has("text")) {
                            texts.add(c.optString("text"))
                        } else {
                            texts.add(c.toString())
                        }
                    }
                    return texts.joinToString("\n")
                }
                return resultObj.toString()
            }
            resp.toString()
        } catch (e: Exception) {
            JSONObject().put("error", "MCP tool call failed: ${e.message}").toString()
        }
    }

    private fun ensureInitialized(endpoint: McpEndpointConfig) {
        if (sessionIds.containsKey(endpoint.serverId)) return
        val initParams = JSONObject().apply {
            put("protocolVersion", "2024-11-05")
            put("capabilities", JSONObject())
            put("clientInfo", JSONObject().apply {
                put("name", "Miron-OmniHub")
                put("version", "1.0.0")
            })
        }
        sendRpc(endpoint, "initialize", initParams)
        try {
            sendNotification(endpoint, "notifications/initialized")
        } catch (_: Exception) {}
    }

    private fun sendNotification(endpoint: McpEndpointConfig, method: String) {
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", JSONObject())
        }
        val req = buildRequest(endpoint, payload.toString())
        httpClient.newCall(req).execute().close()
    }

    private fun sendRpc(endpoint: McpEndpointConfig, method: String, params: JSONObject): JSONObject {
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", reqIdCounter.getAndIncrement())
            put("method", method)
            put("params", params)
        }
        val req = buildRequest(endpoint, payload.toString())
        httpClient.newCall(req).execute().use { resp ->
            val sid = resp.header("Mcp-Session-Id") ?: resp.header("mcp-session-id")
            if (!sid.isNullOrBlank()) {
                sessionIds[endpoint.serverId] = sid.trim()
            }
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: ${raw.take(240)}")
            }
            return parseMcpPayload(raw)
        }
    }

    private fun buildRequest(endpoint: McpEndpointConfig, jsonBody: String): Request {
        val builder = Request.Builder()
            .url(endpoint.url.trim())
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")

        if (endpoint.headerValue.isNotBlank() && endpoint.headerName.isNotBlank()) {
            builder.addHeader(endpoint.headerName.trim(), endpoint.headerValue.trim())
        }
        sessionIds[endpoint.serverId]?.let { sid ->
            builder.addHeader("Mcp-Session-Id", sid)
        }
        return builder.build()
    }

    private fun parseMcpPayload(raw: String): JSONObject {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            return JSONObject(trimmed)
        }
        // Parse SSE response format (event: message / data: {...})
        var lastJson: JSONObject? = null
        val lines = trimmed.lines()
        for (line in lines) {
            val l = line.trim()
            if (l.startsWith("data:")) {
                val jsonPart = l.removePrefix("data:").trim()
                if (jsonPart.startsWith("{")) {
                    try {
                        val candidate = JSONObject(jsonPart)
                        if (candidate.has("result") || candidate.has("error")) {
                            return candidate
                        }
                        lastJson = candidate
                    } catch (_: Exception) {}
                }
            }
        }
        return lastJson ?: throw IllegalStateException("Unrecognized MCP response: ${trimmed.take(180)}")
    }

    /**
     * Strips JSON Schema keywords rejected by Gemini Live's OpenAPI subset
     * ($schema, additionalProperties, default, title, anyOf/oneOf nullable wrappers).
     */
    fun cleanRawJsonSchema(raw: JSONObject?): JSONObject {
        if (raw == null) {
            return JSONObject().put("type", "object").put("properties", JSONObject())
        }
        val copy = JSONObject(raw.toString())
        copy.remove("\$schema")
        copy.remove("\$id")
        if (!copy.has("type")) copy.put("type", "object")
        return copy
    }
    fun sanitizeSchemaForGemini(raw: JSONObject?): JSONObject {
        if (raw == null) {
            return JSONObject().apply {
                put("type", "OBJECT")
                put("properties", JSONObject())
            }
        }
        val clean = sanitizeNode(raw)
        val t = clean.optString("type", "").uppercase()
        if (t != "OBJECT") {
            clean.put("type", "OBJECT")
        }
        if (!clean.has("properties")) {
            clean.put("properties", JSONObject())
        }
        return clean
    }

    private fun sanitizeNode(node: JSONObject): JSONObject {
        val out = JSONObject()

        // Handle nullable union types or anyOf
        var resolvedType = ""
        val typeRaw = node.opt("type")
        when (typeRaw) {
            is String -> resolvedType = typeRaw.uppercase()
            is JSONArray -> {
                for (i in 0 until typeRaw.length()) {
                    val item = typeRaw.optString(i, "")
                    if (item.isNotBlank() && !item.equals("null", true)) {
                        resolvedType = item.uppercase()
                        break
                    }
                }
            }
        }

        if (resolvedType.isEmpty() && node.has("anyOf")) {
            val anyOf = node.optJSONArray("anyOf")
            if (anyOf != null) {
                for (i in 0 until anyOf.length()) {
                    val branch = anyOf.optJSONObject(i) ?: continue
                    val bt = branch.optString("type", "")
                    if (bt.isNotBlank() && !bt.equals("null", true)) {
                        return sanitizeNode(branch)
                    }
                }
            }
            resolvedType = "STRING"
        }

        if (resolvedType.isEmpty()) {
            resolvedType = if (node.has("properties")) "OBJECT" else if (node.has("items")) "ARRAY" else "STRING"
        }
        out.put("type", when (resolvedType) {
            "STRING", "NUMBER", "INTEGER", "BOOLEAN", "ARRAY", "OBJECT" -> resolvedType
            else -> "STRING"
        })

        val desc = node.optString("description", "")
        if (desc.isNotBlank()) {
            out.put("description", desc.take(300))
        }

        val enumArr = node.optJSONArray("enum")
        if (enumArr != null && enumArr.length() > 0 && out.optString("type") == "STRING") {
            val cleanEnum = JSONArray()
            for (i in 0 until enumArr.length()) {
                val v = enumArr.optString(i, "")
                if (v.isNotBlank()) cleanEnum.put(v)
            }
            if (cleanEnum.length() > 0) out.put("enum", cleanEnum)
        }

        if (out.optString("type") == "OBJECT") {
            val propsOut = JSONObject()
            val propsIn = node.optJSONObject("properties")
            if (propsIn != null) {
                val keys = propsIn.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val child = propsIn.optJSONObject(k)
                    if (child != null) {
                        propsOut.put(k, sanitizeNode(child))
                    }
                }
            }
            out.put("properties", propsOut)

            val reqIn = node.optJSONArray("required")
            if (reqIn != null && reqIn.length() > 0) {
                val reqOut = JSONArray()
                for (i in 0 until reqIn.length()) {
                    val r = reqIn.optString(i, "")
                    if (r.isNotBlank() && propsOut.has(r)) reqOut.put(r)
                }
                if (reqOut.length() > 0) out.put("required", reqOut)
            }
        } else if (out.optString("type") == "ARRAY") {
            val itemsIn = node.optJSONObject("items")
            out.put("items", if (itemsIn != null) sanitizeNode(itemsIn) else JSONObject().put("type", "STRING"))
        }

        return out
    }

    fun extractConnectUrl(text: String): String? {
        val regex = Regex("https://(?:connect\\.composio\\.dev|backend\\.composio\\.dev|app\\.composio\\.dev)[^\\s\"'\\]}>)]+")
        return regex.find(text)?.value
    }
}