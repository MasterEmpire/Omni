package com.omni.plugin.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.ProfileStore
import java.io.File
import java.util.Locale
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.models.BrowserTab
import com.omni.plugin.browser.models.OmniBlobBridge
import com.omni.plugin.browser.models.OMNI_STUDIO_LAB_CLIENT_SCRIPT
import com.omni.plugin.browser.utils.*

interface WebViewEventListener {
    fun onProgressChanged(tabId: String, progress: Int)
    fun onReceivedTitle(tabId: String, title: String)
    fun onUrlChanged(tabId: String, url: String, canGoBack: Boolean, canGoForward: Boolean)
    fun onPageStarted(tabId: String, url: String)
    fun onPageFinished(tabId: String, url: String)
    fun onDownloadTriggered(view: WebView, url: String, userAgent: String, contentDisposition: String, mimeType: String)
    fun onBlobReceived(base64Data: String, mime: String, filename: String)
    fun onNewTabRequested(url: String, sourceTabId: String? = null)
    fun onCreateWindowRequested(sourceTabId: String): WebView?
    fun onCloseTabRequested(tabId: String)
    fun onExternalUri(url: String, view: WebView?): Boolean
    fun onOpenFileChooser(filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: WebChromeClient.FileChooserParams?)
    fun onRenderProcessKilled(tabId: String)
    fun onMediaStateChanged(tabId: String, title: String, artist: String, isPlaying: Boolean)
    fun onLivePythonRequested(tabId: String, code: String)
    fun onCxpDispatched(xml: String)
    fun onPatchReported(status: String, details: String)
    fun onFilePullRequested(tabId: String, xml: String)
    fun onFilesPulled(dumpText: String, fileCount: Int)
    fun onSyncFavoriteIde(content: String): Boolean
    fun onAiPromptSent(profileId: String)
    fun onAiQuotaHit(profileId: String, reason: String, quotaType: String = "TEXT")
    fun onAiVerificationLock(profileId: String, reason: String)
    fun onAiGenerationStateChanged(tabId: String, isGenerating: Boolean)
    fun onFocusViolation(tabId: String)
    fun onPlaybookFilePullRequested(project: String, files: List<String>, onResult: (String, Int) -> Unit)
    fun onPlaybookCxpCommitRequested(xml: String, onResult: (String, String) -> Unit)
    fun onVoiceReadRequested(tabId: String, text: String, turnId: String, isAuto: Boolean)
    fun onVoiceStopRequested()
    fun onPlaybookPipelineStateChanged(tabId: String, active: Boolean)
    fun onOpenTabWithProfileRequested(url: String, profileId: String?)
    fun onShowCustomView(tabId: String, view: android.view.View, callback: WebChromeClient.CustomViewCallback)
    fun onHideCustomView(tabId: String)
    fun onOrientationLockRequested(tabId: String, orientation: String)
    fun onOrientationUnlockRequested(tabId: String)
    fun onOpenOrReuseAgentTab(sessionId: String, url: String, profileId: String?) {
        onOpenTabWithProfileRequested(url, profileId)
    }
}



