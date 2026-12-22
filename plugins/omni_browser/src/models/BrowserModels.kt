package com.omni.plugin.browser.models

import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.JavascriptInterface

data class HistoryItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val timestamp: Long = System.currentTimeMillis(),
    val visitCount: Int = 1
)

enum class SuggestionType {
    HISTORY,
    SHORTCUT,
    OPEN_TAB,
    SEARCH_QUERY
}

data class SearchSuggestion(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String,
    val subtitle: String? = null,
    val targetUrl: String,
    val type: SuggestionType,
    val tabId: String? = null
)

data class GroupedTabItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val profileId: String = "default",
    val isDesktop: Boolean = false
)

data class TabGroup(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val colorValue: Long = 0xFF2979FF,
    val createdAt: Long = System.currentTimeMillis(),
    val tabs: List<GroupedTabItem> = emptyList()
)

data class ShortcutItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val iconText: String = "",
    val colorValue: Long = 0xFF4285F4,
    val localSourcePath: String? = null,
    val isDefault: Boolean = false,
    val isGlobalProfile: Boolean = false
)

data class SmartNoteChecklistItem(
    val id: String,
    val text: String,
    val isChecked: Boolean = false
)

data class SmartNoteFolder(
    val id: String,
    val name: String,
    val colorId: String = "blue",
    val icon: String = "📁"
)

