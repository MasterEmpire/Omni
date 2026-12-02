package com.omni.plugin.miron.model

enum class MironSessionState {
    IDLE,
    LEASING_KEY,
    CONNECTING,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR
}

enum class FeedItemType {
    USER,
    MIRON,
    THOUGHT,
    TOOL_CALL,
    TOOL_RESULT,
    SYSTEM,
    ERROR
}

data class LiveFeedItem(
    val id: String,
    val type: FeedItemType,
    val title: String,
    val body: String,
    val actionUrl: String? = null,
    val actionLabel: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

data class CustomMcpServer(
    val id: String,
    val name: String,
    val url: String,
    val authHeaderName: String = "Authorization",
    val authHeaderValue: String = "",
    val enabled: Boolean = true
)

data class McpToolSchema(
    val serverId: String,
    val serverName: String,
    val originalName: String,
    val geminiName: String,
    val description: String,
    val parametersJson: String
)

data class MironConfig(
    // Vault & Engine
    val supabaseUrl: String = "",
    val supabaseAnonKey: String = "",
    val leaseRpcName: String = "lease_gemini_api_key",
    val fallbackGeminiKey: String = "",
    val modelId: String = "gemini-3.8-live-extended-thinking",
    val thinkingLevel: String = "MEDIUM",
    val voiceName: String = "Fenrir",
    val useLoudspeaker: Boolean = true,
    val backgroundKeepAlive: Boolean = true,

    // Brain & Prompts
    val activePresetName: String = "Miron Classic",
    val systemInstruction: String = DEFAULT_MIRON_INSTRUCTION,
    val customToolsJson: String = "[]",
    val customToolsEnabled: Boolean = true,

    // Connectors & Integrations
    val composioEnabled: Boolean = false,
    val composioMcpUrl: String = "https://connect.composio.dev/mcp",
    val composioConsumerKey: String = "",
    val composioAppsEnabled: Set<String> = setOf("gmail", "googledrive", "googlecalendar", "github", "notion"),

    val supabaseDirectEnabled: Boolean = false,
    val omniNotesEnabled: Boolean = true,
    val ethiopianCalendarEnabled: Boolean = true,
    val deviceControlEnabled: Boolean = true,
    val webFetchEnabled: Boolean = true,
    val nexusPythonEnabled: Boolean = true,

    val customMcpServers: List<CustomMcpServer> = emptyList()
) {
    companion object {
        const val DEFAULT_MIRON_INSTRUCTION =
            "You are Miron, a sharp, loyal, witty Jarvis-class personal AI assistant running on the user's Android device inside Omni Hub. " +
            "Speak naturally, concisely, and decisively—never ramble like a wall of text when speaking aloud. " +
            "When the user asks you to check emails, drive files, notes, calendar reminders, databases, or phone settings, proactively invoke your connected tools in the background. " +
            "If a Composio connector returns an authentication or connect URL, briefly tell the user you sent a one-tap connect button to their screen. " +
            "Address the user respectfully and confidently."
    }
}

data class ConnectorAppSpec(
    val id: String,
    val name: String,
    val badge: String,
    val subtitle: String,
    val searchHint: String
)

object MironCatalog {
    val COMPOSIO_APPS = listOf(
        ConnectorAppSpec("supabase", "Supabase", "🟩", "Manage projects, SQL, tables & auth via Composio", "supabase"),
        ConnectorAppSpec("gmail", "Gmail", "📧", "Read, search, draft & send emails", "gmail"),
        ConnectorAppSpec("googledrive", "Google Drive", "📁", "Search, read & organize Drive files", "google drive"),
        ConnectorAppSpec("googlecalendar", "Google Calendar", "📆", "View, create & update events", "google calendar"),
        ConnectorAppSpec("github", "GitHub", "🐙", "Repos, issues, PRs & code search", "github"),
        ConnectorAppSpec("notion", "Notion", "📓", "Search & update pages and databases", "notion"),
        ConnectorAppSpec("slack", "Slack", "💬", "Read channels & send messages", "slack"),
        ConnectorAppSpec("spotify", "Spotify", "🎧", "Control playback & search tracks", "spotify"),
        ConnectorAppSpec("linear", "Linear", "📐", "Manage tasks & sprint issues", "linear"),
        ConnectorAppSpec("discord", "Discord", "🎮", "Channels & server messages", "discord"),
        ConnectorAppSpec("twitter", "X / Twitter", "𝕏", "Search posts & publish updates", "twitter")
    )

    val MODELS = listOf(
        "gemini-3.8-live-extended-thinking" to "Gemini 3.8 Live Extended Thinking (Deep Reasoning)",
        "gemini-3.8-live" to "Gemini 3.8 Live (Ultra-Low Latency)"
    )

    val THINKING_LEVELS = listOf("LOW", "MEDIUM", "HIGH")

    val VOICES = listOf("Fenrir", "Puck", "Charon", "Kore", "Aoede", "Orus", "Zephyr")

    val PERSONA_PRESETS = listOf(
        "Miron Classic" to MironConfig.DEFAULT_MIRON_INSTRUCTION,
        "Executive Chief" to "You are Miron, an ultra-efficient Chief of Staff. Give crisp 1-2 sentence executive summaries, surface action items immediately, and execute tool calls without unnecessary chatter.",
        "Deep Architect" to "You are Miron, a brilliant systems architect and research partner. Use extended thinking carefully before answering complex questions, verify facts with tools, and explain tradeoffs clearly."
    )

    const val SAMPLE_CUSTOM_TOOLS_TEMPLATE = """[
  {
    "name": "trigger_home_webhook",
    "description": "Triggers a custom HTTP POST webhook with a command payload.",
    "parameters": {
      "type": "OBJECT",
      "properties": {
        "webhook_url": {
          "type": "STRING",
          "description": "Target HTTPS webhook URL"
        },
        "command": {
          "type": "STRING",
          "description": "Action command name"
        }
      },
      "required": ["webhook_url", "command"]
    }
  }
]"""
}