class WebViewPoolManager(
    private val context: Context,
    private val bridge: HostBridge,
    private val maxHotTabs: Int = 10
) {
    val pool = mutableMapOf<String, WebView>()
    val pendingPurge = mutableMapOf<String, WebView>()
    val tabDesktopModes = mutableMapOf<String, Boolean>()
    val tabLabBridges = java.util.concurrent.ConcurrentHashMap<String, com.omni.plugin.browser.models.OmniStudioLabBridge>()

    fun cleanupTabResources(tabId: String, reason: String) {
        val labBridge = if (reason == "navigated") tabLabBridges[tabId] else tabLabBridges.remove(tabId)
        labBridge?.cleanupOnTabLifecycle(reason)
    }
    var siteCacheManager: com.omni.plugin.browser.services.SiteCacheManager? = null

    var mobileUA: String = ""
        private set
    var activeDataSaverMode: String = "MEDIUM" // "OFF", "MEDIUM", "EXTREME"
    val isDataSaverActive: Boolean get() = activeDataSaverMode != "OFF"

    fun applyDataSaver(settings: WebSettings, mode: String) {
        val isExtreme = mode == "EXTREME"
        settings.blockNetworkImage = isExtreme
        settings.cacheMode = if (isExtreme) WebSettings.LOAD_CACHE_ELSE_NETWORK else WebSettings.LOAD_DEFAULT
    }

    fun updateDataSaver(mode: String) {
        activeDataSaverMode = mode
        pool.values.forEach { wv ->
            applyDataSaver(wv.settings, mode)
        }
    }

    private fun interceptLocalhostRequest(uri: Uri, request: WebResourceRequest?): WebResourceResponse? {
        return try {
            if (request?.method.equals("OPTIONS", ignoreCase = true)) {
                val headers = mutableMapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Access-Control-Allow-Methods" to "GET, POST, OPTIONS, HEAD",
                    "Access-Control-Allow-Headers" to "*",
                    "Cache-Control" to "no-cache, no-store, must-revalidate"
                )
                return WebResourceResponse("text/plain", "UTF-8", 200, "OK", headers, java.io.ByteArrayInputStream(ByteArray(0)))
            }

            val rawPath = uri.path?.removePrefix("/") ?: ""
            val pluginDir = File(bridge.getPluginDir())

            val targetFile = when {
                rawPath.isEmpty() || rawPath == "index.html" -> File(pluginDir, "ide/index.html")
                rawPath.startsWith("vault_") -> File(pluginDir, "ide/$rawPath")
                rawPath.startsWith("ide/") -> File(pluginDir, rawPath)
                else -> {
                    val ideCandidate = File(pluginDir, "ide/$rawPath")
                    if (ideCandidate.exists()) ideCandidate else File(pluginDir, rawPath)
                }
            }

            val finalFile = if (targetFile.isDirectory) File(targetFile, "index.html") else targetFile

            // Secure SPA Fallback Resolver
            val fileToServe = if (finalFile.exists() && finalFile.isFile) {
                finalFile
            } else {
                if (rawPath.startsWith("vault_")) {
                    val vaultName = rawPath.substringBefore("/")
                    val vaultIndex = File(pluginDir, "ide/$vaultName/index.html")
                    if (vaultIndex.exists() && vaultIndex.isFile) vaultIndex else File(pluginDir, "ide/index.html")
                } else {
                    File(pluginDir, "ide/index.html")
                }
            }

            if (fileToServe.exists() && fileToServe.isFile) {
                val mime = when (fileToServe.extension.lowercase(Locale.US)) {
                    "html", "htm" -> "text/html"
                    "js", "mjs" -> "application/javascript"
                    "css" -> "text/css"
                    "json" -> "application/json"
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "svg" -> "image/svg+xml"
                    "ico" -> "image/x-icon"
                    "wasm" -> "application/wasm"
                    "woff2" -> "font/woff2"
                    "woff" -> "font/woff"
                    "ttf" -> "font/ttf"
                    else -> "application/octet-stream"
                }

                val headers = mutableMapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Access-Control-Allow-Methods" to "GET, POST, OPTIONS, HEAD",
                    "Access-Control-Allow-Headers" to "*",
                    "Cache-Control" to "no-cache, no-store, must-revalidate"
                )

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                    WebResourceResponse(mime, "UTF-8", 200, "OK", headers, fileToServe.inputStream())
                } else {
                    WebResourceResponse(mime, "UTF-8", fileToServe.inputStream())
                }
            } else null
        } catch (e: Exception) {
            bridge.log("LOCAL_HOST_ERR", "Exception intercepting localhost request $uri: ${e.message}")
            null
        }
    }

    private fun interceptOfflineTailwindRequest(reqUrl: String): WebResourceResponse {
        val headers = mutableMapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "public, max-age=31536000"
        )
        val cacheDir = File(bridge.getPluginDir(), "cache").apply { mkdirs() }
        val cacheFile = File(cacheDir, "tailwindcss.js")
        if (cacheFile.exists() && cacheFile.length() > 1024L) {
            return try {
                WebResourceResponse("application/javascript", "UTF-8", 200, "OK", headers, cacheFile.inputStream())
            } catch (_: Exception) {
                WebResourceResponse("application/javascript", "UTF-8", 200, "OK", headers, java.io.ByteArrayInputStream(ByteArray(0)))
            }
        }
        try {
            val conn = (java.net.URL(reqUrl).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", mobileUA.ifEmpty { "Mozilla/5.0" })
            }
            if (conn.responseCode in 200..299) {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.size > 1024) {
                    val tmp = File(cacheDir, "tailwindcss.js.tmp")
                    tmp.writeBytes(bytes)
                    if (cacheFile.exists()) cacheFile.delete()
                    tmp.renameTo(cacheFile)
                    return WebResourceResponse("application/javascript", "UTF-8", 200, "OK", headers, java.io.ByteArrayInputStream(bytes))
                }
            }
        } catch (_: Exception) {}
        return WebResourceResponse(
            "application/javascript",
            "UTF-8",
            200,
            "OK",
            headers,
            java.io.ByteArrayInputStream("/* offline tailwind bypass */".toByteArray(Charsets.UTF_8))
        )
    }
    fun setTabDesktopMode(tabId: String, isDesktop: Boolean) {
        tabDesktopModes[tabId] = isDesktop
        val wv = pool[tabId] ?: return
        wv.settings.userAgentString = if (isDesktop) DESKTOP_USER_AGENT else mobileUA
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        if (isDesktop) {
            wv.evaluateJavascript(DESKTOP_VIEWPORT_SCRIPT, null)
        }
    }

    var isForceDarkWebPages: Boolean = false
    var localPort: Int = 8080

    fun applyForceDark(settings: WebSettings, enabled: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, enabled)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDark(
                settings,
                if (enabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
            )
        }
    }

    fun updateForceDark(enabled: Boolean) {
        isForceDarkWebPages = enabled
        pool.values.forEach { wv ->
            wv.setBackgroundColor(if (enabled) android.graphics.Color.parseColor("#1F2227") else android.graphics.Color.WHITE)
            applyForceDark(wv.settings, enabled)
        }
    }

    fun purgePending(containerLayout: FrameLayout?) {
        pendingPurge.forEach { (tabId, wv) ->
            cleanupTabResources(tabId, "tab_purged")
            try {
                wv.stopLoading()
                wv.onPause()
                containerLayout?.removeView(wv)
                wv.destroy()
            } catch (_: Exception) {}
        }
        pendingPurge.clear()
    }

    fun pruneHotPool(keepTabId: String, tabs: List<BrowserTab>, onTabStateSaved: (String, Bundle) -> Unit, containerLayout: FrameLayout?) {
        if (pool.size <= maxHotTabs) return

        // God-Mode VIP: AI Studio, ChatGPT & Gemini tabs are immune from hot pool eviction
        val tabsInPool = tabs.filter {
            it.id in pool.keys &&
            it.id != keepTabId &&
            !it.url.contains("aistudio.google.com") &&
            !it.url.contains("chatgpt.com") &&
            !it.url.contains("gemini.google.com") &&
            !it.url.contains("localhost:$localPort") &&
            !it.url.contains("127.0.0.1:$localPort")
        }.sortedWith(compareBy<BrowserTab> { it.isFavorite }.thenBy { it.lastAccessedTime })

        var numToEvict = pool.size - maxHotTabs
        for (tabToEvict in tabsInPool) {
            if (numToEvict <= 0) break
            val wv = pool.remove(tabToEvict.id)
            cleanupTabResources(tabToEvict.id, "evicted")
            if (wv != null) {
                val bundle = Bundle()
                wv.saveState(bundle)
                onTabStateSaved(tabToEvict.id, bundle)

                wv.stopLoading()
                wv.onPause()
                containerLayout?.removeView(wv)
                wv.destroy()
                numToEvict--
                bridge.log("HOT_POOL", "Evicted cold tab: ${tabToEvict.id} (${tabToEvict.title})")
            }
        }
        CookieManager.getInstance().flush()
    }

    fun evictColdTabsOnTrim(
        keepTabId: String,
        tabs: List<BrowserTab>,
        onTabStateSaved: (String, Bundle) -> Unit,
        containerLayout: FrameLayout?,
        maxNonAiTabs: Int
    ) {
        val nonAiTabsInPool = tabs.filter {
            it.id in pool.keys &&
            it.id != keepTabId &&
            !it.url.contains("aistudio.google.com") &&
            !it.url.contains("chatgpt.com") &&
            !it.url.contains("gemini.google.com") &&
            !it.url.contains("localhost:$localPort") &&
            !it.url.contains("127.0.0.1:$localPort")
        }.sortedWith(compareBy<BrowserTab> { it.isFavorite }.thenBy { it.lastAccessedTime })

        var numToEvict = nonAiTabsInPool.size - maxNonAiTabs.coerceAtLeast(0)
        if (numToEvict <= 0) return

        for (tabToEvict in nonAiTabsInPool) {
            if (numToEvict <= 0) break
            val wv = pool.remove(tabToEvict.id)
            cleanupTabResources(tabToEvict.id, "trim_evicted")
            if (wv != null) {
                val bundle = Bundle()
                wv.saveState(bundle)
                onTabStateSaved(tabToEvict.id, bundle)

                wv.stopLoading()
                wv.onPause()
                containerLayout?.removeView(wv)
                wv.destroy()
                numToEvict--
                bridge.log("HOT_POOL_TRIM", "Evicted cold tab on trim: ${tabToEvict.id} (${tabToEvict.title})")
            }
        }
        CookieManager.getInstance().flush()
    }

        fun hibernateIdleNonVipTabs(
        protectedTabIds: Set<String>,
        tabs: List<BrowserTab>,
        onTabStateSaved: (String, Bundle) -> Unit,
        containerLayout: FrameLayout?
    ): Int {
        var hibernated = 0
        val candidates = tabs.filter { tab ->
            tab.id in pool.keys &&
            tab.id !in protectedTabIds &&
            !tab.url.contains("aistudio.google.com") &&
            !tab.url.contains("chatgpt.com") &&
            !tab.url.contains("gemini.google.com") &&
            !tab.url.contains("localhost:$localPort") &&
            !tab.url.contains("127.0.0.1:$localPort") &&
            !tab.url.contains("/playbooks/")
        }

        for (tab in candidates) {
            val wv = pool.remove(tab.id) ?: continue
            cleanupTabResources(tab.id, "boost_hibernated")
            try {
                if (tab.url.isNotBlank() && tab.url != "about:blank") {
                    val bundle = Bundle()
                    wv.saveState(bundle)
                    onTabStateSaved(tab.id, bundle)
                }
                wv.stopLoading()
                wv.onPause()
                containerLayout?.removeView(wv)
                wv.destroy()
                hibernated++
                bridge.log("BOOST_SLEEP", "Hibernated idle tab: ${tab.id} (${tab.title})")
            } catch (_: Exception) {}
        }
        return hibernated
    }
    fun evictSelectedTabs(
        tabIds: Set<String>,
        tabs: List<BrowserTab>,
        onTabEvicted: (String) -> Unit,
        containerLayout: FrameLayout?
    ): Int {
        if (tabIds.isEmpty()) return 0
        var evicted = 0
        val targets = tabs.filter { it.id in tabIds && it.id in pool.keys }
        for (tab in targets) {
            val wv = pool.remove(tab.id) ?: continue
            cleanupTabResources(tab.id, "manual_evicted")
            try {
                wv.stopLoading()
                wv.onPause()
                containerLayout?.removeView(wv)
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.loadUrl("about:blank")
                wv.destroy()
                onTabEvicted(tab.id)
                evicted++
                bridge.log("TAB_EVICT", "Manually evicted tab from RAM: ${tab.id} (${tab.title})")
            } catch (_: Exception) {}
        }
        if (evicted > 0) {
            try { CookieManager.getInstance().flush() } catch (_: Exception) {}
        }
        return evicted
    }
    fun nukeAllTabs(containerLayout: FrameLayout?): Int {
        var nuked = 0
        val allTabIds = pool.keys.toList()
        for (tabId in allTabIds) {
            val wv = pool.remove(tabId) ?: continue
            cleanupTabResources(tabId, "nuclear_boost")
            try {
                wv.stopLoading()
                wv.onPause()
                wv.clearCache(false)
                wv.clearHistory()
                containerLayout?.removeView(wv)
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.loadUrl("about:blank")
                wv.destroy()
                nuked++
            } catch (_: Exception) {}
        }
        val pendingIds = pendingPurge.keys.toList()
        for (pId in pendingIds) {
            val pwv = pendingPurge.remove(pId) ?: continue
            cleanupTabResources(pId, "nuclear_boost_pending")
            try {
                pwv.stopLoading()
                pwv.onPause()
                pwv.clearCache(false)
                pwv.clearHistory()
                containerLayout?.removeView(pwv)
                (pwv.parent as? ViewGroup)?.removeView(pwv)
                pwv.loadUrl("about:blank")
                pwv.destroy()
                nuked++
            } catch (_: Exception) {}
        }
        containerLayout?.removeAllViews()
        tabDesktopModes.clear()
        tabLabBridges.clear()
        return nuked
    }
