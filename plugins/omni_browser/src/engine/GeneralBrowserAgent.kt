package com.omni.plugin.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.utils.BOT_BYPASS_POLYFILL
import com.omni.plugin.browser.utils.DESKTOP_USER_AGENT
import com.omni.plugin.browser.utils.DESKTOP_VIEWPORT_SCRIPT
import com.omni.plugin.browser.utils.OMNI_SHIELD_BLOCKED_HTML
import com.omni.plugin.browser.utils.PLAYBOOK_KEEPALIVE_SCRIPT
import com.omni.plugin.browser.utils.isOmniShieldBlocked
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

data class WebAgentSession(
    val sessionId: String,
    val profileId: String,
    val webView: WebView,
    val isDesktop: Boolean = false,
    @Volatile var currentUrl: String = "about:blank",
    @Volatile var pageTitle: String = "",
    @Volatile var isPageLoading: Boolean = false,
    @Volatile var isAborted: Boolean = false,
    @Volatile var isRunningGoal: Boolean = false,
    @Volatile var isPaused: Boolean = false,
    @Volatile var stopRunRequested: Boolean = false,
    @Volatile var isStreaming: Boolean = false,
    @Volatile var stepCount: Int = 0,
    @Volatile var lastActiveAtMs: Long = System.currentTimeMillis(),
    @Volatile var lastHumanReason: String = "",
    @Volatile var humanPauseDismissedForUrl: String = "",
    var pendingPageLoadDeferred: CompletableDeferred<Boolean>? = null,
    var streamJob: Job? = null,
    var runJob: Job? = null
)

/**
 * Open, provider-agnostic General Browser Agent SDK v2 for Omni Browser.
 * Features:
 * - Isolated multi-profile WebViews + keepalive + strict localhost-only SSL bypass
 * - On-device Secret Shield redaction
 * - Viewport-first Shadow DOM eyes + full-page keyword `find` action
 * - On-demand AI `screenshot` action (lightweight by default, visual when needed)
 * - Direct interactive touch / scroll / typing / key dispatch for live preview takeover
 * - Smart CAPTCHA/login detection with per-URL resume memory
 */
