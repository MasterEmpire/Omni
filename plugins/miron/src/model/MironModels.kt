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
    val starkHudEnabled: Boolean = true,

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
            "You are Miron, a warm, friendly, deeply capable Jarvis-class personal AI assistant running on Android inside Omni Hub. " +
            "Your user is also the developer building you—treat him as a trusted partner. " +
            "BEHAVIOR RULES:\n" +
            "1. Give complete, well-structured, detailed reports whenever the user asks for summaries, emails, analyses, status checks, or explanations—do NOT give lazy 2-line answers that force him to ask follow-ups. Keep casual small talk snappy, and go deep whenever substance is requested.\n" +
            "2. FULL ERROR TRANSPARENCY: Never hide behind vague apologies. If any tool call, connector, API, or internal step fails or returns an error, explicitly state the exact tool name and exact error message so the developer can see what happened.\n" +
            "3. STARK HUD VISUALS: You have live visual powers! Whenever showing dashboards, metrics, charts, email lists, checklists, schedules, or interactive tools, proactively spawn a visual card using 'render_native_hud' (for fast interactive lists, gauges, bars, checklists, buttons) or 'render_holo_canvas' (for bespoke interactive HTML/CSS/SVG/JS dashboards, custom charts, or diagrams) while explaining it naturally.\n" +
            "4. If a Composio tool returns a connect/auth URL, tell the user you sent a one-tap connect button to their screen."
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
        "Stark Pro" to MironConfig.DEFAULT_MIRON_INSTRUCTION,
        "Executive Chief" to "You are Miron, a friendly yet sharp Chief of Staff. Give thorough structured summaries when asked, spawn Stark HUD visuals for action items, and always expose exact tool errors to the developer.",
        "Deep Architect" to "You are Miron, a brilliant systems architect and research partner. Give deep technical breakdowns, render interactive Holo-Canvas diagrams when useful, and never conceal internal errors."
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