package com.omni.plugin.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.utils.AI_STUDIO_HEADLESS_TURBO_SCRIPT
import com.omni.plugin.browser.utils.AI_STUDIO_WIRE_INTERCEPTOR_SCRIPT
import com.omni.plugin.browser.utils.AI_STUDIO_THREAD_SWAP_SCRIPT
import com.omni.plugin.browser.utils.BOT_BYPASS_POLYFILL
import com.omni.plugin.browser.utils.DOM_SNAPSHOT_SCRIPT
import com.omni.plugin.browser.engine.buildAiStudioPuppetScript
import com.omni.plugin.browser.engine.buildAiStudioAutomationScript
import org.json.JSONObject

interface AutomationCallback {
    fun onStatus(msg: String)
    fun onProgress(thoughts: String, output: String)
    fun onComplete(thoughts: String, output: String)
    fun onImagesCaptured(images: List<com.omni.plugin.browser.models.CapturedAiImage>) {}
    fun onError(err: String)
}

data class ActivePuppetSession(
    val sessionId: String,
    val profileId: String,
    val model: String,
    @Volatile var webView: WebView,
    @Volatile var currentUrl: String = "",
    @Volatile var temporaryChatBoot: Boolean? = null,
    @Volatile var lastConfigJson: String? = null,
    val turnImages: java.util.concurrent.CopyOnWriteArrayList<com.omni.plugin.browser.models.CapturedAiImage> = java.util.concurrent.CopyOnWriteArrayList(),
    @Volatile var saveImagesForCurrentTurn: Boolean = true,
    @Volatile var imageSaveSubFolder: String = "Images",
    @Volatile var includeBase64ForCurrentTurn: Boolean = false,
    var onReadyCallback: ((Boolean, String?) -> Unit)? = null,
    var onConfigCallback: ((Boolean, String?) -> Unit)? = null,
    var onNewChatCallback: ((Boolean, String?) -> Unit)? = null,
    var onTurnProgressCallback: ((String, String) -> Unit)? = null,
    var onTurnDeltaCallback: ((String, String, Boolean) -> Unit)? = null,
    var onTurnCompleteCallback: ((String, String) -> Unit)? = null,
    var onTurnCompleteMetaCallback: ((String, String, Int, Boolean) -> Unit)? = null,
    var onTurnCompleteTelemetryCallback: ((String, String, Int, Boolean, String) -> Unit)? = null,
    var onTurnCompleteWithImagesCallback: ((String, String, Int, Boolean, String, List<com.omni.plugin.browser.models.CapturedAiImage>) -> Unit)? = null,
        var onThreadSwappedCallback: ((Boolean, String) -> Unit)? = null,
    var onThreadExportedCallback: ((Boolean, String) -> Unit)? = null,
    var onSysPromptSetCallback: ((Boolean, String) -> Unit)? = null,
    @Volatile var lastSwapAtMs: Long = 0L,
    @Volatile var lastTurnCompletedAtMs: Long = 0L,
    @Volatile var swapCount: Int = 0,
var onTurnErrorCallback: ((String) -> Unit)? = null,
    @Volatile var isImageSession: Boolean = false,
    var isAborted: Boolean = false
)

/**
 * High-Level Multi-Session Puppet Pool for Google AI Studio.
 * Allows firing concurrent headless puppet sessions across multiple profiles with zero throttle cap.
 */