@SuppressLint("SetJavaScriptEnabled")
    fun createConfiguredWebView(
        tabId: String,
        initialUrl: String,
        savedState: Bundle?,
        profileId: String,
        isDesktop: Boolean,
        listener: WebViewEventListener
    ): WebView {
        fun extractHostSafe(u: String?): String {
            if (u.isNullOrBlank() || u == "about:blank") return ""
            return try { Uri.parse(u).host?.lowercase(Locale.US) ?: "" } catch (_: Exception) { "" }
        }
        var currentPageHost = extractHostSafe(initialUrl)

        val webView = WebView(context).apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try {
                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                } catch (_: Exception) {}
            }
            setBackgroundColor(if (isForceDarkWebPages) android.graphics.Color.parseColor("#1F2227") else android.graphics.Color.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN,
                    android.view.MotionEvent.ACTION_MOVE -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }

            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(this, AI_STUDIO_WIRE_INTERCEPTOR_SCRIPT, setOf("https://aistudio.google.com"))
                    WebViewCompat.addDocumentStartJavaScript(this, CHATGPT_WIRE_INTERCEPTOR_SCRIPT, setOf("https://chatgpt.com"))
                    WebViewCompat.addDocumentStartJavaScript(this, GEMINI_WIRE_INTERCEPTOR_SCRIPT, setOf("https://gemini.google.com"))
                } catch (e: Exception) {
                    bridge.log("WIRE_SETUP_ERR", "Pool addDocumentStartJavaScript (wire) failed: ${e.message}")
                }
                try {
                    WebViewCompat.addDocumentStartJavaScript(this, AI_STUDIO_HEADLESS_TURBO_SCRIPT, setOf("https://aistudio.google.com"))
                } catch (_: Exception) {}
                try {
                    WebViewCompat.addDocumentStartJavaScript(this, BLOB_INTERCEPTOR_SCRIPT, setOf("*"))
                    WebViewCompat.addDocumentStartJavaScript(this, BACKGROUND_MEDIA_SCRIPT, setOf("*"))
                    WebViewCompat.addDocumentStartJavaScript(this, SCREEN_ORIENTATION_POLYFILL, setOf("*"))
                } catch (_: Exception) {}
            }

            if (profileId != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                try {
                    val profileStore = ProfileStore.getInstance()
                    val profile = profileStore.getOrCreateProfile(profileId)
                    WebViewCompat.setProfile(this, profileId)
                    profile.cookieManager.setAcceptCookie(true)
                    profile.cookieManager.setAcceptThirdPartyCookies(this, true)
                } catch (e: Exception) {
                    bridge.log("PROFILE_WARN", "Could not set profile '$profileId': ${e.message}")
                }
            } else {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            }

            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                listener.onDownloadTriggered(this, url, userAgent, contentDisposition, mimeType)
            }

            val blobBridge = OmniBlobBridge(
                onBlobReceived = { base64Data, mime, filename ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onBlobReceived(base64Data, mime, filename)
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) }
            )
            addJavascriptInterface(blobBridge, "OmniBlobDownloader")

            val mediaBridge = com.omni.plugin.browser.models.OmniMediaBridge(
                onMediaStateChanged = { title, artist, isPlaying ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onMediaStateChanged(tabId, title, artist, isPlaying)
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) }
            )
            addJavascriptInterface(mediaBridge, "OmniMediaBridge")

            val clipboardBridge = com.omni.plugin.browser.models.OmniClipboardBridge(bridge)
            addJavascriptInterface(clipboardBridge, "OmniClipboardBridge")

            val pythonBridge = com.omni.plugin.browser.models.OmniPythonBridge(bridge) { code ->
                listener.onLivePythonRequested(tabId, code)
            }
            addJavascriptInterface(pythonBridge, "OmniPythonBridge")

            val analyticsBridge = com.omni.plugin.browser.models.OmniAnalyticsBridge(
                onPromptSent = { pId ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onAiPromptSent(pId)
                    }
                },
                onQuotaHit = { pId, qType, reason ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onAiQuotaHit(pId, reason, qType)
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) },
                onVerificationLock = { pId, reason ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onAiVerificationLock(pId, reason)
                    }
                }
            )
            addJavascriptInterface(analyticsBridge, "OmniAnalyticsBridge")

            val focusBridge = com.omni.plugin.browser.models.OmniFocusBridge(
                onViolation = {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onFocusViolation(tabId)
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) }
            )
            addJavascriptInterface(focusBridge, "OmniFocusBridge")

            val studioLabBridge = com.omni.plugin.browser.models.OmniStudioLabBridge(
                context = context,
                bridge = bridge,
                automator = com.omni.plugin.browser.engine.AiStudioAutomator(context, bridge),
                chatGptAutomator = com.omni.plugin.browser.engine.ChatGptAutomator(context, bridge),
                geminiAutomator = com.omni.plugin.browser.engine.GeminiAutomator(context, bridge),
                onIdePull = { project, files, onRes ->
                    listener.onPlaybookFilePullRequested(project, files, onRes)
                },
                onIdeCommit = { xml, onRes ->
                    listener.onPlaybookCxpCommitRequested(xml, onRes)
                },
                scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main),
                getActiveWebView = { this@apply },
                onPipelineStateChanged = { active ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onPlaybookPipelineStateChanged(tabId, active)
                    }
                },
                onOpenTab = { url, profId ->
                    listener.onOpenTabWithProfileRequested(url, profId)
                },
                onOpenAgentTab = { sId, url, profId ->
                    listener.onOpenOrReuseAgentTab(sId, url, profId)
                }
            )
            addJavascriptInterface(studioLabBridge, "__OmniStudioLabBridge")
            tabLabBridges[tabId] = studioLabBridge

            val ideBridge = com.omni.plugin.browser.models.OmniIdeBridge(
                onCxpDispatched = { xml ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onCxpDispatched(xml)
                    }
                },
                onPatchReported = { status, details ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onPatchReported(status, details)
                    }
                },
                onFilePullRequested = { xml ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onFilePullRequested(tabId, xml)
                    }
                },
                onFilesPulled = { dumpText, fileCount ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onFilesPulled(dumpText, fileCount)
                    }
                },
                onSyncFavoriteIde = { content ->
                    listener.onSyncFavoriteIde(content)
                },
                onGenerationActive = { isGenerating ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onAiGenerationStateChanged(tabId, isGenerating)
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) }
            )
            addJavascriptInterface(ideBridge, "OmniIdeBridge")
            val voiceBridge = com.omni.plugin.browser.models.OmniVoiceBridge(
                onSpeak = { text, turnId, isAuto ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onVoiceReadRequested(tabId, text, turnId, isAuto)
                    }
                },
                onStop = {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onVoiceStopRequested()
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) }
            )
            addJavascriptInterface(voiceBridge, "OmniVoiceBridge")
            val orientationBridge = com.omni.plugin.browser.models.OmniOrientationBridge(
                onLockOrientation = { orientation ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onOrientationLockRequested(tabId, orientation)
                    }
                },
                onUnlockOrientation = {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onOrientationUnlockRequested(tabId)
                    }
                },
                onLog = { tag, msg -> bridge.log(tag, msg) }
            )
            addJavascriptInterface(orientationBridge, "OmniOrientationBridge")

            val rawUA = settings.userAgentString
            val cleanMobileUA = rawUA.replace("; wv", "").replace(Regex("Version/[0-9.]+ "), "")
            mobileUA = cleanMobileUA
            tabDesktopModes[tabId] = isDesktop
            settings.userAgentString = if (isDesktop) DESKTOP_USER_AGENT else cleanMobileUA
            applyForceDark(settings, isForceDarkWebPages)
            applyDataSaver(settings, activeDataSaverMode)

            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?
                ): Boolean {
                    if (resultMsg == null) return false
                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                    
                    // Request a synchronously attached WebView from the Host UI to retain window.opener
                    val newWv = listener.onCreateWindowRequested(tabId)
                    if (newWv != null) {
                        transport.webView = newWv
                        resultMsg.sendToTarget()
                        return true
                    }
                    return false
                }

                override fun onCloseWindow(window: WebView?) {
                    super.onCloseWindow(window)
                    // Allows popup tabs to gracefully close themselves via JavaScript (window.close)
                    val tabIdToClose = pool.entries.find { it.value == window }?.key
                    if (tabIdToClose != null) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            listener.onCloseTabRequested(tabIdToClose)
                        }
                    }
                }

                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    listener.onProgressChanged(tabId, newProgress)
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrEmpty()) {
                        listener.onReceivedTitle(tabId, title)
                    }
                }

                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    // Purged all noisy webview console and error spam to keep bridge logs completely clean
                    return true
                }

                override fun onPermissionRequest(request: PermissionRequest?) {
                    if (request == null) return
                    val resources = request.resources
                    val needsAudio = resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    val needsVideo = resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)

                    val requiredPermissions = mutableListOf<String>()
                    if (needsAudio && !bridge.hasPermission(android.Manifest.permission.RECORD_AUDIO)) {
                        requiredPermissions.add(android.Manifest.permission.RECORD_AUDIO)
                    }
                    if (needsVideo && !bridge.hasPermission(android.Manifest.permission.CAMERA)) {
                        requiredPermissions.add(android.Manifest.permission.CAMERA)
                    }

                    if (requiredPermissions.isNotEmpty()) {
                        bridge.requestPermissions(requiredPermissions.toTypedArray()) { result ->
                            val audioGranted = !needsAudio || result[android.Manifest.permission.RECORD_AUDIO] == true
                            val videoGranted = !needsVideo || result[android.Manifest.permission.CAMERA] == true

                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                if (audioGranted && videoGranted) {
                                    bridge.log("PERM_GRANT", "Granted WebKit permissions for tab [$tabId]: ${resources.joinToString()}")
                                    request.grant(resources)
                                } else {
                                    bridge.log("PERM_DENY", "Denied WebKit permissions for tab [$tabId] (OS permission rejected)")
                                    request.deny()
                                }
                            }
                        }
                    } else {
                        bridge.log("PERM_GRANT", "Auto-granted WebKit permissions (OS permits held): ${resources.joinToString()}")
                        request.grant(resources)
                    }
                }

                override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                    callback?.invoke(origin, true, false)
                }

                override fun onShowFileChooser(
                    view: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    listener.onOpenFileChooser(filePathCallback, fileChooserParams)
                    return true
                }

                override fun onShowCustomView(view: android.view.View?, callback: CustomViewCallback?) {
                    if (view == null || callback == null) {
                        super.onShowCustomView(view, callback)
                        return
                    }
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onShowCustomView(tabId, view, callback)
                    }
                }

                override fun onHideCustomView() {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onHideCustomView(tabId)
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false

                    // Omni Shield Hardcoded Interception
                    if (isOmniShieldBlocked(url, context)) {
                        bridge.log("OMNI_SHIELD", "🛑 Blocked explicit URL: $url")
                        bridge.showToast("🛡️ Omni Shield: Explicit Content Blocked")
                        view?.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
                        return true
                    }

                    val isMainFrame = request.isForMainFrame
                    if (isMainFrame) {
                        extractHostSafe(url).takeIf { it.isNotEmpty() }?.let { currentPageHost = it }
                    }

                    // Subframes & iframes (such as Conduit IDE live preview) must render in-memory blobs freely
                    if (!isMainFrame) {
                        return false
                    }

                    if (url.startsWith("blob:") || url.startsWith("data:")) {
                        listener.onDownloadTriggered(view ?: this@apply, url, settings.userAgentString, "", "")
                        return true
                    }
                    return listener.onExternalUri(url, view)
                }

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val reqUri = request?.url ?: return super.shouldInterceptRequest(view, request)
                    val host = reqUri.host?.lowercase(Locale.US) ?: ""

                    // Omni Shield Hardcoded Network Blackhole
                    if (isOmniShieldBlocked(reqUri.toString(), context)) {
                        bridge.log("OMNI_SHIELD", "🛑 Blackholed adult network request: $reqUri")
                        return WebResourceResponse("text/html", "UTF-8", 403, "Forbidden", emptyMap(), OMNI_SHIELD_BLOCKED_HTML.byteInputStream())
                    }
                    val port = if (reqUri.port != -1) reqUri.port else 80

                    if ((host == "localhost" || host == "127.0.0.1") && port == localPort) {
                        return interceptLocalhostRequest(reqUri, request)
                    }
                    if (!request.isForMainFrame && host == "cdn.tailwindcss.com" &&
                        (currentPageHost == "localhost" || currentPageHost == "127.0.0.1" ||
                            (request.requestHeaders["Referer"]?.contains("localhost") == true))
                    ) {
                        return interceptOfflineTailwindRequest(reqUri.toString())
                    }

                    // Site Cache Vault Interception (Immutable & ETag-Revalidated Assets)
                    val cacheMgr = siteCacheManager
                    if (cacheMgr != null && !request.isForMainFrame) {
                        val cachedResp = cacheMgr.interceptRequest(request, currentPageHost.ifEmpty { host }, profileId)
                        if (cachedResp != null) {
                            return cachedResp
                        }
                    }
                    if (isDataSaverActive) {
                        val reqUrl = reqUri.toString().lowercase(Locale.US)
                        // God-Mode VIP: Never throttle or block AI Studio, ChatGPT or Gemini streaming traffic
                        if (host.contains("aistudio.google.com") || host.contains("alkalimakersuite") || reqUrl.contains("generativelanguage") ||
                            host.contains("chatgpt.com") || host.contains("oaistatic.com") || host.contains("openai.com") ||
                            host.contains("gemini.google.com") || host.contains("gemini.gstatic.com") || host.contains("waa-pa.clients6.google.com")) {
                            return super.shouldInterceptRequest(view, request)
                        }

                        val path = reqUri.path?.lowercase(Locale.US) ?: ""
                        val urlStr = reqUri.toString().lowercase(Locale.US)

                        // 1. Block heavy web fonts (.woff2, .woff, .ttf, .otf)
                        if (path.endsWith(".woff2") || path.endsWith(".woff") || path.endsWith(".ttf") || path.endsWith(".otf")) {
                            return WebResourceResponse("text/plain", "UTF-8", 200, "OK", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        }

                        // 2. Block heavy media video/audio chunks
                        if (path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m4v") || path.endsWith(".mp3") || path.endsWith(".ogg")) {
                            return WebResourceResponse("text/plain", "UTF-8", 200, "OK", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        }

                        // 3. Block ad trackers, analytics & telemetry scripts
                        if (host.contains("google-analytics.com") ||
                            host.contains("googletagmanager.com") ||
                            host.contains("doubleclick.net") ||
                            host.contains("adservice.google.") ||
                            host.contains("pagead2.googlesyndication.com") ||
                            host.contains("facebook.net") ||
                            host.contains("clarity.ms") ||
                            host.contains("scorecardresearch.com") ||
                            host.contains("hotjar.com") ||
                            host.contains("criteo.com") ||
                            host.contains("taboola.com") ||
                            host.contains("outbrain.com") ||
                            urlStr.contains("/adsystem/") ||
                            urlStr.contains("/adserver/") ||
                            urlStr.contains("ads.min.js")
                        ) {
                            return WebResourceResponse("text/plain", "UTF-8", 200, "OK", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        }
                    }

                    return super.shouldInterceptRequest(view, request)
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    bridge.log("RENDER_CRASH", "Chromium render process terminated for tab [$tabId] (didCrash: ${detail?.didCrash()})")
                    pool.remove(tabId)
                    cleanupTabResources(tabId, "render_gone")
                    try {
                        (view?.parent as? ViewGroup)?.removeView(view)
                        view?.destroy()
                    } catch (_: Exception) {}
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        listener.onRenderProcessKilled(tabId)
                    }
                    return true
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: android.net.http.SslError?) {
                    val errUrl = error?.url ?: view?.url ?: ""
                    val host = try { Uri.parse(errUrl).host?.lowercase(Locale.US) ?: "" } catch (_: Exception) { "" }
                    if (host == "localhost" || host == "127.0.0.1") {
                        handler?.proceed()
                    } else {
                        bridge.log("SSL_BLOCKED", "Cancelled invalid SSL certificate on external host: $errUrl")
                        handler?.cancel()
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (url != null && url != "about:blank") {
                        extractHostSafe(url).takeIf { it.isNotEmpty() }?.let { currentPageHost = it }
                        listener.onUrlChanged(tabId, url, view?.canGoBack() ?: false, view?.canGoForward() ?: false)
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    if (!url.isNullOrBlank() && url != "about:blank") {
                        cleanupTabResources(tabId, "navigated")
                    }
                    if (url != null && (url.contains("accounts.google.com") || url.contains("/auth/") || url.contains("oauth", ignoreCase = true) || url.contains("access_token="))) {
                        view?.settings?.cacheMode = WebSettings.LOAD_DEFAULT
                    }
                    extractHostSafe(url).takeIf { it.isNotEmpty() }?.let { currentPageHost = it }
                    if (url != null) listener.onPageStarted(tabId, url)
                    if (url != null && url.contains("aistudio.google.com")) {
                        view?.evaluateJavascript("window.__omniProfileId = ${org.json.JSONObject.quote(profileId)};", null)
                    }
                    if (url != null && url.contains("aistudio.google.com")) {
                        view?.evaluateJavascript(AI_STUDIO_HEADLESS_TURBO_SCRIPT, null)
                    }
                    view?.evaluateJavascript(BOT_BYPASS_POLYFILL, null)
                    view?.evaluateJavascript(BLOB_INTERCEPTOR_SCRIPT, null)
                    view?.evaluateJavascript(BACKGROUND_MEDIA_SCRIPT, null)
                    view?.evaluateJavascript(SCREEN_ORIENTATION_POLYFILL, null)
                    if (url != null && (url.contains("localhost:$localPort") || url.contains("127.0.0.1:$localPort"))) {
                        view?.evaluateJavascript(PLAYBOOK_KEEPALIVE_SCRIPT, null)
                    }
                    view?.evaluateJavascript(OMNI_STUDIO_LAB_CLIENT_SCRIPT, null)
                    if (url != null && (url.contains("localhost:$localPort") || url.contains("127.0.0.1:$localPort"))) {
                        view?.evaluateJavascript(PLAYBOOK_KEEPALIVE_SCRIPT, null)
                    }
                    if (tabDesktopModes[tabId] == true) {
                        view?.evaluateJavascript(DESKTOP_VIEWPORT_SCRIPT, null)
                    }
                    if (url != null && !url.contains("aistudio.google.com") && !url.contains("chatgpt.com") && !url.contains("gemini.google.com") && !url.contains("localhost") && url != "about:blank") {
                        view?.evaluateJavascript(com.omni.plugin.browser.utils.buildFocusWatchdogScript(), null)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    extractHostSafe(url).takeIf { it.isNotEmpty() }?.let { currentPageHost = it }
                    if (url != null) listener.onPageFinished(tabId, url)
                    if (url != null && url.contains("aistudio.google.com")) {
                        view?.evaluateJavascript("window.__omniProfileId = ${org.json.JSONObject.quote(profileId)};", null)
                        view?.evaluateJavascript(AI_STUDIO_READ_ALOUD_SCRIPT, null)
                    }
                    view?.evaluateJavascript(BLOB_INTERCEPTOR_SCRIPT, null)
                    view?.evaluateJavascript(BACKGROUND_MEDIA_SCRIPT, null)
                    if (tabDesktopModes[tabId] == true) {
                        view?.evaluateJavascript(DESKTOP_VIEWPORT_SCRIPT, null)
                    }
                    if (url != null && !url.contains("aistudio.google.com") && !url.contains("chatgpt.com") && !url.contains("gemini.google.com") && !url.contains("localhost") && url != "about:blank") {
                        view?.evaluateJavascript(com.omni.plugin.browser.utils.buildFocusWatchdogScript(), null)
                    }
                    val colorSchemeScript = if (isForceDarkWebPages) {
                        "try { document.querySelector('meta[name=\"color-scheme\"]')?.setAttribute('content', 'dark'); } catch(_) {}"
                    } else {
                        "try { var m = document.querySelector('meta[name=\"color-scheme\"]'); if (!m) { m = document.createElement('meta'); m.name = 'color-scheme'; (document.head || document.documentElement).appendChild(m); } m.content = 'light'; } catch(_) {}"
                    }
                    view?.evaluateJavascript(colorSchemeScript, null)
                    if (isDataSaverActive) {
                        view?.evaluateJavascript(DATA_SAVER_POLYFILL, null)
                    }
                    if (profileId != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        try {
                            ProfileStore.getInstance().getOrCreateProfile(profileId).cookieManager.flush()
                        } catch (_: Exception) {}
                    } else {
                        CookieManager.getInstance().flush()
                    }
                }
            }

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                allowFileAccessFromFileURLs = true
                allowUniversalAccessFromFileURLs = true
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false

                try {
                    val method = javaClass.getMethod("setRequestedWithHeaderOriginAllowList", Set::class.java)
                    method.invoke(this, emptySet<String>())
                } catch (_: Exception) {}
            }
        }

        if (savedState != null) {
            webView.restoreState(savedState)
        } else if (initialUrl.isNotEmpty() && initialUrl != "about:blank") {
            webView.loadUrl(initialUrl)
        }
        return webView
    }
}