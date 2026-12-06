package com.omni.plugin.miron.services

import com.omni.plugin.miron.model.MironConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LeasedKeyResult(
    val success: Boolean,
    val keyId: Long? = null,
    val apiKey: String = "",
    val source: String = "Supabase RPC",
    val message: String = ""
)
data class VoiceCatalogPage(
    val success: Boolean,
    val voices: List<com.omni.plugin.miron.model.GeminiVoiceSpec> = emptyList(),
    val nextPageToken: String = "",
    val message: String = ""
)

object SupabaseKeyVault {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun leaseGeminiKey(config: MironConfig): LeasedKeyResult {
        val baseUrl = config.supabaseUrl.trim().trimEnd('/')
        val anonKey = config.supabaseAnonKey.trim()
        val rpcName = config.leaseRpcName.trim().ifBlank { "lease_gemini_api_key" }

        if (baseUrl.isEmpty() || anonKey.isEmpty()) {
            val fb = config.fallbackGeminiKey.trim()
            return if (fb.isNotEmpty()) {
                LeasedKeyResult(
                    success = true,
                    keyId = null,
                    apiKey = fb,
                    source = "Manual Fallback Key",
                    message = "Using manual fallback key"
                )
            } else {
                LeasedKeyResult(
                    success = false,
                    message = "Missing Supabase URL or Publishable/Anon Key in Vault Settings."
                )
            }
        }

        val rpcUrl = "$baseUrl/rest/v1/rpc/$rpcName"
        val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url(rpcUrl)
            .post(body)
            .addHeader("apikey", anonKey)
            .addHeader("Authorization", "Bearer $anonKey")
            .addHeader("Content-Type", "application/json")
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        401, 403 -> "Permission denied (HTTP ${resp.code}). Run: GRANT EXECUTE ON FUNCTION public.$rpcName() TO anon;"
                        404 -> "RPC '$rpcName' not found (HTTP 404). Check function name or URL."
                        else -> "HTTP ${resp.code}: ${raw.take(180)}"
                    }
                    return LeasedKeyResult(false, message = hint)
                }

                val parsedObj: JSONObject? = when {
                    raw.startsWith("[") -> {
                        val arr = JSONArray(raw)
                        if (arr.length() > 0) arr.optJSONObject(0) else null
                    }
                    raw.startsWith("{") -> JSONObject(raw)
                    else -> null
                }

                val leasedKey = parsedObj?.optString("api_key", "")?.trim().orEmpty()
                val leasedId = if (parsedObj != null && parsedObj.has("id")) parsedObj.optLong("id") else null

                if (leasedKey.isEmpty()) {
                    return LeasedKeyResult(
                        success = false,
                        message = "RPC returned no active Gemini keys (all keys inactive or on cooldown)."
                    )
                }

                LeasedKeyResult(
                    success = true,
                    keyId = leasedId,
                    apiKey = leasedKey,
                    source = "Supabase RPC",
                    message = "Leased key #${leasedId ?: "?"} successfully"
                )
            }
        } catch (e: Exception) {
            val fb = config.fallbackGeminiKey.trim()
            if (fb.isNotEmpty()) {
                LeasedKeyResult(
                    success = true,
                    keyId = null,
                    apiKey = fb,
                    source = "Fallback (RPC failed)",
                    message = "RPC error (${e.message}), fell back to manual key."
                )
            } else {
                LeasedKeyResult(false, message = "Supabase connection failed: ${e.message}")
            }
        }
    }

        fun fetchPrebuiltVoices(
        config: MironConfig,
        search: String = "",
        languageCode: String = "",
        gender: String = "",
        pageSize: Int = 60,
        pageToken: String = ""
    ): VoiceCatalogPage {
        val lease = leaseGeminiKey(config)
        if (!lease.success || lease.apiKey.isBlank()) {
            return VoiceCatalogPage(false, message = lease.message.ifBlank { "No Gemini API key available" })
        }

        val params = mutableListOf("type=prebuilt", "page_size=${pageSize.coerceIn(10, 100)}")
        if (search.isNotBlank()) params.add("search=${java.net.URLEncoder.encode(search.trim(), "UTF-8")}")
        if (languageCode.isNotBlank()) params.add("language_code=${java.net.URLEncoder.encode(languageCode.trim(), "UTF-8")}")
        if (gender.isNotBlank()) params.add("gender=${java.net.URLEncoder.encode(gender.trim().lowercase(), "UTF-8")}")
        if (pageToken.isNotBlank()) params.add("page_token=${java.net.URLEncoder.encode(pageToken, "UTF-8")}")

        val url = "https://generativelanguage.googleapis.com/v1beta/voices?${params.joinToString("&")}"
        val req = Request.Builder()
            .url(url)
            .get()
            .addHeader("x-goog-api-key", lease.apiKey.trim())
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return VoiceCatalogPage(false, message = "HTTP ${resp.code}: ${raw.take(180)}")
                }
                val root = JSONObject(raw)
                val arr = root.optJSONArray("voices") ?: JSONArray()
                val list = mutableListOf<com.omni.plugin.miron.model.GeminiVoiceSpec>()
                for (i in 0 until arr.length()) {
                    val v = arr.optJSONObject(i) ?: continue
                    val id = v.optString("id").ifBlank { v.optString("name") }.trim()
                    if (id.isEmpty()) continue
                    list.add(
                        com.omni.plugin.miron.model.GeminiVoiceSpec(
                            id = id,
                            displayName = v.optString("displayName").ifBlank { v.optString("display_name") }.ifBlank { id },
                            languageCode = v.optString("languageCode").ifBlank { v.optString("language_code") },
                            accent = v.optString("accent"),
                            gender = v.optString("gender"),
                            pitch = v.optString("pitch"),
                            description = v.optString("description")
                        )
                    )
                }
                val nextToken = root.optString("nextPageToken").ifBlank { root.optString("next_page_token") }
                VoiceCatalogPage(true, list, nextToken, "Loaded ${list.size} voices")
            }
        } catch (e: Exception) {
            VoiceCatalogPage(false, message = e.message ?: "Failed loading voices")
        }
    }
