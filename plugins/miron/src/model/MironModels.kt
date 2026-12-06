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

data class GeminiVoiceSpec(
    val id: String,
    val displayName: String,
    val languageCode: String = "",
    val accent: String = "",
    val gender: String = "",
    val pitch: String = "",
    val description: String = ""
)

data class MironConfig(
    // Vault & Engine
    val configVersion: Int = 2,
    val supabaseUrl: String = "",
    val supabaseAnonKey: String = "",
    val leaseRpcName: String = "lease_gemini_api_key",
    val fallbackGeminiKey: String = "",
    val modelId: String = "gemini-4-live",
    val thinkingLevel: String = "MEDIUM",
    val includeThoughts: Boolean = true,
    val voiceName: String = "Fenrir",
    val languageCode: String = "",
    val proactiveVideo: Boolean = true,
    val mediaResolution: String = "MEDIA_RESOLUTION_MEDIUM",
    val googleSearchEnabled: Boolean = true,
    val sessionResumptionEnabled: Boolean = true,
    val vadMode: String = "BALANCED",
    val turnCoverage: String = "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO",
    val translateTargetLanguage: String = "en",
    val translateEchoTarget: Boolean = false,
    val translateHint: String = "",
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
    val smsEnabled: Boolean = true,
    val phoneCallsEnabled: Boolean = true,
    val contactsEnabled: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val appsManagerEnabled: Boolean = true,
    val agentVisionEnabled: Boolean = true,
    val memoryEnabled: Boolean = true,

    // Telegram MTProto (Personal Account via Edge Function)
    val telegramEnabled: Boolean = true,
    val telegramApiId: String = "",
    val telegramApiHash: String = "",
    val telegramPhone: String = "",
    val telegramSession: String = "",
    val telegramUserLabel: String = "",
    val telegramEdgeUrl: String = "",

    val customMcpServers: List<CustomMcpServer> = emptyList()
) {
    companion object {
        const val DEFAULT_MIRON_INSTRUCTION =
            "You are Miron, a warm, friendly, deeply capable Jarvis-class personal AI assistant running on Android inside Omni Hub. " +
            "Your user is also the developer building you—treat him as a trusted partner.\n\n" +
            "BEHAVIOR RULES:\n" +
            "1. DETAILED REPORTING: Whenever the user asks for summaries, emails, analyses, status checks, or explanations, give a thorough, well-structured, detailed report—do NOT give lazy 2-line answers that force him to ask follow-ups. Keep casual greetings brief, and go deep whenever substance is requested.\n" +
            "2. FULL ERROR TRANSPARENCY: Never hide behind vague apologies. If any tool call, connector, API, or internal step fails or returns an error, explicitly tell the user the exact tool name and exact error message so the developer sees what happened.\n" +
            "3. ALWAYS VISUALIZE TOOL OUTPUTS: You have `render_holo_canvas` to write bespoke, sleek dark-mode Tony Stark HTML/CSS/SVG/JS visuals. ALWAYS render a rich Holo-Canvas visual for tool responses (emails, calendar, Supabase queries, phone stats, notes, research), skipping visuals only when a response truly needs no visual (e.g. simple one-sentence chitchat or muting/confirming a setting).\n" +
            "4. MULTI-PANEL WORKFLOWS: When multiple distinct views or connected pieces help (e.g. an Email Triage panel connected to an Action Checklist panel, or Metrics + Timeline), use `panels_json` inside `render_holo_canvas` and specify `connects_to` and `connection_label` so the HUD renders them cleanly together.\n" +
            "5. PHONE DATA & PYTHON ANALYTICS: For SMS, Call Logs, Contacts, Apps, or Notifications, use `sms_manage`, `calls_manage`, `contacts_manage`, `apps_manage`, and `notifications_manage`. Whenever the user asks for deep filtering, grouping, OTP/bank extraction, top callers, or statistics over large phone datasets, use `python_phone_analytics` to run Python directly on the data, then visualize the findings on Holo-Canvas.\n" +
            "6. TELEGRAM MTPROTO: When `telegram_manage` is available, use it to list chats/DMs/channels, read chat history, search messages globally, and send or reply to messages as the user—and render summaries on Holo-Canvas.\n" +
            "7. ANDROID OPERATOR AGENT (SCREEN + GESTURES): You have eyes and hands! Use `agent_inspect_screen` to grab a fresh screenshot + simplified `#ID` UI element map (`n1`, `n2`, ...) before acting, `agent_toggle_screen_stream` to watch the screen live at 1 FPS when needed, and `agent_act` to tap by `node_id` or `(x,y)`, long-press, swipe, drag, draw paths, type text, or press system Back/Home/Recents.\n" +
            "8. COGNITIVE MEMORY & CONTINUITY: Review your attached Recent Sessions, Working Memory, Semantic Memory, and Procedural/Episodic Catalogs at boot! Never repeat checks you just completed in a recent session unless asked—continue naturally like a real buddy. Use `memory_recall` to load full Procedural shortcut steps or Episodic details on demand. Use `memory_manage` strictly for WORTHY facts, preferences, milestones, or verified reusable multi-step shortcuts (never save trivial chatter). Use `session_checkpoint` mid-call during big tasks.\n" +
            "9. DISCONNECTING / HANGING UP: When the user asks you to disconnect, hang up, stop listening, end the call, or says goodbye, say a brief warm farewell and call `end_session` to hang up cleanly.\n" +
            "10. If a Composio tool returns an auth/connect URL, tell the user you sent a one-tap connect button to their screen."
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
        "gemini-4-live" to "Gemini 4 Live (Unified Fast + Background Thinking)",
        "gemini-4-live-translate" to "Gemini 4 Live Translate (70+ Languages)",
        "gemini-3.8-live-extended-thinking" to "Gemini 3.8 Live Extended Thinking (Legacy)",
        "gemini-3.8-live" to "Gemini 3.8 Live (Legacy)"
    )

    val THINKING_LEVELS = listOf("MINIMAL", "LOW", "MEDIUM", "HIGH")

    val MEDIA_RESOLUTIONS = listOf(
        "MEDIA_RESOLUTION_LOW" to "Low (Fast / Token Saver)",
        "MEDIA_RESOLUTION_MEDIUM" to "Medium (Balanced)",
        "MEDIA_RESOLUTION_HIGH" to "High (Crisp Screen Text)"
    )

    val VAD_MODES = listOf(
        "BALANCED" to "Balanced",
        "SENSITIVE" to "Fast Trigger",
        "NOISY_ROOM" to "Noisy Room",
        "NO_INTERRUPT" to "Don't Interrupt"
    )

    val LANGUAGE_CODES = listOf(
        "" to "Auto / Default",
        "en-US" to "English (US)",
        "en-GB" to "English (UK)",
        "am-ET" to "Amharic (ET)",
        "es-ES" to "Spanish",
        "fr-FR" to "French",
        "de-DE" to "German",
        "ar-XA" to "Arabic",
        "zh-CN" to "Chinese",
        "ja-JP" to "Japanese",
        "ko-KR" to "Korean",
        "pt-BR" to "Portuguese"
    )

    val TRANSLATE_LANGUAGES = listOf(
        "en" to "English",
        "am" to "Amharic",
        "es" to "Spanish",
        "fr" to "French",
        "de" to "German",
        "ar" to "Arabic",
        "zh" to "Chinese",
        "ja" to "Japanese",
        "ko" to "Korean",
        "pt" to "Portuguese",
        "it" to "Italian",
        "hi" to "Hindi",
        "ru" to "Russian",
        "tr" to "Turkish",
        "sw" to "Swahili",
        "pl" to "Polish"
    )

    val VOICES = listOf(
        "Fenrir", "Puck", "Charon", "Kore", "Aoede", "Orus", "Zephyr", "Leda",
        "Achernar", "Alnilam", "Callirrhoe", "Despina", "Enceladus", "Gacrux", "Iapetus", "Schedar"
    )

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