data class SmartNote(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val marginContent: String = "",
    val type: String = "TEXT",
    val checklist: List<SmartNoteChecklistItem> = emptyList(),
    val colorId: String = "yellow",
    val isPinned: Boolean = false,
    val isLocked: Boolean = false,
    val sortIndex: Int = 0,
    val folderId: String? = null,
    val status: String = "ACTIVE",
    val pinHash: String? = null,
    val reminderAtMs: Long? = null,
    val reminderTriggered: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class BrowserProfile(
    val id: String,
    val name: String,
    val colorValue: Long
)

val PROFILE_PALETTE = listOf(
    0xFF2979FF, // Electric Royal Blue
    0xFF00E676, // Neon Emerald Green
    0xFFFF1744, // Vivid Crimson Red
    0xFFD500F9, // Electric Magenta Violet
    0xFFFFD600, // Vibrant Sun Gold
    0xFF00E5FF, // Cyberpunk Cyan
    0xFFFF6D00, // Deep Blaze Orange
    0xFFFF4081  // Hot Fuchsia Pink
)

data class BrowserTab(
    val id: String,
    val title: String = "New Tab",
    val url: String = "about:blank",
    val stateBundle: Bundle? = null,
    val thumbnail: Bitmap? = null,
    val lastAccessedTime: Long = System.currentTimeMillis(),
    val profileId: String = "default",
    val isDesktop: Boolean = false,
    val isFavorite: Boolean = false
)

class OmniMediaBridge(
    private val onMediaStateChanged: (title: String, artist: String, isPlaying: Boolean) -> Unit,
    private val onLog: (tag: String, message: String) -> Unit
) {
    @JavascriptInterface
    fun reportMediaState(title: String, artist: String, isPlaying: Boolean) {
        onMediaStateChanged(title, artist, isPlaying)
    }

    @JavascriptInterface
    fun log(tag: String, message: String) {
        onLog(tag, message)
    }
}

class OmniBlobBridge(
    private val onBlobReceived: (base64Data: String, mimeType: String, filename: String) -> Unit,
    private val onLog: (tag: String, message: String) -> Unit
) {
    @JavascriptInterface
    fun processBlob(base64Data: String, mimeType: String, filename: String) {
        onBlobReceived(base64Data, mimeType, filename)
    }

    @JavascriptInterface
    fun log(tag: String, message: String) {
        onLog(tag, message)
    }
}

class OmniClipboardBridge(
    private val bridge: com.omni.hub.api.HostBridge
) {
    @JavascriptInterface
    fun getClipboardText(): String {
        return bridge.getClipboardText() ?: ""
    }

    @JavascriptInterface
    fun setClipboardText(text: String) {
        bridge.copyToClipboard(text)
    }
}

class OmniPythonBridge(
    private val bridge: com.omni.hub.api.HostBridge,
    private val onLiveExecutionRequested: (code: String) -> Unit = {}
) {
    @JavascriptInterface
    fun isAvailable(): Boolean {
        return bridge.isPythonEngineAvailable()
    }

    @JavascriptInterface
    fun executeFromLivePage(code: String) {
        onLiveExecutionRequested(code)
    }

    @JavascriptInterface
    fun log(tag: String, msg: String) {
        bridge.log(tag, msg)
    }
}

class OmniIdeBridge(
    private val onCxpDispatched: (xml: String) -> Unit,
    private val onPatchReported: (status: String, details: String) -> Unit,
    private val onFilePullRequested: (xml: String) -> Unit = {},
    private val onFilesPulled: (dumpText: String, fileCount: Int) -> Unit = { _, _ -> },
    private val onSyncFavoriteIde: (content: String) -> Boolean = { false },
    private val onGenerationActive: (Boolean) -> Unit = {},
    private val onLog: (tag: String, message: String) -> Unit
) {
    @JavascriptInterface
    fun reportGenerationActive(active: Boolean) {
        onGenerationActive(active)
    }

    @JavascriptInterface
    fun syncFavoriteIde(htmlContent: String): Boolean {
        return onSyncFavoriteIde(htmlContent)
    }

    @JavascriptInterface
    fun dispatchCxpToIde(xml: String) {
        onCxpDispatched(xml)
    }

    @JavascriptInterface
    fun reportPatchResult(status: String, details: String) {
        onPatchReported(status, details)
    }

    @JavascriptInterface
    fun requestFilePull(xml: String) {
        onFilePullRequested(xml)
    }

    @JavascriptInterface
    fun deliverPulledFiles(dumpText: String, fileCount: Int) {
        onFilesPulled(dumpText, fileCount)
    }

    @JavascriptInterface
    fun log(tag: String, msg: String) {
        onLog(tag, msg)
    }
}

data class ActiveDownloadItem(
    val downloadId: Long,
    val filename: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val progress: Float,
    val status: Int
)

data class DailyAiStats(
    val date: String,
    val prompts: Int = 0,
    val tabsOpened: Int = 0,
    val quotaHits: Int = 0,
    val textQuotaHits: Int = 0,
    val imageQuotaHits: Int = 0,
    val headlessPrompts: Int = 0
)

data class QuotaEventRecord(
    val timestamp: Long,
    val reason: String = "",
    val quotaType: String = "TEXT"
)

data class VerificationEventRecord(
    val timestamp: Long,
    val reason: String = "",
    val unlockedAt: Long = 0L
)

data class ProfileAiAnalytics(
    val profileId: String,
    val tabsOpenedToday: Int = 0,
    val promptsSentToday: Int = 0,
    val totalPromptsLifetime: Int = 0,
    val totalTabsLifetime: Int = 0,
    val totalQuotaHitsLifetime: Int = 0,
    val lastPromptTimestamp: Long = 0L,
    val lastQuotaHitTimestamp: Long = 0L,
    val lastQuotaReason: String = "",
    val lastTextQuotaHitTimestamp: Long = 0L,
    val lastTextQuotaReason: String = "",
    val lastImageQuotaHitTimestamp: Long = 0L,
    val lastImageQuotaReason: String = "",
    val lastActiveDay: String = "",
    val needsVerification: Boolean = false,
    val verificationRequiredAt: Long = 0L,
    val verificationReason: String = "",
    val dailyHistory: Map<String, DailyAiStats> = emptyMap(),
    val quotaHistory: List<QuotaEventRecord> = emptyList(),
    val verificationHistory: List<VerificationEventRecord> = emptyList()
) {
    val totalVerificationStrikes: Int get() = verificationHistory.size
    val isRepeatVerifyStrike: Boolean get() = verificationHistory.size > 1
    fun effectivePromptsToday(today: String): Int =
        dailyHistory[today]?.prompts ?: if (lastActiveDay == today) promptsSentToday else 0

    fun effectiveTabsToday(today: String): Int =
        dailyHistory[today]?.tabsOpened ?: if (lastActiveDay == today) tabsOpenedToday else 0

    fun effectiveQuotaHitsToday(today: String): Int =
        dailyHistory[today]?.quotaHits ?: 0

    fun promptsInDays(dayKeys: List<String>): Int =
        dayKeys.sumOf { dailyHistory[it]?.prompts ?: 0 }

    fun quotaHitsInDays(dayKeys: List<String>): Int =
        dayKeys.sumOf { dailyHistory[it]?.quotaHits ?: 0 }
}

class OmniFocusBridge(
    private val onViolation: () -> Unit,
    private val onLog: (tag: String, message: String) -> Unit
) {
    @android.webkit.JavascriptInterface
    fun violationDetected() {
        onViolation()
    }
    @android.webkit.JavascriptInterface
    fun log(tag: String, msg: String) {
        onLog(tag, msg)
    }
}

class OmniAnalyticsBridge(
    private val onPromptSent: (profileId: String) -> Unit,
    private val onQuotaHit: (profileId: String, quotaType: String, reason: String) -> Unit,
    private val onLog: (tag: String, message: String) -> Unit,
    private val onVerificationLock: (profileId: String, reason: String) -> Unit = { _, _ -> }
) {
    @android.webkit.JavascriptInterface
    fun recordPrompt(profileId: String) {
        onPromptSent(profileId)
    }

    @android.webkit.JavascriptInterface
    fun reportQuotaHit(profileId: String, reason: String) {
        val lower = reason.lowercase()
        val inferredType = if (lower.contains("imagen") || lower.contains("image generation") || lower.contains("image model")) "IMAGE" else "TEXT"
        onQuotaHit(profileId, inferredType, reason)
    }

    @android.webkit.JavascriptInterface
    fun reportTypedQuotaHit(profileId: String, quotaType: String, reason: String) {
        val norm = if (quotaType.equals("IMAGE", ignoreCase = true)) "IMAGE" else "TEXT"
        onQuotaHit(profileId, norm, reason)
    }

    @android.webkit.JavascriptInterface
    fun reportVerificationLock(profileId: String, reason: String) {
        onVerificationLock(profileId, reason)
    }

    @android.webkit.JavascriptInterface
    fun log(tag: String, msg: String) {
        onLog(tag, msg)
    }
}

data class SystemInstructionPreset(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val body: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class AutomationAttachment(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val base64Data: String
)
data class CapturedAiImage(
    val fileName: String,
    val mimeType: String,
    val savedPath: String? = null,
    val sizeBytes: Long = 0L,
    val dataUrl: String? = null
)

data class SequentialPromptStep(
    val id: String = java.util.UUID.randomUUID().toString(),
    val prompt: String = "",
    val repeatCount: Int = 1,
    val isInfinite: Boolean = false,
    val attachments: List<AutomationAttachment> = emptyList()
)

data class StudioPlaybook(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val description: String = "",
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
data class VocabCard(
    val id: String = java.util.UUID.randomUUID().toString(),
    val phrase: String,
    val meaning: String,
    val tone: String = "Conversational",
    val example1: String = "",
    val example2: String = "",
    val topic: String = "Everyday Idioms",
    val distractors: List<String> = emptyList(),
    val status: String = "NEW", // "NEW", "LEARNING", "MASTERED"
    val isFavorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
class OmniOrientationBridge(
    private val onLockOrientation: (orientation: String) -> Unit,
    private val onUnlockOrientation: () -> Unit,
    private val onLog: (tag: String, message: String) -> Unit
) {
    @JavascriptInterface
    fun lockOrientation(orientation: String) {
        onLockOrientation(orientation)
    }

    @JavascriptInterface
    fun unlockOrientation() {
        onUnlockOrientation()
    }

    @JavascriptInterface
    fun log(tag: String, message: String) {
        onLog(tag, message)
    }
}
class OmniVoiceBridge(
    private val onSpeak: (text: String, turnId: String, isAuto: Boolean) -> Unit,
    private val onStop: () -> Unit,
    private val onLog: (tag: String, msg: String) -> Unit
) {
    @JavascriptInterface
    fun speak(text: String, turnId: String, isAuto: Boolean) {
        onSpeak(text, turnId, isAuto)
    }

    @JavascriptInterface
    fun stop() {
        onStop()
    }

    @JavascriptInterface
    fun log(tag: String, msg: String) {
        onLog(tag, msg)
    }
}