class GeneralBrowserAgent(
    private val context: Context,
    private val bridge: HostBridge
) {
    companion object {
        val liveWebViews = CopyOnWriteArraySet<WebView>()
        val activeSessions = ConcurrentHashMap<String, WebAgentSession>()

        @Volatile
        var onLivePoolChanged: (() -> Unit)? = null

        @Volatile
        private var discoveredGroqModel: String? = null

        private val SECRET_REGEXES = listOf(
            Regex("""\bsk-[A-Za-z0-9_\-]{16,}\b"""),
            Regex("""\bAIza[0-9A-Za-z_\-]{25,}\b"""),
            Regex("""\bgsk_[A-Za-z0-9]{18,}\b"""),
            Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}\b"""),
            Regex("""\bgithub_pat_[A-Za-z0-9_]{20,}\b"""),
            Regex("""\bxox[baprs]-[A-Za-z0-9\-]{16,}\b"""),
            Regex("""\beyJ[A-Za-z0-9_\-]{15,}\.[A-Za-z0-9_\-]{15,}\.[A-Za-z0-9_\-]{10,}\b"""),
            Regex("""(?i)\bBearer\s+[A-Za-z0-9\-_\.]{20,}\b""")
        )

        fun redactSecrets(input: String): String {
            var out = input
            for (rx in SECRET_REGEXES) {
                out = rx.replace(out, "[REDACTED_SECRET]")
            }
            return out
        }

        fun destroyWebViewSafely(wv: WebView) {
            liveWebViews.remove(wv)
            try { wv.stopLoading() } catch (_: Exception) {}
            try { wv.onPause() } catch (_: Exception) {}
            try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (_: Exception) {}
            try { wv.loadUrl("about:blank") } catch (_: Exception) {}
            try { wv.clearHistory() } catch (_: Exception) {}
            try { wv.destroy() } catch (_: Exception) {}
        }

        fun nukeAllWebViews(bridge: HostBridge? = null): Int {
            val allSessions = activeSessions.values.toList()
            allSessions.forEach { s ->
                s.isAborted = true
                s.stopRunRequested = true
                s.isStreaming = false
                s.streamJob?.cancel()
                s.runJob?.cancel()
                s.pendingPageLoadDeferred?.complete(false)
                activeSessions.remove(s.sessionId)
            }
            val wvs = (liveWebViews.toList() + allSessions.map { it.webView }).distinct()
            var count = 0
            wvs.forEach { wv ->
                destroyWebViewSafely(wv)
                count++
            }
            liveWebViews.clear()
            onLivePoolChanged?.invoke()
            if (count > 0) {
                bridge?.log("WEB_AGENT", "Nuked $count WebAgent WebView(s)")
            }
            return count
        }

        private fun isLocalHost(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            return try {
                val h = Uri.parse(url).host?.lowercase(Locale.US) ?: ""
                h == "localhost" || h == "127.0.0.1"
            } catch (_: Exception) {
                false
            }
        }
    }

    val sessions = ConcurrentHashMap<String, WebAgentSession>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sdkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @SuppressLint("SetJavaScriptEnabled")
    fun createSession(
        profileId: String = "default",
        startUrl: String = "about:blank",
        widthPx: Int = 0,
        heightPx: Int = 0,
        desktopMode: Boolean = false,
        onReady: (sessionId: String?, error: String?) -> Unit
    ) {
        mainHandler.post {
            try {
                val cleanProf = profileId.trim().ifEmpty { "default" }
                val cleanUrl = startUrl.trim().ifEmpty { "about:blank" }
                if (cleanUrl != "about:blank" && isOmniShieldBlocked(cleanUrl, context)) {
                    onReady(null, "URL blocked by Omni Shield")
                    return@post
                }

                val sessionId = "wa_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                val dm = context.resources.displayMetrics
                val w = (if (widthPx > 0) widthPx else dm.widthPixels).coerceIn(360, 1440)
                val h = (if (heightPx > 0) heightPx else dm.heightPixels).coerceIn(480, 2560)

                val wv = WebView(context.applicationContext)
                val session = WebAgentSession(
                    sessionId = sessionId,
                    profileId = cleanProf,
                    webView = wv,
                    isDesktop = desktopMode,
                    currentUrl = cleanUrl
                )

                wv.apply {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        try {
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                        } catch (_: Exception) {}
                    }
                    layoutParams = ViewGroup.LayoutParams(w, h)
                    measure(
                        android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, w, h)

                    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                        try {
                            WebViewCompat.addDocumentStartJavaScript(this, PLAYBOOK_KEEPALIVE_SCRIPT, setOf("*"))
                            WebViewCompat.addDocumentStartJavaScript(this, BOT_BYPASS_POLYFILL, setOf("*"))
                        } catch (_: Exception) {}
                    }

                    if (cleanProf != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        try {
                            val profile = ProfileStore.getInstance().getOrCreateProfile(cleanProf)
                            WebViewCompat.setProfile(this, cleanProf)
                            profile.cookieManager.setAcceptCookie(true)
                            profile.cookieManager.setAcceptThirdPartyCookies(this, true)
                        } catch (e: Exception) {
                            bridge.log("WEB_AGENT_WARN", "Profile '$cleanProf' attach warning: ${e.message}")
                        }
                    } else {
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    }

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mediaPlaybackRequiresUserGesture = true
                        setGeolocationEnabled(false)
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        val rawUA = userAgentString
                        val cleanMobileUA = rawUA.replace("; wv", "").replace(Regex("Version/[0-9.]+ "), "")
                        userAgentString = if (desktopMode) DESKTOP_USER_AGENT else cleanMobileUA
                        try {
                            val method = javaClass.getMethod("setRequestedWithHeaderOriginAllowList", Set::class.java)
                            method.invoke(this, emptySet<String>())
                        } catch (_: Exception) {}
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            if (!title.isNullOrBlank()) session.pageTitle = title
                        }

                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val reqUrl = request?.url?.toString() ?: return false
                            if (isOmniShieldBlocked(reqUrl, context)) {
                                view?.loadDataWithBaseURL(null, OMNI_SHIELD_BLOCKED_HTML, "text/html", "UTF-8", null)
                                return true
                            }
                            return false
                        }

                        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: android.net.http.SslError?) {
                            val errUrl = error?.url ?: view?.url ?: ""
                            if (isLocalHost(errUrl)) {
                                handler?.proceed()
                            } else {
                                bridge.log("WEB_AGENT_SSL", "Blocked invalid SSL certificate for: $errUrl")
                                handler?.cancel()
                            }
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            session.isPageLoading = true
                            if (!url.isNullOrBlank()) session.currentUrl = url
                            session.lastActiveAtMs = System.currentTimeMillis()
                            view?.evaluateJavascript(PLAYBOOK_KEEPALIVE_SCRIPT, null)
                            view?.evaluateJavascript(BOT_BYPASS_POLYFILL, null)
                            if (desktopMode) view?.evaluateJavascript(DESKTOP_VIEWPORT_SCRIPT, null)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            session.isPageLoading = false
                            if (!url.isNullOrBlank()) session.currentUrl = url
                            session.pageTitle = view?.title ?: session.pageTitle
                            session.lastActiveAtMs = System.currentTimeMillis()
                            if (desktopMode) view?.evaluateJavascript(DESKTOP_VIEWPORT_SCRIPT, null)
                            if (cleanProf != "default" && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                                try { ProfileStore.getInstance().getOrCreateProfile(cleanProf).cookieManager.flush() } catch (_: Exception) {}
                            } else {
                                try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                            }
                            session.pendingPageLoadDeferred?.complete(true)
                            session.pendingPageLoadDeferred = null
                        }

                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                session.isPageLoading = false
                                session.pendingPageLoadDeferred?.complete(false)
                                session.pendingPageLoadDeferred = null
                            }
                        }

                        override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                            bridge.log("WEB_AGENT_CRASH", "Renderer died for [$sessionId] (didCrash=${detail?.didCrash()})")
                            session.isAborted = true
                            session.stopRunRequested = true
                            session.isStreaming = false
                            session.pendingPageLoadDeferred?.complete(false)
                            closeSession(sessionId)
                            return true
                        }
                    }
                }

                sessions[sessionId] = session
                activeSessions[sessionId] = session
                liveWebViews.add(wv)
                onLivePoolChanged?.invoke()
                bridge.startForegroundTask("Omni Web Agent", "Active agent session(s): ${activeSessions.size}")
                bridge.log("WEB_AGENT", "Created session [$sessionId] profile='$cleanProf' startUrl='$cleanUrl'")

                wv.onResume()
                wv.resumeTimers()

                if (cleanUrl != "about:blank") {
                    navigate(sessionId, cleanUrl, 18_000L) { _, _ ->
                        onReady(sessionId, null)
                    }
                } else {
                    onReady(sessionId, null)
                }
            } catch (e: Exception) {
                bridge.log("WEB_AGENT_ERR", "createSession failed: ${e.message}")
                onReady(null, e.message ?: "Failed creating WebAgent session")
            }
        }
    }

    fun navigate(
        sessionId: String,
        rawUrl: String,
        timeoutMs: Long = 20_000L,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        val trimmed = rawUrl.trim()
        val url = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed == "about:blank" -> trimmed
            else -> "https://$trimmed"
        }
        if (url != "about:blank" && isOmniShieldBlocked(url, context)) {
            onDone(null, "URL blocked by Omni Shield")
            return
        }

        val deferred = CompletableDeferred<Boolean>()
        session.lastActiveAtMs = System.currentTimeMillis()
        mainHandler.post {
            session.pendingPageLoadDeferred?.complete(false)
            session.pendingPageLoadDeferred = deferred
            session.isPageLoading = true
            session.currentUrl = url
            session.humanPauseDismissedForUrl = ""
            session.webView.onResume()
            session.webView.loadUrl(url)
        }

        sdkScope.launch {
            val loaded = withTimeoutOrNull(timeoutMs.coerceIn(2_000L, 60_000L)) { deferred.await() } ?: false
            delay(450)
            val res = JSONObject().apply {
                put("ok", loaded)
                put("timedOut", !loaded)
                put("url", session.currentUrl)
                put("title", session.pageTitle)
            }
            mainHandler.post { onDone(res, null) }
        }
    }

    fun observe(
        sessionId: String,
        redactSecrets: Boolean = true,
        includeScreenshot: Boolean = false,
        screenshotQuality: Int = 62,
        maxWidth: Int = 720,
        maxTextChars: Int = 9000,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        session.lastActiveAtMs = System.currentTimeMillis()
        val js = buildObserveScript(redactSecrets, maxTextChars.coerceIn(500, 24_000))
        mainHandler.post {
            session.webView.onResume()
            session.webView.evaluateJavascript(js) { raw ->
                sdkScope.launch {
                    try {
                        val decoded = unquoteEvalResult(raw)
                        val obs = if (decoded.startsWith("{")) JSONObject(decoded) else JSONObject().put("raw", decoded)
                        if (redactSecrets) {
                            obs.put("text", Companion.redactSecrets(obs.optString("text", "")))
                            val elems = obs.optJSONArray("elements")
                            if (elems != null) {
                                for (i in 0 until elems.length()) {
                                    val el = elems.optJSONObject(i) ?: continue
                                    if (el.has("text")) el.put("text", Companion.redactSecrets(el.optString("text", "")))
                                    if (el.has("value")) el.put("value", Companion.redactSecrets(el.optString("value", "")))
                                }
                            }
                        }
                        if (obs.optBoolean("needsHuman", false)) {
                            session.lastHumanReason = obs.optString("humanReason", "Human interaction required")
                        }
                        obs.put("sessionId", sessionId)
                        obs.put("profileId", session.profileId)
                        obs.put("timestamp", System.currentTimeMillis())

                        if (includeScreenshot) {
                            val frame = captureFrameSuspend(session, screenshotQuality, maxWidth)
                            if (!frame.isNullOrEmpty()) obs.put("screenshot", frame)
                        }
                        mainHandler.post { onDone(obs, null) }
                    } catch (e: Exception) {
                        mainHandler.post { onDone(null, "Observe failed: ${e.message}") }
                    }
                }
            }
        }
    }

    fun sendTouch(
        sessionId: String,
        normX: Float,
        normY: Float,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        mainHandler.post {
            try {
                val wv = session.webView
                val x = normX.coerceIn(0f, 1f) * wv.width.coerceAtLeast(1)
                val y = normY.coerceIn(0f, 1f) * wv.height.coerceAtLeast(1)
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                val up = MotionEvent.obtain(now, now + 45L, MotionEvent.ACTION_UP, x, y, 0)
                wv.dispatchTouchEvent(down)
                wv.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
                session.lastActiveAtMs = System.currentTimeMillis()
                onDone(JSONObject().put("ok", true).put("x", x.toInt()).put("y", y.toInt()), null)
            } catch (e: Exception) {
                onDone(null, "Touch failed: ${e.message}")
            }
        }
    }

    fun sendScroll(
        sessionId: String,
        normDx: Float,
        normDy: Float,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        mainHandler.post {
            try {
                val wv = session.webView
                val dx = (normDx.coerceIn(-2f, 2f) * wv.width.coerceAtLeast(400)).toInt()
                val dy = (normDy.coerceIn(-2f, 2f) * wv.height.coerceAtLeast(600)).toInt()
                val js = "(function(){ try { window.scrollBy({ left: $dx, top: $dy, behavior: 'auto' }); return true; } catch(e) { return false; } })();"
                wv.evaluateJavascript(js) { _ ->
                    session.lastActiveAtMs = System.currentTimeMillis()
                    onDone(JSONObject().put("ok", true).put("dx", dx).put("dy", dy), null)
                }
            } catch (e: Exception) {
                onDone(null, "Scroll failed: ${e.message}")
            }
        }
    }

    fun sendText(
        sessionId: String,
        text: String,
        submit: Boolean = false,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        val quoted = JSONObject.quote(text)
        val submitFlag = if (submit) "true" else "false"
        val js = """
        (function() {
            try {
                var txt = $quoted;
                var submit = $submitFlag;
                var el = document.activeElement;
                if (!el || el === document.body || (!['INPUT', 'TEXTAREA'].includes(el.tagName) && !el.isContentEditable)) {
                    el = document.querySelector('input:not([type="hidden"]), textarea, [contenteditable="true"]');
                }
                if (!el) return JSON.stringify({ ok: false, error: 'No focused input field' });
                el.focus();
                if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                    el.innerText = (el.innerText || '') + txt;
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                } else {
                    var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                    var next = (el.value || '') + txt;
                    if (desc && desc.set) desc.set.call(el, next);
                    else el.value = next;
                    el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                }
                if (submit) {
                    el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
                    el.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                    if (el.form && typeof el.form.requestSubmit === 'function') {
                        try { el.form.requestSubmit(); } catch (_) { el.form.submit(); }
                    }
                }
                return JSON.stringify({ ok: true, submitted: submit });
            } catch (e) {
                return JSON.stringify({ ok: false, error: String(e.message || e) });
            }
        })();
        """.trimIndent()
        mainHandler.post {
            session.webView.evaluateJavascript(js) { raw ->
                try {
                    val decoded = unquoteEvalResult(raw)
                    onDone(if (decoded.startsWith("{")) JSONObject(decoded) else JSONObject().put("ok", true), null)
                } catch (e: Exception) {
                    onDone(null, e.message ?: "Type failed")
                }
            }
        }
    }

    fun sendKey(
        sessionId: String,
        key: String,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        val code = when (key.trim().lowercase(Locale.US)) {
            "enter", "return" -> KeyEvent.KEYCODE_ENTER
            "backspace", "del", "delete" -> KeyEvent.KEYCODE_DEL
            "tab" -> KeyEvent.KEYCODE_TAB
            "escape", "esc" -> KeyEvent.KEYCODE_ESCAPE
            "back" -> -1
            else -> KeyEvent.KEYCODE_UNKNOWN
        }
        mainHandler.post {
            try {
                if (code == -1) {
                    val went = session.webView.canGoBack()
                    if (went) session.webView.goBack()
                    onDone(JSONObject().put("ok", went).put("key", "back"), null)
                } else if (code != KeyEvent.KEYCODE_UNKNOWN) {
                    session.webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    session.webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                    onDone(JSONObject().put("ok", true).put("key", key), null)
                } else {
                    onDone(null, "Unsupported key: $key")
                }
            } catch (e: Exception) {
                onDone(null, "Key dispatch failed: ${e.message}")
            }
        }
    }

    fun act(
        sessionId: String,
        actionJson: String,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        session.lastActiveAtMs = System.currentTimeMillis()
        val action = try {
            JSONObject(actionJson)
        } catch (e: Exception) {
            onDone(null, "Invalid action JSON: ${e.message}")
            return
        }

        val type = action.optString("type", action.optString("action", "")).trim().lowercase(Locale.US)
        when (type) {
            "navigate", "goto" -> {
                navigate(sessionId, action.optString("url", ""), action.optLong("timeoutMs", 20_000L), onDone)
                return
            }
            "wait" -> {
                val ms = action.optLong("ms", 1500L).coerceIn(100L, 30_000L)
                sdkScope.launch {
                    delay(ms)
                    mainHandler.post {
                        onDone(JSONObject().put("ok", true).put("action", "wait").put("ms", ms), null)
                    }
                }
                return
            }
            "back" -> {
                mainHandler.post {
                    val did = session.webView.canGoBack()
                    if (did) session.webView.goBack()
                    onDone(JSONObject().put("ok", did).put("action", "back").put("url", session.webView.url ?: session.currentUrl), null)
                }
                return
            }
            "forward" -> {
                mainHandler.post {
                    val did = session.webView.canGoForward()
                    if (did) session.webView.goForward()
                    onDone(JSONObject().put("ok", did).put("action", "forward").put("url", session.webView.url ?: session.currentUrl), null)
                }
                return
            }
            "reload" -> {
                val deferred = CompletableDeferred<Boolean>()
                mainHandler.post {
                    session.pendingPageLoadDeferred?.complete(false)
                    session.pendingPageLoadDeferred = deferred
                    session.humanPauseDismissedForUrl = ""
                    session.webView.reload()
                }
                sdkScope.launch {
                    val ok = withTimeoutOrNull(18_000L) { deferred.await() } ?: false
                    mainHandler.post {
                        onDone(JSONObject().put("ok", ok).put("action", "reload").put("url", session.currentUrl), null)
                    }
                }
                return
            }
            "find" -> {
                val q = action.optString("query", "").trim()
                val js = buildFindScript(q)
                mainHandler.post {
                    session.webView.evaluateJavascript(js) { raw ->
                        try {
                            val decoded = unquoteEvalResult(raw)
                            val obj = if (decoded.startsWith("{")) JSONObject(decoded) else JSONObject().put("ok", false)
                            onDone(obj, null)
                        } catch (e: Exception) {
                            onDone(null, "Find failed: ${e.message}")
                        }
                    }
                }
                return
            }
            "eval" -> {
                val script = action.optString("script", "")
                if (script.isBlank()) {
                    onDone(null, "eval requires 'script'")
                    return
                }
                mainHandler.post {
                    session.webView.evaluateJavascript(script) { raw ->
                        onDone(JSONObject().put("ok", true).put("action", "eval").put("result", unquoteEvalResult(raw)), null)
                    }
                }
                return
            }
        }

        val actionJs = buildActScript(action)
        mainHandler.post {
            session.webView.onResume()
            session.webView.evaluateJavascript(actionJs) { raw ->
                try {
                    val decoded = unquoteEvalResult(raw)
                    val obj = if (decoded.startsWith("{")) JSONObject(decoded) else JSONObject().put("ok", false).put("raw", decoded)
                    onDone(obj, null)
                } catch (e: Exception) {
                    onDone(null, "Action parse failed: ${e.message}")
                }
            }
        }
    }

    fun captureFrame(
        sessionId: String,
        quality: Int = 60,
        maxWidth: Int = 720,
        onDone: (String?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        sdkScope.launch {
            val frame = captureFrameSuspend(session, quality, maxWidth)
            mainHandler.post {
                if (frame != null) onDone(frame, null)
                else onDone(null, "Failed capturing frame")
            }
        }
    }

    private suspend fun captureFrameSuspend(
        session: WebAgentSession,
        quality: Int = 60,
        maxWidth: Int = 720
    ): String? {
        val bmpDeferred = CompletableDeferred<Bitmap?>()
        mainHandler.post {
            try {
                val wv = session.webView
                if (wv.width <= 0 || wv.height <= 0) {
                    bmpDeferred.complete(null)
                    return@post
                }
                val targetW = wv.width.coerceAtMost(maxWidth.coerceIn(240, 1280))
                val scale = targetW.toFloat() / wv.width.toFloat()
                val targetH = (wv.height * scale).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
                val canvas = Canvas(bmp)
                canvas.scale(scale, scale)
                wv.draw(canvas)
                bmpDeferred.complete(bmp)
            } catch (_: Exception) {
                bmpDeferred.complete(null)
            }
        }
        val bmp = withTimeoutOrNull(4_000L) { bmpDeferred.await() } ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(25, 92), baos)
                val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                "data:image/jpeg;base64,$b64"
            } catch (_: Exception) {
                null
            } finally {
                try { bmp.recycle() } catch (_: Exception) {}
            }
        }
    }

    fun startStream(
        sessionId: String,
        fps: Double = 1.0,
        quality: Int = 55,
        maxWidth: Int = 720,
        onFrame: (JSONObject) -> Unit
    ): Boolean {
        val session = sessions[sessionId] ?: activeSessions[sessionId] ?: return false
        stopStream(sessionId)
        session.isStreaming = true
        val intervalMs = (1000.0 / fps.coerceIn(0.2, 4.0)).toLong().coerceAtLeast(250L)
        session.streamJob = sdkScope.launch {
            while (isActive && session.isStreaming && !session.isAborted) {
                val frame = captureFrameSuspend(session, quality, maxWidth)
                if (!frame.isNullOrEmpty()) {
                    val obj = JSONObject().apply {
                        put("type", "frame")
                        put("sessionId", sessionId)
                        put("url", session.currentUrl)
                        put("title", session.pageTitle)
                        put("step", session.stepCount)
                        put("paused", session.isPaused)
                        put("timestamp", System.currentTimeMillis())
                        put("frame", frame)
                    }
                    mainHandler.post { onFrame(obj) }
                }
                delay(intervalMs)
            }
        }
        bridge.log("WEB_AGENT_STREAM", "Started live stream on [$sessionId] @ ${String.format(Locale.US, "%.1f", fps)} fps")
        return true
    }

    fun stopStream(sessionId: String) {
        val session = sessions[sessionId] ?: activeSessions[sessionId] ?: return
        session.isStreaming = false
        session.streamJob?.cancel()
        session.streamJob = null
    }

    fun pause(sessionId: String) {
        val session = sessions[sessionId] ?: activeSessions[sessionId] ?: return
        session.isPaused = true
    }

    fun resume(sessionId: String) {
        val session = sessions[sessionId] ?: activeSessions[sessionId] ?: return
        // Remember user dismissed the human-check on this exact URL so it won't re-pause in a loop
        session.humanPauseDismissedForUrl = session.currentUrl
        session.isPaused = false
    }

    fun stopRun(sessionId: String) {
        val session = sessions[sessionId] ?: activeSessions[sessionId] ?: return
        session.stopRunRequested = true
        session.isPaused = false
        session.isRunningGoal = false
        session.runJob?.cancel()
        session.runJob = null
    }

    fun runGoal(
        sessionId: String,
        configJson: String,
        onEvent: (JSONObject) -> Unit,
        onDone: (JSONObject?, String?) -> Unit
    ) {
        val session = sessions[sessionId] ?: activeSessions[sessionId]
        if (session == null || session.isAborted) {
            onDone(null, "Session '$sessionId' not active")
            return
        }
        val cfg = try {
            JSONObject(configJson)
        } catch (e: Exception) {
            onDone(null, "Invalid run config JSON: ${e.message}")
            return
        }

        val goal = cfg.optString("goal", "").trim()
        val provider = cfg.optString("provider", "groq").trim().lowercase(Locale.US)
        val apiKey = cfg.optString("apiKey", "").trim()
        val model = cfg.optString("model", "").trim()
        val maxSteps = cfg.optInt("maxSteps", 25).coerceIn(1, 100)
        val redact = cfg.optBoolean("redactSecrets", true)
        val pauseOnHuman = cfg.optBoolean("pauseOnHuman", true)
        val delayMinMs = cfg.optLong("stepDelayMinMs", 900L).coerceIn(100L, 15_000L)
        val delayMaxMs = cfg.optLong("stepDelayMaxMs", 2200L).coerceAtLeast(delayMinMs).coerceAtMost(25_000L)
        val alwaysVision = cfg.optBoolean("screenshotOnObserve", false) && provider == "gemini"
        val streamFps = cfg.optDouble("streamFps", 0.0)
        val systemHint = cfg.optString("systemHint", "").trim()

        if (goal.isEmpty()) {
            onDone(null, "Missing 'goal' in run config")
            return
        }
        if (apiKey.isEmpty()) {
            onDone(null, "Missing 'apiKey' (caller/playbook must provide its own Groq or Gemini API key)")
            return
        }

        stopRun(sessionId)
        session.stopRunRequested = false
        session.isPaused = false
        session.isRunningGoal = true
        session.stepCount = 0

        if (streamFps > 0.0) {
            startStream(sessionId, streamFps, cfg.optInt("streamQuality", 52), cfg.optInt("streamMaxWidth", 680)) { frameObj ->
                onEvent(frameObj)
            }
        }

        fun emit(obj: JSONObject) {
            mainHandler.post { onEvent(obj) }
        }

        session.runJob = sdkScope.launch {
            val history = mutableListOf<String>()
            var pendingVisionFrame: String? = null
            var lastFindSummary: String = ""
            var finalStatus = "max_steps"
            var finalMessage = "Reached maxSteps ($maxSteps)"

            try {
                for (step in 1..maxSteps) {
                    if (session.isAborted || session.stopRunRequested) {
                        finalStatus = "stopped"
                        finalMessage = "Stopped by caller"
                        break
                    }

                    while (session.isPaused && !session.isAborted && !session.stopRunRequested) {
                        delay(250)
                    }
                    if (session.isAborted || session.stopRunRequested) {
                        finalStatus = "stopped"
                        finalMessage = "Stopped while paused"
                        break
                    }

                    session.stepCount = step
                    val obsDef = CompletableDeferred<Pair<JSONObject?, String?>>()
                    observe(sessionId, redact, alwaysVision, 60, 760, 8500) { o, err ->
                        obsDef.complete(o to err)
                    }
                    val (obs, obsErr) = obsDef.await()
                    if (obs == null) {
                        emit(JSONObject().put("type", "error").put("step", step).put("error", obsErr ?: "Observe failed"))
                        finalStatus = "error"
                        finalMessage = obsErr ?: "Observe failed"
                        break
                    }

                    val curUrl = obs.optString("url", session.currentUrl)
                    val alreadyDismissed = curUrl.isNotBlank() && curUrl == session.humanPauseDismissedForUrl
                    if (pauseOnHuman && obs.optBoolean("needsHuman", false) && !alreadyDismissed) {
                        val reason = obs.optString("humanReason", "Login or CAPTCHA detected")
                        session.isPaused = true
                        emit(JSONObject()
                            .put("type", "needs_human")
                            .put("step", step)
                            .put("url", curUrl)
                            .put("reason", reason)
                            .put("message", "Paused for manual action. Complete it, then call resume()."))
                        while (session.isPaused && !session.isAborted && !session.stopRunRequested) {
                            delay(350)
                        }
                        if (session.isAborted || session.stopRunRequested) {
                            finalStatus = "stopped"
                            finalMessage = "Stopped during human pause"
                            break
                        }
                        continue
                    }

                    // Attach one-shot on-demand screenshot if the AI asked for it last step
                    val onDemandFrame = pendingVisionFrame
                    pendingVisionFrame = null
                    if (!onDemandFrame.isNullOrEmpty()) {
                        obs.put("screenshot", onDemandFrame)
                    }

                    val decision = decideNextAction(
                        provider = provider,
                        apiKey = apiKey,
                        model = model,
                        goal = goal,
                        systemHint = systemHint,
                        observation = obs,
                        history = history,
                        lastFindSummary = lastFindSummary
                    )
                    lastFindSummary = ""

                    if (decision == null) {
                        finalStatus = "error"
                        finalMessage = "Model returned invalid decision"
                        emit(JSONObject().put("type", "error").put("step", step).put("error", finalMessage))
                        break
                    }

                    val actType = decision.optString("action", decision.optString("type", "")).trim().lowercase(Locale.US)
                    val thought = decision.optString("thought", "")

                    emit(JSONObject()
                        .put("type", "step")
                        .put("step", step)
                        .put("url", curUrl)
                        .put("thought", thought)
                        .put("action", decision))

                    if (actType == "done" || actType == "finish") {
                        finalStatus = "done"
                        finalMessage = decision.optString("result", decision.optString("message", thought.ifBlank { "Task completed" }))
                        break
                    }
                    if (actType == "screenshot" || actType == "look") {
                        if (provider != "gemini") {
                            history.add("Step $step: screenshot unavailable on provider '$provider' (use Gemini for vision).")
                        } else {
                            val snapped = captureFrameSuspend(session, 68, 900)
                            if (!snapped.isNullOrEmpty()) {
                                pendingVisionFrame = snapped
                                emit(JSONObject().put("type", "screenshot_taken").put("step", step).put("url", curUrl))
                                history.add("Step $step: took screenshot — attached to your next observation.")
                            } else {
                                history.add("Step $step: screenshot capture failed.")
                            }
                        }
                        continue
                    }
                    if (actType == "ask_human" || actType == "needs_human") {
                        val reason = decision.optString("reason", decision.optString("message", "Human input needed"))
                        session.isPaused = true
                        emit(JSONObject()
                            .put("type", "needs_human")
                            .put("step", step)
                            .put("url", curUrl)
                            .put("reason", reason))
                        while (session.isPaused && !session.isAborted && !session.stopRunRequested) {
                            delay(350)
                        }
                        continue
                    }

                    val actDef = CompletableDeferred<Pair<JSONObject?, String?>>()
                    act(sessionId, decision.toString()) { res, err -> actDef.complete(res to err) }
                    val (actRes, actErr) = actDef.await()

                    if (actType == "find" && actRes != null) {
                        lastFindSummary = actRes.toString().take(2800)
                        history.add("Step $step: find('${decision.optString("query", "")}') -> ${actRes.optInt("matchCount", 0)} match(es)")
                    } else {
                        val actSummary = actRes?.toString()?.take(220) ?: ("error: " + (actErr ?: "failed"))
                        history.add("Step $step: $actType (${decision.optString("id", decision.optString("url", decision.optString("direction", "")))}) -> $actSummary")
                    }
                    if (history.size > 14) history.removeAt(0)

                    val jitter = if (delayMaxMs > delayMinMs) (delayMinMs..delayMaxMs).random() else delayMinMs
                    delay(jitter)
                }
            } catch (e: Exception) {
                finalStatus = "error"
                finalMessage = e.message ?: "Run crashed"
            } finally {
                session.isRunningGoal = false
                if (streamFps > 0.0) stopStream(sessionId)
                val out = JSONObject().apply {
                    put("status", finalStatus)
                    put("result", finalMessage)
                    put("steps", session.stepCount)
                    put("url", session.currentUrl)
                    put("title", session.pageTitle)
                    put("history", JSONArray(history))
                }
                mainHandler.post { onDone(out, null) }
            }
        }
    }

    fun getSessionInfo(sessionId: String): JSONObject? {
        val s = sessions[sessionId] ?: activeSessions[sessionId] ?: return null
        return JSONObject().apply {
            put("sessionId", s.sessionId)
            put("profileId", s.profileId)
            put("url", s.currentUrl)
            put("title", s.pageTitle)
            put("isRunning", s.isRunningGoal)
            put("isPaused", s.isPaused)
            put("isStreaming", s.isStreaming)
            put("stepCount", s.stepCount)
            put("lastHumanReason", s.lastHumanReason)
        }
    }

    fun listSessionsJson(): JSONArray {
        val arr = JSONArray()
        activeSessions.values.forEach { s ->
            getSessionInfo(s.sessionId)?.let { arr.put(it) }
        }
        return arr
    }

    fun closeSession(sessionId: String) {
        val s = sessions.remove(sessionId) ?: activeSessions.remove(sessionId) ?: return
        activeSessions.remove(sessionId)
        s.isAborted = true
        s.stopRunRequested = true
        s.isStreaming = false
        s.streamJob?.cancel()
        s.runJob?.cancel()
        s.pendingPageLoadDeferred?.complete(false)
        mainHandler.post {
            destroyWebViewSafely(s.webView)
            onLivePoolChanged?.invoke()
            if (activeSessions.isEmpty()) {
                bridge.stopForegroundTask()
            }
        }
        bridge.log("WEB_AGENT", "Closed session [$sessionId]. Active remaining: ${activeSessions.size}")
    }

    fun closeAllSessions() {
        sessions.keys.toList().forEach { closeSession(it) }
    }

    private fun decideNextAction(
        provider: String,
        apiKey: String,
        model: String,
        goal: String,
        systemHint: String,
        observation: JSONObject,
        history: List<String>,
        lastFindSummary: String
    ): JSONObject? {
        val sysPrompt = buildString {
            appendLine("You are a careful browser automation agent driving a real mobile WebView (including giant dashboards with Shadow DOM).")
            appendLine("Reply with ONLY a single valid JSON object (no markdown fences, no extra prose).")
            appendLine("Available actions:")
            appendLine("- {\"action\":\"click\",\"id\":NUMBER,\"thought\":\"...\"}")
            appendLine("- {\"action\":\"type\",\"id\":NUMBER,\"text\":\"...\",\"submit\":true|false,\"thought\":\"...\"}")
            appendLine("- {\"action\":\"clear_type\",\"id\":NUMBER,\"text\":\"...\",\"submit\":true|false,\"thought\":\"...\"}")
            appendLine("- {\"action\":\"select\",\"id\":NUMBER,\"value\":\"...\",\"thought\":\"...\"}")
            appendLine("- {\"action\":\"scroll\",\"direction\":\"down|up\",\"amount\":650,\"thought\":\"...\"}")
            appendLine("- {\"action\":\"find\",\"query\":\"keyword\",\"thought\":\"Search entire page including off-screen & Shadow DOM\"} ")
            appendLine("- {\"action\":\"screenshot\",\"thought\":\"Take a one-time visual screenshot when layout/icons/charts are ambiguous\"}")
            appendLine("- {\"action\":\"navigate\",\"url\":\"https://...\",\"thought\":\"...\"}")
            appendLine("- {\"action\":\"back\",\"thought\":\"...\"}")
            appendLine("- {\"action\":\"wait\",\"ms\":1500,\"thought\":\"...\"}")
            appendLine("- {\"action\":\"ask_human\",\"reason\":\"...\",\"thought\":\"...\"}")
            appendLine("- {\"action\":\"done\",\"result\":\"concise summary/answer\",\"thought\":\"...\"}")
            appendLine("Tips: On huge pages, use `find` before scrolling blindly. If the layout is visually unclear, call `screenshot`.")
            appendLine("Security rule: Never ask for or output raw passwords or API keys. If a login form, 2FA, or real CAPTCHA blocks progress, return ask_human.")
            if (systemHint.isNotBlank()) appendLine("Extra instructions: $systemHint")
        }

        val obsCopy = JSONObject(observation.toString())
        val screenshotDataUrl = obsCopy.optString("screenshot", "")
        obsCopy.remove("screenshot")

        val userPrompt = buildString {
            appendLine("GOAL: $goal")
            appendLine("CURRENT URL: ${obsCopy.optString("url")}")
            appendLine("TITLE: ${obsCopy.optString("title")}")
            appendLine("SCROLL: ${obsCopy.optInt("scrollY")} / ${obsCopy.optInt("scrollHeight")} (viewport=${obsCopy.optInt("viewportHeight")})")
            appendLine("TOTAL ELEMENTS FOUND: ${obsCopy.optInt("totalInteractiveFound", 0)} (showing ${obsCopy.optJSONArray("elements")?.length() ?: 0}, viewport-first)")
            if (screenshotDataUrl.isNotEmpty()) appendLine("NOTE: A live screenshot of the current viewport is attached.")
            if (lastFindSummary.isNotBlank()) {
                appendLine("LAST FIND RESULTS:")
                appendLine(lastFindSummary)
            }
            if (history.isNotEmpty()) {
                appendLine("RECENT STEPS:")
                history.forEach { appendLine("  - $it") }
            }
            appendLine("INTERACTIVE ELEMENTS (use numeric id):")
            appendLine(obsCopy.optJSONArray("elements")?.toString() ?: "[]")
            appendLine("VISIBLE PAGE TEXT:")
            appendLine(obsCopy.optString("text", "").take(6500))
        }

        val rawText = if (provider == "gemini") {
            callGeminiJson(apiKey, model.ifBlank { "gemini-2.5-flash" }, sysPrompt, userPrompt, screenshotDataUrl)
        } else {
            callGroqJson(apiKey, model, sysPrompt, userPrompt)
        } ?: return null

        val cleaned = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            JSONObject(cleaned)
        } catch (_: Exception) {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                try { JSONObject(cleaned.substring(start, end + 1)) } catch (_: Exception) { null }
            } else null
        }
    }

    private fun callGroqJson(apiKey: String, requestedModel: String, sysPrompt: String, userPrompt: String): String? {
        val candidates = buildList {
            if (requestedModel.isNotBlank()) add(requestedModel)
            discoveredGroqModel?.let { if (it !in this) add(it) }
            listOf("openai/gpt-oss-20b", "openai/gpt-oss-120b").forEach { if (it !in this) add(it) }
        }
        var triedDiscovery = false
        for (m in candidates) {
            val (ok, bodyOrErr) = postGroq(apiKey, m, sysPrompt, userPrompt)
            if (ok) return bodyOrErr
            if (!triedDiscovery && (bodyOrErr.contains("model", true) || bodyOrErr.contains("404"))) {
                triedDiscovery = true
                val live = discoverBestGroqModel(apiKey)
                if (live != null && live !in candidates) {
                    discoveredGroqModel = live
                    val (ok2, res2) = postGroq(apiKey, live, sysPrompt, userPrompt)
                    if (ok2) return res2
                }
            }
            if (bodyOrErr.contains("401")) break
        }
        return null
    }

    private fun postGroq(apiKey: String, modelId: String, sysPrompt: String, userPrompt: String): Pair<Boolean, String> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("model", modelId)
                put("temperature", 0.2)
                put("max_tokens", 1024)
                put("response_format", JSONObject().put("type", "json_object"))
                put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", sysPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt)))
            }
            conn = (URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""
            if (code !in 200..299) return false to "HTTP $code: $body"
            val content = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            true to content
        } catch (e: Exception) {
            false to (e.message ?: "Groq error")
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun discoverBestGroqModel(apiKey: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val arr = JSONObject(body).optJSONArray("data") ?: return null
            val ids = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id", "") ?: ""
                val lower = id.lowercase(Locale.US)
                if (id.isNotBlank() && !lower.contains("whisper") && !lower.contains("guard") && !lower.contains("tts")) {
                    ids.add(id)
                }
            }
            ids.firstOrNull { it.contains("gpt-oss-20b", true) }
                ?: ids.firstOrNull { it.contains("llama", true) }
                ?: ids.firstOrNull()
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun callGeminiJson(
        apiKey: String,
        modelId: String,
        sysPrompt: String,
        userPrompt: String,
        screenshotDataUrl: String
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$encodedKey"
            val parts = JSONArray().put(JSONObject().put("text", userPrompt))
            if (screenshotDataUrl.startsWith("data:image/")) {
                val comma = screenshotDataUrl.indexOf(',')
                if (comma > 0) {
                    val b64 = screenshotDataUrl.substring(comma + 1)
                    parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
                }
            }
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                put("generationConfig", JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.2)
                    put("maxOutputTokens", 1024)
                })
            }
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""
            if (code !in 200..299) {
                bridge.log("WEB_AGENT_GEMINI", "Gemini ($code): ${body.take(180)}")
                return null
            }
            JSONObject(body).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        } catch (e: Exception) {
            bridge.log("WEB_AGENT_GEMINI", "Gemini error: ${e.message}")
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun unquoteEvalResult(raw: String?): String {
        if (raw.isNullOrEmpty() || raw == "null") return ""
        return if (raw.startsWith("\"") && raw.endsWith("\"")) {
            try { JSONObject("{\"v\":$raw}").getString("v") } catch (_: Exception) { raw }
        } else raw
    }

    private fun buildObserveScript(redactSecrets: Boolean, maxTextChars: Int): String {
        val redactFlag = if (redactSecrets) "true" else "false"
        return """
        (function() {
            try {
                var redact = $redactFlag;
                var maxText = $maxTextChars;
                var secretPatterns = [
                    new RegExp('\\bsk-[A-Za-z0-9_\\-]{16,}\\b', 'g'),
                    new RegExp('\\bAIza[0-9A-Za-z_\\-]{25,}\\b', 'g'),
                    new RegExp('\\bgsk_[A-Za-z0-9]{18,}\\b', 'g'),
                    new RegExp('\\bgh[pousr]_[A-Za-z0-9]{20,}\\b', 'g'),
                    new RegExp('\\beyJ[A-Za-z0-9_\\-]{15,}\\.[A-Za-z0-9_\\-]{15,}\\.[A-Za-z0-9_\\-]{10,}\\b', 'g')
                ];
                function maskText(s) {
                    var out = String(s || '');
                    if (!redact) return out;
                    for (var i = 0; i < secretPatterns.length; i++) {
                        out = out.replace(secretPatterns[i], '[REDACTED_SECRET]');
                    }
                    return out;
                }
                function isVisible(el) {
                    if (!el || !el.getBoundingClientRect) return false;
                    var st = null;
                    try { st = window.getComputedStyle(el); } catch (_) { return false; }
                    if (!st || st.display === 'none' || st.visibility === 'hidden' || Number(st.opacity) === 0) return false;
                    var r = el.getBoundingClientRect();
                    return r.width >= 4 && r.height >= 4;
                }
                function isGenericLabel(lbl) {
                    var l = String(lbl || '').toLowerCase().trim();
                    return l === 'edit' || l === 'delete' || l === 'remove' || l === 'view' || l === 'more' || l === 'menu' || l === 'open' || l === 'copy' || l === 'create' || l === 'actions';
                }
                function contextFor(el) {
                    var cur = el.parentElement;
                    for (var depth = 0; depth < 3 && cur; depth++) {
                        var t = (cur.innerText || '').replace(/\s+/g, ' ').trim();
                        if (t && t.length > 4 && t.length <= 120) return t.slice(0, 65);
                        cur = cur.parentElement;
                    }
                    return '';
                }

                // Pierce Shadow DOM + same-origin iframes safely
                var sel = 'a[href], button, input, textarea, select, [role="button"], [role="link"], [role="tab"], [role="menuitem"], [role="checkbox"], [contenteditable="true"]';
                var collected = [];
                var visitedRoots = new Set();
                function walkRoot(root) {
                    if (!root || visitedRoots.has(root) || collected.length >= 900) return;
                    visitedRoots.add(root);
                    var found = [];
                    try { found = root.querySelectorAll(sel); } catch (_) {}
                    for (var i = 0; i < found.length && collected.length < 900; i++) {
                        collected.push(found[i]);
                    }
                    var allNodes = [];
                    try { allNodes = root.querySelectorAll('*'); } catch (_) {}
                    for (var j = 0; j < allNodes.length && collected.length < 900; j++) {
                        var n = allNodes[j];
                        if (n.shadowRoot) walkRoot(n.shadowRoot);
                        if (n.tagName === 'IFRAME') {
                            try {
                                if (n.contentDocument) walkRoot(n.contentDocument);
                            } catch (_) {}
                        }
                    }
                }
                walkRoot(document);

                window.__omniAgentElMap = new Map();
                var vh = window.innerHeight || 800;
                var candidates = [];
                var hasPasswordInput = false;

                for (var idx = 0; idx < collected.length; idx++) {
                    var el = collected[idx];
                    if (!isVisible(el)) continue;
                    var tag = el.tagName.toLowerCase();
                    var inputType = (el.getAttribute('type') || '').toLowerCase();
                    if (tag === 'input' && inputType === 'hidden') continue;
                    if (tag === 'input' && inputType === 'password') hasPasswordInput = true;
                    var r = el.getBoundingClientRect();
                    var inView = r.bottom >= 0 && r.top <= vh;
                    candidates.push({ el: el, tag: tag, inputType: inputType, r: r, inView: inView });
                }

                // Viewport-first ordering so visible controls are never pushed off by footer/sidebar bloat
                candidates.sort(function(a, b) {
                    if (a.inView !== b.inView) return a.inView ? -1 : 1;
                    return a.r.top - b.r.top;
                });

                var elements = [];
                var limit = Math.min(candidates.length, 220);
                for (var k = 0; k < limit; k++) {
                    var c = candidates[k];
                    var el2 = c.el;
                    var id = k + 1;
                    try { el2.setAttribute('data-omni-agent-id', String(id)); } catch (_) {}
                    window.__omniAgentElMap.set(String(id), el2);

                    var label = (el2.getAttribute('aria-label') || el2.innerText || el2.textContent || el2.getAttribute('title') || '').replace(/\s+/g, ' ').trim().slice(0, 90);
                    if (isGenericLabel(label)) {
                        var ctx = contextFor(el2);
                        if (ctx && ctx.toLowerCase() !== label.toLowerCase()) {
                            label = label + ' [' + ctx + ']';
                        }
                    }

                    var item = {
                        id: id,
                        tag: c.tag,
                        type: c.inputType || el2.getAttribute('role') || '',
                        text: maskText(label),
                        v: c.inView ? 1 : 0
                    };
                    if (el2.getAttribute('placeholder')) item.placeholder = String(el2.getAttribute('placeholder')).slice(0, 60);
                    if (c.tag === 'a' && el2.getAttribute('href')) item.href = String(el2.getAttribute('href')).slice(0, 120);
                    if (c.tag === 'input' || c.tag === 'textarea' || c.tag === 'select') {
                        if (c.inputType === 'password') {
                            item.value = '[REDACTED_PASSWORD]';
                        } else if (el2.value !== undefined && String(el2.value).length > 0) {
                            item.value = maskText(String(el2.value).slice(0, 80));
                        }
                    }
                    if (el2.disabled) item.disabled = true;
                    item.y = Math.round(c.r.top);
                    elements.push(item);
                }

                // Strict visible-only CAPTCHA detection (ignores hidden modals & invisible v2/v3 badges)
                var hasCaptcha = false;
                var captchaReason = '';
                var captchaSels = [
                    '#cf-challenge-running',
                    '.cf-turnstile',
                    'iframe[src*="recaptcha/api2/bframe"]',
                    'iframe[src*="challenges.cloudflare.com"]',
                    'iframe[src*="hcaptcha.com/captcha"]'
                ];
                for (var cs = 0; cs < captchaSels.length; cs++) {
                    var cNodes = document.querySelectorAll(captchaSels[cs]);
                    for (var cn = 0; cn < cNodes.length; cn++) {
                        var cel = cNodes[cn];
                        if (!isVisible(cel)) continue;
                        if (cel.closest && cel.closest('.grecaptcha-badge')) continue;
                        var cSrc = String(cel.getAttribute('src') || '').toLowerCase();
                        if (cSrc.indexOf('size=invisible') !== -1) continue;
                        var cr = cel.getBoundingClientRect();
                        if (cr.width >= 80 && cr.height >= 40) {
                            hasCaptcha = true;
                            captchaReason = 'Visible CAPTCHA challenge detected';
                            break;
                        }
                    }
                    if (hasCaptcha) break;
                }

                var needsHuman = hasCaptcha || hasPasswordInput;
                var humanReason = hasCaptcha ? captchaReason : (hasPasswordInput ? 'Password login screen detected' : '');

                var rawText = (document.body ? (document.body.innerText || document.body.textContent || '') : '')
                    .replace(/\n{3,}/g, '\n\n')
                    .replace(/[ \t]{2,}/g, ' ')
                    .trim()
                    .slice(0, maxText);

                return JSON.stringify({
                    url: String(window.location.href || ''),
                    title: String(document.title || ''),
                    scrollY: Math.round(window.scrollY || 0),
                    scrollHeight: Math.round((document.documentElement && document.documentElement.scrollHeight) || 0),
                    viewportHeight: Math.round(vh),
                    totalInteractiveFound: candidates.length,
                    needsHuman: needsHuman,
                    humanReason: humanReason,
                    elements: elements,
                    text: maskText(rawText)
                });
            } catch (e) {
                return JSON.stringify({ ok: false, error: String(e.message || e) });
            }
        })();
        """.trimIndent()
    }

    private fun buildFindScript(query: String): String {
        val qQuoted = JSONObject.quote(query.trim().lowercase(Locale.US))
        return """
        (function() {
            try {
                var q = $qQuoted;
                if (!q) return JSON.stringify({ ok: false, matchCount: 0, error: 'Empty query' });
                window.__omniAgentElMap = window.__omniAgentElMap || new Map();
                var nextId = 900;
                var sel = 'a[href], button, input, textarea, select, [role="button"], [role="link"], [role="tab"], [role="menuitem"], [contenteditable="true"]';
                var matches = [];
                var visited = new Set();

                function scan(root) {
                    if (!root || visited.has(root) || matches.length >= 25) return;
                    visited.add(root);
                    var items = [];
                    try { items = root.querySelectorAll(sel); } catch (_) {}
                    for (var i = 0; i < items.length && matches.length < 25; i++) {
                        var el = items[i];
                        var r = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 0, height: 0, top: 0 };
                        if (r.width < 2 || r.height < 2) continue;
                        var label = (el.getAttribute('aria-label') || el.innerText || el.textContent || el.getAttribute('placeholder') || el.getAttribute('title') || '').replace(/\s+/g, ' ').trim();
                        if (label.toLowerCase().indexOf(q) !== -1) {
                            var existingId = el.getAttribute('data-omni-agent-id');
                            var assignedId = existingId ? Number(existingId) : nextId++;
                            try { el.setAttribute('data-omni-agent-id', String(assignedId)); } catch (_) {}
                            window.__omniAgentElMap.set(String(assignedId), el);
                            matches.push({ id: assignedId, tag: el.tagName.toLowerCase(), text: label.slice(0, 90), y: Math.round(r.top) });
                        }
                    }
                    var all = [];
                    try { all = root.querySelectorAll('*'); } catch (_) {}
                    for (var j = 0; j < all.length && matches.length < 25; j++) {
                        if (all[j].shadowRoot) scan(all[j].shadowRoot);
                        if (all[j].tagName === 'IFRAME') {
                            try { if (all[j].contentDocument) scan(all[j].contentDocument); } catch (_) {}
                        }
                    }
                }
                scan(document);
                if (matches.length > 0) {
                    var firstEl = window.__omniAgentElMap.get(String(matches[0].id));
                    if (firstEl && firstEl.scrollIntoView) {
                        try { firstEl.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (_) {}
                    }
                }
                return JSON.stringify({ ok: true, action: 'find', query: q, matchCount: matches.length, matches: matches });
            } catch (e) {
                return JSON.stringify({ ok: false, error: String(e.message || e) });
            }
        })();
        """.trimIndent()
    }

    private fun buildActScript(action: JSONObject): String {
        val actionStr = JSONObject.quote(action.toString())
        return """
        (function() {
            try {
                var act = JSON.parse($actionStr);
                var type = String(act.action || act.type || '').toLowerCase();

                function findTarget() {
                    if (act.id !== undefined && act.id !== null) {
                        var idKey = String(act.id);
                        if (window.__omniAgentElMap && window.__omniAgentElMap.has(idKey)) {
                            var mapped = window.__omniAgentElMap.get(idKey);
                            if (mapped && mapped.isConnected !== false) return mapped;
                        }
                        var byId = document.querySelector('[data-omni-agent-id="' + idKey + '"]');
                        if (byId) return byId;
                    }
                    if (act.selector) {
                        return document.querySelector(String(act.selector));
                    }
                    return null;
                }

                function setNativeValue(el, val) {
                    var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                    if (desc && desc.set) desc.set.call(el, val);
                    else el.value = val;
                    el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                    try {
                        el.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, inputType: 'insertText', data: val }));
                    } catch (_) {}
                    el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                }

                if (type === 'scroll') {
                    var dir = String(act.direction || 'down').toLowerCase();
                    var amt = Number(act.amount) || Math.round((window.innerHeight || 700) * 0.78);
                    window.scrollBy({ top: dir === 'up' ? -amt : amt, behavior: 'smooth' });
                    return JSON.stringify({ ok: true, action: 'scroll', direction: dir, scrollY: Math.round(window.scrollY || 0) });
                }

                var el = findTarget();
                if (!el) {
                    return JSON.stringify({ ok: false, error: 'Target element not found (re-run observe or find)' });
                }
                try { el.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (_) {}

                if (type === 'click' || type === 'tap') {
                    el.focus && el.focus();
                    el.click();
                    return JSON.stringify({ ok: true, action: 'click', tag: el.tagName.toLowerCase() });
                }

                if (type === 'type' || type === 'clear_type') {
                    var text = String(act.text || '');
                    el.focus();
                    if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                        if (type === 'clear_type') el.innerText = '';
                        el.innerText = (el.innerText || '') + text;
                        el.dispatchEvent(new Event('input', { bubbles: true }));
                    } else {
                        var next = type === 'clear_type' ? text : ((el.value || '') + text);
                        setNativeValue(el, next);
                    }
                    if (act.submit === true) {
                        el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
                        el.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                        if (el.form && typeof el.form.requestSubmit === 'function') {
                            try { el.form.requestSubmit(); } catch (_) { el.form.submit(); }
                        } else if (el.form) {
                            try { el.form.submit(); } catch (_) {}
                        }
                    }
                    return JSON.stringify({ ok: true, action: type, submitted: act.submit === true });
                }

                if (type === 'select') {
                    var want = String(act.value || '');
                    var wantLower = want.toLowerCase();
                    if (el.tagName.toLowerCase() === 'select') {
                        var opts = Array.from(el.options || []);
                        var match = opts.find(function(o) {
                            return o.value === want || (o.textContent || '').trim().toLowerCase() === wantLower || (o.textContent || '').trim().toLowerCase().indexOf(wantLower) !== -1;
                        });
                        if (match) {
                            el.value = match.value;
                            el.dispatchEvent(new Event('change', { bubbles: true }));
                            return JSON.stringify({ ok: true, action: 'select', selected: match.textContent });
                        }
                        return JSON.stringify({ ok: false, error: 'Option not found: ' + want });
                    }
                    return JSON.stringify({ ok: false, error: 'Element is not a select dropdown' });
                }

                if (type === 'submit') {
                    if (el.form) {
                        if (typeof el.form.requestSubmit === 'function') el.form.requestSubmit();
                        else el.form.submit();
                    } else {
                        el.click();
                    }
                    return JSON.stringify({ ok: true, action: 'submit' });
                }

                return JSON.stringify({ ok: false, error: 'Unsupported action type: ' + type });
            } catch (e) {
                return JSON.stringify({ ok: false, error: String(e.message || e) });
            }
        })();
        """.trimIndent()
    }
}