class AiStudioAutomator(
    private val context: Context,
    private val bridge: HostBridge
) {
    companion object {
        data class HeadlessWebViewRecord(
            val webView: WebView,
            val sessionId: String,
            val profileId: String,
            val automatorRef: java.lang.ref.WeakReference<AiStudioAutomator>,
            val createdAtMs: Long = System.currentTimeMillis(),
            @Volatile var lastActiveAtMs: Long = System.currentTimeMillis(),
            @Volatile var isDead: Boolean = false
        )

        val liveHeadlessWebViews = java.util.concurrent.CopyOnWriteArraySet<WebView>()
        val headlessRegistry = java.util.concurrent.ConcurrentHashMap<WebView, HeadlessWebViewRecord>()

        @Volatile
        var onLivePoolChanged: (() -> Unit)? = null

        fun touchHeadlessWebView(wv: WebView?) {
            if (wv == null) return
            headlessRegistry[wv]?.lastActiveAtMs = System.currentTimeMillis()
        }

        fun destroyWebViewSafely(wv: WebView) {
            liveHeadlessWebViews.remove(wv)
            headlessRegistry.remove(wv)
            try { wv.evaluateJavascript("if (window.__omniPuppet) { window.__omniPuppet.abort(); }", null) } catch (_: Exception) {}
            try { wv.removeJavascriptInterface("OmniAutomator") } catch (_: Exception) {}
            try { wv.removeJavascriptInterface("OmniAnalyticsBridge") } catch (_: Exception) {}
            try { wv.stopLoading() } catch (_: Exception) {}
            try { wv.onPause() } catch (_: Exception) {}
            try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (_: Exception) {}
            try { wv.loadUrl("about:blank") } catch (_: Exception) {}
            try { wv.clearHistory() } catch (_: Exception) {}
            try { wv.destroy() } catch (_: Exception) {}
        }

        fun purgeOrphanedAndGhostWebViews(
            bridge: HostBridge? = null,
            reason: String = "audit"
        ): Int {
            val toBust = mutableListOf<Pair<WebView, String>>()

            for (wv in liveHeadlessWebViews) {
                val rec = headlessRegistry[wv]
                if (rec == null) {
                    toBust.add(wv to "untracked_orphan")
                    continue
                }
                val owner = rec.automatorRef.get()
                val ownerSession = owner?.sessions?.get(rec.sessionId)
                val why = when {
                    rec.isDead -> "renderer_dead"
                    owner == null -> "owner_gc_orphaned"
                    ownerSession == null -> "session_missing"
                    ownerSession.isAborted -> "session_aborted"
                    else -> null
                }
                if (why != null) {
                    toBust.add(wv to why)
                }
            }

            for ((wv, _) in headlessRegistry) {
                if (!liveHeadlessWebViews.contains(wv)) {
                    toBust.add(wv to "dangling_registry")
                }
            }

            var bustedCount = 0
            for ((wv, why) in toBust.distinctBy { it.first }) {
                val rec = headlessRegistry[wv]
                if (rec != null) {
                    rec.automatorRef.get()?.sessions?.remove(rec.sessionId)
                }
                destroyWebViewSafely(wv)
                bustedCount++
                bridge?.log("GHOST_BUSTER", "👻💥 Busted ghost WebView [${rec?.sessionId ?: "unknown"}] (profile=${rec?.profileId ?: "?"}, reason=$why, trigger=$reason)")
            }

            if (bustedCount > 0) {
                onLivePoolChanged?.invoke()
            }
            return bustedCount
        }
        fun nukeAllHeadlessWebViews(bridge: HostBridge? = null): Int {
            val snapshot = (liveHeadlessWebViews.toList() + headlessRegistry.keys.toList()).distinct()
            var count = 0
            for (wv in snapshot) {
                val rec = headlessRegistry[wv]
                if (rec != null) {
                    val owner = rec.automatorRef.get()
                    owner?.sessions?.get(rec.sessionId)?.isAborted = true
                    owner?.sessions?.remove(rec.sessionId)
                }
                destroyWebViewSafely(wv)
                count++
            }
            liveHeadlessWebViews.clear()
            headlessRegistry.clear()
            onLivePoolChanged?.invoke()
            if (count > 0) {
                bridge?.log("NUCLEAR_BOOST", "☢️ Nuked $count headless puppet WebView(s)")
            }
            return count
        }
    }
    val sessions = java.util.concurrent.ConcurrentHashMap<String, ActivePuppetSession>()
    private var defaultSessionId: String? = null

    val headlessWv: WebView?
        get() = defaultSessionId?.let { sessions[it]?.webView } ?: sessions.values.firstOrNull()?.webView

    var isAborted: Boolean
        get() = defaultSessionId?.let { sessions[it]?.isAborted } ?: false
        set(value) {
            defaultSessionId?.let { sessions[it]?.isAborted = value }
            if (value) {
                sessions.values.forEach { it.isAborted = true }
            }
        }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val nextBootSlotAtMs = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile var holdForegroundService: Boolean = false
    private var legacyBatchCallback: AutomationCallback? = null
    private val siteCacheManager = com.omni.plugin.browser.services.SiteCacheManager(context, bridge)
    private val downloadController = com.omni.plugin.browser.services.DownloadController(context, bridge)

    private fun normalizeModelSlug(rawModel: String): String {
        val trimmed = rawModel.trim()
        if (trimmed.isEmpty() || trimmed.equals("Default", ignoreCase = true)) return ""
        return trimmed.lowercase(java.util.Locale.US)
            .replace(" ", "-")
            .replace("_", "-")
    }
    fun getSessionUrl(sessionId: String): String {
        val session = sessions[sessionId] ?: return ""
        val wvUrl = try { session.webView.url ?: "" } catch (_: Exception) { "" }
        return when {
            wvUrl.contains("/prompts/") && !wvUrl.contains("/prompts/new_chat") -> wvUrl
            session.currentUrl.contains("/prompts/") && !session.currentUrl.contains("/prompts/new_chat") -> session.currentUrl
            wvUrl.isNotBlank() && wvUrl != "about:blank" -> wvUrl
            else -> session.currentUrl
        }
    }

    // --- MULTI-SESSION FACTORY: Spawn Independent Profile Session ---
    @SuppressLint("SetJavaScriptEnabled")
    fun createSession(
        profileId: String,
        model: String = "",
        temporaryChat: Boolean? = null,
        onReady: (sessionId: String?, error: String?) -> Unit
    ) {
        purgeOrphanedAndGhostWebViews(bridge, reason = "pre_spawn")
        val sessionId = "session_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}"

        if (profileId != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            try {
                val profileStore = ProfileStore.getInstance()
                profileStore.getOrCreateProfile(profileId).cookieManager.flush()
            } catch (_: Exception) {}
        } else {
            CookieManager.getInstance().flush()
        }

        val displayMetrics = context.resources.displayMetrics
        val viewWidth = displayMetrics.widthPixels.coerceAtLeast(412)
        val viewHeight = displayMetrics.heightPixels.coerceAtLeast(800)

        val initialWv = WebView(context.applicationContext)
        val sessionInstance = ActivePuppetSession(
            sessionId = sessionId,
            profileId = profileId,
            model = model,
            webView = initialWv,
            isImageSession = com.omni.plugin.browser.utils.isImageModelOrConfig(model = model),
            temporaryChatBoot = temporaryChat
        )

        sessionInstance.onReadyCallback = { success, msg ->
            if (success) {
                onReady(sessionId, null)
            } else {
                closeSession(sessionId)
                onReady(null, msg)
            }
        }

        sessions[sessionId] = sessionInstance
        bridge.log("AI_STUDIO_POOL", "🚀 Initialized Session [$sessionId] for Profile '$profileId' (Active Sessions: ${sessions.size})")
        mainHandler.post { onLivePoolChanged?.invoke() }

        val autoWv = setupPuppetWebView(sessionInstance, initialWv)
        val targetUrl = buildTargetUrl(model, temporaryChat)

        val now = System.currentTimeMillis()
        val jitterMs = (1600L..3200L).random()
        val scheduledAt = nextBootSlotAtMs.updateAndGet { prev -> maxOf(now, prev + jitterMs) }
        val staggerDelayMs = (scheduledAt - now).coerceAtLeast(0L)

        bridge.startForegroundTask("AI Studio Puppet", "Active puppet sessions: ${sessions.size}")
        if (staggerDelayMs > 0L) {
            bridge.log("AI_STUDIO_POOL", "⏱️ Staggering Session [$sessionId] boot by ${staggerDelayMs}ms to protect RAM/CPU")
            mainHandler.postDelayed({
                if (!sessionInstance.isAborted && sessions.containsKey(sessionId)) {
                    autoWv.onResume()
                    autoWv.loadUrl(targetUrl)
                }
            }, staggerDelayMs)
        } else {
            autoWv.onResume()
            autoWv.loadUrl(targetUrl)
        }
    }

    private fun buildTargetUrl(model: String, temporaryChat: Boolean?): String {
        val slug = normalizeModelSlug(model)
        val queryParts = mutableListOf<String>()
        if (slug.isNotEmpty()) queryParts.add("model=$slug")
        if (temporaryChat != null) queryParts.add("temporary=$temporaryChat")
        return if (queryParts.isNotEmpty()) {
            "https://aistudio.google.com/prompts/new_chat?" + queryParts.joinToString("&")
        } else {
            "https://aistudio.google.com/prompts/new_chat"
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPuppetWebView(sessionInstance: ActivePuppetSession, targetWv: WebView): WebView {
        val sessionId = sessionInstance.sessionId
        val profileId = sessionInstance.profileId
        if (profileId != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            try {
                ProfileStore.getInstance().getOrCreateProfile(profileId).cookieManager.flush()
            } catch (_: Exception) {}
        } else {
            CookieManager.getInstance().flush()
        }
        val displayMetrics = context.resources.displayMetrics
        val viewWidth = displayMetrics.widthPixels.coerceAtLeast(412)
        val viewHeight = displayMetrics.heightPixels.coerceAtLeast(800)
        return targetWv.apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try {
                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                } catch (_: Exception) {}
            }
            liveHeadlessWebViews.add(this)
            headlessRegistry[this] = HeadlessWebViewRecord(
                webView = this,
                sessionId = sessionId,
                profileId = profileId,
                automatorRef = java.lang.ref.WeakReference(this@AiStudioAutomator)
            )
            translationX = 0f
            alpha = 1f
            layoutParams = ViewGroup.LayoutParams(viewWidth, viewHeight)
            measure(
                android.view.View.MeasureSpec.makeMeasureSpec(viewWidth, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(viewHeight, android.view.View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, viewWidth, viewHeight)

            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(this, AI_STUDIO_HEADLESS_TURBO_SCRIPT, setOf("https://aistudio.google.com"))
                    WebViewCompat.addDocumentStartJavaScript(this, AI_STUDIO_WIRE_INTERCEPTOR_SCRIPT, setOf("https://aistudio.google.com"))
                    WebViewCompat.addDocumentStartJavaScript(this, AI_STUDIO_THREAD_SWAP_SCRIPT, setOf("https://aistudio.google.com"))
                    bridge.log("WIRE_SETUP", "Registered Turbo & Wire scripts at document-start for [$sessionId]")
                } catch (e: Exception) {
                    bridge.log("WIRE_SETUP_ERR", "addDocumentStartJavaScript failed for [$sessionId]: ${e.message}")
                }
            } else {
                bridge.log("WIRE_SETUP_WARN", "DOCUMENT_START_SCRIPT not supported on this WebView")
            }

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                useWideViewPort = true
                loadWithOverviewMode = true
                blockNetworkImage = false
                mediaPlaybackRequiresUserGesture = true
                setGeolocationEnabled(false)
                setSupportMultipleWindows(true)
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

                val rawUA = userAgentString
                userAgentString = rawUA.replace("; wv", "").replace(Regex("Version/[0-9.]+ "), "")

                try {
                    val method = javaClass.getMethod("setRequestedWithHeaderOriginAllowList", Set::class.java)
                    method.invoke(this, emptySet<String>())
                } catch (_: Exception) {}
            }

            if (profileId != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                try {
                    val profileStore = ProfileStore.getInstance()
                    val profile = profileStore.getOrCreateProfile(profileId)
                    WebViewCompat.setProfile(this, profileId)
                    profile.cookieManager.setAcceptCookie(true)
                    profile.cookieManager.setAcceptThirdPartyCookies(this, true)
                } catch (_: Exception) {}
            } else {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    val msg = consoleMessage?.message() ?: ""
                    if (msg.isEmpty() ||
                        msg.contains("preloaded using link preload", ignoreCase = true) ||
                        msg.contains("Failed to upload to drive", ignoreCase = true) ||
                        msg.contains("GapiService.upload failed", ignoreCase = true) ||
                        msg.contains("violates the following Content Security Policy directive", ignoreCase = true) ||
                        msg.contains("Unknown Key:", ignoreCase = true) ||
                        msg.contains("NG0953", ignoreCase = true)
                    ) return true

                    val lvl = consoleMessage?.messageLevel()?.name ?: "LOG"
                    val line = consoleMessage?.lineNumber() ?: 0
                    val src = consoleMessage?.sourceId() ?: ""
                    bridge.log("AI_STUDIO_[$sessionId]", "[$lvl] $msg (line $line in $src)")
                    return true
                }
            }

            addJavascriptInterface(object {
                @JavascriptInterface
                fun onStatus(msg: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    bridge.updateForegroundTask("AI Studio ($profileId): $msg")
                    mainHandler.post { legacyBatchCallback?.onStatus(msg) }
                }

                @JavascriptInterface
                fun onLog(tag: String, msg: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    bridge.log("AI_STUDIO_${tag}[$sessionId]", msg)
                }

                @JavascriptInterface
                fun onProgress(thoughts: String, output: String) {
                    mainHandler.post { legacyBatchCallback?.onProgress(thoughts, output) }
                }

                @JavascriptInterface
                fun onComplete(thoughts: String, output: String) {
                    mainHandler.post { legacyBatchCallback?.onComplete(thoughts, output) }
                }

                @JavascriptInterface
                fun onError(err: String) {
                    if (sessionInstance.isAborted) return
                    mainHandler.post { legacyBatchCallback?.onError(err) }
                }

                @JavascriptInterface
                fun onPuppetReady(success: Boolean, message: String) {
                    mainHandler.post {
                        sessionInstance.onReadyCallback?.invoke(success, message)
                        sessionInstance.onReadyCallback = null
                        sessionInstance.onNewChatCallback?.invoke(success, message)
                        sessionInstance.onNewChatCallback = null
                    }
                }

                @JavascriptInterface
                fun onPuppetConfigured(success: Boolean, message: String) {
                    mainHandler.post {
                        sessionInstance.onConfigCallback?.invoke(success, message)
                        sessionInstance.onConfigCallback = null
                    }
                }

                @JavascriptInterface
                fun onPuppetNewChat(success: Boolean, message: String) {
                    mainHandler.post {
                        sessionInstance.onNewChatCallback?.invoke(success, message)
                        sessionInstance.onNewChatCallback = null
                    }
                }

                @JavascriptInterface
                fun onPuppetTurnProgress(thoughts: String, output: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    mainHandler.post {
                        val cb = sessionInstance.onTurnProgressCallback
                        if (cb != null) {
                            cb.invoke(thoughts, output)
                        } else {
                            legacyBatchCallback?.onProgress(thoughts, output)
                        }
                    }
                }

                @JavascriptInterface
                fun onPuppetTurnDelta(thoughtsDelta: String, outputDelta: String, isFirst: Boolean) {
                    touchHeadlessWebView(sessionInstance.webView)
                    mainHandler.post {
                        sessionInstance.onTurnDeltaCallback?.invoke(thoughtsDelta, outputDelta, isFirst)
                    }
                }

                @JavascriptInterface
                fun onPuppetTurnComplete(thoughts: String, output: String) {
                    mainHandler.post {
                        sessionInstance.onTurnCompleteCallback?.invoke(thoughts, output)
                    }
                }
                @JavascriptInterface
                fun onPuppetTurnCompleteWithMeta(thoughts: String, output: String, finishReason: Int, truncated: Boolean) {
                    mainHandler.post {
                        val metaCb = sessionInstance.onTurnCompleteMetaCallback
                        if (metaCb != null) {
                            metaCb.invoke(thoughts, output, finishReason, truncated)
                        } else {
                            sessionInstance.onTurnCompleteCallback?.invoke(thoughts, output)
                        }
                    }
                }
                @JavascriptInterface
                fun onPuppetTurnImage(indexStr: String, fileName: String, mimeType: String, dataUrl: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    if (dataUrl.isBlank()) return
                    val safeMime = mimeType.ifBlank { "image/png" }
                    val cleanName = fileName.ifBlank { "generated_image_${indexStr.ifBlank { "1" }}.png" }
                    val cleanB64 = if (dataUrl.contains(",")) dataUrl.substringAfter(",") else dataUrl
                    val estimatedBytes = try {
                        android.util.Base64.decode(cleanB64, android.util.Base64.DEFAULT).size.toLong()
                    } catch (_: Exception) {
                        0L
                    }

                    val savedFile = if (sessionInstance.saveImagesForCurrentTurn) {
                        downloadController.saveBase64ToDownloads(
                            base64Data = dataUrl,
                            mimeType = safeMime,
                            rawFilename = cleanName,
                            subFolder = sessionInstance.imageSaveSubFolder.ifBlank { "Images" },
                            showToastOnComplete = false
                        )
                    } else null

                    val actualSize = savedFile?.takeIf { it.exists() }?.length() ?: estimatedBytes
                    val keepDataUrl = sessionInstance.includeBase64ForCurrentTurn || !sessionInstance.saveImagesForCurrentTurn

                    val item = com.omni.plugin.browser.models.CapturedAiImage(
                        fileName = savedFile?.name ?: cleanName,
                        mimeType = safeMime,
                        savedPath = savedFile?.absolutePath,
                        sizeBytes = actualSize,
                        dataUrl = if (keepDataUrl) dataUrl else null
                    )
                    sessionInstance.turnImages.add(item)
                    bridge.log("AI_STUDIO_IMAGE[$sessionId]", "🖼️ Captured image #${sessionInstance.turnImages.size}: ${item.fileName} (${actualSize} bytes, saved=${item.savedPath ?: "memory-only"})")
                }

                @JavascriptInterface
                fun onPuppetTurnCompleteDetailed(thoughts: String, output: String, finishReason: Int, truncated: Boolean, telemetryJson: String) {
                    val capturedImages = sessionInstance.turnImages.toList()
                    sessionInstance.turnImages.clear()
                    mainHandler.post {
                        if (capturedImages.isNotEmpty()) {
                            legacyBatchCallback?.onImagesCaptured(capturedImages)
                        }
                        val imgCb = sessionInstance.onTurnCompleteWithImagesCallback
                        if (imgCb != null) {
                            imgCb.invoke(thoughts, output, finishReason, truncated, telemetryJson, capturedImages)
                        } else {
                            val telCb = sessionInstance.onTurnCompleteTelemetryCallback
                            if (telCb != null) {
                                telCb.invoke(thoughts, output, finishReason, truncated, telemetryJson)
                            } else {
                                val metaCb = sessionInstance.onTurnCompleteMetaCallback
                                if (metaCb != null) {
                                    metaCb.invoke(thoughts, output, finishReason, truncated)
                                } else {
                                    sessionInstance.onTurnCompleteCallback?.invoke(thoughts, output)
                                }
                            }
                        }
                                            sessionInstance.lastTurnCompletedAtMs = System.currentTimeMillis()
if (capturedImages.isNotEmpty()) {
                            try {
                                sessionInstance.webView.clearCache(false)
                            } catch (_: Exception) {}
                        }
                    }
                }

                @JavascriptInterface
                fun onPuppetTurnError(err: String) {
                    sessionInstance.lastTurnCompletedAtMs = System.currentTimeMillis()
                    sessionInstance.turnImages.clear()
                    mainHandler.post {
                        sessionInstance.onTurnErrorCallback?.invoke(err)
                    }
                }
                @JavascriptInterface
                fun onTurnUrl(url: String) {
                    if (url.isNotBlank()) {
                        sessionInstance.currentUrl = url
                    }
                }
                @JavascriptInterface
                fun onPuppetThreadSwapped(success: Boolean, infoJson: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    if (success) {
                        sessionInstance.lastSwapAtMs = System.currentTimeMillis()
                        sessionInstance.swapCount++
                    }
                    mainHandler.post {
                        sessionInstance.onThreadSwappedCallback?.invoke(success, infoJson)
                        sessionInstance.onThreadSwappedCallback = null
                    }
                }
                @JavascriptInterface
                fun onPuppetThreadExported(success: Boolean, infoJson: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    mainHandler.post {
                        sessionInstance.onThreadExportedCallback?.invoke(success, infoJson)
                        sessionInstance.onThreadExportedCallback = null
                    }
                }
                @JavascriptInterface
                fun onPuppetSysPromptSet(success: Boolean, infoJson: String) {
                    touchHeadlessWebView(sessionInstance.webView)
                    mainHandler.post {
                        sessionInstance.onSysPromptSetCallback?.invoke(success, infoJson)
                        sessionInstance.onSysPromptSetCallback = null
                    }
                }
            }, "OmniAutomator")
            addJavascriptInterface(
                com.omni.plugin.browser.models.OmniAnalyticsBridge(
                    onPromptSent = { pId ->
                        com.omni.plugin.browser.storage.VaultManager.recordPrompt(
                            context, bridge, pId.ifEmpty { profileId }, isHeadless = true
                        )
                    },
                    onQuotaHit = { pId, qType, reason ->
                        val resolvedQType = if (sessionInstance.isImageSession || qType == "IMAGE") "IMAGE" else "TEXT"
                        com.omni.plugin.browser.storage.VaultManager.recordQuotaHit(
                            context, bridge, pId.ifEmpty { profileId }, reason, resolvedQType
                        )
                    },
                    onLog = { tag, msg -> bridge.log(tag, msg) },
                    onVerificationLock = { pId, reason ->
                        com.omni.plugin.browser.storage.VaultManager.recordVerificationLock(
                            context, bridge, pId.ifEmpty { profileId }, reason
                        )
                    }
                ),
                "OmniAnalyticsBridge"
            )

            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    if (view != null && view !== sessionInstance.webView) return true
                    bridge.log("AI_STUDIO_RENDER_CRASH", "💀 Headless renderer died for [$sessionId] (didCrash=${detail?.didCrash()})")
                    if (view != null) {
                        headlessRegistry[view]?.isDead = true
                    }
                    mainHandler.post {
                        val crashMsg = "AI Studio headless renderer crashed (OOM)"
                        sessionInstance.onReadyCallback?.invoke(false, crashMsg)
                        sessionInstance.onReadyCallback = null
                        sessionInstance.onConfigCallback?.invoke(false, crashMsg)
                        sessionInstance.onConfigCallback = null
                        sessionInstance.onNewChatCallback?.invoke(false, crashMsg)
                        sessionInstance.onNewChatCallback = null
                        sessionInstance.onTurnErrorCallback?.invoke(crashMsg)
                        sessionInstance.onTurnErrorCallback = null
                        closeSession(sessionId)
                    }
                    return true
                }
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val reqUri = request?.url ?: return super.shouldInterceptRequest(view, request)
                    val urlStr = reqUri.toString().lowercase(java.util.Locale.US)
                    val host = reqUri.host?.lowercase(java.util.Locale.US) ?: ""
                    val path = reqUri.path?.lowercase(java.util.Locale.US) ?: ""

                    val isHeavyMedia = path.endsWith(".mp4") ||
                        path.endsWith(".webm") ||
                        path.endsWith(".mp3") ||
                        path.endsWith(".wav")

                    if (isHeavyMedia) {
                        val origin = request.requestHeaders?.get("Origin") ?: "https://aistudio.google.com"
                        val corsHeaders = mapOf(
                            "Access-Control-Allow-Origin" to origin,
                            "Access-Control-Allow-Credentials" to "true",
                            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
                            "Access-Control-Allow-Headers" to "*"
                        )
                        return WebResourceResponse("text/plain", "UTF-8", 200, "OK", corsHeaders, java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    if (!request.isForMainFrame) {
                        val cachedResp = siteCacheManager.interceptRequest(request, "aistudio.google.com", profileId)
                        if (cachedResp != null) return cachedResp
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (!url.isNullOrBlank() && url != "about:blank") {
                        sessionInstance.currentUrl = url
                    }
                }
override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    view?.evaluateJavascript("window.__omniProfileId = ${JSONObject.quote(profileId)};", null)
                    view?.evaluateJavascript(BOT_BYPASS_POLYFILL, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url != null && url.contains("aistudio.google.com")) {
                        view?.evaluateJavascript("window.__omniProfileId = ${JSONObject.quote(profileId)};", null)
                        bridge.log("AI_STUDIO_INJECT", "Injecting Puppet Core Engine into [$sessionId] ($url)")
                        val script = AI_STUDIO_THREAD_SWAP_SCRIPT + "\n" + buildAiStudioPuppetScript() + "\nwindow.__omniPuppet.init();"
                        view?.evaluateJavascript(script, null)
                    }
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (sessionInstance.isAborted || (view != null && view !== sessionInstance.webView)) return
                    if (request?.isForMainFrame == true) {
                        mainHandler.post {
                            sessionInstance.onReadyCallback?.invoke(false, "Network error: ${error?.description}")
                            sessionInstance.onReadyCallback = null
                        }
                    }
                }
            }
        }

    }

    fun checkProfileHealthBlock(
        profileId: String,
        quotaType: String = "TEXT",
        allowQuotaFallback: Boolean = false
    ): String? {
        return try {
            val analytics = com.omni.plugin.browser.storage.VaultManager(context, bridge).loadAiAnalytics()
            val entry = analytics[profileId] ?: return null
            if (entry.needsVerification) {
                return "Profile '$profileId' requires Google verification. Unlock it in Health Deck first."
            }
            if (allowQuotaFallback) return null
            val normType = if (quotaType.equals("IMAGE", ignoreCase = true)) "IMAGE" else "TEXT"
            val qTs = if (normType == "IMAGE") entry.lastImageQuotaHitTimestamp else entry.lastTextQuotaHitTimestamp
            if (com.omni.plugin.browser.utils.isQuotaCurrentlyActive(qTs)) {
                val label = if (normType == "IMAGE") "Image" else "Text"
                return "Profile '$profileId' hit $label quota today (resets at PT midnight)."
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    fun swapThreadSession(
        sessionId: String,
        optsJson: String,
        safePacing: Boolean = true,
        onDone: (Boolean, String) -> Unit
    ) {
        val session = sessions[sessionId]
        if (session == null) {
            onDone(false, "{\"ok\":false,\"error\":\"Session '$sessionId' is not active.\"}")
            return
        }
        touchHeadlessWebView(session.webView)
        val dispatch = {
            if (!sessions.containsKey(sessionId) || session.isAborted) {
                onDone(false, "{\"ok\":false,\"error\":\"Session closed before swap.\"}")
            } else {
                session.onThreadSwappedCallback = onDone
                session.webView.evaluateJavascript(
                    "if (window.__omniPuppet && window.__omniPuppet.swapThread) { window.__omniPuppet.swapThread($optsJson); } else if (window.OmniAutomator && window.OmniAutomator.onPuppetThreadSwapped) { window.OmniAutomator.onPuppetThreadSwapped(false, JSON.stringify({ok:false,error:'Puppet not ready'})); }",
                    null
                )
            }
        }
        val lastEventMs = maxOf(session.lastSwapAtMs, session.lastTurnCompletedAtMs)
        val minGapMs = if (safePacing) (1400L..2600L).random() else 0L
        val elapsed = System.currentTimeMillis() - lastEventMs
        if (safePacing && lastEventMs > 0L && elapsed < minGapMs) {
            val waitMs = minGapMs - elapsed
            bridge.log("SIM_PACING", "[$sessionId] Pacing thread swap by ${waitMs}ms to avoid rapid-fire spikes")
            mainHandler.postDelayed({ dispatch() }, waitMs)
        } else {
            dispatch()
        }
    }

    fun exportThreadSession(
        sessionId: String,
        onDone: (Boolean, String) -> Unit
    ) {
        val session = sessions[sessionId]
        if (session == null) {
            onDone(false, "{\"ok\":false,\"error\":\"Session '$sessionId' is not active.\"}")
            return
        }
        touchHeadlessWebView(session.webView)
        session.onThreadExportedCallback = onDone
        session.webView.evaluateJavascript(
            "if (window.__omniPuppet && window.__omniPuppet.exportThread) { window.__omniPuppet.exportThread(); } else if (window.OmniAutomator && window.OmniAutomator.onPuppetThreadExported) { window.OmniAutomator.onPuppetThreadExported(false, JSON.stringify({ok:false,error:'Puppet not ready'})); }",
            null
        )
    }
    fun setSystemPromptSession(
        sessionId: String,
        sysPrompt: String,
        onDone: (Boolean, String) -> Unit
    ) {
        val session = sessions[sessionId]
        if (session == null) {
            onDone(false, "{\"ok\":false,\"error\":\"Session '$sessionId' is not active.\"}")
            return
        }
        touchHeadlessWebView(session.webView)
        session.onSysPromptSetCallback = onDone
        val quoted = JSONObject.quote(sysPrompt)
        session.webView.evaluateJavascript(
            "if (window.__omniPuppet && window.__omniPuppet.setSystemPrompt) { window.__omniPuppet.setSystemPrompt($quoted); } else if (window.OmniAutomator && window.OmniAutomator.onPuppetSysPromptSet) { window.OmniAutomator.onPuppetSysPromptSet(false, JSON.stringify({ok:false,error:'Puppet not ready'})); }",
            null
        )
    }
    fun newChatSession(
        sessionId: String,
        onDone: (Boolean, String?) -> Unit
    ) {
        val session = sessions[sessionId]
        if (session == null) {
            onDone(false, "Session '$sessionId' is not active.")
            return
        }
        touchHeadlessWebView(session.webView)
        session.onNewChatCallback = onDone
        session.webView.evaluateJavascript("if (window.__omniPuppet && window.__omniPuppet.newChat) { window.__omniPuppet.newChat(); }", null)
    }

    fun configureSession(
        sessionId: String,
        sysTitle: String = "",
        sysPrompt: String = "",
        thinkingLevel: String = "Default",
        model: String = "",
        fallbackEnabled: Boolean = true,
        temporaryChat: Boolean = false,
        headlessTurbo: Boolean = true,
        outputFormat: String = "",
        temperature: Double? = null,
        aspectRatio: String = "",
        resolution: String = "",
        presetAction: String = "",
        createIfMissing: Boolean = true,
        skipIfExists: Boolean = false,
        forceUpdateSysPrompt: Boolean = false,
        onDone: (Boolean, String?) -> Unit
    ) {
        val session = sessions[sessionId]
        if (session == null) {
            onDone(false, "Session '$sessionId' is not active.")
            return
        }
        touchHeadlessWebView(session.webView)
        session.onConfigCallback = onDone

        val configObj = JSONObject().apply {
            put("sysTitle", sysTitle.trim())
            put("sysPrompt", sysPrompt.trim())
            put("thinkingLevel", thinkingLevel)
            put("model", model.ifEmpty { session.model })
            put("fallbackEnabled", fallbackEnabled)
            put("temporaryChat", temporaryChat)
            put("headlessTurbo", headlessTurbo)
            if (outputFormat.isNotBlank()) put("outputFormat", outputFormat.trim())
            if (temperature != null && !temperature.isNaN()) put("temperature", temperature)
            if (aspectRatio.isNotBlank()) put("aspectRatio", aspectRatio.trim())
            if (resolution.isNotBlank()) put("resolution", resolution.trim())
            if (presetAction.isNotBlank()) put("presetAction", presetAction.trim())
            put("createIfMissing", createIfMissing)
            put("skipIfExists", skipIfExists)
            if (forceUpdateSysPrompt) put("forceUpdateSysPrompt", true)
        }

        val script = "if (window.__omniPuppet) { window.__omniPuppet.configure(${configObj}); }"
        session.lastConfigJson = configObj.toString()
        session.webView.evaluateJavascript(script, null)
        val effectiveModel = model.ifEmpty { session.model }
        session.isImageSession = com.omni.plugin.browser.utils.isImageModelOrConfig(
            model = effectiveModel,
            outputFormat = outputFormat,
            aspectRatio = aspectRatio,
            resolution = resolution
        )
        session.webView.evaluateJavascript("window.__omniSessionIsImageMode = ${session.isImageSession};", null)
    }

    fun executeSessionTurn(
        sessionId: String,
        prompt: String,
        attachments: List<com.omni.plugin.browser.models.AutomationAttachment> = emptyList(),
        label: String = "Turn",
        onProgress: (thoughts: String, output: String) -> Unit,
        onComplete: (thoughts: String, output: String) -> Unit,
        onError: (String) -> Unit,
        onDelta: ((thoughtsDelta: String, outputDelta: String, isFirst: Boolean) -> Unit)? = null,
        onCompleteMeta: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean) -> Unit)? = null,
        onCompleteTelemetry: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean, telemetryJson: String) -> Unit)? = null,
        saveImages: Boolean = true,
        saveDir: String = "Images",
        includeBase64: Boolean = false,
        releaseImageMemory: Boolean = true,
        instantMode: Boolean = false,
        allowPermissionRefresh: Boolean = true,
        onCompleteWithImages: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean, telemetryJson: String, images: List<com.omni.plugin.browser.models.CapturedAiImage>) -> Unit)? = null
    ) {
        val session = sessions[sessionId]
        if (session == null) {
            onError("Session '$sessionId' is not active.")
            return
        }
        touchHeadlessWebView(session.webView)
        session.turnImages.clear()
        session.saveImagesForCurrentTurn = saveImages
        session.imageSaveSubFolder = saveDir.ifBlank { "Images" }
        session.includeBase64ForCurrentTurn = includeBase64
        session.onTurnProgressCallback = onProgress
        session.onTurnDeltaCallback = onDelta
        session.onTurnCompleteCallback = onComplete
        session.onTurnCompleteMetaCallback = onCompleteMeta
        session.onTurnCompleteTelemetryCallback = onCompleteTelemetry
        session.onTurnCompleteWithImagesCallback = onCompleteWithImages
        session.onTurnErrorCallback = { err ->
            val lowerErr = err.lowercase(java.util.Locale.US)
            val isPermissionDenied = lowerErr.contains("permission denied") ||
                lowerErr.contains("caller does not have permission") ||
                lowerErr.contains("unauthenticated")
            if (allowPermissionRefresh && isPermissionDenied && !session.isAborted && sessions.containsKey(sessionId)) {
                bridge.log("AI_STUDIO_REFRESH", "🔄 [$sessionId] Permission Denied on '$label' — refreshing headless WebView session in-place & retrying once...")
                refreshSessionAndRetryTurn(
                    sessionId = sessionId,
                    prompt = prompt,
                    attachments = attachments,
                    label = label,
                    onProgress = onProgress,
                    onComplete = onComplete,
                    onError = onError,
                    onDelta = onDelta,
                    onCompleteMeta = onCompleteMeta,
                    onCompleteTelemetry = onCompleteTelemetry,
                    saveImages = saveImages,
                    saveDir = saveDir,
                    includeBase64 = includeBase64,
                    releaseImageMemory = releaseImageMemory,
                    instantMode = instantMode,
                    onCompleteWithImages = onCompleteWithImages
                )
            } else {
                onError(err)
            }
        }

        val attachmentsArray = org.json.JSONArray()
        attachments.forEach { att ->
            attachmentsArray.put(
                JSONObject().apply {
                    put("name", att.name)
                    put("mime", att.mimeType)
                    put("data", att.base64Data)
                }
            )
        }

        val turnObj = JSONObject().apply {
            put("prompt", prompt.trim())
            put("attachments", attachmentsArray)
            put("label", label)
            put("deltaMode", onDelta != null)
            put("releaseImageMemory", releaseImageMemory)
            put("instantMode", instantMode)
        }

        bridge.log("AI_STUDIO_TURN_DISPATCH", "[$sessionId] prof=${session.profileId} model=${session.model} label='$label' promptLen=${prompt.length} attach=${attachments.size} url=${getSessionUrl(sessionId)}")
        val script = "if (window.__omniPuppet) { window.__omniPuppet.executeTurn(${turnObj}); }"
        session.webView.evaluateJavascript(script, null)
    }
    private fun refreshSessionAndRetryTurn(
        sessionId: String,
        prompt: String,
        attachments: List<com.omni.plugin.browser.models.AutomationAttachment>,
        label: String,
        onProgress: (thoughts: String, output: String) -> Unit,
        onComplete: (thoughts: String, output: String) -> Unit,
        onError: (String) -> Unit,
        onDelta: ((thoughtsDelta: String, outputDelta: String, isFirst: Boolean) -> Unit)?,
        onCompleteMeta: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean) -> Unit)?,
        onCompleteTelemetry: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean, telemetryJson: String) -> Unit)?,
        saveImages: Boolean,
        saveDir: String,
        includeBase64: Boolean,
        releaseImageMemory: Boolean,
        instantMode: Boolean,
        onCompleteWithImages: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean, telemetryJson: String, images: List<com.omni.plugin.browser.models.CapturedAiImage>) -> Unit)?
    ) {
        mainHandler.post {
            val session = sessions[sessionId]
            if (session == null || session.isAborted) {
                onError("Session '$sessionId' closed before permission refresh.")
                return@post
            }
            val oldWv = session.webView
            val freshWv = WebView(context.applicationContext)
            session.webView = freshWv
            session.currentUrl = ""
            session.turnImages.clear()
            session.onReadyCallback = null
            session.onConfigCallback = null
            session.onNewChatCallback = null
            session.onTurnProgressCallback = null
            session.onTurnDeltaCallback = null
            session.onTurnCompleteCallback = null
            session.onTurnCompleteMetaCallback = null
            session.onTurnCompleteTelemetryCallback = null
            session.onTurnCompleteWithImagesCallback = null
            session.onTurnErrorCallback = null

            destroyWebViewSafely(oldWv)
            setupPuppetWebView(session, freshWv)
            onLivePoolChanged?.invoke()

            val retryTurn = {
                if (session.isAborted || !sessions.containsKey(sessionId)) {
                    onError("Session '$sessionId' aborted during refresh.")
                } else {
                    executeSessionTurn(
                        sessionId = sessionId,
                        prompt = prompt,
                        attachments = attachments,
                        label = label,
                        onProgress = onProgress,
                        onComplete = onComplete,
                        onError = onError,
                        onDelta = onDelta,
                        onCompleteMeta = onCompleteMeta,
                        onCompleteTelemetry = onCompleteTelemetry,
                        saveImages = saveImages,
                        saveDir = saveDir,
                        includeBase64 = includeBase64,
                        releaseImageMemory = releaseImageMemory,
                        instantMode = instantMode,
                        allowPermissionRefresh = false,
                        onCompleteWithImages = onCompleteWithImages
                    )
                }
            }

            session.onReadyCallback = { readyOk, readyMsg ->
                if (!readyOk) {
                    onError(readyMsg ?: "Permission Denied (refresh boot failed)")
                } else {
                    val cfgJson = session.lastConfigJson
                    if (!cfgJson.isNullOrBlank()) {
                        session.onConfigCallback = { cfgOk, cfgMsg ->
                            if (!cfgOk) {
                                onError(cfgMsg ?: "Permission Denied (refresh configure failed)")
                            } else {
                                retryTurn()
                            }
                        }
                        session.webView.evaluateJavascript("if (window.__omniPuppet) { window.__omniPuppet.configure($cfgJson); }", null)
                    } else {
                        retryTurn()
                    }
                }
            }

            val targetUrl = buildTargetUrl(session.model, session.temporaryChatBoot)
            bridge.updateForegroundTask("AI Studio (${session.profileId}): Refreshing session...")
            freshWv.onResume()
            freshWv.loadUrl(targetUrl)
        }
    }

    fun closeSession(sessionId: String) {
        val session = sessions.remove(sessionId) ?: return
        session.isAborted = true
        bridge.log("AI_STUDIO_POOL", "🛑 Closing Session [$sessionId]. Remaining: ${sessions.size}")
        destroyWebViewSafely(session.webView)
        mainHandler.post { onLivePoolChanged?.invoke() }

        if (defaultSessionId == sessionId) {
            defaultSessionId = null
        }
        if (sessions.isEmpty() && !holdForegroundService) {
            bridge.stopForegroundTask()
        }
    }

    fun abortAllSessions(reason: String = "Aborted by user") {
        val allIds = sessions.keys.toList()
        val jsonErr = "{\"ok\":false,\"error\":${JSONObject.quote(reason)}}"
        bridge.log("AI_STUDIO_POOL", "🛑 Emergency abort: nuking ${allIds.size} active session(s) ($reason)")
        for (sessionId in allIds) {
            val session = sessions.remove(sessionId) ?: continue
            session.isAborted = true
            val readyCb = session.onReadyCallback
            val cfgCb = session.onConfigCallback
            val newChatCb = session.onNewChatCallback
            val turnErrCb = session.onTurnErrorCallback
            val swapCb = session.onThreadSwappedCallback
            val exportCb = session.onThreadExportedCallback
            val sysCb = session.onSysPromptSetCallback

            session.onReadyCallback = null
            session.onConfigCallback = null
            session.onNewChatCallback = null
            session.onTurnProgressCallback = null
            session.onTurnDeltaCallback = null
            session.onTurnCompleteCallback = null
            session.onTurnCompleteMetaCallback = null
            session.onTurnCompleteTelemetryCallback = null
            session.onTurnCompleteWithImagesCallback = null
            session.onTurnErrorCallback = null
            session.onThreadSwappedCallback = null
            session.onThreadExportedCallback = null
            session.onSysPromptSetCallback = null
            session.turnImages.clear()

            destroyWebViewSafely(session.webView)
            if (defaultSessionId == sessionId) {
                defaultSessionId = null
            }

            mainHandler.post {
                readyCb?.invoke(false, reason)
                cfgCb?.invoke(false, reason)
                newChatCb?.invoke(false, reason)
                turnErrCb?.invoke(reason)
                swapCb?.invoke(false, jsonErr)
                exportCb?.invoke(false, jsonErr)
                sysCb?.invoke(false, jsonErr)
            }
        }
        mainHandler.post { onLivePoolChanged?.invoke() }
        if (sessions.isEmpty() && !holdForegroundService) {
            bridge.stopForegroundTask()
        }
    }

    fun closeAllSessions() {
        val allIds = sessions.keys.toList()
        allIds.forEach { closeSession(it) }
    }

    // --- Backward-Compatible Default Session Wrappers ---
    fun prepareSession(
        profileId: String,
        model: String = "",
        temporaryChat: Boolean? = null,
        onReady: (Boolean, String?) -> Unit
    ) {
        defaultSessionId?.let { closeSession(it) }
        createSession(profileId, model, temporaryChat) { sId, err ->
            if (sId != null) {
                defaultSessionId = sId
                onReady(true, null)
            } else {
                onReady(false, err)
            }
        }
    }

    fun configure(
        sysTitle: String = "",
        sysPrompt: String = "",
        thinkingLevel: String = "Default",
        model: String = "Gemini 3.7 Flash",
        fallbackEnabled: Boolean = true,
        temporaryChat: Boolean = false,
        outputFormat: String = "",
        temperature: Double? = null,
        aspectRatio: String = "",
        resolution: String = "",
        onDone: (Boolean, String?) -> Unit
    ) {
        val sId = defaultSessionId
        if (sId == null) {
            onDone(false, "No active session.")
            return
        }
        configureSession(
            sessionId = sId,
            sysTitle = sysTitle,
            sysPrompt = sysPrompt,
            thinkingLevel = thinkingLevel,
            model = model,
            fallbackEnabled = fallbackEnabled,
            temporaryChat = temporaryChat,
            outputFormat = outputFormat,
            temperature = temperature,
            aspectRatio = aspectRatio,
            resolution = resolution,
            onDone = onDone
        )
    }

    fun executeTurn(
        prompt: String,
        attachments: List<com.omni.plugin.browser.models.AutomationAttachment> = emptyList(),
        label: String = "Turn",
        onProgress: (thoughts: String, output: String) -> Unit,
        onComplete: (thoughts: String, output: String) -> Unit,
        onError: (String) -> Unit,
        saveImages: Boolean = true,
        saveDir: String = "Images",
        includeBase64: Boolean = false,
        releaseImageMemory: Boolean = true,
        onCompleteWithImages: ((thoughts: String, output: String, finishReason: Int, truncated: Boolean, telemetryJson: String, images: List<com.omni.plugin.browser.models.CapturedAiImage>) -> Unit)? = null
    ) {
        val sId = defaultSessionId
        if (sId == null) {
            onError("No active session.")
            return
        }
        executeSessionTurn(
            sessionId = sId,
            prompt = prompt,
            attachments = attachments,
            label = label,
            onProgress = onProgress,
            onComplete = onComplete,
            onError = onError,
            saveImages = saveImages,
            saveDir = saveDir,
            includeBase64 = includeBase64,
            releaseImageMemory = releaseImageMemory,
            onCompleteWithImages = onCompleteWithImages
        )
    }

    // --- High-Level Backward Compatibility Orchestrator (Used by Exam Solver & Dialog) ---
    fun start(
        profileId: String,
        steps: List<com.omni.plugin.browser.models.SequentialPromptStep> = emptyList(),
        userPrompt: String = "",
        systemPromptTitle: String = "",
        systemPrompt: String = "",
        thinkingLevel: String = "Default",
        model: String = "Gemini 3.7 Flash",
        fallbackEnabled: Boolean = true,
        temporaryChat: Boolean = false,
        attachments: List<com.omni.plugin.browser.models.AutomationAttachment> = emptyList(),
        containerLayout: FrameLayout?,
        callback: AutomationCallback
    ) {
        legacyBatchCallback = callback

        val effectivePrompt = if (steps.isNotEmpty()) steps.first().prompt else userPrompt
        val jsEscapedPrompt = JSONObject.quote(effectivePrompt.trim())
        val jsEscapedSysTitle = JSONObject.quote(systemPromptTitle.trim())
        val jsEscapedSysPrompt = JSONObject.quote(systemPrompt.trim())
        val jsEscapedThinking = JSONObject.quote(thinkingLevel)
        val jsEscapedModel = JSONObject.quote(model)

        val attachmentsArray = org.json.JSONArray()
        attachments.forEach { att ->
            attachmentsArray.put(
                JSONObject().apply {
                    put("name", att.name)
                    put("mime", att.mimeType)
                    put("data", att.base64Data)
                }
            )
        }
        val jsAttachments = attachmentsArray.toString()

        val stepsArray = org.json.JSONArray()
        val targetSteps = if (steps.isNotEmpty()) steps else listOf(com.omni.plugin.browser.models.SequentialPromptStep(prompt = userPrompt))
        targetSteps.forEach { step ->
            val stepAttArray = org.json.JSONArray()
            step.attachments.forEach { att ->
                stepAttArray.put(
                    JSONObject().apply {
                        put("name", att.name)
                        put("mime", att.mimeType)
                        put("data", att.base64Data)
                    }
                )
            }
            stepsArray.put(
                JSONObject().apply {
                    put("id", step.id)
                    put("prompt", step.prompt.trim())
                    put("repeatCount", step.repeatCount.coerceAtLeast(1))
                    put("isInfinite", step.isInfinite)
                    put("attachments", stepAttArray)
                }
            )
        }
        val jsSteps = stepsArray.toString()

        val automationScript = buildAiStudioAutomationScript(
            prompt = jsEscapedPrompt,
            sysTitle = jsEscapedSysTitle,
            sysPrompt = jsEscapedSysPrompt,
            thinkingLevel = jsEscapedThinking,
            model = jsEscapedModel,
            fallbackEnabled = fallbackEnabled,
            temporaryChat = temporaryChat,
            attachmentsJson = jsAttachments,
            stepsJson = jsSteps
        )

        createSession(profileId, model) { sId, err ->
            if (sId == null) {
                callback.onError(err ?: "Failed preparing session")
                return@createSession
            }
            defaultSessionId = sId
            val wv = sessions[sId]?.webView
            if (containerLayout != null && wv != null) {
                wv.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                containerLayout.removeAllViews()
                containerLayout.addView(wv)
            }
            wv?.evaluateJavascript(automationScript, null)
        }
    }

    fun stop(containerLayout: FrameLayout?) {
        isAborted = true
        bridge.stopForegroundTask()
        containerLayout?.removeAllViews()
        closeAllSessions()
        legacyBatchCallback = null
    }

    fun dumpDom(onResult: (String?) -> Unit) {
        headlessWv?.evaluateJavascript(DOM_SNAPSHOT_SCRIPT) { html ->
            if (!html.isNullOrEmpty() && html != "null") {
                val rawHtml = if (html.startsWith("\"") && html.endsWith("\"")) {
                    try {
                        JSONObject("{\"h\":$html}").getString("h")
                    } catch (_: Exception) { html }
                } else html
                onResult(rawHtml)
            } else {
                onResult(null)
            }
        } ?: onResult(null)
    }
}