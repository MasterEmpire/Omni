package com.omni.plugin.browser.state

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.*
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.engine.*
import com.omni.plugin.browser.models.*
import com.omni.plugin.browser.services.CaptchaSolverService
import com.omni.plugin.browser.services.DownloadController
import com.omni.plugin.browser.storage.VaultManager
import com.omni.plugin.browser.models.DEFAULT_STARTER_PLAYBOOK_HTML
import com.omni.plugin.browser.utils.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SmartNotesSessionState {
    var isEditing by mutableStateOf(false)
    var editingNoteId by mutableStateOf<String?>(null)
    var editTitle by mutableStateOf("")
    var editContent by mutableStateOf("")
    var editColorId by mutableStateOf("yellow")
    var editFolderId by mutableStateOf<String?>(null)
    var editIsPinned by mutableStateOf(false)

    var viewingNoteId by mutableStateOf<String?>(null)
    var viewingNoteSnapshot by mutableStateOf<SmartNote?>(null)

    var searchQuery by mutableStateOf("")
    var selectedFolderFilter by mutableStateOf<String?>(null)

    var listScrollIndex by mutableIntStateOf(0)
    var listScrollOffset by mutableIntStateOf(0)

    var noteViewScrollValue by mutableIntStateOf(0)
    var noteViewScrollMax by mutableIntStateOf(0)
    var noteEditScrollValue by mutableIntStateOf(0)
    var noteEditScrollMax by mutableIntStateOf(0)
    var pendingScrollSyncMode by mutableStateOf<String?>(null)
}
class BrowserStateHolder(
    val context: Context,
    val bridge: HostBridge,
    val coroutineScope: CoroutineScope
) : WebViewEventListener, AutomationCallback {

    // Subsystems
    val vaultManager = VaultManager(context, bridge)
    val downloadController = DownloadController(context, bridge)
    val captchaService = CaptchaSolverService(bridge)
    val sourceDumper = com.omni.plugin.browser.services.WebSourceDumper(context, bridge)
    val poolManager = WebViewPoolManager(context, bridge)
    val automator = AiStudioAutomator(context, bridge)
    val unifiedNotesStore = com.omni.plugin.browser.storage.UnifiedNotesStore(context, bridge)

    // UI & Profile State
    var profiles by mutableStateOf(listOf(BrowserProfile("default", "Default", 0xFF2979FF)))
    var selectedProfileId by mutableStateOf("default")
    var editingProfile by mutableStateOf<BrowserProfile?>(null)

    // Server & Shortcuts State
    var localServerPort by mutableIntStateOf(8080)
    val ideInternalPath: String get() = "http://localhost:$localServerPort/"
    val defaultShortcuts = listOf(
        ShortcutItem(title = "Local IDE", url = "http://localhost:8080/", iconText = "💻", colorValue = 0xFF58A6FF, localSourcePath = "/storage/emulated/0/Download/F/index.html", isDefault = true, isGlobalProfile = true),
        ShortcutItem(id = "python_lab", title = "Python Lab", url = "http://localhost:8080/vault_python_lab/index.html", iconText = "🐍", colorValue = 0xFF00E5FF, isDefault = false, isGlobalProfile = true),
        ShortcutItem(title = "Google", url = "https://www.google.com", iconText = "G", colorValue = 0xFF4285F4),
        ShortcutItem(title = "YouTube", url = "https://m.youtube.com", iconText = "▶", colorValue = 0xFFEA4335),
        ShortcutItem(title = "Bot Test", url = "https://bot.sannysoft.com/", iconText = "🕵️", colorValue = 0xFF34A853),
        ShortcutItem(title = "GitHub", url = "https://github.com", iconText = "⌥", colorValue = 0xFF24292E),
        ShortcutItem(title = "Reddit", url = "https://reddit.com", iconText = "R", colorValue = 0xFFFF4500),
        ShortcutItem(title = "DuckDuckGo", url = "https://duckduckgo.com", iconText = "D", colorValue = 0xFFDE5833),
        ShortcutItem(title = "Wikipedia", url = "https://wikipedia.org", iconText = "W", colorValue = 0xFF5F6368),
        ShortcutItem(title = "BrowserLeaks", url = "https://browserleaks.com/javascript", iconText = "🔍", colorValue = 0xFF9C27B0)
    )
    var shortcuts by mutableStateOf(defaultShortcuts)
    val faviconCache = mutableStateMapOf<String, Bitmap>()
    var editingShortcut by mutableStateOf<ShortcutItem?>(null)
    var isAddingShortcut by mutableStateOf(false)

    // Tabs & Navigation State
    var tabs by mutableStateOf(listOf(BrowserTab(id = "tab_1", title = "New Tab", url = "about:blank", profileId = "default")))
    var activeTabId by mutableStateOf("tab_1")
    var isTabSwitcherOpen by mutableStateOf(false)
    var isHomeOverlayOpen by mutableStateOf(true)

    // Tab Cryostasis & Grouping State
    var tabGroups by mutableStateOf<List<TabGroup>>(emptyList())
    var isSelectionMode by mutableStateOf(false)
    var selectedTabIds by mutableStateOf<Set<String>>(emptySet())
    var showGroupNamingDialog by mutableStateOf(false)

    // Browsing History & Omnibox Suggestions
    var history by mutableStateOf<List<HistoryItem>>(emptyList())
    var suggestions by mutableStateOf<List<SearchSuggestion>>(emptyList())
    var isSearchFocused by mutableStateOf(false)
    private var suggestionJob: Job? = null

    var currentUrl by mutableStateOf("about:blank")
    var urlInputText by mutableStateOf("")
    var pageTitle by mutableStateOf("New Tab")
    var isLoading by mutableStateOf(false)
    var loadProgress by mutableFloatStateOf(0f)
    val tabProgressMap = mutableStateMapOf<String, Int>()
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var isDesktopMode by mutableStateOf(false)
    var showMenu by mutableStateOf(false)
    var previousActiveTabId by mutableStateOf<String?>(null)

    var containerLayout: FrameLayout? = null
    var currentWebView: WebView? = null
    var isCurrentTabHibernated by mutableStateOf(false)
    var sleepingTabIds by mutableStateOf<Set<String>>(emptySet())
    val activePlaybookTabIds = mutableStateListOf<String>()
    var isBackgroundOverlayHosting by mutableStateOf(false)
    var customFullscreenView by mutableStateOf<android.view.View?>(null)
    var customFullscreenTabId by mutableStateOf<String?>(null)
    private var customFullscreenCallback: WebChromeClient.CustomViewCallback? = null
    var isFullscreenLandscape by mutableStateOf(false)
    private var hasExplicitOrientationLock by mutableStateOf(false)
    var isBrowserImmersiveMode by mutableStateOf(false)
    private var backgroundHostOverlayView: FrameLayout? = null
    var foregroundHeadlessContainer: FrameLayout? = null

    // Temporary Popup Tab & Opener Tracking
    val popupTabs = mutableSetOf<String>()
    val tabOpenerMap = mutableMapOf<String, String>()
    private var activeCreatingPopupParentId: String? = null

    // Dialog Visibility States
    var showSettingsDialog by mutableStateOf(false)
    var showDownloadsDialog by mutableStateOf(false)
    var showSmartNotesDialog by mutableStateOf(false)
    var smartNotes by mutableStateOf<List<SmartNote>>(emptyList())
    val smartNotesSession = SmartNotesSessionState()
    var smartNoteFolders by mutableStateOf<List<SmartNoteFolder>>(emptyList())
    var smartNotesMasterPinHash by mutableStateOf<String?>(null)
    val unlockedSmartNoteIds = mutableStateListOf<String>()
    var showStudioLabDialog by mutableStateOf(false)
    var showExportChatDialog by mutableStateOf(false)
    var isExportingChat by mutableStateOf(false)
    var exportChatJson by mutableStateOf("")
    var exportChatError by mutableStateOf<String?>(null)
    var exportChatDiagJson by mutableStateOf("")
    var exportChatIncludeThoughts by mutableStateOf(false)
    var exportChatTurnCount by mutableIntStateOf(0)
    var exportChatSkippedThoughts by mutableIntStateOf(0)
    var exportChatModel by mutableStateOf("")
    var exportChatTitle by mutableStateOf("")
    var playbooks by mutableStateOf<List<com.omni.plugin.browser.models.StudioPlaybook>>(emptyList())
    val trackedDownloadIds = mutableStateListOf<Long>()
    var activeDownloadsList by mutableStateOf<List<ActiveDownloadItem>>(emptyList())
    var completedFilesList by mutableStateOf<List<File>>(emptyList())

    // Background Audio & Media State
    var isBackgroundAudioEnabled by mutableStateOf(true)
    var currentMediaTitle by mutableStateOf("")
    var currentMediaArtist by mutableStateOf("")
    var isMediaPlaying by mutableStateOf(false)
    var activeMediaTabId by mutableStateOf<String?>(null)

    // Menu Layout State
    val defaultActiveMenu = listOf("force_dark", "desktop_mode", "boost", "vocab", "immersive_mode", "data_saver", "site_cache", "page_zoom", "favorite_tab", "focus_lock", "copy_url", "dom_snapshot", "full_source", "export_chat", "local_ide", "autopilot", "studio_lab", "ai_automator", "smart_notes", "downloads", "recents", "diagnostics", "settings", "exit")
    var activeMenuItems by mutableStateOf(defaultActiveMenu)
    var isDumpingSource by mutableStateOf(false)
    var sourceDumpStatus by mutableStateOf("")
    var hiddenMenuItems by mutableStateOf<List<String>>(emptyList())
    var showMenuCustomizerDialog by mutableStateOf(false)
    val defaultBottomBar = listOf("smart_notes", "downloads", "home", "tabs", "menu")
    var bottomBarItems by mutableStateOf(defaultBottomBar)
    val defaultTopBar = listOf("quick_toggle", "tabs")
    var topBarItems by mutableStateOf(defaultTopBar)
    val defaultTopLeft = listOf("home")
    var topLeftItems by mutableStateOf(defaultTopLeft)
    var isBottomBarCollapsed by mutableStateOf(false)

    // Solver & Data-saver States
    var solverApiKey by mutableStateOf("")
    var filePickerProvider by mutableStateOf("NEXUS")
    var autoSolveEnabled by mutableStateOf(true)
    var forceDarkWebPages by mutableStateOf(false)
    var isErudaEnabled by mutableStateOf(false)
    var dataSaverMode by mutableStateOf("MEDIUM") // "OFF", "MEDIUM", "EXTREME"
    val isDataSaverEnabled: Boolean get() = dataSaverMode != "OFF"
    var blockAiStudioBack by mutableStateOf(true)
    var lastAiStudioBackPressTimestamp = 0L
    var lastIdeBackPressTimestamp = 0L
    // Gemini Live Read Aloud States
    var geminiApiKey by mutableStateOf("")
    var autoReadAloud by mutableStateOf(false)
    var geminiVoiceName by mutableStateOf("Default")
    var readAloudEnabled by mutableStateOf(true)
    var showReadAloudPill by mutableStateOf(true)
    var showAiNavArrows by mutableStateOf(true)
    var aiNavArrowOffsetX by mutableFloatStateOf(0f)
    var aiNavArrowOffsetY by mutableFloatStateOf(0f)
    var voicePlaybackState by mutableStateOf("IDLE")
    var voiceActiveTurnId by mutableStateOf<String?>(null)
    var voiceChunkProgress by mutableStateOf("")

    val voiceEngine = com.omni.plugin.browser.services.GeminiLiveVoiceEngine(
        bridge = bridge,
        scope = coroutineScope,
        onStateChanged = { state, turnId, progress ->
            voicePlaybackState = state
            voiceActiveTurnId = turnId
            voiceChunkProgress = progress
            syncVoiceStateToActiveWebView()
        }
    )

    // Automator States
    var showAutomationDialog by mutableStateOf(false)
    var showAutomationResultDialog by mutableStateOf(false)
    var autoSelectedProfileId by mutableStateOf("default")
    var autoSelectedModel by mutableStateOf("Gemini 3.7 Flash")
    var autoThinkingLevel by mutableStateOf("Default")
    var autoTemporaryChat by mutableStateOf(false)
    var autoAttachments by mutableStateOf<List<AutomationAttachment>>(emptyList())
    var systemPresets by mutableStateOf<List<SystemInstructionPreset>>(emptyList())
    var autoSystemPromptTitle by mutableStateOf("")
    var autoSystemPrompt by mutableStateOf("")
    var autoFallbackToLocalPreset by mutableStateOf(true)
    var autoUserPrompt by mutableStateOf("")
    var promptSteps by mutableStateOf(listOf(SequentialPromptStep(prompt = "")))
    var isAutomating by mutableStateOf(false)

    // AI Studio Profile Analytics & Health
    var aiAnalytics by mutableStateOf<Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics>>(emptyMap())
    val domainUploadPaths = mutableStateMapOf<String, String>()
    // Domain Page Zoom State
    val domainZoomLevels = mutableStateMapOf<String, Float>()
    var showZoomBar by mutableStateOf(false)

    // Site Cache Vault
    val siteCacheManager = com.omni.plugin.browser.services.SiteCacheManager(context, bridge).also {
        poolManager.siteCacheManager = it
    }
    var currentSiteCacheSize by mutableLongStateOf(0L)
    var memoryLoadPercent by mutableIntStateOf(25)
    var isBoostFlashActive by mutableStateOf(false)
    private var boostFlashJob: Job? = null
    // Groq Vocab Spark & Live AI Ready Watcher
    val groqVocabService = com.omni.plugin.browser.services.GroqVocabService(bridge)
    var groqApiKey by mutableStateOf("")
    var showVocabDialog by mutableStateOf(false)
    var vocabCards by mutableStateOf<List<VocabCard>>(emptyList())
    var vocabSeenPhrases by mutableStateOf<Set<String>>(emptySet())
    var vocabTopic by mutableStateOf("Everyday Idioms")
    var vocabTopics by mutableStateOf(com.omni.plugin.browser.storage.DEFAULT_VOCAB_TOPICS)
    var vocabRotateIdx by mutableIntStateOf(0)
    var vocabReviewDateKey by mutableStateOf("")
    var vocabReviewsToday by mutableIntStateOf(0)
    var isVocabFetching by mutableStateOf(false)
    var vocabError by mutableStateOf<String?>(null)
    var isAnyAiTabGenerating by mutableStateOf(false)
    var isAiReadyNoticeVisible by mutableStateOf(false)
    var lastGeneratingAiTabId by mutableStateOf<String?>(null)

    // Live On-Screen Auto-Pilot State (In-Memory Only, Defaults to Off)
    var isAutoPilotUserArmed by mutableStateOf(false)
    var isLiveAutoPilotEnabled by mutableStateOf(false)
    var isAutoPilotConfirmEnabled by mutableStateOf(false)
    var pendingAutoPilotPayload by mutableStateOf<String?>(null)
    var pendingAutoPilotActionType by mutableStateOf<String?>(null) // "CXP", "PYTHON", "PULL"
    var pendingAutoPilotSourceTabId by mutableStateOf<String?>(null)
    var showAutoPilotConfirmDialog by mutableStateOf(false)
    private sealed class PendingPullTarget {
        data class AiStudioTab(val tabId: String) : PendingPullTarget()
        data class Playbook(val onResult: (String, Int) -> Unit) : PendingPullTarget()
    }
    private data class QueuedPullRequest(
        val xml: String,
        val target: PendingPullTarget,
        val createdAtMs: Long = System.currentTimeMillis()
    )
    private val pullLock = Any()
    private val pullQueue = ArrayDeque<QueuedPullRequest>()
    private var inFlightPull: QueuedPullRequest? = null
    private var inFlightPullTimeoutJob: Job? = null
    private val pullMainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    var liveAutoPilotStatus by mutableStateOf("Watching")
    var automationStatus by mutableStateOf("Idle")

    // CXP Auto-Commit Banner State
    var cxpPillStatus by mutableStateOf<String?>(null)
    var cxpPillMessage by mutableStateOf("")
    var cxpPillIdeTabId by mutableStateOf<String?>(null)
    var showCxpPill by mutableStateOf(false)
    private var cxpPillDismissJob: Job? = null
    var automationThoughts by mutableStateOf("")
    var automationResult by mutableStateOf("")
    var automationError by mutableStateOf<String?>(null)
    var automationElapsedSec by mutableIntStateOf(0)
    var automationImages by mutableStateOf<List<CapturedAiImage>>(emptyList())

    // Undo Banner State
    var lastClosedTabsSnapshot by mutableStateOf<List<BrowserTab>?>(null)
    var lastActiveTabIdSnapshot by mutableStateOf<String?>(null)
    var undoMessage by mutableStateOf("")
    var showUndoBanner by mutableStateOf(false)
    var undoJob by mutableStateOf<Job?>(null)

    // Download Completed Pill State
    var latestDownloadedFile by mutableStateOf<File?>(null)
    var showDownloadBanner by mutableStateOf(false)
    var downloadBannerJob by mutableStateOf<Job?>(null)

    fun notifyDownloadCompleted(file: File) {
        latestDownloadedFile = file
        showDownloadBanner = true
        downloadBannerJob?.cancel()
        downloadBannerJob = coroutineScope.launch {
            delay(6500)
            showDownloadBanner = false
        }
    }

    fun deleteDownloadedFile(file: File) {
        try {
            if (file.exists()) {
                file.delete()
                refreshCompletedDownloads()
                bridge.showToast("Deleted ${file.name}")
            }
        } catch (e: Exception) {
            bridge.showToast("Delete failed: ${e.message}")
        }
    }

    fun attachFileToCurrentWebPage(file: File) {
        val wv = currentWebView
        if (wv == null || currentUrl == "about:blank") {
            bridge.showToast("No active webpage open to attach file")
            return
        }
        if (!file.exists() || !file.isFile) {
            bridge.showToast("File does not exist: ${file.name}")
            return
        }

        coroutineScope.launch(Dispatchers.IO) {
            try {
                val bytes = file.readBytes()
                val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                val mime = resolveMimeType(file)
                val filename = file.name

                withContext(Dispatchers.Main) {
                    val escapedName = org.json.JSONObject.quote(filename)
                    val escapedMime = org.json.JSONObject.quote(mime)
                    val escapedB64 = org.json.JSONObject.quote(b64)

                    val script = """
                        (function() {
                            try {
                                const fileName = $escapedName;
                                const mimeType = $escapedMime;
                                const b64 = $escapedB64;
                                const byteChars = atob(b64);
                                const byteArray = new Uint8Array(byteChars.length);
                                for (let i = 0; i < byteChars.length; i++) {
                                    byteArray[i] = byteChars.charCodeAt(i);
                                }
                                const blob = new Blob([byteArray], { type: mimeType });
                                const fileObj = new File([blob], fileName, { type: mimeType });
                                const dt = new DataTransfer();
                                dt.items.add(fileObj);

                                const fileInputs = Array.from(document.querySelectorAll('input[type="file"]'));
                                let targetInput = null;

                                for (let i = fileInputs.length - 1; i >= 0; i--) {
                                    const inp = fileInputs[i];
                                    if (inp.offsetParent !== null || inp.style.display !== 'none' || inp.style.visibility !== 'hidden') {
                                        targetInput = inp;
                                        break;
                                    }
                                }
                                if (!targetInput && fileInputs.length > 0) {
                                    targetInput = fileInputs[fileInputs.length - 1];
                                }

                                if (targetInput) {
                                    try {
                                        targetInput.files = dt.files;
                                    } catch (_) {
                                        const proto = HTMLInputElement.prototype;
                                        const desc = Object.getOwnPropertyDescriptor(proto, 'files');
                                        if (desc && desc.set) desc.set.call(targetInput, dt.files);
                                    }
                                    targetInput.dispatchEvent(new Event('change', { bubbles: true }));
                                    targetInput.dispatchEvent(new Event('input', { bubbles: true }));
                                    return 'ATTACHED_INPUT';
                                }

                                const dropTarget = document.querySelector('[data-drop-zone], [dropzone], .dropzone, [role="region"], textarea:focus, div[contenteditable="true"]:focus') || document.activeElement || document.body;
                                if (dropTarget) {
                                    const dropEvent = new DragEvent('drop', {
                                        bubbles: true,
                                        cancelable: true,
                                        dataTransfer: dt
                                    });
                                    dropTarget.dispatchEvent(new DragEvent('dragenter', { bubbles: true, cancelable: true, dataTransfer: dt }));
                                    dropTarget.dispatchEvent(new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: dt }));
                                    dropTarget.dispatchEvent(dropEvent);
                                    return 'DROPPED';
                                }

                                return 'NO_TARGET';
                            } catch (e) {
                                return 'ERROR: ' + e.message;
                            }
                        })();
                    """.trimIndent()

                    wv.evaluateJavascript(script) { result ->
                        val clean = result?.replace("\"", "") ?: ""
                        if (clean.startsWith("ATTACHED") || clean == "DROPPED") {
                            bridge.showToast("📎 Attached $filename to page!")
                            bridge.log("DRAG_DROP", "✅ Injected $filename into web page ($clean)")
                        } else {
                            bridge.showToast("No active file upload field found on this page")
                            bridge.log("DRAG_DROP_WARN", "Attachment script returned: $clean")
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    bridge.showToast("Failed to attach file: ${e.message}")
                }
            }
        }
    }

    // File Chooser Callback & Launcher
    var activeFileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var fileChooserLauncherBlock: ((Intent) -> Unit)? = null

    fun registerFileChooserLauncher(launcher: ((Intent) -> Unit)?) {
        fileChooserLauncherBlock = launcher
    }

    fun init() {
        vaultManager.resurrectFromVault()
        com.omni.plugin.browser.engine.AiStudioAutomator.onLivePoolChanged = {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                syncHeadlessWebViewAnchors()
            }
        }
        com.omni.plugin.browser.engine.GeneralBrowserAgent.onLivePoolChanged = {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                syncHeadlessWebViewAnchors()
            }
        }

        try {
            val prefs = context.getSharedPreferences("omni_browser_prefs", Context.MODE_PRIVATE)
            isAutoPilotConfirmEnabled = prefs.getBoolean("autopilot_confirm_enabled", false)
        } catch (_: Exception) {}

        vaultManager.loadSolverConfig()?.let { config ->
            solverApiKey = config.apiKey
            autoSolveEnabled = config.autoSolve
            forceDarkWebPages = config.forceDark
            localServerPort = config.localPort
            isErudaEnabled = config.erudaEnabled
            isDesktopMode = config.desktopMode
            isBackgroundAudioEnabled = config.backgroundAudio
            dataSaverMode = config.dataSaverMode
            filePickerProvider = config.filePickerProvider
            blockAiStudioBack = config.blockAiStudioBack
            poolManager.localPort = config.localPort
            geminiApiKey = config.geminiApiKey
            autoReadAloud = config.autoReadAloud
            geminiVoiceName = config.geminiVoiceName
            readAloudEnabled = config.readAloudEnabled
            showReadAloudPill = config.showReadAloudPill
            groqApiKey = config.groqApiKey
            showAiNavArrows = config.showAiNavArrows
            aiNavArrowOffsetX = config.aiNavArrowOffsetX
            aiNavArrowOffsetY = config.aiNavArrowOffsetY
            poolManager.updateForceDark(config.forceDark)
            syncDataSaver()
            
            if (config.activeMenuItems.isNotEmpty() || config.hiddenMenuItems.isNotEmpty()) {
                activeMenuItems = config.activeMenuItems
                hiddenMenuItems = config.hiddenMenuItems
            }
        }

        val dedicatedLayout = vaultManager.loadMenuLayout()
        if (dedicatedLayout != null) {
            if (dedicatedLayout.activeMenuItems.isNotEmpty() || dedicatedLayout.hiddenMenuItems.isNotEmpty()) {
                activeMenuItems = dedicatedLayout.activeMenuItems
                hiddenMenuItems = dedicatedLayout.hiddenMenuItems
            }
            if (dedicatedLayout.bottomBarItems.isNotEmpty()) {
                bottomBarItems = if ("menu" in dedicatedLayout.bottomBarItems) {
                    dedicatedLayout.bottomBarItems
                } else {
                    dedicatedLayout.bottomBarItems + "menu"
                }
            }
            if (dedicatedLayout.hasTopBar) {
                topBarItems = dedicatedLayout.topBarItems
            } else if (dedicatedLayout.topBarItems.isNotEmpty()) {
                topBarItems = dedicatedLayout.topBarItems
            }
            if (dedicatedLayout.hasTopLeft) {
                topLeftItems = dedicatedLayout.topLeftItems
            }
        } else if (activeMenuItems != defaultActiveMenu || hiddenMenuItems.isNotEmpty()) {
            // One-time migration from legacy solver.json into dedicated menu_layout.json
            vaultManager.saveMenuLayout(activeMenuItems, hiddenMenuItems, bottomBarItems, topBarItems, topLeftItems)
        }

        val missing = defaultActiveMenu.filter { it !in activeMenuItems && it !in hiddenMenuItems && it !in bottomBarItems && it !in topBarItems && it !in topLeftItems }
        if (missing.isNotEmpty()) {
            val updatedList = activeMenuItems.toMutableList()
            val remaining = missing.toMutableList()
                        if ("desktop_mode" in remaining) {
                val darkIdx = updatedList.indexOf("force_dark")
                if (darkIdx >= 0) {
                    updatedList.add(darkIdx + 1, "desktop_mode")
                } else {
                    updatedList.add(0, "desktop_mode")
                }
                remaining.remove("desktop_mode")
            }
if ("studio_lab" in remaining) {
                val autoIdx = updatedList.indexOf("ai_automator")
                if (autoIdx >= 0) {
                    updatedList.add(autoIdx, "studio_lab")
                    remaining.remove("studio_lab")
                }
            }
                        if ("boost" in remaining) {
                val deskIdx = updatedList.indexOf("desktop_mode")
                val darkIdx = updatedList.indexOf("force_dark")
                when {
                    deskIdx >= 0 -> updatedList.add(deskIdx + 1, "boost")
                    darkIdx >= 0 -> updatedList.add(darkIdx + 1, "boost")
                    else -> updatedList.add(0, "boost")
                }
                remaining.remove("boost")
            }
            if ("vocab" in remaining) {
                val boostIdx = updatedList.indexOf("boost")
                if (boostIdx >= 0) updatedList.add(boostIdx + 1, "vocab") else updatedList.add(0, "vocab")
                remaining.remove("vocab")
            }
if ("full_source" in remaining) {
                val snapIdx = updatedList.indexOf("dom_snapshot")
                if (snapIdx >= 0) {
                    updatedList.add(snapIdx + 1, "full_source")
                    remaining.remove("full_source")
                }
            }
            if ("export_chat" in remaining) {
                val srcIdx = updatedList.indexOf("full_source")
                val snapIdx = updatedList.indexOf("dom_snapshot")
                val targetIdx = when {
                    srcIdx >= 0 -> srcIdx + 1
                    snapIdx >= 0 -> snapIdx + 1
                    else -> updatedList.size
                }
                updatedList.add(targetIdx, "export_chat")
                remaining.remove("export_chat")
            }
            activeMenuItems = updatedList + remaining
            if (dedicatedLayout != null) {
                vaultManager.saveMenuLayout(activeMenuItems, hiddenMenuItems, bottomBarItems, topBarItems, topLeftItems)
            }
        }

        vaultManager.loadShortcuts()?.let { loaded ->
            if (loaded.isNotEmpty()) {
                val migrated = loaded.map {
                    if (it.url.startsWith("file://") && it.url.contains("/ide/")) {
                        it.copy(url = convertLocalFileToLocalhost(it.url, localServerPort))
                    } else it
                }
                shortcuts = migrated
                if (migrated != loaded) {
                    vaultManager.saveShortcuts(migrated)
                }
            }
        }

        vaultManager.loadProfiles()?.let { loaded ->
            if (loaded.isNotEmpty()) {
                val upgraded = loaded.mapIndexed { idx, prof ->
                    prof.copy(colorValue = PROFILE_PALETTE[idx % PROFILE_PALETTE.size])
                }
                profiles = upgraded
                vaultManager.saveProfiles(upgraded)
            }
        }

        vaultManager.loadSystemPresets()?.let { loaded ->
            if (loaded.isNotEmpty()) systemPresets = loaded
        }

        vaultManager.loadTabGroups()?.let { loaded ->
            if (loaded.isNotEmpty()) tabGroups = loaded
        }

        vaultManager.loadHistory()?.let { loaded ->
            if (loaded.isNotEmpty()) history = loaded
        }

        val loadedPbs = vaultManager.loadPlaybooks()
        if (!loadedPbs.isNullOrEmpty()) {
            val upgradedPbs = loadedPbs.map { pb ->
                if (pb.title == "Autonomous Agent Starter" &&
                    pb.createdAt == pb.updatedAt &&
                    pb.content.contains("cdn.tailwindcss.com")
                ) {
                    pb.copy(content = DEFAULT_STARTER_PLAYBOOK_HTML)
                } else pb
            }
            playbooks = upgradedPbs
            if (upgradedPbs != loadedPbs) {
                vaultManager.savePlaybooks(upgradedPbs)
            }
        } else {
            val starter = com.omni.plugin.browser.models.StudioPlaybook(
                title = "Autonomous Agent Starter",
                description = "Google AI Studio Puppet + Nexus Python + Conduit IDE",
                content = DEFAULT_STARTER_PLAYBOOK_HTML
            )
            playbooks = listOf(starter)
            vaultManager.savePlaybooks(playbooks)
        }

        VaultManager.onAnalyticsUpdatedListener = { updated ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                aiAnalytics = updated
            }
        }
        aiAnalytics = vaultManager.loadAiAnalytics()
        vaultManager.loadDomainUploadPaths()?.let { domainUploadPaths.putAll(it) }
        vaultManager.loadDomainZoomLevels()?.let { domainZoomLevels.putAll(it) }
        ensurePythonLabSeeded()
        ensureThreadArchitectPlaybookSeeded()
        ensurePresetFleetPlaybookSeeded()
        com.omni.plugin.browser.models.OmniStudioLabBridge.onOpenStudioThreadHandler = { payloadJson, onResult ->
            launchStudioThreadInVisibleTab(payloadJson, onResult)
        }

        vaultManager.loadSession()?.let { (loadedTabs, savedActiveId, savedProfileId) ->
            val cleanedTabs = loadedTabs.filter { !it.id.startsWith("tab_landing_") }
            if (cleanedTabs.isNotEmpty()) {
                val migratedTabs = cleanedTabs.map {
                    if (it.url.startsWith("file://") && it.url.contains("/ide/")) {
                        it.copy(url = convertLocalFileToLocalhost(it.url, localServerPort))
                    } else it
                }
                tabs = migratedTabs
                val targetTab = migratedTabs.find { it.id == savedActiveId } ?: migratedTabs.last()
                activeTabId = targetTab.id
                val resolvedProfileId = savedProfileId?.takeIf { pId -> profiles.any { it.id == pId } }
                    ?: targetTab.profileId.takeIf { pId -> profiles.any { it.id == pId } }
                    ?: "default"
                selectedProfileId = resolvedProfileId
                autoSelectedProfileId = resolvedProfileId
                currentUrl = targetTab.url
                urlInputText = ""
                pageTitle = targetTab.title
                isHomeOverlayOpen = true
                if (containerLayout != null) {
                    attachTabWebView(targetTab.id)
                }
            }
        }
        checkAndConsumePendingUrl()
    }
    fun syncSleepingTabIds() {
        sleepingTabIds = tabs
            .filter { it.url != "about:blank" && it.id !in poolManager.pool.keys }
            .map { it.id }
            .toSet()
    }

    fun getDomainForUrl(url: String): String {
        if (url.isEmpty() || url == "about:blank") return ""
        return extractDomain(url)
    }

    fun getDomainZoom(domain: String): Float {
        if (domain.isEmpty()) return 1.0f
        return domainZoomLevels[domain] ?: 1.0f
    }

    fun getCurrentDomainZoom(): Float {
        return getDomainZoom(getDomainForUrl(currentUrl))
    }

    fun setDomainZoom(domain: String, zoom: Float) {
        if (domain.isEmpty()) return
        val clamped = (Math.round(zoom.coerceIn(0.5f, 2.5f) * 100f) / 100f)
        if (clamped in 0.98f..1.02f) {
            domainZoomLevels.remove(domain)
        } else {
            domainZoomLevels[domain] = clamped
        }
        vaultManager.saveDomainZoomLevels(domainZoomLevels)
        applyDomainZoom(currentWebView, currentUrl)
    }

    fun applyDomainZoom(wv: WebView?, targetUrl: String) {
        if (wv == null || targetUrl.isEmpty() || targetUrl == "about:blank") return
        val domain = getDomainForUrl(targetUrl)
        val zoom = getDomainZoom(domain)
        val zoomPercent = Math.round(zoom * 100f)
        val script = if (zoomPercent == 100) {
            "try { if (document.documentElement.style.zoom && document.documentElement.style.zoom !== '100%' && document.documentElement.style.zoom !== '1') document.documentElement.style.zoom = ''; } catch(_) {}"
        } else {
            "try { if (document.documentElement.style.zoom !== '${zoomPercent}%') document.documentElement.style.zoom = '${zoomPercent}%'; } catch(_) {}"
        }
        wv.evaluateJavascript(script, null)
    }

    fun isCurrentSiteCached(): Boolean {
        val domain = getDomainForUrl(currentUrl)
        return siteCacheManager.isSiteCacheEnabled(domain)
    }

    fun refreshSiteCacheSize() {
        val domain = getDomainForUrl(currentUrl)
        currentSiteCacheSize = if (domain.isNotEmpty()) siteCacheManager.getDomainCacheSize(domain) else 0L
    }

    fun toggleCurrentSiteCache() {
        val domain = getDomainForUrl(currentUrl)
        if (domain.isEmpty()) return
        val enabled = siteCacheManager.toggleSiteCache(domain)
        refreshSiteCacheSize()
        bridge.vibrate(25L)
        bridge.showToast(if (enabled) "📦 Site cache enabled for $domain" else "Site cache disabled for $domain")
    }

    fun clearCurrentSiteCache() {
        val domain = getDomainForUrl(currentUrl)
        if (domain.isEmpty()) return
        siteCacheManager.clearDomainCache(domain)
        refreshSiteCacheSize()
        bridge.vibrate(30L)
        bridge.showToast("🗑️ Cleared offline cache for $domain")
    }
    fun refreshMemoryLoad() {
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val memInfo = android.app.ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)

            val systemUsedPct = if (memInfo.totalMem > 0L) {
                ((memInfo.totalMem - memInfo.availMem).toDouble() / memInfo.totalMem.toDouble()) * 100.0
            } else 50.0

            val rt = Runtime.getRuntime()
            val maxHeap = rt.maxMemory().coerceAtLeast(1L)
            val usedHeap = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
            val heapPct = (usedHeap.toDouble() / maxHeap.toDouble()) * 100.0

            val hotEngines = poolManager.pool.size +
                com.omni.plugin.browser.engine.AiStudioAutomator.liveHeadlessWebViews.size +
                com.omni.plugin.browser.engine.GeneralBrowserAgent.liveWebViews.size +
                poolManager.pendingPurge.size
            val enginePressure = (hotEngines * 7).coerceAtMost(95).toDouble()

            var blended = (systemUsedPct * 0.45 + heapPct * 0.25 + enginePressure * 0.30).toInt()
            if (memInfo.lowMemory) {
                blended = maxOf(blended, 85)
            }
            memoryLoadPercent = blended.coerceIn(5, 99)
        } catch (_: Exception) {}
    }

    fun boostApp() {
        bridge.vibrate(30L)
        val rt = Runtime.getRuntime()
        val usedHeapBefore = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)

        // 1. Protect active tab, active playbooks, and active background media tab
        val protectedIds = mutableSetOf(activeTabId)
        protectedIds.addAll(activePlaybookTabIds)
        if (isBackgroundAudioEnabled) {
            activeMediaTabId?.let { protectedIds.add(it) }
        }

        // 2. Hibernate idle non-VIP background tabs (state saved, tabs stay open in switcher)
        val sleptCount = poolManager.hibernateIdleNonVipTabs(
            protectedTabIds = protectedIds,
            tabs = tabs,
            onTabStateSaved = { id, bundle ->
                tabs = tabs.map { if (it.id == id) it.copy(stateBundle = bundle) else it }
            },
            containerLayout = containerLayout
        )

        // 3. Purge zombie headless engines & pending dead WebViews
        val ghostsBusted = com.omni.plugin.browser.engine.AiStudioAutomator.purgeOrphanedAndGhostWebViews(
            bridge = bridge,
            reason = "manual_boost"
        )
        syncHeadlessWebViewAnchors()
        syncSleepingTabIds()
        if (!showUndoBanner) {
            poolManager.purgePending(containerLayout)
        }

        // 4. Clear WebView RAM caches (keeps cookies & logins) + apply AI Studio Visual Diet
        val aiDietScript = """
            (function() {
                try {
                    if (!document.getElementById('omni-boost-diet')) {
                        var st = document.createElement('style');
                        st.id = 'omni-boost-diet';
                        st.textContent = [
                            'ms-chat-turn { content-visibility: auto; contain-intrinsic-size: auto 220px; }',
                            '*, *::before, *::after { transition-duration: 0.001ms !important; animation-duration: 0.001ms !important; }',
                            'ms-thought-chunk * { backdrop-filter: none !important; box-shadow: none !important; }'
                        ].join('\n');
                        (document.head || document.documentElement).appendChild(st);
                    }
                    document.querySelectorAll('ms-thought-chunk mat-expansion-panel-header[aria-expanded="true"], ms-thought-chunk button[aria-expanded="true"]').forEach(function(hdr) {
                        try { hdr.click(); } catch(_) {}
                    });
                } catch(_) {}
            })();
        """.trimIndent()

        var optimizedAiTabs = 0
        tabs.forEach { tab ->
            val wv = poolManager.pool[tab.id] ?: return@forEach
            try {
                wv.clearCache(false)
            } catch (_: Exception) {}
            if (tab.url.contains("aistudio.google.com")) {
                optimizedAiTabs++
                wv.evaluateJavascript(aiDietScript, null)
            }
        }

        // 5. Release off-screen bitmaps & closed Smart Notes cache
        tabs = tabs.map {
            if (it.id != activeTabId && it.thumbnail != null) it.copy(thumbnail = null) else it
        }
        faviconCache.clear()
        if (!showSmartNotesDialog) {
            smartNotes = emptyList()
            smartNoteFolders = emptyList()
            unifiedNotesStore.releaseCache()
        }

        // 6. Reclaim JVM heap & measure freed delta
        coroutineScope.launch {
            withContext(Dispatchers.Default) {
                try {
                    System.runFinalization()
                    System.gc()
                } catch (_: Exception) {}
                delay(140)
            }
            val usedHeapAfter = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
            val freedMb = ((usedHeapBefore - usedHeapAfter).coerceAtLeast(0L) / (1024L * 1024L)).toInt()
            refreshMemoryLoad()

            isBoostFlashActive = true
            boostFlashJob?.cancel()
            boostFlashJob = coroutineScope.launch {
                delay(4000)
                isBoostFlashActive = false
            }

            val parts = mutableListOf<String>()
            if (sleptCount > 0) parts.add("$sleptCount idle tab${if (sleptCount == 1) "" else "s"} slept")
            if (ghostsBusted > 0) parts.add("$ghostsBusted ghost${if (ghostsBusted == 1) "" else "s"} purged")
            if (optimizedAiTabs > 0) parts.add("AI Studio trimmed")
            if (freedMb > 0) parts.add("~${freedMb} MB freed")

            val summary = if (parts.isNotEmpty()) parts.joinToString(" • ") else "Caches flushed (${memoryLoadPercent}% load)"
            bridge.showToast("⚡ Boosted! $summary")
            bridge.log("APP_BOOST", "⚡ Boost complete: $summary | newLoad=${memoryLoadPercent}%")
        }
    }
    fun nuclearBoostApp() {
        bridge.vibrate(55L)
        val rt = Runtime.getRuntime()
        val usedHeapBefore = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)

        // 1. Flush all cookies & persist permanent tab session BEFORE detonation
        try {
            CookieManager.getInstance().flush()
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) {
                val store = androidx.webkit.ProfileStore.getInstance()
                profiles.forEach { prof ->
                    if (prof.id != "default") {
                        try { store.getOrCreateProfile(prof.id).cookieManager.flush() } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {}

        val dormantTabs = tabs.map { it.copy(thumbnail = null, stateBundle = null) }
        tabs = dormantTabs
        vaultManager.saveSession(dormantTabs, activeTabId, selectedProfileId)

        // 2. Exit fullscreen/immersive & clear all transient UI/jobs/overlays/audio/tasks
        if (customFullscreenView != null) {
            exitCustomFullscreen()
        }
        if (isBrowserImmersiveMode) {
            isBrowserImmersiveMode = false
            bridge.setImmersiveMode(false)
        }

        undoJob?.cancel()
        undoJob = null
        showUndoBanner = false
        lastClosedTabsSnapshot = null
        lastActiveTabIdSnapshot = null

        downloadBannerJob?.cancel()
        showDownloadBanner = false

        cxpPillDismissJob?.cancel()
        showCxpPill = false
        cxpPillStatus = null

        suggestionJob?.cancel()
        suggestions = emptyList()
        isSearchFocused = false
        showZoomBar = false
        showMenu = false
        isTabSwitcherOpen = false
        showSettingsDialog = false
        showDownloadsDialog = false
        showSmartNotesDialog = false
        showStudioLabDialog = false
        showVocabDialog = false
        showAutomationDialog = false
        showAutomationResultDialog = false

        showAutoPilotConfirmDialog = false
        pendingAutoPilotPayload = null
        pendingAutoPilotActionType = null
        pendingAutoPilotSourceTabId = null
        inFlightPullTimeoutJob?.cancel()
        inFlightPullTimeoutJob = null
        synchronized(pullLock) {
            inFlightPull = null
            pullQueue.clear()
        }
        isAutoPilotUserArmed = false
        isLiveAutoPilotEnabled = false

        isBackgroundGeneratingActive = false
        isAnyAiTabGenerating = false
        isAiReadyNoticeVisible = false
        lastGeneratingAiTabId = null

        voiceEngine.stop()
        voicePlaybackState = "IDLE"
        voiceActiveTurnId = null
        voiceChunkProgress = ""

        bridge.stopMediaPlayback()
        isMediaPlaying = false
        currentMediaTitle = ""
        currentMediaArtist = ""
        activeMediaTabId = null

        activePlaybookTabIds.clear()
        isBackgroundOverlayHosting = false
        backgroundHostOverlayView?.removeAllViews()
        backgroundHostOverlayView = null
        bridge.dismissOverlay("omni_bg_webview_anchor")
        bridge.dismissOverlay("omni_night_dimmer")
        bridge.dismissOverlay("omni_keep_screen_awake")

        // 3. Kill all IPC AI sessions, automators, headless puppets & EVERY tab WebView (0 exceptions)
        com.omni.plugin.browser.OmniBrowser.clearAllIpcSessions()
        automator.stop(containerLayout)
        val nukedPuppets = com.omni.plugin.browser.engine.AiStudioAutomator.nukeAllHeadlessWebViews(bridge) +
            com.omni.plugin.browser.engine.GeneralBrowserAgent.nukeAllWebViews(bridge)
        val nukedTabs = poolManager.nukeAllTabs(containerLayout)

        currentWebView = null
        isCurrentTabHibernated = true
        isHomeOverlayOpen = true
        syncSleepingTabIds()
        isLoading = false
        loadProgress = 0f
        tabProgressMap.clear()
        canGoBack = false
        canGoForward = false

        val activeTab = tabs.find { it.id == activeTabId }
        currentUrl = activeTab?.url ?: "about:blank"
        urlInputText = ""
        pageTitle = activeTab?.title ?: "New Tab"

        // 4. Wipe all in-memory caches & release browser-owned WakeLocks / foreground tasks
        faviconCache.clear()
        smartNotes = emptyList()
        smartNoteFolders = emptyList()
        unlockedSmartNoteIds.clear()
        unifiedNotesStore.releaseCache()
        resetFocusLockCache()

        bridge.stopForegroundTask()
        bridge.releaseWakeLock()

        // 5. Force JVM garbage collection & report delta
        coroutineScope.launch {
            withContext(Dispatchers.Default) {
                try {
                    System.runFinalization()
                    System.gc()
                } catch (_: Exception) {}
                delay(180)
            }
            val usedHeapAfter = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
            val freedMb = ((usedHeapBefore - usedHeapAfter).coerceAtLeast(0L) / (1024L * 1024L)).toInt()
            refreshMemoryLoad()

            isBoostFlashActive = true
            boostFlashJob?.cancel()
            boostFlashJob = coroutineScope.launch {
                delay(4000)
                isBoostFlashActive = false
            }

            val stats = buildList {
                if (nukedTabs > 0) add("$nukedTabs WebView${if (nukedTabs == 1) "" else "s"}")
                if (nukedPuppets > 0) add("$nukedPuppets puppet${if (nukedPuppets == 1) "" else "s"}")
                if (freedMb > 0) add("~${freedMb} MB freed")
            }.joinToString(" • ").ifEmpty { "0 WebViews in RAM" }

            bridge.showToast("☢️ Nuclear Boost! $stats (${memoryLoadPercent}% load)")
            bridge.log("NUCLEAR_BOOST", "☢️ Nuclear wipe complete: $stats | load=${memoryLoadPercent}%")
        }
    }
    fun changeSelectedProfile(newProfileId: String) {
        selectedProfileId = newProfileId
        val currentTab = tabs.find { it.id == activeTabId }
        if (currentTab != null && currentTab.url == "about:blank") {
            tabs = tabs.map {
                if (it.id == activeTabId || it.url == "about:blank") it.copy(profileId = newProfileId) else it
            }
            poolManager.pool.remove(activeTabId)?.let { wv ->
                wv.onPause()
                containerLayout?.removeView(wv)
                wv.destroy()
            }
            attachTabWebView(activeTabId)
        }
        vaultManager.saveProfiles(profiles)
        vaultManager.saveSession(tabs, activeTabId)
    }

    fun deleteProfile(profile: BrowserProfile) {
        if (profile.id == "default" || profiles.size <= 1) {
            bridge.showToast("Cannot delete the Default profile.")
            return
        }
        val remainingProfiles = profiles.filter { it.id != profile.id }
        profiles = remainingProfiles
        vaultManager.saveProfiles(remainingProfiles)

        tabs = tabs.map {
            if (it.profileId == profile.id) it.copy(profileId = "default") else it
        }
        if (selectedProfileId == profile.id) {
            changeSelectedProfile("default")
        } else {
            vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        }
        bridge.showToast("Deleted profile '${profile.name}'")
    }

    fun refreshCompletedDownloads() {
        completedFilesList = downloadController.fetchCompletedDownloads()
    }

    fun pollDownloads() {
        if (trackedDownloadIds.isNotEmpty()) {
            val (updated, finished, finishedFiles) = downloadController.queryActiveDownloads(trackedDownloadIds)
            activeDownloadsList = updated
            if (finished.isNotEmpty()) {
                trackedDownloadIds.removeAll(finished)
                refreshCompletedDownloads()
                finishedFiles.firstOrNull()?.let { file ->
                    notifyDownloadCompleted(file)
                }
            }
        }
        if (showDownloadsDialog) {
            refreshCompletedDownloads()
        }
    }

    fun attachTabWebView(targetTabId: String) {
        val container = containerLayout ?: return
        isCurrentTabHibernated = false
        val now = System.currentTimeMillis()
        tabs = tabs.map { if (it.id == targetTabId) it.copy(lastAccessedTime = now) else it }

        poolManager.pool.forEach { (id, wv) ->
            if (id != targetTabId) {
                val tab = tabs.find { it.id == id }
                val isVipAi = tab?.url?.contains("aistudio.google.com") == true || tab?.url?.contains("chatgpt.com") == true || tab?.url?.contains("gemini.google.com") == true
                val isPlaybookOrLocal = tab?.url?.contains("/playbooks/") == true ||
                    tab?.url?.contains("localhost:$localServerPort") == true ||
                    tab?.url?.contains("127.0.0.1:$localServerPort") == true ||
                    activePlaybookTabIds.contains(id)
                val isMediaActive = isBackgroundAudioEnabled && id == activeMediaTabId
                val isPopupOpener = tabOpenerMap.containsValue(id) || id == activeCreatingPopupParentId

                if (!isVipAi && !isPlaybookOrLocal && !isMediaActive && !isPopupOpener) {
                    wv.onPause()
                } else {
                    // Keep VIP AI tabs, playbooks, media tabs, and active OAuth popup openers running
                    wv.onResume()
                    wv.resumeTimers()
                }
            }
        }
        CookieManager.getInstance().flush()

        if (tabs.any { it.url.contains("aistudio.google.com") || it.url.contains("chatgpt.com") || it.url.contains("gemini.google.com") }) {
            bridge.acquireWakeLock("AiStudioVIP")
        }

        val targetTab = tabs.find { it.id == targetTabId } ?: return
        selectedProfileId = targetTab.profileId
        isDesktopMode = targetTab.isDesktop
        val isNewInstance = !poolManager.pool.containsKey(targetTabId)

        val targetWv = poolManager.pool.getOrPut(targetTabId) {
            poolManager.createConfiguredWebView(
                tabId = targetTabId,
                initialUrl = targetTab.url,
                savedState = targetTab.stateBundle,
                profileId = targetTab.profileId,
                isDesktop = targetTab.isDesktop,
                listener = this
            )
        }

        if (isNewInstance) {
            poolManager.pruneHotPool(targetTabId, tabs, { id, b ->
                tabs = tabs.map { if (it.id == id) it.copy(stateBundle = b) else it }
            }, containerLayout)
        }

        val isBlocked = isOmniShieldBlocked(targetTab.url, context)
        if (isBlocked) {
            bridge.showToast("🛡️ Focus Lock Active: Distraction tab blocked")
            bridge.log("FOCUS_SHIELD", "🛑 Deflected blocked tab [${targetTab.id}] (${targetTab.url}) on attach.")
            targetWv.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
            tabs = tabs.map { if (it.id == targetTabId) it.copy(url = "about:blank", title = "Blocked by Shield") else it }
            vaultManager.saveSession(tabs, targetTabId, selectedProfileId)
        }

        val needsUrlLoad = !isBlocked && targetTab.url.isNotEmpty() && targetTab.url != "about:blank" &&
            (targetWv.url == null || targetWv.url == "about:blank" || (isNewInstance && targetWv.copyBackForwardList().size == 0))

        if (needsUrlLoad) {
            targetWv.loadUrl(targetTab.url)
        }

        // Attach new target view BEFORE removing old view to eliminate blank-screen flashing
        if (targetWv.parent !== container) {
            (targetWv.parent as? ViewGroup)?.removeView(targetWv)
            container.addView(targetWv)
        } else {
            targetWv.bringToFront()
        }
        targetWv.onResume()
        targetWv.visibility = android.view.View.VISIBLE
        container.visibility = android.view.View.VISIBLE

        // Safely manage sibling views: keep AI Studio, ChatGPT & Gemini WebViews attached in background (INVISIBLE)
        for (i in container.childCount - 1 downTo 0) {
            val child = container.getChildAt(i)
            if (child !== targetWv) {
                val childTab = tabs.find { poolManager.pool[it.id] === child }
                val isChildVipAi = childTab?.url?.contains("aistudio.google.com") == true ||
                    childTab?.url?.contains("chatgpt.com") == true ||
                    childTab?.url?.contains("gemini.google.com") == true ||
                    childTab?.url?.contains("/playbooks/") == true ||
                    childTab?.url?.contains("localhost:$localServerPort") == true ||
                    (childTab != null && (activePlaybookTabIds.contains(childTab.id) || tabOpenerMap.containsValue(childTab.id) || childTab.id == activeCreatingPopupParentId))

                if (isChildVipAi) {
                    child.visibility = android.view.View.INVISIBLE
                } else {
                    container.removeViewAt(i)
                }
            }
        }

        targetWv.requestLayout()
        targetWv.invalidate()
        targetWv.post {
            targetWv.requestLayout()
            targetWv.invalidate()
        }
        currentWebView = targetWv

        // Update target URL state BEFORE zoom injection to eliminate race condition
        currentUrl = targetTab.url
        urlInputText = if (targetTab.url == "about:blank") "" else targetTab.url
        pageTitle = targetTab.title
        canGoBack = targetWv.canGoBack()
        canGoForward = targetWv.canGoForward()

        applyDomainZoom(targetWv, targetTab.url)
        refreshSiteCacheSize()

        targetWv.evaluateJavascript("window.__omniProfileId = '${targetTab.profileId}';", null)
        if (targetTab.url.contains("aistudio.google.com")) {
            recordAiStudioTabOpened(targetTab.profileId)
        }
        if (targetTab.url.contains("aistudio.google.com")) {
            syncVoiceStateToWebView(targetWv)
        }

        val recordedProg = tabProgressMap[targetTabId] ?: targetWv.progress
        if (targetTab.url == "about:blank" || recordedProg >= 100 || recordedProg <= 0) {
            isLoading = false
            loadProgress = if (recordedProg >= 100) 1f else 0f
        } else {
            loadProgress = recordedProg / 100f
            isLoading = true
        }
        syncSleepingTabIds()
        syncAutoPilotStateForCurrentTab(isExplicitUserToggle = false)
    }

    fun createNewTab(
        targetUrl: String = "about:blank",
        targetProfileId: String = selectedProfileId,
        insertAtIndex: Int? = null
    ) {
        previousActiveTabId = activeTabId
        aiAnalytics = vaultManager.loadAiAnalytics()
        val thumb = currentWebView?.captureThumbnail()
        val bundle = Bundle()
        currentWebView?.saveState(bundle)

        val updatedTabs = tabs.map {
            if (it.id == activeTabId) it.copy(thumbnail = thumb ?: it.thumbnail, stateBundle = bundle) else it
        }.toMutableList()

        val newId = "tab_${System.currentTimeMillis()}"
        val newTab = BrowserTab(
            id = newId,
            title = if (targetUrl == "about:blank") "New Tab" else targetUrl,
            url = targetUrl,
            lastAccessedTime = System.currentTimeMillis(),
            profileId = targetProfileId
        )

        if (insertAtIndex != null && insertAtIndex in 0..updatedTabs.size) {
            updatedTabs.add(insertAtIndex, newTab)
        } else {
            updatedTabs.add(newTab)
        }

        tabs = updatedTabs
        activeTabId = newId
        isTabSwitcherOpen = false

        vaultManager.saveSession(tabs, newId, targetProfileId)
        attachTabWebView(newId)
    }

    fun switchToTab(targetId: String) {
        if (targetId == activeTabId) {
            isTabSwitcherOpen = false
            isHomeOverlayOpen = false
            if (currentWebView == null || isCurrentTabHibernated || poolManager.pool[targetId] == null) {
                attachTabWebView(targetId)
            }
            return
        }
        previousActiveTabId = activeTabId
        val activeWv = currentWebView
        if (activeWv != null && !isCurrentTabHibernated) {
            val thumb = activeWv.captureThumbnail()
            val bundle = Bundle()
            activeWv.saveState(bundle)
            tabs = tabs.map {
                if (it.id == activeTabId) it.copy(thumbnail = thumb ?: it.thumbnail, stateBundle = bundle) else it
            }
        }
        activeTabId = targetId
        val targetTab = tabs.find { it.id == targetId }
        if (targetTab != null) {
            selectedProfileId = targetTab.profileId
        }
        isTabSwitcherOpen = false
        isHomeOverlayOpen = false

        vaultManager.saveSession(tabs, targetId, selectedProfileId)
        attachTabWebView(targetId)
    }

    // Interactive Tab Swipe Parallax State
    var isTabSwiping by mutableStateOf(false)
    val tabSwipeOffset = androidx.compose.animation.core.Animatable(0f)
    var swipeTargetTab by mutableStateOf<BrowserTab?>(null)
    var swipeScreenWidth by mutableFloatStateOf(1080f)
    private var dragJob: Job? = null

    fun onTopBarDragStart() {
        if (tabs.size <= 1) return
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        if (currentIdx == -1) return

        dragJob?.cancel()
        bridge.log("SWIPE_DEBUG", "onTopBarDragStart -> tabCount=${tabs.size}, activeTabId=$activeTabId")
        val dragTabId = activeTabId
        val dragWv = currentWebView
        if (dragWv != null && !isCurrentTabHibernated && !isHomeOverlayOpen && currentUrl != "about:blank") {
            dragWv.captureThumbnailAsync { thumb ->
                if (thumb != null) {
                    tabs = tabs.map { if (it.id == dragTabId) it.copy(thumbnail = thumb) else it }
                }
            }
        }

        isTabSwiping = true
        swipeTargetTab = null
        dragJob = coroutineScope.launch(Dispatchers.Main.immediate) {
            tabSwipeOffset.snapTo(0f)
        }
    }

    fun onTopBarDrag(dragAmount: Float) {
        if (!isTabSwiping || tabs.size <= 1) return
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        if (currentIdx == -1) return

        val currentOffset = tabSwipeOffset.value
        val rawNext = currentOffset + dragAmount

        val targetTab: BrowserTab?
        val appliedOffset: Float

        if (rawNext < 0) {
            val nextIdx = currentIdx + 1
            if (nextIdx in tabs.indices) {
                targetTab = tabs[nextIdx]
                appliedOffset = rawNext
            } else {
                targetTab = null
                appliedOffset = currentOffset + dragAmount * 0.25f
            }
        } else if (rawNext > 0) {
            val prevIdx = currentIdx - 1
            if (prevIdx in tabs.indices) {
                targetTab = tabs[prevIdx]
                appliedOffset = rawNext
            } else {
                targetTab = null
                appliedOffset = currentOffset + dragAmount * 0.25f
            }
        } else {
            targetTab = null
            appliedOffset = 0f
        }

        swipeTargetTab = targetTab
        dragJob?.cancel()
        dragJob = coroutineScope.launch(Dispatchers.Main.immediate) {
            tabSwipeOffset.snapTo(appliedOffset)
        }
    }

    fun onTopBarDragEnd() {
        if (!isTabSwiping) return
        dragJob?.cancel()
        val currentOffset = tabSwipeOffset.value
        val target = swipeTargetTab
        val screenW = if (swipeScreenWidth > 0) swipeScreenWidth else 1080f
        val density = context.resources.displayMetrics.density
        // Flick-responsive threshold: 55dp or 8% screen width so natural thumb flicks always register
        val threshold = minOf(55f * density, screenW * 0.08f)
        bridge.log("SWIPE_DEBUG", "onTopBarDragEnd -> offset=$currentOffset, threshold=$threshold, target=${target?.title ?: "none"}")

        dragJob = coroutineScope.launch(Dispatchers.Main.immediate) {
            try {
                if (target != null && Math.abs(currentOffset) >= threshold) {
                    val settleTarget = if (currentOffset < 0) -screenW else screenW
                    tabSwipeOffset.animateTo(
                        targetValue = settleTarget,
                        animationSpec = androidx.compose.animation.core.tween(durationMillis = 140, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                    )
                    switchToTab(target.id)
                    bridge.vibrate(25L)
                } else {
                    tabSwipeOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 450f)
                    )
                }
            } finally {
                tabSwipeOffset.snapTo(0f)
                swipeTargetTab = null
                isTabSwiping = false
            }
        }
    }

    fun onTopBarDragCancel() {
        if (!isTabSwiping) return
        dragJob?.cancel()
        bridge.log("SWIPE_DEBUG", "onTopBarDragCancel -> cancelled by gesture engine")
        dragJob = coroutineScope.launch(Dispatchers.Main.immediate) {
            try {
                tabSwipeOffset.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 450f))
            } finally {
                tabSwipeOffset.snapTo(0f)
                swipeTargetTab = null
                isTabSwiping = false
            }
        }
    }

    fun switchToNextTab(): Boolean {
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        if (currentIdx != -1 && currentIdx < tabs.lastIndex) {
            val nextTab = tabs[currentIdx + 1]
            switchToTab(nextTab.id)
            bridge.vibrate(25L)
            return true
        }
        return false
    }

    fun switchToPreviousTab(): Boolean {
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        if (currentIdx > 0) {
            val prevTab = tabs[currentIdx - 1]
            switchToTab(prevTab.id)
            bridge.vibrate(25L)
            return true
        }
        return false
    }

    fun closeTab(targetId: String, suppressUndo: Boolean = false) {
        poolManager.purgePending(containerLayout)

        if (previousActiveTabId == targetId) {
            previousActiveTabId = null
        }
        val closedTab = tabs.find { it.id == targetId }
        val isAutoDismissed = popupTabs.remove(targetId)
        val openerId = tabOpenerMap.remove(targetId)

        if (!suppressUndo && !isAutoDismissed) {
            lastClosedTabsSnapshot = tabs
            lastActiveTabIdSnapshot = activeTabId
            val tabTitle = if (closedTab?.url == "about:blank") "New tab" else (closedTab?.title?.take(18) ?: "Tab")
            undoMessage = "$tabTitle closed"
            showUndoBanner = true
            undoJob?.cancel()
            undoJob = coroutineScope.launch {
                delay(4500)
                showUndoBanner = false
                poolManager.purgePending(containerLayout)
                lastClosedTabsSnapshot = null
            }
        }

        tabProgressMap.remove(targetId)
                if (customFullscreenTabId == targetId) {
            onHideCustomView(targetId)
        }
poolManager.pool.remove(targetId)?.let { wv ->
        activePlaybookTabIds.remove(targetId)
        if (activePlaybookTabIds.isEmpty() && isBackgroundOverlayHosting) {
            exitBackgroundExecutionMode()
        }
            wv.onPause()
            containerLayout?.removeView(wv)
            poolManager.pendingPurge[targetId] = wv
        }

        val currentIdx = tabs.indexOfFirst { it.id == targetId }
        val remainingTabs = tabs.filter { it.id != targetId }

        if (remainingTabs.none { it.url.contains("aistudio.google.com") || it.url.contains("chatgpt.com") || it.url.contains("gemini.google.com") }) {
            bridge.releaseWakeLock()
        }

        if (remainingTabs.isEmpty()) {
            val newId = "tab_${System.currentTimeMillis()}"
            val freshTab = BrowserTab(id = newId, title = "New Tab", url = "about:blank", profileId = selectedProfileId)
            tabs = listOf(freshTab)
            activeTabId = newId
            vaultManager.saveSession(tabs, newId)
            attachTabWebView(newId)
        } else {
            tabs = remainingTabs
            if (targetId == activeTabId) {
                val targetNextTab = if (openerId != null && remainingTabs.any { it.id == openerId }) {
                    remainingTabs.first { it.id == openerId }
                } else if (previousActiveTabId != null && remainingTabs.any { it.id == previousActiveTabId }) {
                    remainingTabs.first { it.id == previousActiveTabId }
                } else {
                    val nextIdx = (currentIdx - 1).coerceAtLeast(0).coerceAtMost(remainingTabs.size - 1)
                    remainingTabs[nextIdx]
                }
                activeTabId = targetNextTab.id
                vaultManager.saveSession(tabs, targetNextTab.id)
                attachTabWebView(targetNextTab.id)
            } else {
                vaultManager.saveSession(tabs, activeTabId)
            }
        }
    }

    fun toggleTabFavorite(tabId: String) {
        val target = tabs.find { it.id == tabId } ?: return
        val nextFav = !target.isFavorite
        tabs = tabs.map { if (it.id == tabId) it.copy(isFavorite = nextFav) else it }
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        bridge.vibrate(25L)
        bridge.showToast(if (nextFav) "⭐ Added tab to Favorites" else "Removed tab from Favorites")
    }

    fun favoriteSelectedTabs() {
        if (selectedTabIds.isEmpty()) return
        val selected = tabs.filter { selectedTabIds.contains(it.id) }
        val allAlreadyFav = selected.isNotEmpty() && selected.all { it.isFavorite }
        val targetState = !allAlreadyFav
        tabs = tabs.map { if (selectedTabIds.contains(it.id)) it.copy(isFavorite = targetState) else it }
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        bridge.vibrate(30L)
        bridge.showToast(
            if (targetState) "⭐ Favorited ${selected.size} tab(s)" else "Unfavorited ${selected.size} tab(s)"
        )
        clearSelectionMode()
    }

    fun closeAllTabs() {
        val preservedFavorites = tabs.filter { it.isFavorite }
        val tabsToClose = tabs.filter { !it.isFavorite }

        if (tabsToClose.isEmpty()) {
            bridge.showToast("⭐ All open tabs are favorited! Unfavorite first to close all.")
            return
        }

        poolManager.purgePending(containerLayout)

        val count = tabsToClose.size
        lastClosedTabsSnapshot = tabs
        lastActiveTabIdSnapshot = activeTabId
        undoMessage = if (preservedFavorites.isNotEmpty()) {
            "$count tabs closed (Favorites kept)"
        } else {
            "$count tabs closed"
        }
        showUndoBanner = true
        undoJob?.cancel()
        undoJob = coroutineScope.launch {
            delay(4500)
            showUndoBanner = false
            poolManager.purgePending(containerLayout)
            lastClosedTabsSnapshot = null
        }

        previousActiveTabId = null
        tabsToClose.forEach { t ->
            tabProgressMap.remove(t.id)
            poolManager.pool.remove(t.id)?.let { wv ->
                wv.onPause()
                containerLayout?.removeView(wv)
                poolManager.pendingPurge[t.id] = wv
            }
        }

        if (preservedFavorites.isNotEmpty()) {
            tabs = preservedFavorites
            val nextActiveId = if (preservedFavorites.any { it.id == activeTabId }) activeTabId else preservedFavorites.first().id
            activeTabId = nextActiveId
            isTabSwitcherOpen = false
            vaultManager.saveSession(tabs, nextActiveId, selectedProfileId)
            attachTabWebView(nextActiveId)
        } else {
            containerLayout?.removeAllViews()
            val newId = "tab_${System.currentTimeMillis()}"
            tabs = listOf(BrowserTab(id = newId, title = "New Tab", url = "about:blank", profileId = selectedProfileId))
            activeTabId = newId
            isTabSwitcherOpen = false

            vaultManager.saveSession(tabs, newId)
            attachTabWebView(newId)
        }
    }

    fun reorderTabs(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in tabs.indices || toIndex !in tabs.indices || fromIndex == toIndex) return
        val list = tabs.toMutableList()
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        tabs = list
    }

    fun saveCurrentTabOrder() {
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
    }
    fun reorderProfiles(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in profiles.indices || toIndex !in profiles.indices || fromIndex == toIndex) return
        val list = profiles.toMutableList()
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        profiles = list
        vaultManager.saveProfiles(list)
    }

    fun navigateTo(rawInput: String) {
        val input = rawInput.trim()
        if (input.isEmpty()) return

        if (isOmniShieldBlocked(input, context)) {
            bridge.showToast("🛡️ Omni Shield: Explicit Content Blocked")
            bridge.log("OMNI_SHIELD", "Blocked navigation input: $input")
            currentWebView?.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
            currentUrl = "about:blank"
            urlInputText = ""
            return
        }

        val rawTarget = when {
            input == "about:blank" -> "about:blank"
            input.startsWith("file://") && input.contains("/ide/") -> convertLocalFileToLocalhost(input, localServerPort)
            input.startsWith("http://") || input.startsWith("https://") -> input
            input.startsWith("file://") -> input
            input.startsWith("/storage/") || input.startsWith("/") -> "file://$input"
            input.startsWith("localhost") || input.startsWith("127.0.0.1") || input.startsWith("192.168.") || input.startsWith("10.") || input.startsWith("172.") -> "http://$input"
            input.contains(".") && !input.contains(" ") -> "https://$input"
            else -> "https://www.google.com/search?q=${URLEncoder.encode(input, "UTF-8")}"
        }
        val target = sanitizeSafeUrl(rawTarget, context)
        if (rawTarget != "about:blank" && target == "about:blank") {
            bridge.showToast("🛡️ Omni Shield: Explicit Content Blocked")
            bridge.log("OMNI_SHIELD", "Blocked navigation target: $rawTarget")
            currentWebView?.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
            currentUrl = "about:blank"
            urlInputText = ""
            return
        }

        if (isHomeOverlayOpen && currentUrl != "about:blank") {
            isHomeOverlayOpen = false
            createNewTab(target)
            return
        }

        isHomeOverlayOpen = false
        urlInputText = if (target == "about:blank") "" else target
        currentUrl = target
        tabs = tabs.map { if (it.id == activeTabId) it.copy(url = target) else it }
        syncSleepingTabIds()

        if (target == "about:blank") {
            isLoading = false
            loadProgress = 0f
            tabProgressMap[activeTabId] = 0
        } else {
            isLoading = true
            loadProgress = 0.05f
            tabProgressMap[activeTabId] = 5
            if (currentWebView == null) {
                attachTabWebView(activeTabId)
                return
            }
        }

        syncDataSaver()
        if (isEffectiveDataSaver() && target.startsWith("http")) {
            currentWebView?.loadUrl(target, mapOf("Save-Data" to "on"))
        } else {
            currentWebView?.loadUrl(target)
        }
    }

    fun getEffectiveDataSaverMode(): String {
        if (dataSaverMode == "OFF") return "OFF"
        return if (isMeteredOrMobileConnection(context)) dataSaverMode else "OFF"
    }

    fun isEffectiveDataSaver(): Boolean {
        return getEffectiveDataSaverMode() != "OFF"
    }

    fun syncDataSaver() {
        val effective = getEffectiveDataSaverMode()
        poolManager.updateDataSaver(effective)
    }

    fun toggleForceDark() {
        forceDarkWebPages = !forceDarkWebPages
        poolManager.updateForceDark(forceDarkWebPages)
        vaultManager.saveSolverConfig(
            apiKey = solverApiKey,
            autoSolve = autoSolveEnabled,
            forceDark = forceDarkWebPages,
            localPort = localServerPort,
            erudaEnabled = isErudaEnabled,
            desktopMode = isDesktopMode,
            backgroundAudio = isBackgroundAudioEnabled,
            dataSaverMode = dataSaverMode,
            filePickerProvider = filePickerProvider,
            blockAiStudioBack = blockAiStudioBack,
            activeMenuItems = activeMenuItems,
            hiddenMenuItems = hiddenMenuItems,
            geminiApiKey = geminiApiKey,
            autoReadAloud = autoReadAloud,
            geminiVoiceName = geminiVoiceName,
            readAloudEnabled = readAloudEnabled,
            showReadAloudPill = showReadAloudPill,
            groqApiKey = groqApiKey,
            showAiNavArrows = showAiNavArrows,
            aiNavArrowOffsetX = aiNavArrowOffsetX,
            aiNavArrowOffsetY = aiNavArrowOffsetY
        )
        val statusMsg = if (forceDarkWebPages) "🌙 Dark Mode Enabled" else "☀️ Light Mode Enabled"
        bridge.showToast(statusMsg)
        bridge.log("THEME", "Toggled web force dark to $forceDarkWebPages")
        if (currentUrl != "about:blank") {
            currentWebView?.reload()
        }
    }

    fun toggleFocusLock() {
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val isNight = hour >= 22 || hour < 6

        val isCurrentlyActive = isFocusLockActive(context)

        if (isCurrentlyActive) {
            if (isNight) {
                bridge.showToast("🌙 Night Curfew active (10 PM – 6 AM). Sleep mode engaged!")
                bridge.vibrate(120L)
                return
            }

            var maxLockUntil = 0L
            try {
                val slFile = File(context.getDir("plugins_data", Context.MODE_PRIVATE), "scroll_lock/scroll_lock_state.json")
                if (slFile.exists()) {
                    val json = org.json.JSONObject(slFile.readText(Charsets.UTF_8))
                    maxLockUntil = maxOf(maxLockUntil, json.optLong("manual_lock_until_ms", 0L), json.optLong("penalty_until_ms", 0L))
                }
                val fsDirs = listOf(
                    File(context.getDir("plugins_data", Context.MODE_PRIVATE), "focus_shield/config/focus_shield_state.json"),
                    File(context.getDir("plugins_data", Context.MODE_PRIVATE), "focus_shield/focus_shield_state.json")
                )
                for (f in fsDirs) {
                    if (f.exists()) {
                        val json = org.json.JSONObject(f.readText(Charsets.UTF_8))
                        maxLockUntil = maxOf(maxLockUntil, json.optLong("manual_lock_until_ms", 0L), json.optLong("lock_until_ms", 0L))
                    }
                }
            } catch (_: Exception) {}

            val remainingMs = maxLockUntil - now
            val remMin = if (remainingMs > 0L) ((remainingMs / 60_000L).coerceAtLeast(1)) else 1
            bridge.showToast("⛔ Focus Lock active! ${remMin}m remaining. No early exit!")
            bridge.vibrate(150L)
        } else {
            val newUntil = now + (60 * 60 * 1000L)
            try {
                val slFile = File(context.getDir("plugins_data", Context.MODE_PRIVATE), "scroll_lock/scroll_lock_state.json")
                slFile.parentFile?.mkdirs()
                val slJson = if (slFile.exists()) {
                    try { org.json.JSONObject(slFile.readText(Charsets.UTF_8)) } catch (_: Exception) { org.json.JSONObject() }
                } else org.json.JSONObject()
                slJson.put("manual_lock_until_ms", newUntil)
                slFile.writeText(slJson.toString(2), Charsets.UTF_8)

                val fsDirs = listOf(
                    File(context.getDir("plugins_data", Context.MODE_PRIVATE), "focus_shield/config/focus_shield_state.json"),
                    File(context.getDir("plugins_data", Context.MODE_PRIVATE), "focus_shield/focus_shield_state.json")
                )
                for (f in fsDirs) {
                    f.parentFile?.mkdirs()
                    val fsJson = if (f.exists()) {
                        try { org.json.JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Exception) { org.json.JSONObject() }
                    } else org.json.JSONObject()
                    fsJson.put("manual_lock_until_ms", newUntil)
                    f.writeText(fsJson.toString(2), Charsets.UTF_8)
                }
            } catch (_: Exception) {}

            try {
                val wakeIntent = Intent().apply {
                    setClassName(context.packageName, "com.omni.hub.services.OmniForegroundService")
                    action = "com.omni.hub.action.ACTIVATE_FOCUS_SHIELDS"
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    context.startForegroundService(wakeIntent)
                } else {
                    context.startService(wakeIntent)
                }
            } catch (e: Exception) {
                bridge.log("FOCUS_SHIELD_WARN", "Could not wake Focus Shield service: ${e.message}")
            }

            resetFocusLockCache()
            bridge.showToast("🔒 1-Hour Focus Lock Engaged! Irreversible until timer expires.")
            bridge.vibrate(180L)

            val currentTab = tabs.find { it.id == activeTabId }
            if (currentTab != null && isOmniShieldBlocked(currentTab.url, context)) {
                currentWebView?.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
                tabs = tabs.map { if (it.id == activeTabId) it.copy(url = "about:blank", title = "Blocked by Shield") else it }
                vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
            }
        }
    }

    fun toggleDataSaver() {
        dataSaverMode = when (dataSaverMode) {
            "OFF" -> "MEDIUM"
            "MEDIUM" -> "EXTREME"
            else -> "OFF"
        }
        vaultManager.saveSolverConfig(
            apiKey = solverApiKey,
            autoSolve = autoSolveEnabled,
            forceDark = forceDarkWebPages,
            localPort = localServerPort,
            erudaEnabled = isErudaEnabled,
            desktopMode = isDesktopMode,
            backgroundAudio = isBackgroundAudioEnabled,
            dataSaverMode = dataSaverMode,
            filePickerProvider = filePickerProvider,
            blockAiStudioBack = blockAiStudioBack,
            activeMenuItems = activeMenuItems,
            hiddenMenuItems = hiddenMenuItems,
            geminiApiKey = geminiApiKey,
            autoReadAloud = autoReadAloud,
            geminiVoiceName = geminiVoiceName,
            readAloudEnabled = readAloudEnabled,
            showReadAloudPill = showReadAloudPill,
            groqApiKey = groqApiKey,
            showAiNavArrows = showAiNavArrows,
            aiNavArrowOffsetX = aiNavArrowOffsetX,
            aiNavArrowOffsetY = aiNavArrowOffsetY
        )
        syncDataSaver()
        val effective = getEffectiveDataSaverMode()
        val statusText = when (dataSaverMode) {
            "OFF" -> "Data-saver Disabled"
            "MEDIUM" -> if (effective == "MEDIUM") "🛡️ Data-saver: Medium ACTIVE (Images on, fonts & ads blocked)" else "🛡️ Data-saver: Medium Armed (Auto-paused on Wi-Fi)"
            "EXTREME" -> if (effective == "EXTREME") "🔥 Data-saver: Extreme ACTIVE (Images blocked)" else "🔥 Data-saver: Extreme Armed (Auto-paused on Wi-Fi)"
            else -> "Data-saver: $dataSaverMode"
        }
        bridge.showToast(statusText)
        bridge.log("DATA_SAVER", "Toggled data-saver: mode=$dataSaverMode, effective=$effective")
    }

    fun captureFullWebSource() {
        val wv = currentWebView
        if (wv == null || currentUrl == "about:blank") {
            bridge.showToast("Open a web app first to export its source.")
            return
        }
        if (isDumpingSource) {
            bridge.showToast("Source export already in progress...")
            return
        }
        val activeTab = tabs.find { it.id == activeTabId }
        val profileId = activeTab?.profileId ?: selectedProfileId

        isDumpingSource = true
        sourceDumpStatus = "Initializing source harvest..."
        bridge.showToast("📦 Exporting full web source bundle...")

        coroutineScope.launch {
            val result = sourceDumper.captureFullSourceBundle(
                webView = wv,
                profileId = profileId,
                localServerPort = localServerPort,
                onStatus = { status -> sourceDumpStatus = status }
            )
            isDumpingSource = false
            sourceDumpStatus = ""
            result.onSuccess { dump ->
                refreshCompletedDownloads()
                notifyDownloadCompleted(dump.outerZipFile)
                bridge.showToast("✅ Exported ${dump.totalAssets} assets (${dump.automationAssets} automation) -> ${dump.displayPath}")
            }.onFailure { err ->
                bridge.showToast("❌ Source export failed: ${err.message}")
            }
        }
    }

    fun toggleDesktopMode() {
        val currentTab = tabs.find { it.id == activeTabId } ?: return
        val newDesktop = !currentTab.isDesktop
        isDesktopMode = newDesktop

        tabs = tabs.map { if (it.id == activeTabId) it.copy(isDesktop = newDesktop) else it }
        vaultManager.saveSession(tabs, activeTabId)

        poolManager.setTabDesktopMode(activeTabId, newDesktop)

        val targetUrl = convertUrlForDesktop(currentUrl, newDesktop)
        if (targetUrl != currentUrl) {
            navigateTo(targetUrl)
        } else {
            currentWebView?.reload()
        }

        bridge.showToast(if (newDesktop) "Desktop Site (1280px) Enabled" else "Mobile Site Enabled")
    }

    fun toggleBackgroundAudio() {
        isBackgroundAudioEnabled = !isBackgroundAudioEnabled
        if (!isBackgroundAudioEnabled) {
            bridge.stopMediaPlayback()
            currentWebView?.evaluateJavascript("window.__omniTogglePlay(false);", null)
            isMediaPlaying = false
            bridge.showToast("Background Audio Disabled")
        } else {
            bridge.showToast("Background Audio Enabled")
            if (currentMediaTitle.isNotEmpty() && isMediaPlaying) {
                activeMediaTabId?.let { tabId ->
                    bridge.startMediaPlayback(currentMediaTitle, currentMediaArtist, true) { shouldPlay: Boolean ->
                        poolManager.pool[tabId]?.evaluateJavascript("window.__omniTogglePlay($shouldPlay);", null)
                    }
                }
            }
        }
    }

    fun solveCurrentCaptcha() {
        captchaService.scanAndSolve(solverApiKey, currentUrl, currentWebView) { siteKey ->
            coroutineScope.launch {
                captchaService.executeSolver(solverApiKey, siteKey, currentUrl, currentWebView)
            }
        }
    }

        fun syncAutoPilotStateForCurrentTab(isExplicitUserToggle: Boolean = false) {
        val isAiStudio = currentUrl.contains("aistudio.google.com")

        // 🛡️ Global Auto-Pilot Persistence: Do not disarm or kill pill when tabbing away from AI Studio!
        if (isAutoPilotUserArmed) {
            isLiveAutoPilotEnabled = true
            if (isAiStudio && currentWebView != null) {
                com.omni.plugin.browser.engine.LiveAutoPilotEngine.arm(currentWebView, bridge, showToast = isExplicitUserToggle)
                bridge.log("AUTOPILOT_PIPELINE", "🟢 [AUTO-SYNC] Armed Auto-Pilot on AI Studio ($currentUrl). Explicit=$isExplicitUserToggle")
            }
        } else {
            if (isLiveAutoPilotEnabled || isExplicitUserToggle) {
                isLiveAutoPilotEnabled = false
                if (cxpPillStatus != "PATCHING") {
                    showCxpPill = false
                    cxpPillStatus = null
                    cxpPillDismissJob?.cancel()
                }
                showAutoPilotConfirmDialog = false
                pendingAutoPilotPayload = null
                pendingAutoPilotActionType = null
                com.omni.plugin.browser.engine.LiveAutoPilotEngine.disarm(currentWebView, bridge, showToast = isExplicitUserToggle)
                bridge.log("AUTOPILOT_PIPELINE", "🔴 [AUTO-SYNC] Disarmed Auto-Pilot (UserArmed=false). Explicit=$isExplicitUserToggle")
            }
        }
    }

    fun toggleLiveAutoPilot() {
        if (!isAutoPilotUserArmed && !currentUrl.contains("aistudio.google.com")) {
            bridge.showToast("⚡ Auto-Pilot is only supported on Google AI Studio")
            return
        }
        isAutoPilotUserArmed = !isAutoPilotUserArmed
        bridge.log("AUTOPILOT_PIPELINE", "🔘 [TOGGLE] User toggled Live Auto-Pilot in RAM (userArmed=$isAutoPilotUserArmed)")
        syncAutoPilotStateForCurrentTab(isExplicitUserToggle = true)
    }

    fun toggleAutoPilotConfirm() {
        isAutoPilotConfirmEnabled = !isAutoPilotConfirmEnabled
        try {
            val prefs = context.getSharedPreferences("omni_browser_prefs", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("autopilot_confirm_enabled", isAutoPilotConfirmEnabled).apply()
        } catch (_: Exception) {}
        bridge.showToast(if (isAutoPilotConfirmEnabled) "🛡️ Auto-Pilot: Universal Confirmation ON" else "⚡ Auto-Pilot: Autonomous Mode ON")
    }

    fun approveAutoPilotAction() {
        val payload = pendingAutoPilotPayload ?: return
        val type = pendingAutoPilotActionType ?: "CXP"
        val sourceTabId = pendingAutoPilotSourceTabId
        bridge.log("AUTOPILOT_DEBUG", "👍 [ACTION APPROVED] User approved '$type' payload (${payload.length} chars, sourceTab=$sourceTabId). Routing to executor...")
        showAutoPilotConfirmDialog = false
        pendingAutoPilotPayload = null
        pendingAutoPilotActionType = null
        pendingAutoPilotSourceTabId = null

        when (type) {
            "CXP" -> commitCxpToIde(payload)
            "PYTHON" -> executeLivePythonDirectly(payload, sourceTabId)
            "PULL" -> executeFilePullDirectly(payload, sourceTabId)
        }
    }

    fun rejectAutoPilotAction() {
        val type = pendingAutoPilotActionType ?: "Action"
        showAutoPilotConfirmDialog = false
        pendingAutoPilotPayload = null
        pendingAutoPilotActionType = null
        pendingAutoPilotSourceTabId = null
        bridge.showToast("🛑 $type discarded by user")
        bridge.log("AUTOPILOT_PIPELINE", "🛑 [DISCARDED] User rejected $type in confirmation dialog.")
    }

    override fun onLivePythonRequested(tabId: String, code: String) {
        if (!isAutoPilotUserArmed) return
        if (isAutoPilotConfirmEnabled) {
            bridge.log("AUTOPILOT_PIPELINE", "🛡️ [CONFIRM GUARD] Python execution requires confirmation (tab=$tabId).")
            pendingAutoPilotPayload = code
            pendingAutoPilotActionType = "PYTHON"
            pendingAutoPilotSourceTabId = tabId
            showAutoPilotConfirmDialog = true
            bridge.vibrate(40L)
            return
        }
        executeLivePythonDirectly(code, tabId)
    }

    fun executeLivePythonDirectly(code: String, sourceTabId: String? = null) {
        val targetWebView = sourceTabId?.let { poolManager.pool[it] } ?: currentWebView
        targetWebView?.onResume()
        targetWebView?.resumeTimers()
        coroutineScope.launch {
            com.omni.plugin.browser.engine.LiveAutoPilotEngine.executeLivePython(
                code = code,
                webView = targetWebView,
                bridge = bridge,
                coroutineScope = this@BrowserStateHolder.coroutineScope,
                onStatusChanged = { liveAutoPilotStatus = it }
            )
        }
    }

    override fun onCxpDispatched(xml: String) {
        if (!isAutoPilotUserArmed) {
            bridge.log("AUTOPILOT_PIPELINE", "🛑 [BLOCKED] onCxpDispatched ignored because Live Auto-Pilot is OFF.")
            return
        }
        if (isAutoPilotConfirmEnabled) {
            bridge.log("AUTOPILOT_PIPELINE", "🛡️ [CONFIRM GUARD] CXP Patch requires confirmation.")
            pendingAutoPilotPayload = xml
            pendingAutoPilotActionType = "CXP"
            showAutoPilotConfirmDialog = true
            bridge.vibrate(40L)
            return
        }
        commitCxpToIde(xml)
    }

    fun commitCxpToIde(xml: String) {
        val fav = getFavoriteIdeShortcut()
        bridge.log("AUTOPILOT_DEBUG", "🚀 [STAGE 2: ROUTING START] commitCxpToIde called. XML length: ${xml.length}. Current activeTabId: '$activeTabId'.")
        bridge.log("AUTOPILOT_DEBUG", "🔍 [FAVORITE IDE CONFIG] id='${fav?.id}', title='${fav?.title}', url='${fav?.url}', sourcePath='${fav?.localSourcePath}'")

        val tabsAudit = tabs.mapIndexed { idx, t ->
            val matches = isMatchingIdeTab(t, fav)
            "[$idx] id='${t.id}', title='${t.title}', url='${t.url}', isMatchingIde=$matches, inHotPool=${poolManager.pool.containsKey(t.id)}"
        }.joinToString(" | ")
        bridge.log("AUTOPILOT_DEBUG", "📋 [OPEN TABS DUMP] $tabsAudit")

        var ideTab = getMostRecentIdeTab()
        if (ideTab == null) {
            bridge.log("AUTOPILOT_DEBUG", "⚠️ [ROUTER] getMostRecentIdeTab returned NULL! Opening neighbor IDE tab...")
            openLocalIdeAsNeighbor()
            ideTab = getMostRecentIdeTab()
            bridge.log("AUTOPILOT_DEBUG", "📂 [ROUTER] After openLocalIdeAsNeighbor, resolved ideTab: id='${ideTab?.id}', url='${ideTab?.url}'")
        } else {
            bridge.log("AUTOPILOT_DEBUG", "🎯 [ROUTER] Matched IDE tab: id='${ideTab.id}', title='${ideTab.title}', url='${ideTab.url}', lastAccessed=${ideTab.lastAccessedTime}")
        }

        val targetTabId = ideTab?.id ?: activeTabId
        bridge.log("AUTOPILOT_DEBUG", "🎯 [ROUTER TARGET] Final injection targetTabId: '$targetTabId' (ideTab.id was '${ideTab?.id}', activeTabId was '$activeTabId')")

        cxpPillIdeTabId = targetTabId
        cxpPillStatus = "PATCHING"
        cxpPillMessage = "Committing patch to Conduit IDE..."
        showCxpPill = true
        cxpPillDismissJob?.cancel()

        val escapedXml = org.json.JSONObject.quote(xml)
        val probeScript = """
            (function() {
                const payload = $escapedXml;
                let attempts = 0;
                const loc = window.location.href;
                const ready = document.readyState;
                const title = document.title;
                if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                    window.OmniIdeBridge.log('AUTOPILOT_PROBE', '💉 ProbeScript entered window. loc: ' + loc + ' | readyState: ' + ready + ' | title: ' + title);
                }
                function tryIngest() {
                    const ingestFn = window.__conduitAutoIngestCXP || window.__conduitAutoIngestAndCommit;
                    const fnName = window.__conduitAutoIngestCXP ? '__conduitAutoIngestCXP' : '__conduitAutoIngestAndCommit';
                    const fnType = typeof ingestFn;

                    if (typeof ingestFn === 'function') {
                        if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PROBE', '✅ Found window.' + fnName + ' at attempt ' + attempts + '! Invoking with ' + payload.length + ' chars...');
                        }
                        try {
                            ingestFn(payload);
                        } catch (err) {
                            if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                                window.OmniIdeBridge.log('AUTOPILOT_PROBE_ERR', '💥 Exception calling window.' + fnName + ': ' + err.message);
                            }
                            if (window.OmniIdeBridge && window.OmniIdeBridge.reportPatchResult) {
                                window.OmniIdeBridge.reportPatchResult('FAILED', 'Error executing ingest: ' + err.message);
                            }
                        }
                    } else if (attempts < 40) {
                        attempts++;
                        if (attempts % 4 === 0 && window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PROBE', '⏳ Waiting for window.' + fnName + ' (attempt ' + attempts + '/40, typeof=' + fnType + ', loc=' + window.location.href + ')...');
                        }
                        setTimeout(tryIngest, 250);
                    } else {
                        const matchingKeys = Object.keys(window).filter(k => k.toLowerCase().includes('conduit') || k.toLowerCase().includes('cxp') || k.toLowerCase().includes('patch'));
                        const iframesCount = document.querySelectorAll('iframe').length;
                        const diagDetails = 'loc=' + window.location.href + ' | fnType=' + fnType + ' | matchingKeys=[' + matchingKeys.join(', ') + '] | iframes=' + iframesCount;
                        if (window.OmniIdeBridge && window.OmniIdeBridge.log) {
                            window.OmniIdeBridge.log('AUTOPILOT_PROBE_ERR', '❌ Failed after 40 attempts (10s). Diag: ' + diagDetails);
                        }
                        if (window.OmniIdeBridge && window.OmniIdeBridge.reportPatchResult) {
                            window.OmniIdeBridge.reportPatchResult('FAILED', 'Conduit IDE not ready after 10s (' + diagDetails + ')');
                        }
                    }
                }
                tryIngest();
            })();
        """.trimIndent()

        var ideWv = poolManager.pool[targetTabId]
        if (ideWv == null && ideTab != null) {
            bridge.log("AUTOPILOT_DEBUG", "🔥 [COLD HYDRATE] Target IDE tab '$targetTabId' is cold. Hydrating WebView silently...")
            val hydratedWv = poolManager.createConfiguredWebView(
                tabId = ideTab.id,
                initialUrl = ideTab.url,
                savedState = ideTab.stateBundle,
                profileId = ideTab.profileId,
                isDesktop = ideTab.isDesktop,
                listener = this
            )
            poolManager.pool[ideTab.id] = hydratedWv
            if (ideTab.url.isNotEmpty() && ideTab.url != "about:blank" &&
                (hydratedWv.url == null || hydratedWv.url == "about:blank")) {
                hydratedWv.loadUrl(ideTab.url)
            }
            ideWv = hydratedWv
        }

        if (ideWv != null) {
            bridge.log("AUTOPILOT_DEBUG", "📱 [POOL MATCH] Target WebView ready for '$targetTabId'. wv.url='${ideWv.url}', wv.progress=${ideWv.progress}")
            ideWv.onResume()
            containerLayout?.let { container ->
                if (ideWv.parent !== container) {
                    bridge.log("AUTOPILOT_DEBUG", "📦 [HIERARCHY] Attaching target WebView to container layout at index 0.")
                    (ideWv.parent as? android.view.ViewGroup)?.removeView(ideWv)
                    if (targetTabId != activeTabId) {
                        ideWv.visibility = android.view.View.INVISIBLE
                    }
                    container.addView(ideWv, 0)
                }
            }

            bridge.log("AUTOPILOT_DEBUG", "💉 [EVAL DISPATCH] Calling evaluateJavascript on tab '$targetTabId'...")
            ideWv.evaluateJavascript(probeScript) { evalResult ->
                bridge.log("AUTOPILOT_DEBUG", "📝 evaluateJavascript callback returned: $evalResult")
            }
        } else {
            onPatchReported("FAILED", "Conduit IDE tab failed to initialize")
        }
    }

    override fun onPatchReported(status: String, details: String) {
        pendingPlaybookCommitCallback?.let { cb ->
            pendingPlaybookCommitCallback = null
            bridge.log("STUDIO_LAB", "Delivering patch result to Playbook callback (status=$status)")
            cb(status, details)
        }
        if (!isLiveAutoPilotEnabled && cxpPillStatus != "PATCHING") {
            bridge.log("AUTOPILOT_PIPELINE", "🛑 [BLOCKED] onPatchReported ignored because Live Auto-Pilot is OFF (Status: $status, Details: '$details').")
            return
        }
        bridge.log("AUTOPILOT_PIPELINE", "🏁 [STAGE 4: HOST AUDIT] Outcome received from Conduit: Status=$status | Details='$details'")
        cxpPillStatus = status.uppercase(java.util.Locale.US)
        cxpPillMessage = when (cxpPillStatus) {
            "SUCCESS" -> "Patch Committed to Git!"
            "PARTIAL" -> "Committed with AI Healing"
            "PARTIAL_PARSE_BLOCKED" -> details.ifEmpty { "Blocked: Incomplete XML (Review in IDE)" }
            "DUPLICATE" -> details.ifEmpty { "Duplicate of previous commit blocked" }
            "NETWORK_ERROR" -> details.ifEmpty { "Failed to fetch (Check internet)" }
            "FAILED" -> details.ifEmpty { "Patch Failed" }
            else -> details.ifEmpty { status }
        }
        val isErrorLike = cxpPillStatus in setOf("FAILED", "DUPLICATE", "NETWORK_ERROR", "PARTIAL_PARSE_BLOCKED")
        showCxpPill = true
        cxpPillDismissJob?.cancel()
        cxpPillDismissJob = coroutineScope.launch {
            delay(if (isErrorLike) 7500L else 5500L)
            showCxpPill = false
            bridge.log("AUTOPILOT_PIPELINE", "🧹 [STAGE 5: DISMISSED] Pill banner auto-dismissed.")
        }
    }

    var activeAiStudioTabId by mutableStateOf<String?>(null)

    override fun onFilePullRequested(tabId: String, xml: String) {
        if (!isAutoPilotUserArmed) return
        if (isAutoPilotConfirmEnabled) {
            bridge.log("AUTOPILOT_PULL", "🛡️ [CONFIRM GUARD] File pull requires confirmation (tab=$tabId).")
            pendingAutoPilotPayload = xml
            pendingAutoPilotActionType = "PULL"
            pendingAutoPilotSourceTabId = tabId
            showAutoPilotConfirmDialog = true
            bridge.vibrate(40L)
            return
        }
        executeFilePullDirectly(xml, tabId)
    }

    private fun enqueuePullRequest(request: QueuedPullRequest) {
        val label = when (val t = request.target) {
            is PendingPullTarget.AiStudioTab -> "tab=${t.tabId}"
            is PendingPullTarget.Playbook -> "playbook"
        }
        val waitingCount: Int
        synchronized(pullLock) {
            pullQueue.addLast(request)
            waitingCount = pullQueue.size
        }
        bridge.log("AUTOPILOT_PULL", "📥 Queued pull request ($label, queueSize=$waitingCount)")
        dispatchNextPull()
    }

    private fun dispatchNextPull() {
        val nextReq: QueuedPullRequest = synchronized(pullLock) {
            if (inFlightPull != null) return
            val polled = pullQueue.removeFirstOrNull() ?: return
            inFlightPull = polled
            polled
        }

        inFlightPullTimeoutJob?.cancel()
        inFlightPullTimeoutJob = coroutineScope.launch {
            delay(45_000L)
            val timedOut = synchronized(pullLock) {
                if (inFlightPull === nextReq) {
                    inFlightPull = null
                    nextReq
                } else null
            }
            if (timedOut != null) {
                bridge.log("AUTOPILOT_PULL_WARN", "⏱️ Pull request timed out after 45s; releasing queue.")
                if (timedOut.target is PendingPullTarget.Playbook) {
                    timedOut.target.onResult("[ERROR: Timed out waiting for Conduit IDE pull]", 0)
                }
                dispatchNextPull()
            }
        }

        pullMainHandler.post {
            val targetLabel = when (val t = nextReq.target) {
                is PendingPullTarget.AiStudioTab -> "tab [${t.tabId}]"
                is PendingPullTarget.Playbook -> "Playbook"
            }
            bridge.log("AUTOPILOT_PULL", "🔍 [STAGE 1: REQUEST] Dispatching pull for $targetLabel to Conduit IDE...")
            if (nextReq.target is PendingPullTarget.AiStudioTab) {
                activeAiStudioTabId = nextReq.target.tabId
                bridge.showToast("📂 AI requesting project files from Conduit...")
            }

            var ideTab = getMostRecentIdeTab()
            if (ideTab == null) {
                openLocalIdeAsNeighbor()
                ideTab = getMostRecentIdeTab()
            }

            val targetTabId = ideTab?.id
            var ideWv = targetTabId?.let { poolManager.pool[it] }
            if (ideWv == null && ideTab != null) {
                val hydratedWv = poolManager.createConfiguredWebView(
                    tabId = ideTab.id,
                    initialUrl = ideTab.url,
                    savedState = ideTab.stateBundle,
                    profileId = ideTab.profileId,
                    isDesktop = ideTab.isDesktop,
                    listener = this
                )
                poolManager.pool[ideTab.id] = hydratedWv
                if (ideTab.url.isNotEmpty() && ideTab.url != "about:blank" &&
                    (hydratedWv.url == null || hydratedWv.url == "about:blank")) {
                    hydratedWv.loadUrl(ideTab.url)
                }
                ideWv = hydratedWv
            }

            if (ideWv == null || targetTabId == null) {
                inFlightPullTimeoutJob?.cancel()
                synchronized(pullLock) {
                    if (inFlightPull === nextReq) inFlightPull = null
                }
                bridge.log("AUTOPILOT_PULL_WARN", "❌ Conduit IDE WebView unavailable for $targetLabel.")
                if (nextReq.target is PendingPullTarget.Playbook) {
                    nextReq.target.onResult("[ERROR: Conduit IDE unavailable]", 0)
                }
                dispatchNextPull()
                return@post
            }

            val escapedXml = org.json.JSONObject.quote(nextReq.xml)
            val pullScript = """
                (function() {
                    const req = $escapedXml;
                    let attempts = 0;
                    function tryPull() {
                        if (window.__conduitPullFiles) {
                            window.__conduitPullFiles(req);
                        } else if (attempts < 40) {
                            attempts++;
                            setTimeout(tryPull, 250);
                        } else {
                            if (window.OmniIdeBridge && window.OmniIdeBridge.deliverPulledFiles) {
                                window.OmniIdeBridge.deliverPulledFiles('[ERROR: Conduit IDE not ready to fulfill pull]', 0);
                            }
                        }
                    }
                    tryPull();
                })();
            """.trimIndent()

            ideWv.onResume()
            containerLayout?.let { container ->
                if (ideWv.parent !== container) {
                    (ideWv.parent as? android.view.ViewGroup)?.removeView(ideWv)
                    if (targetTabId != activeTabId) {
                        ideWv.visibility = android.view.View.INVISIBLE
                    }
                    container.addView(ideWv, 0)
                }
            }
            ideWv.evaluateJavascript(pullScript, null)
        }
    }

    fun executeFilePullDirectly(xml: String, sourceTabId: String? = null, trackSourceQueue: Boolean = true) {
        if (!trackSourceQueue) return
        val resolvedSourceTabId = sourceTabId ?: activeTabId
        enqueuePullRequest(QueuedPullRequest(xml, PendingPullTarget.AiStudioTab(resolvedSourceTabId)))
    }

    override fun onSyncFavoriteIde(content: String): Boolean {
        if (content.isBlank()) return false
        return try {
            val bytes = content.toByteArray(Charsets.UTF_8)
            val target = shortcuts.firstOrNull { it.isDefault }
                ?: shortcuts.firstOrNull { it.localSourcePath != null || it.url.contains("vault_") || it.title.contains("IDE", ignoreCase = true) }
                ?: shortcuts.firstOrNull { isLocalFilePath(it.url) }

            val targetId = target?.id
            val isolatedSubPath = if (targetId != null) "ide/vault_$targetId/index.html" else "ide/index.html"

            vaultManager.saveLocalAppBackup(isolatedSubPath, bytes, reason = "GitHub Sync")
            bridge.saveFile(isolatedSubPath, bytes)
            if (isolatedSubPath != "ide/index.html") {
                vaultManager.saveLocalAppBackup("ide/index.html", bytes, reason = "GitHub Sync")
            }
            bridge.saveFile("ide/index.html", bytes)

            val localSrc = target?.localSourcePath ?: "/storage/emulated/0/Download/F/index.html"
            try {
                val localFile = File(localSrc)
                if (localFile.exists() && localFile.canWrite()) {
                    localFile.writeBytes(bytes)
                    bridge.log("IDE_SYNC", "✅ Mirrored synced IDE to storage: $localSrc")
                }
            } catch (e: Exception) {
                bridge.log("IDE_SYNC_WARN", "Failed writing to storage file $localSrc: ${e.message}")
            }

            vaultManager.autoMirrorVaultToDocuments()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                bridge.showToast("✅ Synced IDE into local vault & storage (${bytes.size / 1024} KB)")
            }
            bridge.log("IDE_SYNC", "✅ Favorite IDE (${target?.title ?: "Default"}) updated from GitHub ($isolatedSubPath)")
            true
        } catch (e: Exception) {
            bridge.log("IDE_SYNC_ERR", "Failed to sync favorite IDE: ${e.message}")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                bridge.showToast("❌ IDE sync error: ${e.message}")
            }
            false
        }
    }

    private var pendingPlaybookCommitCallback: ((String, String) -> Unit)? = null

    override fun onPlaybookFilePullRequested(project: String, files: List<String>, onResult: (String, Int) -> Unit) {
        val xml = "<pull_files project=\"${project}\" files=\"${files.joinToString(",")}\" />"
        enqueuePullRequest(QueuedPullRequest(xml, PendingPullTarget.Playbook(onResult)))
    }

    override fun onPlaybookCxpCommitRequested(xml: String, onResult: (String, String) -> Unit) {
        pendingPlaybookCommitCallback = onResult
        commitCxpToIde(xml)
    }

    override fun onFilesPulled(dumpText: String, fileCount: Int) {
        inFlightPullTimeoutJob?.cancel()
        val completed = synchronized(pullLock) {
            val cur = inFlightPull
            inFlightPull = null
            cur
        }
        if (completed == null) {
            bridge.log("AUTOPILOT_PULL_WARN", "⚠️ Received pull response with no matching active request; ignoring instead of delivering to a wrong tab.")
            dispatchNextPull()
            return
        }

        when (val target = completed.target) {
            is PendingPullTarget.Playbook -> {
                bridge.log("STUDIO_LAB", "Delivering pulled files directly to originating Playbook callback ($fileCount file(s))")
                target.onResult(dumpText, fileCount)
            }
            is PendingPullTarget.AiStudioTab -> {
                val studioTabId = target.tabId
                pullMainHandler.post {
                    if (!isLiveAutoPilotEnabled) {
                        bridge.log("AUTOPILOT_PULL", "Skipping delivery to tab [$studioTabId] because Auto-Pilot was turned off.")
                        return@post
                    }
                    val studioWv = poolManager.pool[studioTabId]
                    if (studioWv == null) {
                        bridge.log("AUTOPILOT_PULL_WARN", "Originating tab [$studioTabId] is no longer open; discarding pull result instead of sending to another tab.")
                        return@post
                    }
                    studioWv.onResume()
                    studioWv.resumeTimers()
                    bridge.log("AUTOPILOT_PULL", "📦 [STAGE 3: DELIVER] Pulled $fileCount file(s) from IDE (${dumpText.length} chars) -> delivering to originating tab [$studioTabId].")

                    val bytes = dumpText.toByteArray(Charsets.UTF_8)
                    val threshold = 15 * 1024 // 15KB

                    if (bytes.size > threshold) {
                        bridge.log("AUTOPILOT_PULL", "📎 Size ${bytes.size} bytes > 15KB. Attaching file directly into AI Studio...")
                        bridge.showToast("📎 Pulled files > 15KB: Attaching as context file...")
                        val ts = System.currentTimeMillis()
                        val filename = "project_context_$ts.txt"
                        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                        val summaryPrompt = "[Project Files Attached: $filename (${fileCount} files, ${(bytes.size / 1024)} KB). The requested files are attached above.]"
                        val escapedPrompt = org.json.JSONObject.quote(summaryPrompt)
                        val escapedName = org.json.JSONObject.quote(filename)
                        val escapedB64 = org.json.JSONObject.quote(b64)

                        val deliveryScript = "if (window.__omniDeliverPythonResult) { window.__omniDeliverPythonResult($escapedPrompt, $escapedName, $escapedB64, 'text/plain', true); }"
                        studioWv.evaluateJavascript(deliveryScript, null)
                    } else {
                        bridge.log("AUTOPILOT_PULL", "📝 Size ${bytes.size} bytes <= 15KB. Injecting text into prompt...")
                        bridge.showToast("📝 Injecting $fileCount project file(s)...")
                        val fullPrompt = "[Project Files Delivered (${fileCount} files)]:\n\n$dumpText"
                        val escapedPrompt = org.json.JSONObject.quote(fullPrompt)
                        val deliveryScript = "if (window.__omniDeliverPythonResult) { window.__omniDeliverPythonResult($escapedPrompt, null, null, null, false); }"
                        studioWv.evaluateJavascript(deliveryScript, null)
                    }
                }
            }
        }
        dispatchNextPull()
    }

    fun injectEruda() {
        val wv = currentWebView ?: return
        if (currentUrl == "about:blank") return

        val probeScript = """
            (function() {
                if (window.eruda) {
                    if (window.eruda._isInit) {
                        var devtools = eruda.get();
                        if (devtools && devtools._isShow) {
                            eruda.hide();
                        } else {
                            eruda.show();
                        }
                    } else {
                        eruda.init();
                        eruda.show();
                    }
                    return true;
                }
                return false;
            })();
        """.trimIndent()

        wv.evaluateJavascript(probeScript) { result ->
            if (result == "true") return@evaluateJavascript

            bridge.showToast("🛠️ Initializing Eruda DevTools (CSP-Immune)...")
            coroutineScope.launch(Dispatchers.IO) {
                var scriptSource: String? = null

                val cachedBytes = bridge.readFile("cache/eruda.min.js")
                if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                    scriptSource = String(cachedBytes, Charsets.UTF_8)
                }

                if (scriptSource == null) {
                    val downloaded = bridge.httpGet("https://cdn.jsdelivr.net/npm/eruda")
                    if (!downloaded.isNullOrEmpty() && downloaded.length > 500) {
                        bridge.saveFile("cache/eruda.min.js", downloaded.toByteArray(Charsets.UTF_8))
                        scriptSource = downloaded
                    }
                }

                withContext(Dispatchers.Main) {
                    if (!scriptSource.isNullOrEmpty()) {
                        val payload = buildErudaInjectionScript(scriptSource)
                        wv.evaluateJavascript(payload, null)
                    } else {
                        wv.evaluateJavascript(ERUDA_DEVTOOLS_SCRIPT, null)
                    }
                }
            }
        }
    }

    fun getFavoriteIdeShortcut(): ShortcutItem? {
        // Priority 1: User-designated favorite (⭐ Default Header IDE)
        return shortcuts.firstOrNull { it.isDefault }
            ?: shortcuts.firstOrNull { it.localSourcePath != null }
            ?: shortcuts.firstOrNull { it.url.contains("vault_") }
            ?: shortcuts.firstOrNull { isLocalFilePath(it.url) }
    }

    fun isMatchingIdeTab(tab: BrowserTab, targetShortcut: ShortcutItem?): Boolean {
        val u = tab.url.lowercase(java.util.Locale.US).trim()
        if (u.contains("preview=true") || u.contains("conduit_preview")) {
            return false
        }
        if (targetShortcut == null) {
            return u.contains("localhost:$localServerPort") || u.contains("127.0.0.1:$localServerPort")
        }
        val targetUrl = targetShortcut.url.lowercase(java.util.Locale.US).trim()
        val vaultToken = "vault_${targetShortcut.id}".lowercase(java.util.Locale.US)

        // 1. Direct Vault Token Match (Specific isolated workspace)
        if (u.contains(vaultToken)) {
            return true
        }

        // 2. Exact URL Match
        if (u == targetUrl) {
            return true
        }

        // 3. Root IDE Fallback: Only matches if target is root index AND tab is not running in another app's vault
        val isTargetRoot = targetUrl == "http://localhost:$localServerPort/" ||
                           targetUrl == "http://localhost:$localServerPort/index.html" ||
                           targetUrl == "http://127.0.0.1:$localServerPort/" ||
                           targetUrl == "http://127.0.0.1:$localServerPort/index.html"
        val isTabInAnyVault = u.contains("/vault_")
        if (isTargetRoot && !isTabInAnyVault && (u.startsWith("http://localhost:$localServerPort") || u.startsWith("http://127.0.0.1:$localServerPort"))) {
            return true
        }

        return false
    }

    fun isIdeTab(tab: BrowserTab): Boolean {
        return isMatchingIdeTab(tab, getFavoriteIdeShortcut())
    }

    fun getMostRecentIdeTab(): BrowserTab? {
        val favShortcut = getFavoriteIdeShortcut()
        val sortedTabs = tabs.sortedByDescending { it.lastAccessedTime }

        // Priority 1: If a Favorite IDE is designated, skip any non-favorite local apps and search the timeline
        if (favShortcut != null) {
            val matchingFavTab = sortedTabs.firstOrNull { isMatchingIdeTab(it, favShortcut) }
            if (matchingFavTab != null) {
                bridge.log("AUTOPILOT_ROUTER", "🎯 [TIMELINE MATCH] Found open Favorite IDE tab: '${matchingFavTab.title}' (id='${matchingFavTab.id}')")
                return matchingFavTab
            } else {
                bridge.log("AUTOPILOT_ROUTER", "⏳ [TIMELINE SKIP] Favorite IDE '${favShortcut.title}' not open. Skipping unrelated recent local tabs.")
            }
        }

        // Priority 2: If NO shortcut is marked as favorite, fallback to any local app matching its own shortcut
        val hasExplicitFavorite = shortcuts.any { it.isDefault }
        if (!hasExplicitFavorite) {
            val localShortcuts = shortcuts.filter { it.localSourcePath != null || it.url.contains("vault_") || isLocalFilePath(it.url) }
            for (tab in sortedTabs) {
                val matchedShortcut = localShortcuts.firstOrNull { isMatchingIdeTab(tab, it) }
                if (matchedShortcut != null) {
                    bridge.log("AUTOPILOT_ROUTER", "Found fallback local app tab in timeline: '${tab.title}' matching shortcut '${matchedShortcut.title}'")
                    return tab
                }
            }
        }

        // Return null if the favorite IDE is not yet open, allowing openLocalIdeAsNeighbor() to spawn it
        return null
    }

    fun getLocalShortcuts(): List<ShortcutItem> {
        return shortcuts.filter {
            isLocalFilePath(it.url) || it.localSourcePath != null || it.url.contains("/ide/") || it.url.contains("localhost") || it.title.contains("IDE", ignoreCase = true)
        }
    }

    fun openLocalIdeAsNeighbor() {
        val fav = getFavoriteIdeShortcut()
        val targetUrl = resolveIdeUrl(fav)
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        val currentTab = tabs.find { it.id == activeTabId }
        val targetProfId = if (fav?.isGlobalProfile == true) "default" else (currentTab?.profileId ?: selectedProfileId)
        val insertIdx = if (currentIdx >= 0) currentIdx + 1 else tabs.size
        createNewTab(targetUrl = targetUrl, targetProfileId = targetProfId, insertAtIndex = insertIdx)
    }

    fun resolveIdeUrl(shortcut: ShortcutItem? = null): String {
        val target = shortcut ?: getFavoriteIdeShortcut()
        if (target != null) {
            val src = target.localSourcePath ?: "/storage/emulated/0/Download/F/index.html"
            val isolatedPath = "ide/vault_${target.id}/index.html"
            val vFile = File(bridge.getPluginDir(), isolatedPath)
            if (!vFile.exists() || vFile.length() == 0L) {
                vaultManager.syncLocalFileToVault(src, isolatedPath)
            }
            return "http://localhost:$localServerPort/vault_${target.id}/index.html"
        } else {
            val defaultFile = File(bridge.getPluginDir(), "ide/index.html")
            if (!defaultFile.exists() || defaultFile.length() == 0L) {
                vaultManager.syncLocalFileToVault("/storage/emulated/0/Download/F/index.html", "ide/index.html")
            }
            return "http://localhost:$localServerPort/"
        }
    }

    fun ensurePythonLabSeeded() {
        try {
            val labFile = File(bridge.getPluginDir(), "ide/vault_python_lab/index.html")
            val needsSeed = !labFile.exists() || labFile.length() == 0L ||
                !runCatching { labFile.readText(Charsets.UTF_8).contains("omni-python-lab-v4") }.getOrDefault(false)
            if (needsSeed) {
                labFile.parentFile?.mkdirs()
                labFile.writeText(com.omni.plugin.browser.models.DEFAULT_PYTHON_LAB_HTML, Charsets.UTF_8)
                vaultManager.autoMirrorVaultToDocuments()
                bridge.log("PYTHON_LAB", "✅ Seeded/upgraded Python Lab v2 into ${labFile.absolutePath}")
            }
            val hasPythonLab = shortcuts.any { it.id == "python_lab" || it.url.contains("vault_python_lab") }
            if (!hasPythonLab) {
                val pyLabItem = ShortcutItem(
                    id = "python_lab",
                    title = "Python Lab",
                    url = "http://localhost:$localServerPort/vault_python_lab/index.html",
                    iconText = "🐍",
                    colorValue = 0xFF00E5FF,
                    localSourcePath = null,
                    isDefault = false,
                    isGlobalProfile = true
                )
                val insertIdx = if (shortcuts.isNotEmpty()) 1 else 0
                val updated = shortcuts.toMutableList().apply { add(insertIdx, pyLabItem) }
                shortcuts = updated
                vaultManager.saveShortcuts(updated)
            }
        } catch (e: Exception) {
            bridge.log("PYTHON_LAB_ERR", "Failed seeding Python Lab: ${e.message}")
        }
    }

    fun ensureThreadArchitectPlaybookSeeded() {
        try {
            val pbId = "playbook_thread_architect"
            val existing = playbooks.find { it.id == pbId }
            if (existing == null || !existing.content.contains("omni-thread-architect-v3")) {
                val builtIn = com.omni.plugin.browser.models.StudioPlaybook(
                    id = pbId,
                    title = "Thread Architect (SIM Swap)",
                    description = "Build or paste synthetic threads, pick a profile, hot-swap or open directly in AI Studio",
                    content = com.omni.plugin.browser.models.DEFAULT_THREAD_ARCHITECT_PLAYBOOK_HTML
                )
                val updated = listOf(builtIn) + playbooks.filter { it.id != pbId }
                playbooks = updated
                vaultManager.savePlaybooks(updated)
                bridge.log("STUDIO_LAB", "Seeded Thread Architect playbook into Studio Lab")
            }
        } catch (e: Exception) {
            bridge.log("STUDIO_LAB_ERR", "Failed seeding Thread Architect playbook: ${e.message}")
        }
    }
    fun ensurePresetFleetPlaybookSeeded() {
        try {
            val pbId = "playbook_preset_fleet"
            val existing = playbooks.find { it.id == pbId }
            if (existing == null || !existing.content.contains("omni-preset-fleet-v1")) {
                val builtIn = com.omni.plugin.browser.models.StudioPlaybook(
                    id = pbId,
                    title = "Preset Fleet Sync",
                    description = "Create or replace Google AI Studio system instruction presets across all profiles",
                    content = com.omni.plugin.browser.models.DEFAULT_PRESET_FLEET_PLAYBOOK_HTML
                )
                val updated = listOf(builtIn) + playbooks.filter { it.id != pbId }
                playbooks = updated
                vaultManager.savePlaybooks(updated)
                bridge.log("STUDIO_LAB", "Seeded Preset Fleet Sync playbook into Studio Lab")
            }
        } catch (e: Exception) {
            bridge.log("STUDIO_LAB_ERR", "Failed seeding Preset Fleet Sync playbook: ${e.message}")
        }
    }

    fun exportCurrentAiStudioChat(includeThoughts: Boolean = exportChatIncludeThoughts) {
        val wv = currentWebView
        if (wv == null || !currentUrl.contains("aistudio.google.com")) {
            bridge.showToast("Open an AI Studio chat tab first to export it")
            return
        }
        exportChatIncludeThoughts = includeThoughts
        exportChatError = null
        exportChatDiagJson = ""
        exportChatJson = ""
        exportChatTitle = pageTitle.ifBlank { "AI Studio Chat" }
        isExportingChat = true
        showExportChatDialog = true

        val script = AI_STUDIO_THREAD_SWAP_SCRIPT + "\n" +
            "(function(){ try { " +
            "if (!window.__omniThreadSwap || !window.__omniThreadSwap.exportThread) { " +
            "return JSON.stringify({ok:false,error:'Thread exporter not loaded',diag:{fail:'NO_SWAP_OBJ',url:String(location.href||'')}}); } " +
            "return JSON.stringify(window.__omniThreadSwap.exportThread({includeThoughts:" + includeThoughts + "})); " +
            "} catch(e) { return JSON.stringify({ok:false,error:String(e.message||e),diag:{fail:'EVAL_ERR',err:String(e.stack||e).slice(0,500)}}); } })();"

        wv.evaluateJavascript(script) { raw ->
            isExportingChat = false
            val decoded = try {
                if (raw != null && raw.startsWith("\"") && raw.endsWith("\"")) {
                    org.json.JSONObject("{\"r\":$raw}").getString("r")
                } else raw ?: ""
            } catch (_: Exception) {
                raw ?: ""
            }

            try {
                val obj = org.json.JSONObject(decoded)
                if (obj.optBoolean("ok", false)) {
                    val model = obj.optString("model", "").removePrefix("models/")
                    val sysPrompt = obj.optString("sysPrompt", "")
                    val tempChat = obj.optBoolean("temporaryChat", true)
                    val turnsArr = obj.optJSONArray("turns") ?: org.json.JSONArray()
                    val skipped = obj.optInt("skippedThoughts", 0)

                    val portable = org.json.JSONObject().apply {
                        put("exportedFrom", "aistudio.google.com")
                        put("exportedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date()))
                        put("title", exportChatTitle)
                        put("model", model)
                        put("temporaryChat", tempChat)
                        if (sysPrompt.isNotBlank()) put("sysPrompt", sysPrompt)
                        put("turns", turnsArr)
                    }
                    exportChatModel = model
                    exportChatTurnCount = turnsArr.length()
                    exportChatSkippedThoughts = skipped
                    exportChatJson = portable.toString(2)
                    exportChatError = null
                    bridge.log("AI_EXPORT", "Exported ${turnsArr.length()} turn(s) (includeThoughts=$includeThoughts, skipped=$skipped, model=$model)")
                } else {
                    val err = obj.optString("error", "Unknown export error")
                    val diagObj = obj.optJSONObject("diag")
                    val diagPretty = diagObj?.toString(2) ?: decoded
                    exportChatError = err
                    exportChatDiagJson = diagPretty
                    bridge.log("AI_EXPORT_DIAG", "EXPORT FAILED -> $err | DIAG=$decoded")
                }
            } catch (e: Exception) {
                exportChatError = "Parse failed: ${e.message}"
                exportChatDiagJson = decoded
                bridge.log("AI_EXPORT_DIAG", "EXPORT PARSE FAILED -> ${e.message} | RAW=$decoded")
            }
        }
    }

    fun saveExportedChatToFile() {
        val payload = exportChatJson
        if (payload.isBlank()) return
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val filename = "AIStudio_Chat_$timestamp.json"
        var savedFile: File? = null
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/OmniSnapshots")
                }
                val uri = context.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
            } else {
                val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "OmniSnapshots").apply { mkdirs() }
                val f = File(dir, filename)
                f.writeText(payload, Charsets.UTF_8)
                savedFile = f
            }
        } catch (e: Exception) {
            bridge.log("AI_EXPORT_ERR", "Downloads save failed: ${e.message}")
        }
        val internalPath = bridge.saveFile("exports/$filename", payload.toByteArray(Charsets.UTF_8))
        val notifyTarget = savedFile ?: File(internalPath)
        refreshCompletedDownloads()
        if (notifyTarget.exists()) notifyDownloadCompleted(notifyTarget)
        bridge.showToast("Saved $filename to Downloads/OmniSnapshots")
    }

    fun openExportedChatInThreadArchitect() {
        if (exportChatJson.isBlank()) return
        bridge.copyToClipboard(exportChatJson)
        showExportChatDialog = false
        ensureThreadArchitectPlaybookSeeded()
        val pb = playbooks.find { it.id == "playbook_thread_architect" }
        if (pb != null) {
            launchPlaybook(pb)
            bridge.showToast("Copied JSON! Open JSON tab -> Paste -> Apply")
        } else {
            showStudioLabDialog = true
            bridge.showToast("Copied JSON! Open Thread Architect -> Paste")
        }
    }
    fun launchExportedChatInProfile(targetProfileId: String) {
        if (exportChatJson.isBlank()) {
            bridge.showToast("No exported chat data to load")
            return
        }
        try {
            val exported = org.json.JSONObject(exportChatJson)
            val rawTurns = exported.optJSONArray("turns") ?: org.json.JSONArray()
            val cleanTurns = org.json.JSONArray()
            for (i in 0 until rawTurns.length()) {
                val t = rawTurns.optJSONObject(i) ?: continue
                if (t.optBoolean("thought", false)) continue
                val txt = t.optString("text", "")
                if (txt.isBlank()) continue
                val role = if (t.optString("role", "user").equals("model", ignoreCase = true) ||
                    t.optString("role", "user").equals("assistant", ignoreCase = true)
                ) "model" else "user"
                cleanTurns.put(org.json.JSONObject().apply {
                    put("role", role)
                    put("text", txt)
                })
            }

            if (cleanTurns.length() == 0) {
                bridge.showToast("Exported chat has no turns to load")
                return
            }

            var pendingPrompt = ""
            val lastIdx = cleanTurns.length() - 1
            if (lastIdx >= 0 && cleanTurns.optJSONObject(lastIdx)?.optString("role") == "user") {
                pendingPrompt = cleanTurns.optJSONObject(lastIdx)?.optString("text", "") ?: ""
                val trimmed = org.json.JSONArray()
                for (i in 0 until lastIdx) {
                    trimmed.put(cleanTurns.get(i))
                }
                while (cleanTurns.length() > 0) cleanTurns.remove(cleanTurns.length() - 1)
                for (i in 0 until trimmed.length()) cleanTurns.put(trimmed.get(i))
            }

            val payload = org.json.JSONObject().apply {
                put("profile", targetProfileId)
                put("model", exported.optString("model", ""))
                put("temporaryChat", exported.optBoolean("temporaryChat", true))
                val sysP = exported.optString("sysPrompt", "")
                if (sysP.isNotBlank()) put("sysPrompt", sysP)
                put("turns", cleanTurns)
                if (pendingPrompt.isNotBlank()) put("pendingPrompt", pendingPrompt)
            }

            showExportChatDialog = false
            launchStudioThreadInVisibleTab(payload.toString()) { ok, msg ->
                if (!ok) {
                    bridge.showToast("Failed opening Studio tab: $msg")
                }
            }
        } catch (e: Exception) {
            bridge.showToast("Launch failed: ${e.message}")
        }
    }
    fun launchStudioThreadInVisibleTab(payloadJson: String, onResult: (Boolean, String) -> Unit) {
        try {
            val json = org.json.JSONObject(payloadJson)
            val profileId = json.optString("profile", selectedProfileId)
                .takeIf { pId -> profiles.any { it.id == pId } } ?: selectedProfileId
            val modelSlug = json.optString("model", "").trim().lowercase(Locale.US)
                .replace(" ", "-").replace("_", "-")
            val temporaryChat = json.optBoolean("temporaryChat", true)
            val sysPrompt = json.optString("sysPrompt", "")
            val thinkingLevel = json.optString("thinkingLevel", "Default")
            val temperature = if (json.has("temperature") && !json.isNull("temperature")) json.optDouble("temperature") else Double.NaN
            val pendingPrompt = json.optString("pendingPrompt", "")
            val turnsArr = json.optJSONArray("turns") ?: org.json.JSONArray()

            val queryParts = mutableListOf<String>()
            if (modelSlug.isNotEmpty()) queryParts.add("model=$modelSlug")
            queryParts.add("temporary=$temporaryChat")
            val targetUrl = "https://aistudio.google.com/prompts/new_chat?" + queryParts.joinToString("&")

            showStudioLabDialog = false
            isHomeOverlayOpen = false
            isTabSwitcherOpen = false
            val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
            val insertAt = if (currentIdx >= 0) currentIdx + 1 else tabs.size
            createNewTab(targetUrl = targetUrl, targetProfileId = profileId, insertAtIndex = insertAt)
            val newTabId = activeTabId
            val profName = profiles.find { it.id == profileId }?.name ?: profileId
            bridge.showToast("Opening AI Studio on $profName...")
            onResult(true, "Tab opened on $profName; hydrating thread")

            val swapPayload = org.json.JSONObject().apply {
                put("turns", turnsArr)
                if (sysPrompt.isNotBlank()) put("sysPrompt", sysPrompt)
                put("resetWire", true)
            }.toString()
            val quotedPending = org.json.JSONObject.quote(pendingPrompt)
            val quotedThinking = org.json.JSONObject.quote(thinkingLevel)
            val quotedTemp = if (!temperature.isNaN()) temperature.toString() else "null"

            coroutineScope.launch {
                val maxTicks = 120 // ~36s max
                var hydrated = false
                var attemptedSwap = false
                for (tick in 0 until maxTicks) {
                    delay(300)
                    val wv = poolManager.pool[newTabId] ?: break
                    val readyDeferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    wv.evaluateJavascript(
                        "(function(){ try { " +
                        "if (!document.querySelector('textarea[formcontrolname=\"promptText\"], textarea[aria-label=\"Enter a prompt\"], textarea')) return 'NO_TA'; " +
                        "if (!document.querySelector('ms-chat-session, ms-chat-view, ms-playground, ms-prompt-box, ms-zero-state, app-root')) return 'NO_SHELL'; " +
                        "return 'READY'; } catch(e) { return 'ERR'; } })()"
                    ) { res ->
                        readyDeferred.complete(res?.replace("\"", "") == "READY")
                    }
                    if (!readyDeferred.await()) continue

                    // Give AI Studio a brief beat to settle boot auth/models
                    delay(900)
                    val injectDeferred = kotlinx.coroutines.CompletableDeferred<String>()
                    val combinedScript = AI_STUDIO_THREAD_SWAP_SCRIPT + "\n" +
                        "(async function(){ " +
                        "try { " +
                        "var d = function(ms){ return new Promise(function(r){ setTimeout(r, ms); }); }; " +
                        "var wantThink = $quotedThinking; " +
                        "var wantTemp = $quotedTemp; " +
                        "if ((wantThink && wantThink !== 'Default') || wantTemp !== null) { " +
                        "  var tune = document.querySelector('button.runsettings-toggle-button, button[aria-label*=\"run settings\"]'); " +
                        "  if (tune) { tune.click(); await d(350); } " +
                        "  if (wantThink && wantThink !== 'Default') { " +
                        "    var tSel = document.querySelector('ms-thinking-level-setting mat-select, mat-select[aria-label*=\"Thinking\"]'); " +
                        "    if (tSel && (tSel.textContent||'').toLowerCase().indexOf(wantThink.toLowerCase()) === -1) { " +
                        "      tSel.click(); await d(280); " +
                        "      var opts = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option')); " +
                        "      var m = opts.find(function(o){ return (o.textContent||'').toLowerCase().indexOf(wantThink.toLowerCase()) !== -1; }); " +
                        "      if (m) m.click(); else document.body.click(); await d(220); " +
                        "    } " +
                        "  } " +
                        "  if (wantTemp !== null) { " +
                        "    var tInp = document.querySelector('ms-slider[title=\"Temperature\"] input[role=\"spinbutton\"], input[aria-label=\"Temperature\"]'); " +
                        "    if (tInp) { " +
                        "      var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value'); " +
                        "      if (desc && desc.set) desc.set.call(tInp, String(wantTemp)); else tInp.value = String(wantTemp); " +
                        "      tInp.dispatchEvent(new Event('input', {bubbles:true})); " +
                        "      tInp.dispatchEvent(new Event('change', {bubbles:true})); " +
                        "      await d(180); " +
                        "    } " +
                        "  } " +
                        "  var closeDrawer = document.querySelector('ms-run-settings button[aria-label=\"Close run settings panel\"], ms-run-settings.expanded button[aria-label*=\"Close\"]'); " +
                        "  if (closeDrawer) { closeDrawer.click(); await d(220); } " +
                        "} " +
                        "var swapRes = window.__omniThreadSwap ? window.__omniThreadSwap.swap($swapPayload) : {ok:false,error:'swap missing'}; " +
                        "var pend = $quotedPending; " +
                        "if (pend && window.__omniThreadSwap && window.__omniThreadSwap.prefillPrompt) { " +
                        "  await d(120); window.__omniThreadSwap.prefillPrompt(pend); " +
                        "} " +
                        "return JSON.stringify(swapRes); " +
                        "} catch(e) { return JSON.stringify({ok:false,error:e.message}); } })()"

                    // Note: async IIFE returns a Promise to evaluateJavascript, so store result in window.__omniLastTabSwap
                    val wrapped = AI_STUDIO_THREAD_SWAP_SCRIPT + "\n" +
                        "window.__omniLastTabSwap = null;\n" +
                        "(async function(){ " +
                        "try { " +
                        "var d = function(ms){ return new Promise(function(r){ setTimeout(r, ms); }); }; " +
                        "var wantThink = $quotedThinking; " +
                        "var wantTemp = $quotedTemp; " +
                        "if ((wantThink && wantThink !== 'Default') || wantTemp !== null) { " +
                        "  var tune = document.querySelector('button.runsettings-toggle-button, button[aria-label*=\"run settings\"]'); " +
                        "  if (tune) { tune.click(); await d(380); } " +
                        "  if (wantThink && wantThink !== 'Default') { " +
                        "    var tSel = document.querySelector('ms-thinking-level-setting mat-select, mat-select[aria-label*=\"Thinking\"]'); " +
                        "    if (tSel && (tSel.textContent||'').toLowerCase().indexOf(wantThink.toLowerCase()) === -1) { " +
                        "      tSel.click(); await d(300); " +
                        "      var opts = Array.from(document.querySelectorAll('.mat-mdc-select-panel mat-option, mat-option')); " +
                        "      var m = opts.find(function(o){ return (o.textContent||'').toLowerCase().indexOf(wantThink.toLowerCase()) !== -1; }); " +
                        "      if (m) m.click(); else document.body.click(); await d(240); " +
                        "    } " +
                        "  } " +
                        "  if (wantTemp !== null) { " +
                        "    var tInp = document.querySelector('ms-slider[title=\"Temperature\"] input[role=\"spinbutton\"], input[aria-label=\"Temperature\"]'); " +
                        "    if (tInp) { " +
                        "      var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value'); " +
                        "      if (desc && desc.set) desc.set.call(tInp, String(wantTemp)); else tInp.value = String(wantTemp); " +
                        "      tInp.dispatchEvent(new Event('input', {bubbles:true})); " +
                        "      tInp.dispatchEvent(new Event('change', {bubbles:true})); " +
                        "      await d(200); " +
                        "    } " +
                        "  } " +
                        "  var closeDrawer = document.querySelector('ms-run-settings button[aria-label=\"Close run settings panel\"], ms-run-settings.expanded button[aria-label*=\"Close\"]'); " +
                        "  if (closeDrawer) { closeDrawer.click(); await d(240); } " +
                        "} " +
                        "var swapRes = window.__omniThreadSwap ? window.__omniThreadSwap.swap($swapPayload) : {ok:false,error:'swap missing'}; " +
                        "var pend = $quotedPending; " +
                        "if (pend && window.__omniThreadSwap && window.__omniThreadSwap.prefillPrompt) { " +
                        "  await d(140); window.__omniThreadSwap.prefillPrompt(pend); " +
                        "} " +
                        "window.__omniLastTabSwap = JSON.stringify(swapRes); " +
                        "} catch(e) { window.__omniLastTabSwap = JSON.stringify({ok:false,error:e.message}); } })(); 'STARTED';"

                    attemptedSwap = true
                    wv.evaluateJavascript(wrapped) { injectDeferred.complete(it ?: "") }
                    injectDeferred.await()

                    var statusJson = ""
                    for (p in 0 until 25) {
                        delay(200)
                        val poll = kotlinx.coroutines.CompletableDeferred<String>()
                        wv.evaluateJavascript("window.__omniLastTabSwap || ''") { poll.complete(it ?: "") }
                        val raw = poll.await().trim()
                        if (raw.isNotEmpty() && raw != "\"\"" && raw != "null") {
                            statusJson = if (raw.startsWith("\"") && raw.endsWith("\"")) {
                                try { org.json.JSONObject("{\"s\":$raw}").getString("s") } catch (_: Exception) { raw }
                            } else raw
                            break
                        }
                    }

                    val ok = try { org.json.JSONObject(statusJson).optBoolean("ok", false) } catch (_: Exception) { false }
                    val injected = try { org.json.JSONObject(statusJson).optInt("injectedTurns", 0) } catch (_: Exception) { 0 }
                    if (ok) {
                        hydrated = true
                        val tailHint = if (pendingPrompt.isNotBlank()) " • Last message ready to Run" else ""
                        bridge.showToast("Loaded $injected turn(s) on $profName$tailHint")
                        bridge.log("SIM_TAB_HYDRATE", "Tab [$newTabId] hydrated: $statusJson")
                    } else {
                        val errHint = try { org.json.JSONObject(statusJson).optString("error", "store not found") } catch (_: Exception) { "store not found" }
                        bridge.showToast("Thread swap failed: $errHint")
                        bridge.log("SIM_TAB_HYDRATE_ERR", "Tab [$newTabId] swap failed: $statusJson")
                    }
                    break
                }
                if (!hydrated && !attemptedSwap) {
                    bridge.showToast("Timed out waiting for AI Studio UI")
                    bridge.log("SIM_TAB_HYDRATE_WARN", "Visible tab [$newTabId] timed out waiting for AI Studio prompt UI.")
                }
            }
        } catch (e: Exception) {
            bridge.log("SIM_TAB_HYDRATE_ERR", "Exception launching visible thread tab: ${e.message}")
            onResult(false, e.message ?: "Failed opening Studio tab")
        }
    }
    fun launchIdeShortcutAsNeighbor(item: ShortcutItem) {
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        val thumb = currentWebView?.captureThumbnail()
        val bundle = Bundle()
        currentWebView?.saveState(bundle)

        val updatedTabs = tabs.map {
            if (it.id == activeTabId) it.copy(thumbnail = thumb ?: it.thumbnail, stateBundle = bundle) else it
        }.toMutableList()

        val targetUrl = resolveIdeUrl(item)
        val targetProfId = if (item.isGlobalProfile) "default" else selectedProfileId
        val newId = "tab_${System.currentTimeMillis()}"
        val newTab = BrowserTab(
            id = newId,
            title = item.title,
            url = targetUrl,
            lastAccessedTime = System.currentTimeMillis(),
            profileId = targetProfId
        )
        val insertIdx = if (currentIdx >= 0) (currentIdx + 1).coerceAtMost(updatedTabs.size) else updatedTabs.size
        updatedTabs.add(insertIdx, newTab)

        tabs = updatedTabs
        activeTabId = newId
        isTabSwitcherOpen = false

        vaultManager.saveSession(tabs, newId)
        attachTabWebView(newId)
    }

    fun enterSelectionMode(initialTabId: String? = null) {
        bridge.vibrate(35L)
        isSelectionMode = true
        selectedTabIds = if (initialTabId != null) setOf(initialTabId) else emptySet()
        bridge.log("TAB_SELECTION", "Entered selection mode. Initial selection count: ${selectedTabIds.size}")
    }

    fun toggleTabSelection(tabId: String) {
        bridge.vibrate(20L)
        selectedTabIds = if (selectedTabIds.contains(tabId)) {
            selectedTabIds - tabId
        } else {
            selectedTabIds + tabId
        }
        if (selectedTabIds.isEmpty()) {
            isSelectionMode = false
        }
    }

    fun selectAllTabs() {
        selectedTabIds = if (selectedTabIds.size == tabs.size) {
            emptySet()
        } else {
            tabs.map { it.id }.toSet()
        }
        if (selectedTabIds.isEmpty()) {
            isSelectionMode = false
        }
    }

    fun clearSelectionMode() {
        isSelectionMode = false
        selectedTabIds = emptySet()
    }
    fun evictSelectedTabs() {
        if (selectedTabIds.isEmpty()) return
        val targets = selectedTabIds
        val includesActive = activeTabId in targets
        val activeUrlBefore = tabs.find { it.id == activeTabId }?.url ?: "about:blank"

        val evictedCount = poolManager.evictSelectedTabs(
            tabIds = targets,
            tabs = tabs,
            onTabEvicted = { id ->
                tabs = tabs.map { if (it.id == id) it.copy(stateBundle = null) else it }
            },
            containerLayout = containerLayout
        )

        if (includesActive && activeUrlBefore != "about:blank") {
            currentWebView = null
            isCurrentTabHibernated = true
            isHomeOverlayOpen = true
        }

        syncSleepingTabIds()
        clearSelectionMode()
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        refreshMemoryLoad()

        bridge.vibrate(30L)
        if (evictedCount > 0) {
            bridge.showToast("Evicted $evictedCount tab(s) from RAM (tabs kept)")
        } else {
            bridge.showToast("Selected tab(s) are already sleeping")
        }
    }

    fun openShortcutOrAppUrl(targetUrl: String, targetProfileId: String) {
        val activeTab = tabs.find { it.id == activeTabId }
        if (currentUrl == "about:blank" && activeTab != null) {
            isHomeOverlayOpen = false
            if (activeTab.profileId != targetProfileId) {
                poolManager.pool.remove(activeTabId)?.let { oldWv ->
                    poolManager.cleanupTabResources(activeTabId, "profile_reassigned")
                    try {
                        oldWv.stopLoading()
                        oldWv.onPause()
                        containerLayout?.removeView(oldWv)
                        (oldWv.parent as? ViewGroup)?.removeView(oldWv)
                        oldWv.destroy()
                    } catch (_: Exception) {}
                }
                tabs = tabs.map {
                    if (it.id == activeTabId) it.copy(profileId = targetProfileId, url = targetUrl, stateBundle = null) else it
                }
                selectedProfileId = targetProfileId
                vaultManager.saveSession(tabs, activeTabId, targetProfileId)
                attachTabWebView(activeTabId)
            } else {
                navigateTo(targetUrl)
            }
        } else {
            isHomeOverlayOpen = false
            createNewTab(targetUrl = targetUrl, targetProfileId = targetProfileId)
        }
    }

    fun promptGroupSelection() {
        if (selectedTabIds.isEmpty()) return
        showGroupNamingDialog = true
    }

    fun confirmCreateGroup(title: String, colorValue: Long = 0xFF2979FF) {
        val selected = tabs.filter { selectedTabIds.contains(it.id) }
        if (selected.isEmpty()) return

        val cleanTitle = title.trim().ifEmpty { "Group ${tabGroups.size + 1}" }
        val groupItems = selected.map {
            GroupedTabItem(
                id = it.id,
                title = it.title,
                url = it.url,
                profileId = it.profileId,
                isDesktop = it.isDesktop
            )
        }

        val newGroup = TabGroup(
            title = cleanTitle,
            colorValue = colorValue,
            tabs = groupItems
        )

        // Nuke selected WebViews from RAM (0 RAM footprint)
        selected.forEach { tab ->
            poolManager.pool.remove(tab.id)?.let { wv ->
                poolManager.cleanupTabResources(tab.id, "tab_grouped")
                try {
                    wv.stopLoading()
                    wv.onPause()
                    containerLayout?.removeView(wv)
                    wv.destroy()
                } catch (_: Exception) {}
            }
            poolManager.pendingPurge.remove(tab.id)
            tabProgressMap.remove(tab.id)
        }

        val remainingTabs = tabs.filter { !selectedTabIds.contains(it.id) }
        val updatedGroups = tabGroups + newGroup
        tabGroups = updatedGroups
        vaultManager.saveTabGroups(updatedGroups)

        selectedTabIds = emptySet()
        isSelectionMode = false
        showGroupNamingDialog = false

        if (remainingTabs.isEmpty()) {
            val newId = "tab_${System.currentTimeMillis()}"
            val freshTab = BrowserTab(id = newId, title = "New Tab", url = "about:blank", profileId = selectedProfileId)
            tabs = listOf(freshTab)
            activeTabId = newId
            vaultManager.saveSession(tabs, newId)
            attachTabWebView(newId)
        } else {
            tabs = remainingTabs
            if (!remainingTabs.any { it.id == activeTabId }) {
                val nextTab = remainingTabs.last()
                activeTabId = nextTab.id
                vaultManager.saveSession(tabs, nextTab.id)
                attachTabWebView(nextTab.id)
            } else {
                vaultManager.saveSession(tabs, activeTabId)
            }
        }

        bridge.showToast("📦 Stashed ${groupItems.size} tabs into '$cleanTitle'")
        bridge.log("TAB_GROUP", "Created group '$cleanTitle' with ${groupItems.size} tabs. WebViews destroyed.")
    }

    fun restoreTabGroup(groupId: String) {
        val group = tabGroups.find { it.id == groupId } ?: return
        val restoredTabs = group.tabs.map { gTab ->
            BrowserTab(
                id = "tab_${System.currentTimeMillis()}_${(100..999).random()}",
                title = gTab.title,
                url = gTab.url,
                profileId = gTab.profileId,
                isDesktop = gTab.isDesktop
            )
        }
        tabs = tabs + restoredTabs
        val updatedGroups = tabGroups.filter { it.id != groupId }
        tabGroups = updatedGroups
        vaultManager.saveTabGroups(updatedGroups)
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        bridge.showToast("Restored ${restoredTabs.size} tabs from '${group.title}'")
        bridge.log("TAB_GROUP", "Restored group '${group.title}' (${restoredTabs.size} tabs)")
    }

    fun restoreSingleGroupedTab(groupId: String, item: GroupedTabItem) {
        val group = tabGroups.find { it.id == groupId } ?: return
        val newTab = BrowserTab(
            id = "tab_${System.currentTimeMillis()}_${(100..999).random()}",
            title = item.title,
            url = item.url,
            profileId = item.profileId,
            isDesktop = item.isDesktop
        )
        tabs = tabs + newTab
        val remainingInGroup = group.tabs.filter { it.id != item.id }
        val updatedGroups = if (remainingInGroup.isEmpty()) {
            tabGroups.filter { it.id != groupId }
        } else {
            tabGroups.map { if (it.id == groupId) it.copy(tabs = remainingInGroup) else it }
        }
        tabGroups = updatedGroups
        vaultManager.saveTabGroups(updatedGroups)
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        bridge.showToast("Restored '${item.title}'")
    }

    fun deleteTabGroup(groupId: String) {
        val group = tabGroups.find { it.id == groupId } ?: return
        val updated = tabGroups.filter { it.id != groupId }
        tabGroups = updated
        vaultManager.saveTabGroups(updated)
        bridge.showToast("Deleted group '${group.title}'")
    }

    fun onSearchInputChanged(input: String) {
        urlInputText = input
        suggestionJob?.cancel()
        val query = input.trim()

        if (query.isEmpty()) {
            suggestions = history.take(6).map { h ->
                SearchSuggestion(
                    text = h.title.ifEmpty { extractDomain(h.url) },
                    subtitle = h.url,
                    targetUrl = h.url,
                    type = SuggestionType.HISTORY
                )
            }
            return
        }

        suggestionJob = coroutineScope.launch {
            delay(180)
            val qLower = query.lowercase(Locale.US)
            val results = mutableListOf<SearchSuggestion>()

            // 1. Open Tabs Match
            tabs.filter { it.id != activeTabId && (it.title.lowercase(Locale.US).contains(qLower) || it.url.lowercase(Locale.US).contains(qLower)) }
                .take(2).forEach { tab ->
                    results.add(
                        SearchSuggestion(
                            text = tab.title.ifEmpty { extractDomain(tab.url) },
                            subtitle = "Switch to tab • ${tab.url}",
                            targetUrl = tab.url,
                            type = SuggestionType.OPEN_TAB,
                            tabId = tab.id
                        )
                    )
                }

            // 2. Shortcuts Match
            shortcuts.filter { it.title.lowercase(Locale.US).contains(qLower) || it.url.lowercase(Locale.US).contains(qLower) }
                .take(2).forEach { sc ->
                    results.add(
                        SearchSuggestion(
                            text = sc.title,
                            subtitle = sc.url,
                            targetUrl = sc.url,
                            type = SuggestionType.SHORTCUT
                        )
                    )
                }

            // 3. Local History Match
            history.filter { it.title.lowercase(Locale.US).contains(qLower) || it.url.lowercase(Locale.US).contains(qLower) }
                .take(4).forEach { h ->
                    if (results.none { it.targetUrl == h.url }) {
                        results.add(
                            SearchSuggestion(
                                text = h.title.ifEmpty { extractDomain(h.url) },
                                subtitle = h.url,
                                targetUrl = h.url,
                                type = SuggestionType.HISTORY
                            )
                        )
                    }
                }

            // 4. Remote Google Live Suggestions (Silenced when Extreme Data-Saver is active on Mobile Data)
            if (!isEffectiveDataSaver() && query.length >= 2 && !query.startsWith("http://") && !query.startsWith("https://")) {
                try {
                    withContext(Dispatchers.IO) {
                        val enc = URLEncoder.encode(query, "UTF-8")
                        val suggestUrl = "https://suggestqueries.google.com/complete/search?client=chrome&q=$enc"
                        val jsonStr = bridge.httpGet(suggestUrl)
                        if (!jsonStr.isNullOrEmpty()) {
                            val arr = org.json.JSONArray(jsonStr)
                            if (arr.length() > 1) {
                                val sugArr = arr.getJSONArray(1)
                                val webSugs = mutableListOf<String>()
                                for (i in 0 until minOf(5, sugArr.length())) {
                                    val item = sugArr.getString(i)
                                    if (item.isNotBlank() && !webSugs.contains(item)) {
                                        webSugs.add(item)
                                    }
                                }
                                withContext(Dispatchers.Main) {
                                    webSugs.forEach { sugText ->
                                        if (results.none { it.text.equals(sugText, ignoreCase = true) }) {
                                            results.add(
                                                SearchSuggestion(
                                                    text = sugText,
                                                    subtitle = "Google Search",
                                                    targetUrl = "https://www.google.com/search?q=${URLEncoder.encode(sugText, "UTF-8")}",
                                                    type = SuggestionType.SEARCH_QUERY
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            suggestions = results.take(7)
        }
    }

    fun selectSuggestion(suggestion: SearchSuggestion) {
        isSearchFocused = false
        suggestions = emptyList()
        if (suggestion.type == SuggestionType.OPEN_TAB && suggestion.tabId != null) {
            switchToTab(suggestion.tabId)
        } else {
            navigateTo(suggestion.targetUrl)
        }
    }

    fun fillSuggestion(suggestion: SearchSuggestion) {
        val textToPopulate = when (suggestion.type) {
            SuggestionType.SEARCH_QUERY -> suggestion.text
            else -> suggestion.targetUrl
        }
        urlInputText = textToPopulate
        onSearchInputChanged(textToPopulate)
    }

    fun dismissSearch() {
        isSearchFocused = false
        suggestions = emptyList()
        urlInputText = if (currentUrl == "about:blank") "" else currentUrl
    }

    fun deleteHistoryItem(suggestion: SearchSuggestion) {
        val updated = history.filter { it.url != suggestion.targetUrl }
        history = updated
        vaultManager.saveHistory(updated)
        onSearchInputChanged(urlInputText)
        bridge.showToast("Removed from history")
    }

    fun clearAllHistory() {
        history = emptyList()
        vaultManager.saveHistory(emptyList())
        onSearchInputChanged(urlInputText)
        bridge.showToast("Browsing history cleared")
    }

    fun togglePreviousTab() {
        if (tabs.size <= 1) return
        val candidateId = previousActiveTabId
        val target = if (candidateId != null && candidateId != activeTabId && tabs.any { it.id == candidateId }) {
            tabs.find { it.id == candidateId }
        } else {
            tabs.filter { it.id != activeTabId }.maxByOrNull { it.lastAccessedTime }
        }
        if (target != null) {
            switchToTab(target.id)
            bridge.vibrate(25L)
        }
    }

    fun switchToThirdRecentTab() {
        if (tabs.size < 3) {
            togglePreviousTab()
            return
        }
        val candidates = tabs.filter { it.id != activeTabId }
            .sortedByDescending { it.lastAccessedTime }
        val target = candidates.getOrNull(1) // Index 0 is 2nd most recent; Index 1 is 3rd most recent
        if (target != null) {
            switchToTab(target.id)
            bridge.vibrate(45L)
            val cleanTitle = if (target.url == "about:blank") "Speed Dial" else target.title.take(20)
            bridge.showToast("⇄ 3rd Tab: $cleanTitle")
        } else {
            togglePreviousTab()
        }
    }

    suspend fun refreshSmartNotes(force: Boolean = false) {
        val snap = withContext(Dispatchers.IO) {
            unifiedNotesStore.loadIfNeeded(force)
        }
        withContext(Dispatchers.Main) {
            if (snap.didRefresh || smartNotes.isEmpty()) {
                smartNotes = snap.activeNotes
                smartNoteFolders = snap.folders
                smartNotesMasterPinHash = snap.masterPinHash
            }
            val activeViewId = smartNotesSession.viewingNoteId
            if (activeViewId != null) {
                val freshNote = snap.activeNotes.find { it.id == activeViewId }
                if (freshNote != null) {
                    smartNotesSession.viewingNoteSnapshot = freshNote
                } else if (!smartNotesSession.isEditing) {
                    smartNotesSession.viewingNoteId = null
                    smartNotesSession.viewingNoteSnapshot = null
                    smartNotesSession.noteViewScrollValue = 0
                    smartNotesSession.noteViewScrollMax = 0
                }
            }
        }
    }

    private val pendingUrlLock = Any()

    fun checkAndConsumePendingUrl() {
        val targetUrl: String = synchronized(pendingUrlLock) {
            try {
                val pendingFile = File(bridge.getPluginDir(), "config/pending_url.json")
                if (!pendingFile.exists() || pendingFile.length() == 0L) return
                val raw = pendingFile.readText(Charsets.UTF_8)
                pendingFile.delete()
                val obj = org.json.JSONObject(raw)
                val ts = obj.optLong("ts", 0L)
                val url = obj.optString("url", "").trim()
                if (url.isBlank() || (ts > 0L && System.currentTimeMillis() - ts > 60_000L)) return
                url
            } catch (_: Exception) {
                return
            }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            isHomeOverlayOpen = false
            isTabSwitcherOpen = false
            createNewTab(targetUrl = targetUrl, targetProfileId = selectedProfileId)
        }
    }

    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            com.omni.plugin.browser.engine.AiStudioAutomator.purgeOrphanedAndGhostWebViews(bridge, reason = "trim_memory_$level")
            syncHeadlessWebViewAnchors()
            if (!showSmartNotesDialog) {
                smartNotes = emptyList()
                smartNoteFolders = emptyList()
                unifiedNotesStore.releaseCache()
            }
            poolManager.evictColdTabsOnTrim(
                keepTabId = activeTabId,
                tabs = tabs,
                onTabStateSaved = { id, b ->
                    tabs = tabs.map { if (it.id == id) it.copy(stateBundle = b) else it }
                },
                containerLayout = containerLayout,
                maxNonAiTabs = if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) 1 else 2
            )
            if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
                tabs = tabs.map {
                    if (it.id != activeTabId && it.id !in poolManager.pool.keys && it.thumbnail != null) {
                        it.copy(thumbnail = null)
                    } else it
                }
            }
        }
    }

    fun openSmartNotes() {
        showSmartNotesDialog = true
        coroutineScope.launch {
            refreshSmartNotes(force = false)
        }
    }
    private fun syncVocabReviewDay() {
        val today = getAnalyticsTodayKey()
        if (vocabReviewDateKey != today) {
            vocabReviewDateKey = today
            vocabReviewsToday = 0
        }
    }

    private fun archiveDroppedVocabToNotes(dropped: List<VocabCard>) {
        if (dropped.isEmpty()) return
        val formattedEntries = buildString {
            dropped.forEach { card ->
                appendLine("• ${card.phrase} [${card.topic} • ${card.tone}]")
                appendLine("  ${card.meaning}")
                if (card.example1.isNotEmpty()) appendLine("  Ex: \"${card.example1}\"")
                if (card.example2.isNotEmpty()) appendLine("  Ex: \"${card.example2}\"")
                appendLine()
            }
        }.trim()

        coroutineScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val snap = unifiedNotesStore.loadIfNeeded(false)
                val archiveNotes = snap.activeNotes.filter {
                    it.title.startsWith("Vocab Spark Archive", ignoreCase = true)
                }
                val appendTarget = archiveNotes.firstOrNull { it.content.length < 24_000 }
                val targetTitle: String
                val targetContent: String
                val existingId: String?

                if (appendTarget != null) {
                    targetTitle = appendTarget.title
                    targetContent = if (appendTarget.content.isBlank()) formattedEntries else "${appendTarget.content.trimEnd()}\n\n$formattedEntries"
                    existingId = appendTarget.id
                } else {
                    val nextPart = archiveNotes.size + 1
                    targetTitle = if (nextPart == 1) "Vocab Spark Archive" else "Vocab Spark Archive #$nextPart"
                    targetContent = formattedEntries
                    existingId = null
                }

                unifiedNotesStore.upsertNote(
                    title = targetTitle,
                    content = targetContent,
                    existingId = existingId,
                    colorId = "purple",
                    folderId = null,
                    isPinned = false
                )
            }
            smartNotes = updated
            bridge.showToast("📝 Archived ${dropped.size} older vocab(s) to Omni Notes")
            bridge.log("VOCAB_ARCHIVE", "Archived ${dropped.size} overflow vocab cards to Omni Notes")
        }
    }

    private fun persistVocabDeckAndArchive(cardsToSave: List<VocabCard>) {
        syncVocabReviewDay()
        val (kept, dropped) = com.omni.plugin.browser.storage.partitionVocabCardsForStorage(cardsToSave)
        vocabCards = kept
        vaultManager.saveVocabDeck(
            cards = kept,
            seenPhrases = vocabSeenPhrases,
            selectedTopic = vocabTopic,
            topics = vocabTopics,
            rotateIndex = vocabRotateIdx,
            reviewDateKey = vocabReviewDateKey,
            reviewsToday = vocabReviewsToday
        )
        if (dropped.isNotEmpty()) {
            archiveDroppedVocabToNotes(dropped)
        }
    }

    fun openVocabDeck() {
        if (vocabCards.isEmpty()) {
            val loaded = vaultManager.loadVocabDeck()
            if (loaded != null) {
                vocabCards = loaded.cards
                vocabSeenPhrases = loaded.seenPhrases
                vocabTopic = loaded.selectedTopic
                vocabTopics = loaded.topics
                vocabRotateIdx = loaded.rotateIndex
                vocabReviewDateKey = loaded.reviewDateKey
                vocabReviewsToday = loaded.reviewsToday
            } else {
                vocabTopics = com.omni.plugin.browser.storage.DEFAULT_VOCAB_TOPICS
                vocabTopic = vocabTopics.first()
                vocabRotateIdx = 0
                syncVocabReviewDay()
                vocabCards = groqVocabService.starterCards(vocabTopic)
                vocabSeenPhrases = vocabCards.map { it.phrase }.toSet()
            }
        } else {
            syncVocabReviewDay()
        }
        isAiReadyNoticeVisible = false
        vocabError = null
        showVocabDialog = true

    }

    fun recordVocabReview() {
        syncVocabReviewDay()
        vocabReviewsToday++
        persistVocabDeckAndArchive(vocabCards)
    }

    fun selectVocabTopic(topic: String) {
        vocabTopic = topic
        if (!topic.equals("All", ignoreCase = true)) {
            val idx = vocabTopics.indexOfFirst { it.equals(topic, ignoreCase = true) }
            if (idx >= 0) vocabRotateIdx = idx
        }
        persistVocabDeckAndArchive(vocabCards)
    }

    fun addCustomVocabTopic(rawTopic: String) {
        val clean = rawTopic.trim()
        if (clean.isEmpty()) return
        val existing = vocabTopics.find { it.equals(clean, ignoreCase = true) }
        val targetTopic = existing ?: clean
        if (existing == null) {
            vocabTopics = vocabTopics + clean
        }
        selectVocabTopic(targetTopic)
        bridge.showToast("Added topic '$targetTopic'")
    }

    fun removeCustomVocabTopic(topic: String) {
        if (vocabTopics.size <= 1) {
            bridge.showToast("Keep at least 1 topic")
            return
        }
        val updated = vocabTopics.filter { !it.equals(topic, ignoreCase = true) }
        vocabTopics = updated
        if (vocabTopic.equals(topic, ignoreCase = true)) {
            vocabTopic = updated.first()
        }
        vocabRotateIdx = vocabRotateIdx.coerceIn(0, (updated.size - 1).coerceAtLeast(0))
        persistVocabDeckAndArchive(vocabCards)
        bridge.showToast("Removed topic '$topic'")
    }

    fun nextRotatedVocabTopic(): String {
        val pool = vocabTopics.ifEmpty { com.omni.plugin.browser.storage.DEFAULT_VOCAB_TOPICS }
        val nextIdx = (vocabRotateIdx + 1) % pool.size
        return pool[nextIdx]
    }

    fun fetchNextRotatedVocabBatch() {
        val pool = vocabTopics.ifEmpty { com.omni.plugin.browser.storage.DEFAULT_VOCAB_TOPICS }
        vocabRotateIdx = (vocabRotateIdx + 1) % pool.size
        val nextTopic = pool[vocabRotateIdx]
        vocabTopic = nextTopic
        fetchVocabBatch(nextTopic, force = true)
    }

    fun fetchVocabBatch(topic: String = vocabTopic, force: Boolean = true) {
        if (isVocabFetching) return
        isVocabFetching = true
        vocabError = null

        val actualTopic = if (topic.equals("All", ignoreCase = true)) {
            val pool = vocabTopics.filter { !it.equals("All", ignoreCase = true) }
                .ifEmpty { com.omni.plugin.browser.storage.DEFAULT_VOCAB_TOPICS }
            pool.random()
        } else topic

        val exclude = vocabSeenPhrases + vocabCards.map { it.phrase }
        coroutineScope.launch {
            val result = groqVocabService.generateBatch(
                topic = actualTopic,
                excludePhrases = exclude,
                groqApiKey = groqApiKey,
                geminiApiKey = geminiApiKey
            )
            isVocabFetching = false
            result.onSuccess { newCards ->
                val withoutStarters = vocabCards.filter { !it.id.startsWith("starter_") }
                val existingLower = withoutStarters.map { it.phrase.lowercase(Locale.US) }.toSet()
                val uniqueNew = newCards.filter { it.phrase.lowercase(Locale.US) !in existingLower }
                val merged = if (force) uniqueNew + withoutStarters else withoutStarters + uniqueNew
                vocabSeenPhrases = vocabSeenPhrases + uniqueNew.map { it.phrase }
                persistVocabDeckAndArchive(merged)
                bridge.showToast("✨ Loaded ${uniqueNew.size} fresh cards ($actualTopic)")
            }.onFailure { err ->
                vocabError = err.message ?: "Failed generating cards"
            }
        }
    }

    fun markVocabCard(cardId: String, nextStatus: String) {
        val target = vocabCards.find { it.id == cardId } ?: return
        val updatedCard = target.copy(status = nextStatus)
        val remaining = vocabCards.filter { it.id != cardId }
        val updatedList = if (nextStatus == "MASTERED") {
            remaining + updatedCard
        } else {
            val pending = remaining.filter { it.status != "MASTERED" }
            val mastered = remaining.filter { it.status == "MASTERED" }
            pending + updatedCard + mastered
        }
        syncVocabReviewDay()
        vocabReviewsToday++
        vocabSeenPhrases = vocabSeenPhrases + target.phrase
        persistVocabDeckAndArchive(updatedList)
    }

    fun toggleVocabFavorite(cardId: String) {
        val updated = vocabCards.map { if (it.id == cardId) it.copy(isFavorite = !it.isFavorite) else it }
        persistVocabDeckAndArchive(updated)
    }

    fun saveVocabCardToNotes(card: VocabCard) {
        val body = buildString {
            appendLine(card.meaning)
            if (card.example1.isNotEmpty()) appendLine("\n• \"${card.example1}\"")
            if (card.example2.isNotEmpty()) appendLine("• \"${card.example2}\"")
            appendLine("\n[Tone: ${card.tone} • Topic: ${card.topic}]")
        }.trim()

        coroutineScope.launch {
            val updated = withContext(Dispatchers.IO) {
                unifiedNotesStore.upsertNote(
                    title = card.phrase,
                    content = body,
                    existingId = null,
                    colorId = "purple",
                    folderId = null,
                    isPinned = false
                )
            }
            smartNotes = updated
            bridge.showToast("📝 Saved '${card.phrase}' to Omni Notes!")
        }
    }

    fun returnFromVocabToAi() {
        showVocabDialog = false
        isAiReadyNoticeVisible = false
        val targetTab = lastGeneratingAiTabId
            ?: tabs.find { it.id == activeTabId && it.url.contains("aistudio.google.com") }?.id
            ?: tabs.find { it.url.contains("aistudio.google.com") }?.id
        if (targetTab != null && targetTab != activeTabId) {
            switchToTab(targetTab)
        }
    }
    fun verifySmartNotePin(note: SmartNote, pin: String): Boolean {
        val ok = unifiedNotesStore.verifyPin(pin, note)
        if (ok && !unlockedSmartNoteIds.contains(note.id)) {
            unlockedSmartNoteIds.add(note.id)
        }
        return ok
    }

    fun saveSmartNote(
        title: String,
        content: String,
        existingId: String? = null,
        colorId: String = "yellow",
        folderId: String? = null,
        isPinned: Boolean? = null
    ) {
        val cleanContent = content.trim()
        val cleanTitle = title.trim().ifEmpty {
            cleanContent.lines().firstOrNull { it.isNotBlank() }?.take(32) ?: "Note"
        }
        if (cleanContent.isEmpty() && cleanTitle == "Note") return

        if (existingId != null && smartNotesSession.viewingNoteId == existingId) {
            smartNotesSession.viewingNoteSnapshot?.let { cur ->
                val resolvedPin = isPinned ?: cur.isPinned
                smartNotesSession.viewingNoteSnapshot = if (cur.type == "CHECKLIST") {
                    cur.copy(title = cleanTitle, colorId = colorId, folderId = folderId, isPinned = resolvedPin, updatedAt = System.currentTimeMillis())
                } else {
                    cur.copy(title = cleanTitle, content = cleanContent, colorId = colorId, folderId = folderId, isPinned = resolvedPin, updatedAt = System.currentTimeMillis())
                }
            }
        }

        coroutineScope.launch {
            val updated = withContext(Dispatchers.IO) {
                unifiedNotesStore.upsertNote(cleanTitle, cleanContent, existingId, colorId, folderId, isPinned)
            }
            smartNotes = updated
            if (existingId != null && smartNotesSession.viewingNoteId == existingId) {
                updated.find { it.id == existingId }?.let {
                    smartNotesSession.viewingNoteSnapshot = it
                }
            }
            bridge.showToast("Note saved to Omni Notes!")
        }
    }

    fun toggleSmartNotePin(id: String) {
        val current = smartNotes.find { it.id == id }
            ?: smartNotesSession.viewingNoteSnapshot?.takeIf { it.id == id }
        val nextPinned = !(current?.isPinned ?: false)

        if (smartNotesSession.viewingNoteId == id) {
            smartNotesSession.viewingNoteSnapshot?.let { cur ->
                smartNotesSession.viewingNoteSnapshot = cur.copy(
                    isPinned = nextPinned,
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
        if (smartNotesSession.editingNoteId == id) {
            smartNotesSession.editIsPinned = nextPinned
        }

        coroutineScope.launch {
            val updated = withContext(Dispatchers.IO) {
                unifiedNotesStore.togglePin(id)
            }
            smartNotes = updated
            if (smartNotesSession.viewingNoteId == id) {
                updated.find { it.id == id }?.let {
                    smartNotesSession.viewingNoteSnapshot = it
                }
            }
            bridge.vibrate(20L)
            bridge.showToast(if (nextPinned) "📌 Pinned note to top" else "Unpinned note")
        }
    }

    fun deleteSmartNote(id: String) {
        if (smartNotesSession.viewingNoteId == id) {
            smartNotesSession.viewingNoteId = null
            smartNotesSession.viewingNoteSnapshot = null
            smartNotesSession.noteViewScrollValue = 0
            smartNotesSession.noteViewScrollMax = 0
        }
        if (smartNotesSession.editingNoteId == id) {
            smartNotesSession.isEditing = false
            smartNotesSession.editingNoteId = null
        }
        coroutineScope.launch {
            val updated = withContext(Dispatchers.IO) {
                unifiedNotesStore.moveToTrash(id)
            }
            smartNotes = updated
            bridge.showToast("Moved to Omni Notes Trash")
        }
    }

    fun savePlaybook(title: String, description: String, content: String, existingId: String? = null) {
        val cleanTitle = title.trim().ifEmpty { "Playbook ${playbooks.size + 1}" }
        val updated = if (existingId != null && playbooks.any { it.id == existingId }) {
            playbooks.map {
                if (it.id == existingId) it.copy(title = cleanTitle, description = description.trim(), content = content, updatedAt = System.currentTimeMillis())
                else it
            }
        } else {
            listOf(com.omni.plugin.browser.models.StudioPlaybook(title = cleanTitle, description = description.trim(), content = content)) + playbooks
        }
        playbooks = updated
        vaultManager.savePlaybooks(updated)
        bridge.showToast("Saved '$cleanTitle'")
    }

    fun deletePlaybook(id: String) {
        val updated = playbooks.filter { it.id != id }
        playbooks = updated
        vaultManager.savePlaybooks(updated)
        bridge.showToast("Playbook deleted")
    }

    fun launchPlaybook(playbook: com.omni.plugin.browser.models.StudioPlaybook) {
        val cleanId = playbook.id.replace(Regex("[^a-zA-Z0-9_]"), "_")
        val targetPath = "ide/playbooks/$cleanId.html"
        bridge.saveFile(targetPath, playbook.content.toByteArray(Charsets.UTF_8))
        bridge.saveFile("playbooks/$cleanId.html", playbook.content.toByteArray(Charsets.UTF_8))

        showStudioLabDialog = false
        val targetUrl = "http://localhost:$localServerPort/playbooks/$cleanId.html"
        openShortcutOrAppUrl(targetUrl = targetUrl, targetProfileId = "default")
        bridge.showToast("🚀 Launched Playbook '${playbook.title}'")
        bridge.log("STUDIO_LAB", "Launched playbook [${playbook.id}] at $targetUrl on shared default profile")
    }

    fun injectTextToActivePage(text: String) {
        val wv = currentWebView ?: return
        val escapedText = org.json.JSONObject.quote(text)
        val script = """
            (function() {
                try {
                    var text = $escapedText;
                    var el = document.activeElement;
                    if (!el || el === document.body || (!['TEXTAREA', 'INPUT'].includes(el.tagName) && !el.isContentEditable)) {
                        el = document.querySelector('textarea, div[contenteditable="true"], input[type="text"]:not([readonly])');
                    }
                    if (!el) return false;

                    el.focus();
                    if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                        var range = document.createRange();
                        range.selectNodeContents(el);
                        range.collapse(false);
                        var sel = window.getSelection();
                        sel.removeAllRanges();
                        sel.addRange(range);

                        var currentContent = (el.innerText || el.textContent || '').trim();
                        var separator = currentContent.length > 0 ? '\n\n' : '';
                        var toInsert = separator + text;

                        var inserted = false;
                        try {
                            inserted = document.execCommand('insertText', false, toInsert);
                        } catch(_) {}

                        if (!inserted) {
                            var textNode = document.createTextNode(toInsert);
                            el.appendChild(textNode);
                            var newRange = document.createRange();
                            newRange.selectNodeContents(el);
                            newRange.collapse(false);
                            sel.removeAllRanges();
                            sel.addRange(newRange);
                        }
                        el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                        el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                    } else {
                        var currentVal = el.value || '';
                        var isSingleLine = el.tagName === 'INPUT';
                        var separator = '';
                        if (currentVal.length > 0) {
                            if (isSingleLine) {
                                separator = currentVal.endsWith(' ') ? '' : ' ';
                            } else {
                                separator = currentVal.endsWith('\n\n') ? '' : (currentVal.endsWith('\n') ? '\n' : '\n\n');
                            }
                        }
                        var newVal = currentVal + separator + text;
                        var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                        var descriptor = Object.getOwnPropertyDescriptor(proto, 'value');
                        if (descriptor && descriptor.set) {
                            descriptor.set.call(el, newVal);
                        } else {
                            el.value = newVal;
                        }
                        try {
                            el.selectionStart = el.selectionEnd = newVal.length;
                        } catch(_) {}
                        el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                        try {
                            el.dispatchEvent(new InputEvent('input', {
                                bubbles: true,
                                cancelable: true,
                                inputType: 'insertText',
                                data: separator + text
                            }));
                        } catch(_) {}
                        el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                        el.scrollTop = el.scrollHeight;
                    }
                    return true;
                } catch(e) {
                    return false;
                }
            })();
        """.trimIndent()

        wv.evaluateJavascript(script) { result ->
            if (result == "true") {
                bridge.showToast("⚡ Injected into page input!")
                showSmartNotesDialog = false
            } else {
                bridge.copyToClipboard(text)
                bridge.showToast("Copied to clipboard (No active input found)")
                showSmartNotesDialog = false
            }
        }
    }

    fun saveCurrentSystemPreset(title: String, body: String) {
        val cleanTitle = title.trim().ifEmpty { "Preset ${systemPresets.size + 1}" }
        val existing = systemPresets.find { it.title.equals(cleanTitle, ignoreCase = true) }
        val updated = if (existing != null) {
            systemPresets.map { if (it.id == existing.id) it.copy(body = body.trim(), updatedAt = System.currentTimeMillis()) else it }
        } else {
            systemPresets + SystemInstructionPreset(title = cleanTitle, body = body.trim())
        }
        systemPresets = updated
        vaultManager.saveSystemPresets(updated)
        bridge.showToast("💾 Saved preset '$cleanTitle'")
    }

    fun deleteSystemPreset(id: String) {
        val updated = systemPresets.filter { it.id != id }
        systemPresets = updated
        vaultManager.saveSystemPresets(updated)
        bridge.showToast("Deleted preset")
    }

    fun selectSystemPreset(preset: SystemInstructionPreset) {
        autoSystemPromptTitle = preset.title
        autoSystemPrompt = preset.body
    }

    fun attachFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        coroutineScope.launch(Dispatchers.IO) {
            val newItems = mutableListOf<AutomationAttachment>()
            for (uri in uris) {
                try {
                    var name = "attachment_${System.currentTimeMillis()}"
                    var size = 0L

                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (cursor.moveToFirst()) {
                            if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                            if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                        }
                    }

                    val (bytes, finalMime) = optimizeImageForAiStudio(context, uri)
                    if (bytes.isNotEmpty()) {
                        size = bytes.size.toLong()
                        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                        val safeName = if (finalMime == "image/jpeg" && !name.endsWith(".jpg", ignoreCase = true) && !name.endsWith(".jpeg", ignoreCase = true)) {
                            "${name.substringBeforeLast(".")}.jpg"
                        } else name
                        newItems.add(
                            AutomationAttachment(
                                name = safeName,
                                mimeType = finalMime,
                                sizeBytes = size,
                                base64Data = b64
                            )
                        )
                        bridge.log("ATTACH", "✅ Optimized attachment: $safeName ($size bytes, mime=$finalMime)")
                    }
                } catch (e: Exception) {
                    bridge.log("ATTACH_ERR", "Failed reading attachment: ${e.message}")
                }
            }
            if (newItems.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    autoAttachments = autoAttachments + newItems
                    bridge.showToast("Attached ${newItems.size} optimized file(s)")
                }
            }
        }
    }

    fun removeAttachment(id: String) {
        autoAttachments = autoAttachments.filter { it.id != id }
    }

    fun addPromptStep() {
        promptSteps = promptSteps + SequentialPromptStep(prompt = "")
    }

    fun updatePromptStep(id: String, prompt: String? = null, repeatCount: Int? = null, isInfinite: Boolean? = null) {
        promptSteps = promptSteps.map { step ->
            if (step.id == id) {
                step.copy(
                    prompt = prompt ?: step.prompt,
                    repeatCount = repeatCount ?: step.repeatCount,
                    isInfinite = isInfinite ?: step.isInfinite
                )
            } else step
        }
    }

    fun removePromptStep(id: String) {
        if (promptSteps.size > 1) {
            promptSteps = promptSteps.filter { it.id != id }
        }
    }

    fun startAutomation() {
        val validSteps = promptSteps.filter { it.prompt.trim().isNotEmpty() }
        if (validSteps.isEmpty() && autoUserPrompt.trim().isEmpty() && autoAttachments.isEmpty()) {
            bridge.showToast("Please provide at least one prompt or attachment to run.")
            return
        }

        val effectiveSteps = if (validSteps.isNotEmpty()) {
            promptSteps
        } else {
            listOf(SequentialPromptStep(prompt = autoUserPrompt))
        }

        showAutomationDialog = false
        showAutomationResultDialog = true
        isAutomating = true
        automationStatus = "Initializing Sequential Session..."
        automationThoughts = ""
        automationResult = ""
        automationError = null
        automationElapsedSec = 0
        automationImages = emptyList()

        automator.start(
            profileId = autoSelectedProfileId,
            steps = effectiveSteps,
            systemPromptTitle = autoSystemPromptTitle,
            systemPrompt = autoSystemPrompt,
            thinkingLevel = autoThinkingLevel,
            model = autoSelectedModel,
            fallbackEnabled = autoFallbackToLocalPreset,
            temporaryChat = autoTemporaryChat,
            attachments = autoAttachments,
            containerLayout = containerLayout,
            callback = this
        )
    }

    fun stopAutomation() {
        showAutomationResultDialog = false
        automator.stop(containerLayout)
        isAutomating = false
    }

    fun exportBackup() {
        try {
            val file = vaultManager.exportFullBackup()
            bridge.showToast("✅ Backup saved to Documents/OmniBackups/${file.name}")
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, Uri.parse("file://${file.absolutePath}"))
                putExtra(Intent.EXTRA_SUBJECT, "Omni Chrome Backup")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share Omni Chrome Backup").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            bridge.showToast("Backup failed: ${e.message}")
        }
    }

    fun restoreBackup(uri: Uri) {
        try {
            val result = vaultManager.restoreFromBackup(uri)
            result.profiles?.let { profiles = it }
            result.shortcuts?.let { shortcuts = it }
            result.solverApiKey?.let { solverApiKey = it }
            result.autoSolveEnabled?.let { autoSolveEnabled = it }
            result.systemPresets?.let { systemPresets = it }
            result.smartNotes?.let { smartNotes = it }
            result.playbooks?.let { playbooks = it }
            result.selectedProfileId?.let {
                selectedProfileId = it
                autoSelectedProfileId = it
            }
            result.forceDark?.let {
                forceDarkWebPages = it
                poolManager.updateForceDark(it)
            }
            result.localPort?.let {
                localServerPort = it
                poolManager.localPort = it
            }
            if (result.activeMenuItems != null || result.hiddenMenuItems != null) {
                activeMenuItems = result.activeMenuItems ?: emptyList()
                hiddenMenuItems = result.hiddenMenuItems ?: emptyList()
            }
            result.bottomBarItems?.let { if (it.isNotEmpty()) bottomBarItems = it }
            result.topBarItems?.let { topBarItems = it }
            result.topLeftItems?.let { topLeftItems = it }
            if (!result.tabs.isNullOrEmpty()) {
                tabs = result.tabs
                val targetId = if (!result.activeTabId.isNullOrEmpty() && result.tabs.any { it.id == result.activeTabId }) result.activeTabId else result.tabs.first().id
                activeTabId = targetId
                attachTabWebView(targetId)
            }
            bridge.showToast("✅ Restored successfully!")
        } catch (e: Exception) {
            bridge.showToast("Restore failed: ${e.message}")
        }
    }

    fun fetchFavicon(domain: String) {
        if (domain.isEmpty() || faviconCache.containsKey(domain)) return
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val clean = domain.removePrefix("www.")
                val faviconUrl = "https://www.google.com/s2/favicons?domain=$clean&sz=128"
                val conn = java.net.URL(faviconUrl).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { input ->
                        val bmp = BitmapFactory.decodeStream(input)
                        if (bmp != null) {
                            withContext(Dispatchers.Main) {
                                faviconCache[domain] = bmp
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun handleBackPressed(): Boolean {
        return when {
            customFullscreenView != null -> {
                exitCustomFullscreen()
                true
            }
            isBrowserImmersiveMode -> {
                toggleBrowserImmersiveMode()
                true
            }
            isSearchFocused -> {
                dismissSearch()
                true
            }
            showGroupNamingDialog -> { showGroupNamingDialog = false; true }
            isSelectionMode -> { clearSelectionMode(); true }
            showAutoPilotConfirmDialog -> { rejectAutoPilotAction(); true }
            showDownloadBanner -> { showDownloadBanner = false; true }
            showExportChatDialog -> { showExportChatDialog = false; true }
            showSmartNotesDialog -> { showSmartNotesDialog = false; true }
            showAutomationResultDialog -> { showAutomationResultDialog = false; true }
            showAutomationDialog -> { showAutomationDialog = false; true }
            showDownloadsDialog -> { showDownloadsDialog = false; true }
            showZoomBar -> { showZoomBar = false; true }
            editingShortcut != null -> { editingShortcut = null; true }
            isAddingShortcut -> { isAddingShortcut = false; true }
            editingProfile != null -> { editingProfile = null; true }
            showMenuCustomizerDialog -> { showMenuCustomizerDialog = false; true }
            showSettingsDialog -> { showSettingsDialog = false; true }
            isTabSwitcherOpen -> { isTabSwitcherOpen = false; true }
            isHomeOverlayOpen -> {
                isHomeOverlayOpen = false
                if (currentUrl != "about:blank") {
                    urlInputText = currentUrl
                    if (currentWebView == null) {
                        attachTabWebView(activeTabId)
                    }
                }
                true
            }
            currentUrl == "about:blank" -> false
            blockAiStudioBack && currentUrl.contains("aistudio.google.com") && (System.currentTimeMillis() - lastAiStudioBackPressTimestamp > 2000L) -> {
                lastAiStudioBackPressTimestamp = System.currentTimeMillis()
                bridge.showToast("🛡️ Tap back again to leave AI Studio")
                true
            }
            (tabs.find { it.id == activeTabId }?.let { isIdeTab(it) } == true) && (System.currentTimeMillis() - lastIdeBackPressTimestamp > 2000L) -> {
                lastIdeBackPressTimestamp = System.currentTimeMillis()
                bridge.showToast("🛡️ Tap back again to leave IDE")
                true
            }
            currentWebView?.canGoBack() == true -> { currentWebView?.goBack(); true }
            else -> { navigateTo("about:blank"); true }
        }
    }

    override fun onProgressChanged(tabId: String, progress: Int) {
        tabProgressMap[tabId] = progress
        if (activeTabId == tabId) {
            loadProgress = progress / 100f
            val targetTab = tabs.find { it.id == tabId }
            isLoading = progress in 1..99 && targetTab?.url != "about:blank"
        }
    }

    override fun onReceivedTitle(tabId: String, title: String) {
        if (activeTabId == tabId) pageTitle = title
        tabs = tabs.map { if (it.id == tabId) it.copy(title = title) else it }
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
    }

    override fun onUrlChanged(tabId: String, url: String, canGoBack: Boolean, canGoForward: Boolean) {
        val isBlocked = isOmniShieldBlocked(url, context)
        if (isBlocked) {
            bridge.showToast("🛡️ Focus Lock Active: Page blocked")
            bridge.log("OMNI_SHIELD", "🛑 Deflected in-page navigation to $url on tab [$tabId]")
            poolManager.pool[tabId]?.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
        }
        val safeUrl = if (isBlocked) "about:blank" else sanitizeSafeUrl(url, context)
        if (activeTabId == tabId) {
            this.canGoBack = canGoBack
            this.canGoForward = canGoForward
            currentUrl = safeUrl
            urlInputText = if (isBlocked) "" else safeUrl
            syncAutoPilotStateForCurrentTab(isExplicitUserToggle = false)
            refreshSiteCacheSize()
        }
        tabs = tabs.map { if (it.id == tabId) it.copy(url = safeUrl, title = if (isBlocked) "Blocked by Shield" else it.title) else it }
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        applyDomainZoom(poolManager.pool[tabId] ?: currentWebView, safeUrl)
    }

    override fun onPageStarted(tabId: String, url: String) {
        tabProgressMap[tabId] = 10
        if (activeTabId == tabId) {
            loadProgress = 0.1f
            isLoading = url != "about:blank"
        }
    }

    private fun getTodayDateString(): String = getAnalyticsTodayKey()

    fun recordDomainUploadPath(url: String, dataIntent: Intent?) {
        if (url.isEmpty() || url == "about:blank") return
        val domain = extractDomain(url)
        if (domain.isEmpty()) return

        val parentPath = dataIntent?.getStringExtra("extra_parent_path")
        val resolvedPath = if (!parentPath.isNullOrEmpty()) {
            parentPath
        } else {
            val singleUri = dataIntent?.data ?: dataIntent?.clipData?.getItemAt(0)?.uri
            val p = singleUri?.path
            if (p != null && (p.contains("/storage/") || p.contains("/sdcard/"))) {
                val abs = p.substring(p.indexOf("/storage/").coerceAtLeast(p.indexOf("/sdcard/")))
                java.io.File(abs).parent ?: abs
            } else null
        }

        if (!resolvedPath.isNullOrEmpty() && java.io.File(resolvedPath).exists()) {
            domainUploadPaths[domain] = resolvedPath
            vaultManager.saveDomainUploadPaths(domainUploadPaths)
            bridge.log("ORIGIN_PATH", "💾 Saved upload directory for $domain -> $resolvedPath")
        }
    }

    fun recordAiStudioTabOpened(profileId: String) {
        aiAnalytics = VaultManager.recordTabOpened(context, bridge, profileId)
    }

    override fun onAiPromptSent(profileId: String) {
        val newMap = VaultManager.recordPrompt(context, bridge, profileId, isHeadless = false)
        aiAnalytics = newMap
        val updated = newMap[profileId]
        bridge.log("AI_ANALYTICS", "Prompt recorded on profile '$profileId': today=${updated?.promptsSentToday ?: 0}, total=${updated?.totalPromptsLifetime ?: 0}")
    }

    override fun onAiQuotaHit(profileId: String, reason: String, quotaType: String) {
        val normType = if (quotaType.equals("IMAGE", ignoreCase = true)) "IMAGE" else "TEXT"
        val (recorded, newMap) = VaultManager.recordQuotaHit(context, bridge, profileId, reason, normType)
        aiAnalytics = newMap
        if (recorded) {
            val profName = profiles.find { it.id == profileId }?.name ?: profileId
            val label = if (normType == "IMAGE") "Image" else "Text"
            bridge.showToast("⚠️ AI Studio $label Quota reached on '$profName'! Rotate profiles.")
            bridge.log("AI_ANALYTICS_QUOTA", "$label quota exceeded flagged on profile '$profileId' ($profName): $reason")
        }
    }

    fun clearQuotaHit(profileId: String, quotaType: String? = null) {
        aiAnalytics = VaultManager.clearActiveQuotaFlag(context, bridge, profileId, quotaType)
        val profName = profiles.find { it.id == profileId }?.name ?: profileId
        val label = when (quotaType?.uppercase(Locale.US)) {
            "TEXT" -> "Text quota"
            "IMAGE" -> "Image quota"
            else -> "quota"
        }
        bridge.showToast("✅ Active $label flag cleared for '$profName' (history preserved)")
    }
    override fun onAiVerificationLock(profileId: String, reason: String) {
        val (newlyLocked, newMap) = VaultManager.recordVerificationLock(context, bridge, profileId, reason)
        aiAnalytics = newMap
        if (newlyLocked) {
            val profName = profiles.find { it.id == profileId }?.name ?: profileId
            bridge.showToast("🔒 '$profName' requires Google verification! Halted until approved.")
            bridge.log("AI_ANALYTICS_VERIFY", "Verification lock set on '$profileId' ($profName): $reason")
        }
    }

    fun clearVerificationLock(profileId: String) {
        aiAnalytics = VaultManager.clearVerificationLock(context, bridge, profileId)
        val profName = profiles.find { it.id == profileId }?.name ?: profileId
        bridge.showToast("✅ Approved & unlocked '$profName' for missions")
    }

    private var isBackgroundGeneratingActive by mutableStateOf(false)

    override fun onAiGenerationStateChanged(tabId: String, isGenerating: Boolean) {
        val wasGenerating = isAnyAiTabGenerating
        isAnyAiTabGenerating = isGenerating
        if (isGenerating) {
            lastGeneratingAiTabId = tabId
            isAiReadyNoticeVisible = false
        } else if (wasGenerating && showVocabDialog) {
            isAiReadyNoticeVisible = true
            bridge.vibrate(45L)
        }
        if (isBackgroundGeneratingActive != isGenerating) {
            isBackgroundGeneratingActive = isGenerating
            if (isGenerating) {
                bridge.acquireWakeLock("AiStudioGen")
                bridge.startForegroundTask("Google AI Studio", "Generating responses in background...")
                bridge.log("AUTOPILOT_PIPELINE", "⚡ AI Studio started generating in background. Foreground task & WakeLock engaged.")
            } else {
                bridge.stopForegroundTask()
                bridge.releaseWakeLock()
                bridge.log("AUTOPILOT_PIPELINE", "🏁 AI Studio generation finished in background. Foreground task released.")
            }
        }
    }

    override fun onFocusViolation(tabId: String) {
        val targetTab = tabs.find { it.id == tabId }
        val tabUrl = (targetTab?.url ?: currentUrl).lowercase(Locale.US)
        if (tabUrl.contains("aistudio.google.com") || tabUrl.contains("chatgpt.com") || tabUrl.contains("gemini.google.com") || tabUrl.contains("localhost") || tabUrl == "about:blank") {
            return
        }

        val isLocked = isFocusLockActive(context)
        if (isLocked) {
            bridge.log("FOCUS_SHIELD", "🛑 Focus Lock violation on tab [$tabId]. Terminating tab.")
            bridge.showToast("🛡️ Focus Lock: Explicit input blocked during focus lock.")
            closeTab(tabId, suppressUndo = true)
            if (currentUrl != "about:blank") {
                navigateTo("about:blank")
            }
        } else {
            bridge.log("OMNI_SHIELD", "🛑 In-page explicit input deflected on tab [$tabId].")
            bridge.showToast("🛡️ Omni Shield: Explicit text cleared.")
        }
    }

    override fun onPageFinished(tabId: String, url: String) {
        tabProgressMap[tabId] = 100
        if (activeTabId == tabId) {
            loadProgress = 1f
            isLoading = false
        }
        if (isErudaEnabled && url != "about:blank") {
            injectEruda()
        }
        applyDomainZoom(poolManager.pool[tabId] ?: currentWebView, url)
        if (activeTabId == tabId) refreshSiteCacheSize()
        if (url != "about:blank" && !url.startsWith("chrome://") && !url.contains("localhost:$localServerPort")) {
            val titleToRecord = pageTitle.ifEmpty { extractDomain(url) }
            val existing = history.find { it.url == url }
            val updatedHistory = if (existing != null) {
                listOf(existing.copy(title = titleToRecord, timestamp = System.currentTimeMillis(), visitCount = existing.visitCount + 1)) + history.filter { it.url != url }
            } else {
                listOf(HistoryItem(title = titleToRecord, url = url)) + history
            }.take(800)
            history = updatedHistory
            vaultManager.saveHistory(updatedHistory)
        }
        if (url != null && url.contains("aistudio.google.com")) {
            com.omni.plugin.browser.engine.LiveAutoPilotEngine.syncOnPageFinished(poolManager.pool[tabId] ?: currentWebView, url, isLiveAutoPilotEnabled)
        }
        if (url != null && url.contains("aistudio.google.com")) {
            syncVoiceStateToWebView(poolManager.pool[tabId] ?: currentWebView)
        }
        if (autoSolveEnabled && solverApiKey.isNotEmpty() && url != "about:blank") {
            solveCurrentCaptcha()
        }
    }

    fun checkAndDismissTemporaryTab(view: WebView) {
        val tabId = poolManager.pool.entries.find { it.value == view }?.key ?: activeTabId
        val isPopup = popupTabs.contains(tabId) || tabOpenerMap.containsKey(tabId)
        val currentWvUrl = view.url ?: ""
        val isBlank = currentWvUrl.isEmpty() || currentWvUrl == "about:blank" || currentUrl == "about:blank"
        val hasNoHistory = !view.canGoBack() && view.copyBackForwardList().size <= 1

        if (isPopup && (isBlank || hasNoHistory)) {
            bridge.log("POPUP_CLEANUP", "🧹 Auto-closing temporary blank download tab [$tabId] and recessing back to opener")
            coroutineScope.launch(Dispatchers.Main) {
                delay(200) // Brief yield to allow download dispatch to register
                closeTab(tabId, suppressUndo = true)
            }
        }
    }

    override fun onDownloadTriggered(view: WebView, url: String, userAgent: String, contentDisposition: String, mimeType: String) {
        downloadController.triggerFileDownload(view, url, userAgent, contentDisposition, mimeType) { dlId ->
            trackedDownloadIds.add(dlId)
        }
        checkAndDismissTemporaryTab(view)
    }

    override fun onBlobReceived(base64Data: String, mime: String, filename: String) {
        if (base64Data == "ERROR") {
            bridge.showToast("Blob extract failed: $filename")
            bridge.log("DOWNLOAD_ERR", "Blob extraction error: $filename")
        } else {
            val savedFile = downloadController.saveBase64ToDownloads(base64Data, mime, filename)
            refreshCompletedDownloads()
            if (savedFile != null && savedFile.exists()) {
                notifyDownloadCompleted(savedFile)
            }
        }
        currentWebView?.let { checkAndDismissTemporaryTab(it) }
    }

    override fun onNewTabRequested(url: String, sourceTabId: String?) {
        val parentTab = sourceTabId?.let { sId -> tabs.find { it.id == sId } } ?: tabs.find { it.id == activeTabId }
        val parentIdx = tabs.indexOfFirst { it.id == (parentTab?.id ?: activeTabId) }
        val inheritedProfileId = parentTab?.profileId ?: selectedProfileId
        val insertAt = if (parentIdx >= 0) parentIdx + 1 else tabs.size

        createNewTab(targetUrl = url, targetProfileId = inheritedProfileId, insertAtIndex = insertAt)
    }

    override fun onCreateWindowRequested(sourceTabId: String): WebView? {
        val parentTab = tabs.find { it.id == sourceTabId } ?: tabs.find { it.id == activeTabId }
        val parentIdx = tabs.indexOfFirst { it.id == (parentTab?.id ?: activeTabId) }
        val inheritedProfileId = parentTab?.profileId ?: selectedProfileId
        val insertAt = if (parentIdx >= 0) parentIdx + 1 else tabs.size
        val resolvedParentId = parentTab?.id ?: sourceTabId

        isHomeOverlayOpen = false
        activeCreatingPopupParentId = resolvedParentId
        try {
            createNewTab(targetUrl = "about:blank", targetProfileId = inheritedProfileId, insertAtIndex = insertAt)
        } finally {
            activeCreatingPopupParentId = null
        }
        val newId = activeTabId

        tabOpenerMap[newId] = resolvedParentId
        popupTabs.add(newId)

        // Watchdog: Only clean up truly dead blank popups after 12s (never interrupt active OAuth redirects)
        coroutineScope.launch {
            delay(12000)
            val wv = poolManager.pool[newId]
            val wvUrl = wv?.url ?: ""
            val prog = tabProgressMap[newId] ?: 0
            if (popupTabs.contains(newId) && (wvUrl.isEmpty() || wvUrl == "about:blank") && wv?.canGoBack() == false && prog <= 10) {
                bridge.log("POPUP_CLEANUP", "🧹 Watchdog auto-dismissing orphaned blank popup tab [$newId]")
                closeTab(newId, suppressUndo = true)
            }
        }

        return currentWebView
    }

    override fun onCloseTabRequested(tabId: String) {
        closeTab(tabId)
    }

    override fun onExternalUri(url: String, view: WebView?): Boolean {
        val handled = handleExternalUri(context, url, view, bridge)
        if (handled && view != null) {
            checkAndDismissTemporaryTab(view)
        }
        return handled
    }

    override fun onOpenFileChooser(filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: WebChromeClient.FileChooserParams?) {
        activeFileChooserCallback?.onReceiveValue(null)
        activeFileChooserCallback = filePathCallback

        val launcher = fileChooserLauncherBlock
        if (launcher != null) {
            val allowMultiple = fileChooserParams?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
            val isNexusInstalled = try {
                context.packageManager.getLaunchIntentForPackage("com.conduit.nexus") != null
            } catch (_: Exception) { false }

            if (filePickerProvider == "NEXUS" && isNexusInstalled) {
                bridge.log("FILE_CHOOSER", "🚀 Routing file upload directly to Conduit Nexus (multiple=$allowMultiple)")
                try {
                    val domain = extractDomain(currentUrl)
                    val rememberedPath = domainUploadPaths[domain]?.takeIf { java.io.File(it).exists() }
                    val rawAccepts = fileChooserParams?.acceptTypes
                        ?.flatMap { it.split(",") }
                        ?.map { it.trim() }
                        ?.filter { it.isNotBlank() }
                        .orEmpty()
                    val normalizedMimes = rawAccepts.mapNotNull { token ->
                        when {
                            token.contains("/") -> token
                            token.startsWith(".") -> android.webkit.MimeTypeMap.getSingleton()
                                .getMimeTypeFromExtension(token.removePrefix(".").lowercase(Locale.US))
                            else -> null
                        }
                    }.distinct()
                    val primaryMime = if (normalizedMimes.size == 1) normalizedMimes.first() else "*/*"

                    fun buildNexusPickerIntent(actionName: String): Intent {
                        return Intent(actionName).apply {
                            setPackage("com.conduit.nexus")
                            if (actionName == Intent.ACTION_GET_CONTENT) {
                                addCategory(Intent.CATEGORY_OPENABLE)
                            }
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                            putExtra("extra_picker_mode", true)
                            if (!rememberedPath.isNullOrEmpty()) {
                                putExtra("extra_initial_path", rememberedPath)
                            }
                            type = primaryMime
                            if (normalizedMimes.size > 1) {
                                putExtra(Intent.EXTRA_MIME_TYPES, normalizedMimes.toTypedArray())
                            }
                        }
                    }

                    val pm = context.packageManager
                    val customIntent = buildNexusPickerIntent("com.conduit.nexus.action.PICK_FILE")
                    val resolvedIntent = if (customIntent.resolveActivity(pm) != null) {
                        customIntent
                    } else {
                        bridge.log("FILE_CHOOSER", "⚠️ PICK_FILE unresolved on installed Nexus; using scoped ACTION_GET_CONTENT bridge")
                        buildNexusPickerIntent(Intent.ACTION_GET_CONTENT)
                    }

                    if (!rememberedPath.isNullOrEmpty()) {
                        bridge.log("FILE_CHOOSER", "📍 Landing Nexus in remembered path for $domain: $rememberedPath")
                    }
                    launcher(resolvedIntent)
                    return
                } catch (e: Exception) {
                    bridge.log("FILE_CHOOSER_WARN", "Nexus launch attempt failed: ${e.message}. Falling back.")
                }
            }

            if (fileChooserParams != null) {
                try {
                    val intent = fileChooserParams.createIntent()
                    bridge.log("FILE_CHOOSER", "Dispatching WebChromeClient system picker intent")
                    launcher(intent)
                    return
                } catch (e: Exception) {
                    bridge.log("FILE_CHOOSER_WARN", "createIntent failed: ${e.message}. Falling back to ACTION_GET_CONTENT")
                    try {
                        val fallbackIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                        }
                        launcher(Intent.createChooser(fallbackIntent, "Select File"))
                        return
                    } catch (err: Exception) {
                        bridge.log("FILE_CHOOSER_ERR", "File chooser invocation failed: ${err.message}")
                        activeFileChooserCallback?.onReceiveValue(null)
                        activeFileChooserCallback = null
                    }
                }
            }
        } else if (filePathCallback != null) {
            bridge.pickFiles("*/*", false) { uris ->
                filePathCallback.onReceiveValue(uris.toTypedArray())
                activeFileChooserCallback = null
            }
        }
    }

    override fun onRenderProcessKilled(tabId: String) {
        bridge.log("RENDER_WATCHDOG", "🛡️ Tab [$tabId] died alone in its sandbox. Poison URL suppressed.")
        if (customFullscreenTabId == tabId) {
            onHideCustomView(tabId)
        }
        tabProgressMap.remove(tabId)
        poolManager.pool.remove(tabId)
        tabs = tabs.map { if (it.id == tabId) it.copy(url = "about:blank", title = "Tab Recovered") else it }
        vaultManager.saveSession(tabs, activeTabId, selectedProfileId)
        if (activeTabId == tabId) {
            isLoading = false
            loadProgress = 0f
            currentUrl = "about:blank"
            urlInputText = ""
            pageTitle = "New Tab"
            isHomeOverlayOpen = true
            containerLayout?.removeAllViews()
            bridge.showToast("🛡️ Tab memory exceeded limit. Contained safely.")
        }
    }

    override fun onMediaStateChanged(tabId: String, title: String, artist: String, isPlaying: Boolean) {
        if (!isBackgroundAudioEnabled) {
            bridge.log("BACKGROUND_AUDIO", "Media change ignored (Background audio toggle is OFF)")
            return
        }
        bridge.log("BACKGROUND_AUDIO", "onMediaStateChanged -> tabId: $tabId | title: '$title' | isPlaying: $isPlaying")
        currentMediaTitle = title
        currentMediaArtist = artist
        isMediaPlaying = isPlaying
        if (isPlaying) {
            activeMediaTabId = tabId
            bridge.startMediaPlayback(title, artist, true) { shouldPlay: Boolean ->
                bridge.log("BACKGROUND_AUDIO", "Notification IPC action received -> shouldPlay: $shouldPlay for tabId: $tabId")
                poolManager.pool[tabId]?.evaluateJavascript("window.__omniTogglePlay($shouldPlay);", null)
            }
        } else {
            if (activeMediaTabId == tabId) {
                bridge.updateMediaPlayback(title, artist, false)
            }
        }
    }

    // --- AutomationCallback Impl ---
    override fun onStatus(msg: String) { automationStatus = msg }
    override fun onProgress(thoughts: String, output: String) {
        automationThoughts = thoughts
        automationResult = output
        automationStatus = "Streaming response..."
    }
    override fun onComplete(thoughts: String, output: String) {
        automationThoughts = thoughts
        automationResult = output
        automationStatus = "Completed"
        isAutomating = false
    }
    override fun onImagesCaptured(images: List<CapturedAiImage>) {
        if (images.isNotEmpty()) {
            automationImages = automationImages + images
            refreshCompletedDownloads()
            images.lastOrNull()?.savedPath?.let { path ->
                val f = File(path)
                if (f.exists()) notifyDownloadCompleted(f)
            }
        }
    }
    override fun onError(err: String) {
        automationError = err
        automationStatus = "Failed"
        isAutomating = false
    }

    // --- Gemini Live Read Aloud Controls ---
    fun syncVoiceStateToWebView(wv: WebView?) {
        if (wv == null) return
        val escapedState = org.json.JSONObject.quote(voicePlaybackState)
        val escapedTurn = if (voiceActiveTurnId != null) org.json.JSONObject.quote(voiceActiveTurnId) else "null"
        wv.evaluateJavascript(
            "window.__omniReadAloudEnabled = $readAloudEnabled; window.__omniAutoReadAloud = $autoReadAloud; if (window.__omniVoiceSyncButtons) window.__omniVoiceSyncButtons(); if (window.__omniUpdateVoiceUi) window.__omniUpdateVoiceUi($escapedState, $escapedTurn);",
            null
        )
    }

    fun syncVoiceStateToActiveWebView() {
        poolManager.pool.values.forEach { wv ->
            val u = wv.url ?: ""
            if (u.contains("aistudio.google.com")) {
                syncVoiceStateToWebView(wv)
            }
        }
    }

    fun triggerReadLastBubble() {
        val wv = currentWebView ?: return
        if (voicePlaybackState != "IDLE") {
            stopVoiceReadAloud()
            return
        }
        if (geminiApiKey.isBlank()) {
            bridge.showToast("⚠️ Paste your Gemini API Key in General Settings first")
            showSettingsDialog = true
            return
        }
        wv.evaluateJavascript("window.__omniReadLastBubble ? window.__omniReadLastBubble() : false;") { result ->
            if (result != "true") {
                bridge.showToast("No generated response found on page yet")
            }
        }
    }

    fun stopVoiceReadAloud() {
        voiceEngine.stop()
    }
    fun jumpAiStudioBubble(direction: String, teleport: Boolean) {
        val wv = currentWebView ?: return
        if (!currentUrl.contains("aistudio.google.com")) return
        bridge.vibrate(if (teleport) 40L else 18L)
        wv.evaluateJavascript(buildAiStudioJumpNavScript(direction, teleport), null)
    }
    fun saveAiNavArrowPosition(x: Float, y: Float) {
        aiNavArrowOffsetX = x
        aiNavArrowOffsetY = y
        vaultManager.saveSolverConfig(
            apiKey = solverApiKey,
            autoSolve = autoSolveEnabled,
            forceDark = forceDarkWebPages,
            localPort = localServerPort,
            erudaEnabled = isErudaEnabled,
            desktopMode = isDesktopMode,
            backgroundAudio = isBackgroundAudioEnabled,
            dataSaverMode = dataSaverMode,
            filePickerProvider = filePickerProvider,
            blockAiStudioBack = blockAiStudioBack,
            activeMenuItems = activeMenuItems,
            hiddenMenuItems = hiddenMenuItems,
            geminiApiKey = geminiApiKey,
            autoReadAloud = autoReadAloud,
            geminiVoiceName = geminiVoiceName,
            readAloudEnabled = readAloudEnabled,
            showReadAloudPill = showReadAloudPill,
            groqApiKey = groqApiKey,
            showAiNavArrows = showAiNavArrows,
            aiNavArrowOffsetX = x,
            aiNavArrowOffsetY = y
        )
    }
    private var isOpeningTabSwitcher = false

    fun openTabSwitcher(focusManager: androidx.compose.ui.focus.FocusManager? = null) {
        if (isTabSwitcherOpen || isOpeningTabSwitcher) return
        if (isSearchFocused) {
            dismissSearch()
        }
        focusManager?.clearFocus()

        val activeWv = currentWebView
        val capturedTabId = activeTabId
        val shouldPixelCopy = activeWv != null &&
            !isCurrentTabHibernated &&
            !isHomeOverlayOpen &&
            currentUrl != "about:blank" &&
            activeWv.visibility == android.view.View.VISIBLE &&
            activeWv.width > 0 &&
            activeWv.height > 0

        fun finishOpen(capturedThumb: Bitmap?) {
            isOpeningTabSwitcher = false
            val bundle = Bundle()
            activeWv?.saveState(bundle)
            tabs = tabs.map {
                if (it.id == capturedTabId) {
                    it.copy(
                        stateBundle = bundle,
                        thumbnail = capturedThumb ?: it.thumbnail
                    )
                } else it
            }
            android.webkit.CookieManager.getInstance().flush()
            containerLayout?.visibility = android.view.View.INVISIBLE
            isTabSwitcherOpen = true
        }

        if (shouldPixelCopy && activeWv != null) {
            isOpeningTabSwitcher = true
            activeWv.captureThumbnailAsync { thumb ->
                finishOpen(thumb)
            }
        } else {
            finishOpen(activeWv?.captureThumbnail())
        }
    }

    fun reloadCurrentPage() {
        if (currentUrl != "about:blank") {
            isHomeOverlayOpen = false
            val wv = currentWebView
            if (wv == null || isCurrentTabHibernated || poolManager.pool[activeTabId] == null) {
                attachTabWebView(activeTabId)
            } else {
                val wvUrl = wv.url
                val hasHistory = try { wv.copyBackForwardList().size > 0 } catch (_: Exception) { false }
                if (wvUrl == null || wvUrl == "about:blank" || wvUrl.isEmpty() || !hasHistory) {
                    wv.loadUrl(currentUrl)
                } else {
                    wv.reload()
                }
            }
        }
    }
    fun stopLoadingCurrentPage() {
        currentWebView?.stopLoading()
        isLoading = false
        loadProgress = 0f
        tabProgressMap[activeTabId] = 0
    }

    override fun onVoiceReadRequested(tabId: String, text: String, turnId: String, isAuto: Boolean) {
        if (!readAloudEnabled) return
        if (isAuto && !autoReadAloud) return
        if (geminiApiKey.isBlank()) {
            if (!isAuto) {
                bridge.showToast("⚠️ Set your Gemini API Key in General Settings first")
                showSettingsDialog = true
            }
            return
        }
        voiceEngine.speak(
            rawText = text,
            apiKey = geminiApiKey,
            voiceName = geminiVoiceName,
            turnId = turnId
        )
    }

    override fun onVoiceStopRequested() {
        stopVoiceReadAloud()
    }
    private val webAgentTabIds = mutableMapOf<String, String>()

    override fun onOpenTabWithProfileRequested(url: String, profileId: String?) {
        val targetProf = profileId?.takeIf { pId -> profiles.any { it.id == pId } } ?: selectedProfileId
        val existingTab = tabs.firstOrNull { it.url == url && it.profileId == targetProf }
        if (existingTab != null) {
            switchToTab(existingTab.id)
            return
        }
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        val insertAt = if (currentIdx >= 0) currentIdx + 1 else tabs.size
        isHomeOverlayOpen = false
        isTabSwitcherOpen = false
        createNewTab(targetUrl = url, targetProfileId = targetProf, insertAtIndex = insertAt)
    }

    override fun onOpenOrReuseAgentTab(sessionId: String, url: String, profileId: String?) {
        val targetProf = profileId?.takeIf { pId -> profiles.any { it.id == pId } } ?: selectedProfileId
        val mappedId = webAgentTabIds[sessionId]
        val existingBySession = mappedId?.let { mId -> tabs.firstOrNull { it.id == mId && it.profileId == targetProf } }
        val existingTab = existingBySession ?: tabs.firstOrNull { it.url == url && it.profileId == targetProf }
        if (existingTab != null) {
            webAgentTabIds[sessionId] = existingTab.id
            switchToTab(existingTab.id)
            if (url.isNotBlank() && url != "about:blank" && existingTab.url != url) {
                navigateTo(url)
            }
            return
        }
        val currentIdx = tabs.indexOfFirst { it.id == activeTabId }
        val insertAt = if (currentIdx >= 0) currentIdx + 1 else tabs.size
        isHomeOverlayOpen = false
        isTabSwitcherOpen = false
        createNewTab(targetUrl = url, targetProfileId = targetProf, insertAtIndex = insertAt)
        webAgentTabIds[sessionId] = activeTabId
    }
    fun toggleBrowserImmersiveMode() {
        isBrowserImmersiveMode = !isBrowserImmersiveMode
        bridge.setImmersiveMode(isBrowserImmersiveMode || customFullscreenView != null)
        bridge.vibrate(25L)
        bridge.showToast(if (isBrowserImmersiveMode) "⛶ Immersive Mode ON" else "Immersive Mode OFF")
    }

    override fun onShowCustomView(tabId: String, view: android.view.View, callback: WebChromeClient.CustomViewCallback) {
        if (customFullscreenView != null) {
            try { customFullscreenCallback?.onCustomViewHidden() } catch (_: Exception) {}
        }
        customFullscreenView = view
        customFullscreenTabId = tabId
        customFullscreenCallback = callback
        bridge.setImmersiveMode(true)
        bridge.log("FULLSCREEN", "⛶ Entered HTML5 fullscreen on tab [$tabId]")

        if (!hasExplicitOrientationLock) {
            val wv = poolManager.pool[tabId] ?: currentWebView
            if (wv != null) {
                wv.evaluateJavascript("window.__omniDetectFullscreenOrientation ? window.__omniDetectFullscreenOrientation() : 'AUTO'") { res ->
                    if (customFullscreenView == null || hasExplicitOrientationLock) return@evaluateJavascript
                    val mode = res?.replace("\"", "")?.trim() ?: "AUTO"
                    when (mode) {
                        "LANDSCAPE" -> {
                            isFullscreenLandscape = true
                            bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                        }
                        "PORTRAIT" -> {
                            isFullscreenLandscape = false
                            bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
                        }
                        else -> {
                            isFullscreenLandscape = false
                        }
                    }
                }
            }
        }
    }

    override fun onHideCustomView(tabId: String) {
        if (customFullscreenView == null) return
        val cb = customFullscreenCallback
        customFullscreenView = null
        customFullscreenTabId = null
        customFullscreenCallback = null
        hasExplicitOrientationLock = false
        isFullscreenLandscape = false
        try { cb?.onCustomViewHidden() } catch (_: Exception) {}
        bridge.setImmersiveMode(isBrowserImmersiveMode)
        bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        bridge.log("FULLSCREEN", "Exited HTML5 fullscreen on tab [$tabId]")
    }

    fun exitCustomFullscreen() {
        val tabId = customFullscreenTabId ?: activeTabId
        val wv = poolManager.pool[tabId] ?: currentWebView
        wv?.evaluateJavascript("try { if (document.fullscreenElement) document.exitFullscreen(); else if (document.webkitFullscreenElement) document.webkitExitFullscreen(); } catch(_) {}", null)
        onHideCustomView(tabId)
    }

    fun toggleFullscreenRotation() {
        val nextLandscape = !isFullscreenLandscape
        isFullscreenLandscape = nextLandscape
        hasExplicitOrientationLock = true
        bridge.setScreenOrientation(
            if (nextLandscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        )
        bridge.vibrate(25L)
    }

    override fun onOrientationLockRequested(tabId: String, orientation: String) {
        val norm = orientation.trim().lowercase(Locale.US)
        bridge.log("ORIENTATION", "Site requested orientation lock [$norm] on tab [$tabId]")
        when {
            norm == "landscape-primary" -> {
                hasExplicitOrientationLock = true
                isFullscreenLandscape = true
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            }
            norm == "landscape-secondary" -> {
                hasExplicitOrientationLock = true
                isFullscreenLandscape = true
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)
            }
            norm.startsWith("landscape") -> {
                hasExplicitOrientationLock = true
                isFullscreenLandscape = true
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            }
            norm == "portrait-primary" -> {
                hasExplicitOrientationLock = true
                isFullscreenLandscape = false
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            }
            norm == "portrait-secondary" -> {
                hasExplicitOrientationLock = true
                isFullscreenLandscape = false
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT)
            }
            norm.startsWith("portrait") -> {
                hasExplicitOrientationLock = true
                isFullscreenLandscape = false
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
            }
            else -> {
                hasExplicitOrientationLock = false
                isFullscreenLandscape = false
                bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            }
        }
    }

    override fun onOrientationUnlockRequested(tabId: String) {
        bridge.log("ORIENTATION", "Site unlocked orientation on tab [$tabId]")
        hasExplicitOrientationLock = false
        isFullscreenLandscape = false
        bridge.setScreenOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }
    override fun onPlaybookPipelineStateChanged(tabId: String, active: Boolean) {
        if (active) {
            if (!activePlaybookTabIds.contains(tabId)) {
                activePlaybookTabIds.add(tabId)
            }
            poolManager.pool[tabId]?.let { wv ->
                wv.onResume()
                wv.resumeTimers()
            }
        } else {
            activePlaybookTabIds.remove(tabId)
            com.omni.plugin.browser.engine.AiStudioAutomator.purgeOrphanedAndGhostWebViews(bridge, reason = "pipeline_stopped")
            syncHeadlessWebViewAnchors()
            if (activePlaybookTabIds.isEmpty() && isBackgroundOverlayHosting &&
                com.omni.plugin.browser.engine.AiStudioAutomator.liveHeadlessWebViews.isEmpty() &&
                com.omni.plugin.browser.engine.GeneralBrowserAgent.liveWebViews.isEmpty()) {
                exitBackgroundExecutionMode()
            }
        }
    }

    fun syncHeadlessWebViewAnchors() {
        com.omni.plugin.browser.engine.AiStudioAutomator.purgeOrphanedAndGhostWebViews(bridge, reason = "anchor_sync")
        val headlessList = (com.omni.plugin.browser.engine.AiStudioAutomator.liveHeadlessWebViews.toList() +
            com.omni.plugin.browser.engine.GeneralBrowserAgent.liveWebViews.toList()).distinct()
            .filter { (it.parent as? android.view.View)?.tag != "omni_solver_wv_host" }

        if (isBackgroundOverlayHosting) {
            val hostBox = backgroundHostOverlayView
            if (hostBox != null) {
                headlessList.forEach { wv ->
                    if (wv.parent !== hostBox) {
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        hostBox.addView(
                            wv,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                    wv.visibility = android.view.View.VISIBLE
                    wv.onResume()
                    wv.resumeTimers()
                }
                if (hostBox.childCount == 0 && headlessList.isEmpty()) {
                    bridge.dismissOverlay("omni_bg_webview_anchor")
                    backgroundHostOverlayView = null
                    isBackgroundOverlayHosting = false
                }
            }
        } else {
            val fgBox = foregroundHeadlessContainer
            if (fgBox != null) {
                for (i in fgBox.childCount - 1 downTo 0) {
                    val child = fgBox.getChildAt(i)
                    if (child is WebView && !headlessList.contains(child)) {
                        fgBox.removeViewAt(i)
                    }
                }
                headlessList.forEach { wv ->
                    if (wv.parent !== fgBox) {
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        fgBox.addView(
                            wv,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                    wv.visibility = android.view.View.VISIBLE
                    wv.onResume()
                    wv.resumeTimers()
                }
            }
        }
    }

    private fun isLiveAiTab(tab: BrowserTab): Boolean {
        return tab.url.contains("aistudio.google.com") ||
            tab.url.contains("chatgpt.com") ||
            tab.url.contains("gemini.google.com")
    }
    private val saveAiScrollAnchorScript = """
        (function() {
            try {
                var sels = ['ms-autoscroll-container', '.chat-view-container', '.chat-history', 'ms-chat-session'];
                var scroller = null;
                for (var i = 0; i < sels.length; i++) {
                    var el = document.querySelector(sels[i]);
                    if (el && el.scrollHeight > el.clientHeight + 20) { scroller = el; break; }
                }
                if (!scroller) scroller = document.scrollingElement || document.documentElement;
                if (!scroller) return;

                var isDoc = (scroller === document.documentElement || scroller === document.body || scroller === document.scrollingElement);
                var viewTop = isDoc ? 0 : scroller.getBoundingClientRect().top;
                var clientH = isDoc ? window.innerHeight : scroller.clientHeight;
                var atBottom = (scroller.scrollHeight - scroller.scrollTop - clientH) < 36;

                var turns = Array.from(document.querySelectorAll('ms-chat-turn, .chat-turn-container'));
                turns = turns.filter(function(t, idx) {
                    return turns.indexOf(t) === idx && !turns.some(function(o) { return o !== t && o.contains(t); });
                });

                var anchorIdx = -1;
                var anchorOffset = 0;
                for (var j = 0; j < turns.length; j++) {
                    var r = turns[j].getBoundingClientRect();
                    if (r.height > 0 && r.bottom > viewTop + 12) {
                        anchorIdx = j;
                        anchorOffset = r.top - viewTop;
                        break;
                    }
                }

                window.__omniSavedScrollAnchor = {
                    scrollTop: scroller.scrollTop,
                    scrollHeight: scroller.scrollHeight,
                    atBottom: atBottom,
                    anchorIdx: anchorIdx,
                    anchorOffset: anchorOffset,
                    savedAt: Date.now()
                };
            } catch(_) {}
        })();
    """.trimIndent()

    private val restoreAiScrollAnchorScript = """
        (function() {
            try {
                var anchor = window.__omniSavedScrollAnchor;
                if (!anchor || (Date.now() - anchor.savedAt) > 1800000) return;

                var sels = ['ms-autoscroll-container', '.chat-view-container', '.chat-history', 'ms-chat-session'];
                var scroller = null;
                for (var i = 0; i < sels.length; i++) {
                    var el = document.querySelector(sels[i]);
                    if (el && el.scrollHeight > el.clientHeight + 20) { scroller = el; break; }
                }
                if (!scroller) scroller = document.scrollingElement || document.documentElement;
                if (!scroller || anchor.atBottom) return;

                var userInteracted = false;
                var cancelFn = function() { userInteracted = true; };
                scroller.addEventListener('touchstart', cancelFn, { once: true, passive: true });
                scroller.addEventListener('wheel', cancelFn, { once: true, passive: true });

                function applyRestore() {
                    if (userInteracted) return;
                    var isDoc = (scroller === document.documentElement || scroller === document.body || scroller === document.scrollingElement);
                    var viewTop = isDoc ? 0 : scroller.getBoundingClientRect().top;

                    if (anchor.anchorIdx >= 0) {
                        var turns = Array.from(document.querySelectorAll('ms-chat-turn, .chat-turn-container'));
                        turns = turns.filter(function(t, idx) {
                            return turns.indexOf(t) === idx && !turns.some(function(o) { return o !== t && o.contains(t); });
                        });
                        var targetTurn = turns[anchor.anchorIdx];
                        if (targetTurn) {
                            var curOffset = targetTurn.getBoundingClientRect().top - viewTop;
                            var diff = curOffset - anchor.anchorOffset;
                            if (Math.abs(diff) > 16) {
                                scroller.scrollTop = Math.max(0, scroller.scrollTop + diff);
                            }
                            return;
                        }
                    }
                    if (Math.abs(scroller.scrollTop - anchor.scrollTop) > 20) {
                        scroller.scrollTop = anchor.scrollTop;
                    }
                }

                applyRestore();
                setTimeout(applyRestore, 120);
                setTimeout(applyRestore, 350);
            } catch(_) {}
        })();
    """.trimIndent()

    fun enterBackgroundExecutionMode() {
        poolManager.pool[activeTabId]?.let { activeWv ->
            if ((activeWv.url ?: "").contains("aistudio.google.com")) {
                activeWv.evaluateJavascript(saveAiScrollAnchorScript, null)
            }
        }

        com.omni.plugin.browser.engine.AiStudioAutomator.purgeOrphanedAndGhostWebViews(bridge, reason = "on_stop")
        val headlessList = (com.omni.plugin.browser.engine.AiStudioAutomator.liveHeadlessWebViews.toList() +
            com.omni.plugin.browser.engine.GeneralBrowserAgent.liveWebViews.toList()).distinct()
            .filter { (it.parent as? android.view.View)?.tag != "omni_solver_wv_host" }</find>
        val playbookWvs = activePlaybookTabIds.mapNotNull { poolManager.pool[it] }
        val shouldKeepAiAliveInBg = isAnyAiTabGenerating || isBackgroundGeneratingActive
        val aiTabWvs = if (shouldKeepAiAliveInBg) {
            tabs.filter { isLiveAiTab(it) }.mapNotNull { poolManager.pool[it.id] }
        } else {
            emptyList()
        }
        val liveTabWvs = (playbookWvs + aiTabWvs).distinct()
        if (liveTabWvs.isEmpty() && headlessList.isEmpty()) return

        liveTabWvs.forEach { wv ->
            wv.onResume()
            wv.resumeTimers()
            if ((wv.url ?: "").contains("aistudio.google.com")) {
                wv.evaluateJavascript(AI_STUDIO_HEADLESS_TURBO_SCRIPT, null)
            }
        }
        headlessList.forEach { wv ->
            wv.onResume()
            wv.resumeTimers()
        }

        if (!bridge.canDrawOverlays() || isBackgroundOverlayHosting) return

        try {
            val hostBox = object : FrameLayout(context.applicationContext) {
                override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean = false
                override fun onInterceptTouchEvent(ev: android.view.MotionEvent?): Boolean = true
            }.apply {
                alpha = 0.0f
                isClickable = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }

            liveTabWvs.forEach { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                hostBox.addView(
                    wv,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                wv.visibility = android.view.View.VISIBLE
                wv.onResume()
                wv.resumeTimers()
            }

            headlessList.forEach { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                hostBox.addView(
                    wv,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                wv.visibility = android.view.View.VISIBLE
                wv.onResume()
                wv.resumeTimers()
            }

            val hostW = (containerLayout?.width ?: 0).takeIf { it > 0 }
                ?: context.resources.displayMetrics.widthPixels.coerceAtLeast(480)
            val hostH = (containerLayout?.height ?: 0).takeIf { it > 0 }
                ?: context.resources.displayMetrics.heightPixels.coerceAtLeast(800)

            val mounted = bridge.showOverlay(
                tag = "omni_bg_webview_anchor",
                view = hostBox,
                width = hostW,
                height = hostH,
                gravity = android.view.Gravity.TOP or android.view.Gravity.START,
                x = 0,
                y = 0,
                focusable = false,
                touchable = false
            )
            if (mounted) {
                backgroundHostOverlayView = hostBox
                isBackgroundOverlayHosting = true
                bridge.log("BG_WEBVIEW_HOST", "🛡️ Mounted ${playbookWvs.size} playbook + ${aiTabWvs.size} AI + ${headlessList.size} headless WebView(s) into ${hostW}x${hostH} overlay anchor on ON_STOP")
            }
        } catch (e: Exception) {
            bridge.log("BG_WEBVIEW_ERR", "Failed mounting background WebView host: ${e.message}")
        }
    }

    fun exitBackgroundExecutionMode() {
        if (!isBackgroundOverlayHosting) {
            tabs.filter { isLiveAiTab(it) || it.id in activePlaybookTabIds }.forEach { t ->
                poolManager.pool[t.id]?.let { wv ->
                    wv.onResume()
                    wv.resumeTimers()
                    if (t.id == activeTabId && (wv.url ?: "").contains("aistudio.google.com")) {
                        wv.evaluateJavascript(restoreAiScrollAnchorScript, null)
                    }
                }
            }
            syncHeadlessWebViewAnchors()
            return
        }
        isBackgroundOverlayHosting = false
        try {
            bridge.dismissOverlay("omni_bg_webview_anchor")
            backgroundHostOverlayView?.removeAllViews()
            backgroundHostOverlayView = null
            if (containerLayout != null) {
                attachTabWebView(activeTabId)
                val container = containerLayout!!
                val bgLiveIds = (activePlaybookTabIds + tabs.filter { isLiveAiTab(it) }.map { it.id })
                    .distinct()
                    .filter { it != activeTabId }
                bgLiveIds.forEach { bgId ->
                    val bgWv = poolManager.pool[bgId]
                    if (bgWv != null) {
                        if (bgWv.parent !== container) {
                            (bgWv.parent as? ViewGroup)?.removeView(bgWv)
                            bgWv.visibility = android.view.View.INVISIBLE
                            container.addView(bgWv, 0)
                        }
                        bgWv.onResume()
                        bgWv.resumeTimers()
                    }
                }
                poolManager.pool[activeTabId]?.let { activeWv ->
                    if ((activeWv.url ?: "").contains("aistudio.google.com")) {
                        activeWv.evaluateJavascript(restoreAiScrollAnchorScript, null)
                    }
                }
            }
            syncHeadlessWebViewAnchors()
            bridge.log("BG_WEBVIEW_HOST", "✅ Restored WebView(s) back into foreground container & ghost anchor on ON_RESUME")
        } catch (e: Exception) {
            bridge.log("BG_WEBVIEW_ERR", "Failed restoring background WebViews: ${e.message}")
        }
    }
}