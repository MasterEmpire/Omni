package com.omni.plugin.miron.services

import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.MironConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object TelegramMtprotoClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    fun resolveEndpointUrl(config: MironConfig): String {
        val custom = config.telegramEdgeUrl.trim().trimEnd('/')
        if (custom.isNotEmpty()) return custom
        val base = config.supabaseUrl.trim().trimEnd('/')
        return if (base.isNotEmpty()) "$base/functions/v1/telegram-mtproto" else ""
    }

    fun invoke(bridge: HostBridge?, config: MironConfig, payload: JSONObject): JSONObject {
        val url = resolveEndpointUrl(config)
        val anonKey = config.supabaseAnonKey.trim()
        val apiId = config.telegramApiId.trim().toLongOrNull() ?: 0L
        val apiHash = config.telegramApiHash.trim()

        if (url.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Supabase URL is missing in Vault & Model settings.")
        }
        if (apiId <= 0L || apiHash.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Telegram API ID or API Hash is missing in Connectors.")
        }

        val bodyJson = JSONObject(payload.toString()).apply {
            put("apiId", apiId)
            put("apiHash", apiHash)
            if (!has("sessionString") && config.telegramSession.isNotBlank()) {
                put("sessionString", config.telegramSession.trim())
            }
        }

        val action = bodyJson.optString("action", "")
        MironLogBuffer.log(bridge, "TG_MTPROTO", "-> $action")

        val reqBuilder = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("Content-Type", "application/json")

        if (anonKey.isNotEmpty()) {
            reqBuilder.addHeader("apikey", anonKey)
            reqBuilder.addHeader("Authorization", "Bearer $anonKey")
        }

        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(raw) }.getOrElse {
                    JSONObject().put("ok", false).put("error", "HTTP ${resp.code}: ${raw.take(240)}")
                }
                if (!resp.isSuccessful && !parsed.has("error")) {
                    parsed.put("ok", false).put("error", "HTTP ${resp.code}")
                }
                MironLogBuffer.log(bridge, "TG_RES", "$action -> ok=${parsed.optBoolean("ok", resp.isSuccessful)}")
                parsed
            }
        } catch (e: Exception) {
            MironLogBuffer.log(bridge, "TG_ERR", "$action failed: ${e.message}")
            JSONObject().put("ok", false).put("error", e.message ?: "Telegram request failed")
        }
    }
}