package com.omni.plugin.miron.storage

import android.os.Environment
import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.CustomMcpServer
import com.omni.plugin.miron.model.MironConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object MironConfigStore {
    private const val CONFIG_FILE = "miron_config.json"
    private const val VAULT_FOLDER = ".omni_runtime/miron_vault"
    private const val VAULT_FILE = "miron_config_vault.json"

    private fun getPersistentVaultFile(): File? {
        return try {
            val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val dir = File(docs, VAULT_FOLDER)
            if (!dir.exists()) dir.mkdirs()
            File(dir, VAULT_FILE)
        } catch (_: Exception) {
            null
        }
    }

    fun load(bridge: HostBridge): MironConfig {
        return try {
            var bytes = bridge.readFile(CONFIG_FILE)
            if (bytes == null || bytes.isEmpty()) {
                val vault = getPersistentVaultFile()
                if (vault != null && vault.exists() && vault.length() > 0) {
                    bytes = vault.readBytes()
                    bridge.saveFile(CONFIG_FILE, bytes)
                    bridge.log("MIRON_STORE", "🛡️ Restored Miron vault & Telegram session from persistent storage!")
                }
            }
            if (bytes == null) return MironConfig()
            val obj = JSONObject(String(bytes, Charsets.UTF_8))

            val appsArr = obj.optJSONArray("composioAppsEnabled")
            val appsSet = if (appsArr != null) {
                (0 until appsArr.length()).mapNotNull { appsArr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
            } else {
                setOf("gmail", "googledrive", "googlecalendar", "github", "notion")
            }

            val mcpArr = obj.optJSONArray("customMcpServers") ?: JSONArray()
            val mcpList = mutableListOf<CustomMcpServer>()
            for (i in 0 until mcpArr.length()) {
                val m = mcpArr.optJSONObject(i) ?: continue
                mcpList.add(
                    CustomMcpServer(
                        id = m.optString("id", "mcp_$i"),
                        name = m.optString("name", "Custom MCP"),
                        url = m.optString("url", ""),
                        authHeaderName = m.optString("authHeaderName", "Authorization"),
                        authHeaderValue = m.optString("authHeaderValue", ""),
                        enabled = m.optBoolean("enabled", true)
                    )
                )
            }

            val savedVersion = obj.optInt("configVersion", 1)
            val rawModel = obj.optString("modelId", "gemini-4-live")
            val migratedModel = if (savedVersion < 2 && rawModel.startsWith("gemini-3.8-live")) {
                "gemini-4-live"
            } else {
                rawModel.ifBlank { "gemini-4-live" }
            }

            MironConfig(
                configVersion = 2,
                supabaseUrl = obj.optString("supabaseUrl", ""),
                supabaseAnonKey = obj.optString("supabaseAnonKey", ""),
                leaseRpcName = obj.optString("leaseRpcName", "lease_gemini_api_key").ifBlank { "lease_gemini_api_key" },
                fallbackGeminiKey = obj.optString("fallbackGeminiKey", ""),
                modelId = migratedModel,
                thinkingLevel = obj.optString("thinkingLevel", "MEDIUM"),
                includeThoughts = obj.optBoolean("includeThoughts", true),
                voiceName = obj.optString("voiceName", "Fenrir"),
                languageCode = obj.optString("languageCode", ""),
                proactiveVideo = obj.optBoolean("proactiveVideo", true),
                mediaResolution = obj.optString("mediaResolution", "MEDIA_RESOLUTION_MEDIUM").ifBlank { "MEDIA_RESOLUTION_MEDIUM" },
                googleSearchEnabled = obj.optBoolean("googleSearchEnabled", true),
                sessionResumptionEnabled = obj.optBoolean("sessionResumptionEnabled", true),
                vadMode = obj.optString("vadMode", "BALANCED").ifBlank { "BALANCED" },
                turnCoverage = obj.optString("turnCoverage", "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO").ifBlank { "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO" },
                translateTargetLanguage = obj.optString("translateTargetLanguage", "en").ifBlank { "en" },
                translateEchoTarget = obj.optBoolean("translateEchoTarget", false),
                translateHint = obj.optString("translateHint", ""),
                useLoudspeaker = obj.optBoolean("useLoudspeaker", true),
                backgroundKeepAlive = obj.optBoolean("backgroundKeepAlive", true),
                starkHudEnabled = obj.optBoolean("starkHudEnabled", true),
                activePresetName = obj.optString("activePresetName", "Miron Classic"),
                systemInstruction = obj.optString("systemInstruction", MironConfig.DEFAULT_MIRON_INSTRUCTION),
                customToolsJson = obj.optString("customToolsJson", "[]"),
                customToolsEnabled = obj.optBoolean("customToolsEnabled", true),
                composioEnabled = obj.optBoolean("composioEnabled", false),
                composioMcpUrl = obj.optString("composioMcpUrl", "https://connect.composio.dev/mcp").ifBlank { "https://connect.composio.dev/mcp" },
                composioConsumerKey = obj.optString("composioConsumerKey", ""),
                composioAppsEnabled = appsSet,
                supabaseDirectEnabled = obj.optBoolean("supabaseDirectEnabled", false),
                omniNotesEnabled = obj.optBoolean("omniNotesEnabled", true),
                ethiopianCalendarEnabled = obj.optBoolean("ethiopianCalendarEnabled", true),
                deviceControlEnabled = obj.optBoolean("deviceControlEnabled", true),
                webFetchEnabled = obj.optBoolean("webFetchEnabled", true),
                nexusPythonEnabled = obj.optBoolean("nexusPythonEnabled", true),
                smsEnabled = obj.optBoolean("smsEnabled", true),
                phoneCallsEnabled = obj.optBoolean("phoneCallsEnabled", true),
                contactsEnabled = obj.optBoolean("contactsEnabled", true),
                notificationsEnabled = obj.optBoolean("notificationsEnabled", true),
                appsManagerEnabled = obj.optBoolean("appsManagerEnabled", true),
                agentVisionEnabled = obj.optBoolean("agentVisionEnabled", true),
                memoryEnabled = obj.optBoolean("memoryEnabled", true),
                telegramEnabled = obj.optBoolean("telegramEnabled", true),
                telegramApiId = obj.optString("telegramApiId", ""),
                telegramApiHash = obj.optString("telegramApiHash", ""),
                telegramPhone = obj.optString("telegramPhone", ""),
                telegramSession = obj.optString("telegramSession", ""),
                telegramUserLabel = obj.optString("telegramUserLabel", ""),
                telegramEdgeUrl = obj.optString("telegramEdgeUrl", ""),
                customMcpServers = mcpList
            )
        } catch (e: Exception) {
            bridge.log("MIRON_STORE_ERR", "Failed loading config: ${e.message}")
            MironConfig()
        }
    }

    fun save(bridge: HostBridge, config: MironConfig) {
        try {
            val obj = JSONObject().apply {
                put("supabaseUrl", config.supabaseUrl.trim())
                put("supabaseAnonKey", config.supabaseAnonKey.trim())
                put("leaseRpcName", config.leaseRpcName.trim().ifBlank { "lease_gemini_api_key" })
                put("fallbackGeminiKey", config.fallbackGeminiKey.trim())
                put("configVersion", 2)
                put("modelId", config.modelId)
                put("thinkingLevel", config.thinkingLevel)
                put("includeThoughts", config.includeThoughts)
                put("voiceName", config.voiceName)
                put("languageCode", config.languageCode)
                put("proactiveVideo", config.proactiveVideo)
                put("mediaResolution", config.mediaResolution)
                put("googleSearchEnabled", config.googleSearchEnabled)
                put("sessionResumptionEnabled", config.sessionResumptionEnabled)
                put("vadMode", config.vadMode)
                put("turnCoverage", config.turnCoverage)
                put("translateTargetLanguage", config.translateTargetLanguage)
                put("translateEchoTarget", config.translateEchoTarget)
                put("translateHint", config.translateHint)
                put("useLoudspeaker", config.useLoudspeaker)
                put("backgroundKeepAlive", config.backgroundKeepAlive)
                put("starkHudEnabled", config.starkHudEnabled)
                put("activePresetName", config.activePresetName)
                put("systemInstruction", config.systemInstruction)
                put("customToolsJson", config.customToolsJson)
                put("customToolsEnabled", config.customToolsEnabled)
                put("composioEnabled", config.composioEnabled)
                put("composioMcpUrl", config.composioMcpUrl.trim())
                put("composioConsumerKey", config.composioConsumerKey.trim())
                put("composioAppsEnabled", JSONArray(config.composioAppsEnabled.toList()))
                put("supabaseDirectEnabled", config.supabaseDirectEnabled)
                put("omniNotesEnabled", config.omniNotesEnabled)
                put("ethiopianCalendarEnabled", config.ethiopianCalendarEnabled)
                put("deviceControlEnabled", config.deviceControlEnabled)
                put("webFetchEnabled", config.webFetchEnabled)
                put("nexusPythonEnabled", config.nexusPythonEnabled)
                put("smsEnabled", config.smsEnabled)
                put("phoneCallsEnabled", config.phoneCallsEnabled)
                put("contactsEnabled", config.contactsEnabled)
                put("notificationsEnabled", config.notificationsEnabled)
                put("appsManagerEnabled", config.appsManagerEnabled)
                put("agentVisionEnabled", config.agentVisionEnabled)
                put("memoryEnabled", config.memoryEnabled)
                put("telegramEnabled", config.telegramEnabled)
                put("telegramApiId", config.telegramApiId.trim())
                put("telegramApiHash", config.telegramApiHash.trim())
                put("telegramPhone", config.telegramPhone.trim())
                put("telegramSession", config.telegramSession.trim())
                put("telegramUserLabel", config.telegramUserLabel.trim())
                put("telegramEdgeUrl", config.telegramEdgeUrl.trim())

                val mcpArr = JSONArray()
                config.customMcpServers.forEach { s ->
                    mcpArr.put(JSONObject().apply {
                        put("id", s.id)
                        put("name", s.name)
                        put("url", s.url)
                        put("authHeaderName", s.authHeaderName)
                        put("authHeaderValue", s.authHeaderValue)
                        put("enabled", s.enabled)
                    })
                }
                put("customMcpServers", mcpArr)
            }
            val jsonBytes = obj.toString(2).toByteArray(Charsets.UTF_8)
            bridge.saveFile(CONFIG_FILE, jsonBytes)
            try {
                val vault = getPersistentVaultFile()
                if (vault != null) {
                    vault.parentFile?.mkdirs()
                    vault.writeBytes(jsonBytes)
                }
            } catch (_: Exception) {}
        } catch (e: Exception) {
            bridge.log("MIRON_STORE_ERR", "Failed saving config: ${e.message}")
        }
    }

    fun validateCustomToolsJson(raw: String): Pair<Boolean, String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return true to "0 custom tools"
        return try {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i)
                    ?: return false to "Entry #$i must be a JSON object"
                val name = item.optString("name", "")
                if (name.isBlank() || !name.matches(Regex("^[a-zA-Z_][a-zA-Z0-9_]*$"))) {
                    return false to "Entry #$i invalid 'name' (use letters, digits, underscores)"
                }
            }
            true to "${arr.length()} valid tool(s)"
        } catch (e: Exception) {
            false to (e.message?.take(80) ?: "Invalid JSON array")
        }
    }
}