fun executeQuery(
        config: MironConfig,
        table: String,
        select: String = "*",
        filterQuery: String = "",
        limit: Int = 20
    ): String {
        val baseUrl = config.supabaseUrl.trim().trimEnd('/')
        val key = config.supabaseAnonKey.trim()
        if (baseUrl.isEmpty() || key.isEmpty()) {
            return JSONObject().put("error", "Supabase URL or Key not configured").toString()
        }
        val cleanTable = table.trim().replace(Regex("[^a-zA-Z0-9_]"), "")
        val queryParts = mutableListOf("select=$select", "limit=${limit.coerceIn(1, 100)}")
        if (filterQuery.isNotBlank()) {
            queryParts.add(filterQuery.trim().trimStart('&', '?'))
        }
        val url = "$baseUrl/rest/v1/$cleanTable?${queryParts.joinToString("&")}"
        val req = Request.Builder()
            .url(url)
            .get()
            .addHeader("apikey", key)
            .addHeader("Authorization", "Bearer $key")
            .build()
        return executeRawRequest(req)
    }

    fun executeInsert(
        config: MironConfig,
        table: String,
        rowJson: String
    ): String {
        val baseUrl = config.supabaseUrl.trim().trimEnd('/')
        val key = config.supabaseAnonKey.trim()
        if (baseUrl.isEmpty() || key.isEmpty()) {
            return JSONObject().put("error", "Supabase URL or Key not configured").toString()
        }
        val cleanTable = table.trim().replace(Regex("[^a-zA-Z0-9_]"), "")
        val url = "$baseUrl/rest/v1/$cleanTable"
        val req = Request.Builder()
            .url(url)
            .post(rowJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("apikey", key)
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Prefer", "return=representation")
            .build()
        return executeRawRequest(req)
    }

    fun executeCustomRpc(
        config: MironConfig,
        rpcName: String,
        paramsJson: String = "{}"
    ): String {
        val baseUrl = config.supabaseUrl.trim().trimEnd('/')
        val key = config.supabaseAnonKey.trim()
        if (baseUrl.isEmpty() || key.isEmpty()) {
            return JSONObject().put("error", "Supabase URL or Key not configured").toString()
        }
        val cleanRpc = rpcName.trim().replace(Regex("[^a-zA-Z0-9_]"), "")
        val url = "$baseUrl/rest/v1/rpc/$cleanRpc"
        val req = Request.Builder()
            .url(url)
            .post(paramsJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("apikey", key)
            .addHeader("Authorization", "Bearer $key")
            .build()
        return executeRawRequest(req)
    }

    private fun executeRawRequest(req: Request): String {
        return try {
            client.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    bodyStr.ifBlank { """{"status":"ok","code":${resp.code}}""" }
                } else {
                    JSONObject().put("error", "HTTP ${resp.code}").put("details", bodyStr.take(400)).toString()
                }
            }
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "Request failed").toString()
        }
    }
}