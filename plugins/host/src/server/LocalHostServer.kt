package com.omni.plugin.host.server

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.plugin.host.model.ActiveTransfer
import com.omni.plugin.host.model.ReceivedFileItem
import com.omni.plugin.host.model.SharedFileItem
import com.omni.plugin.host.model.SharedTextItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class LocalHostServer(
    private val context: Context,
    private val pluginDataDir: File,
    private val onTextsChanged: (List<SharedTextItem>) -> Unit,
    private val onDesktopTextArrived: (String) -> Unit,
    private val onReceivedFilesChanged: (List<ReceivedFileItem>) -> Unit,
    private val onActiveSessionsChanged: (Int) -> Unit,
    private val onTransferProgress: (ActiveTransfer?) -> Unit,
    private val onServerStoppedUnexpectedly: (String) -> Unit,
    private val onLog: (String) -> Unit = {},
    private val screenMirror: ScreenMirrorEngine? = null,
    private val onScreenSettingsFromWeb: (fps: Int, quality: Int, maxWidth: Int) -> Unit = { _, _, _ -> },
    private val onScreenViewersChanged: (Int) -> Unit = {}
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    @Volatile var port: Int = 7777
        private set
    @Volatile var passwordEnabled: Boolean = true
    @Volatile var password: String = "4829"
    @Volatile var screenPasswordEnabled: Boolean = true
    @Volatile var screenPassword: String = "839214"
    @Volatile var screenControlEnabled: Boolean = true

    private val rng = SecureRandom()
    private val activeSessionTokens = ConcurrentHashMap.newKeySet<String>()
    private val activeScreenTokens = ConcurrentHashMap.newKeySet<String>()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val activeScreenSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val activeScreenSockets = ConcurrentHashMap.newKeySet<Socket>()

    val texts = CopyOnWriteArrayList<SharedTextItem>()
    val sharedFiles = CopyOnWriteArrayList<SharedFileItem>()
    val receivedFiles = CopyOnWriteArrayList<ReceivedFileItem>()

    fun isRunning(): Boolean = running.get()

    fun getSessionCount(): Int = activeSessionTokens.size

    fun dropAllBrowserSessions() {
        activeSessionTokens.clear()
        dropScreenSessions()
        onActiveSessionsChanged(0)
    }

    fun dropScreenSessions() {
        activeScreenTokens.clear()
        activeScreenSockets.forEach { s -> try { s.close() } catch (_: Exception) {} }
        activeScreenSockets.clear()
    }

    fun start(listenPort: Int, pwEnabled: Boolean, pw: String): Result<Unit> {
        if (running.get()) {
            stop()
        }
        port = listenPort.coerceIn(1024, 65535)
        passwordEnabled = pwEnabled
        password = pw

        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.receiveBufferSize = 256 * 1024
            ss.bind(java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), port), 64)
            serverSocket = ss
            running.set(true)
            workerPool = Executors.newCachedThreadPool()

            acceptThread = Thread({
                while (running.get()) {
                    try {
                        val client = ss.accept()
                        client.soTimeout = 30_000
                        client.tcpNoDelay = true
                        client.receiveBufferSize = 256 * 1024
                        client.sendBufferSize = 256 * 1024
                        activeSockets.add(client)
                        workerPool?.execute {
                            try {
                                handleClient(client)
                            } catch (e: Exception) {
                                onLog("Client socket error: ${e.javaClass.simpleName}: ${e.message}")
                            } finally {
                                activeSockets.remove(client)
                                try { client.close() } catch (_: Exception) {}
                            }
                        }
                    } catch (e: Exception) {
                        if (running.get()) {
                            running.set(false)
                            onServerStoppedUnexpectedly(e.message ?: "Socket accept stopped")
                        }
                        break
                    }
                }
            }, "host-http-accept").apply { start() }

            Result.success(Unit)
        } catch (e: Exception) {
            running.set(false)
            try { serverSocket?.close() } catch (_: Exception) {}
            serverSocket = null
            Result.failure(e)
        }
    }

    fun stop() {
        if (!running.getAndSet(false) && serverSocket == null) return
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        activeScreenSockets.forEach { s -> try { s.close() } catch (_: Exception) {} }
        activeScreenSockets.clear()
        activeSockets.forEach { s -> try { s.close() } catch (_: Exception) {} }
        activeSockets.clear()
        try { acceptThread?.interrupt() } catch (_: Exception) {}
        acceptThread = null
        try { workerPool?.shutdownNow() } catch (_: Exception) {}
        workerPool = null
        onTransferProgress(null)
    }

    private class HttpRequestHead(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val bodyPrefix: ByteArray
    )

    private fun handleClient(socket: Socket) {
        val rawIn = socket.getInputStream()
        val rawOut = BufferedOutputStream(socket.getOutputStream(), 65536)

        val head = readHttpHead(rawIn) ?: return
        if (head.headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
            rawOut.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            rawOut.flush()
        }
        val contentLength = head.headers["content-length"]?.toLongOrNull() ?: 0L

        when {
            head.method == "GET" && head.path == "/" -> {
                val html = HostWebUi.buildHtml().toByteArray(Charsets.UTF_8)
                writeBytesResponse(rawOut, 200, "OK", "text/html; charset=utf-8", html)
            }
            head.method == "POST" && head.path == "/api/login" -> {
                val bodyBytes = readExactBody(rawIn, head.bodyPrefix, contentLength.coerceAtMost(8192L))
                val entered = try {
                    JSONObject(String(bodyBytes, Charsets.UTF_8)).optString("password", "")
                } catch (_: Exception) { "" }

                if (!passwordEnabled || constantTimeEquals(entered, password)) {
                    val token = generateToken()
                    activeSessionTokens.add(token)
                    onActiveSessionsChanged(activeSessionTokens.size)
                    val cookie = "host_session=$token; Path=/; HttpOnly; SameSite=Lax"
                    writeJsonResponse(
                        rawOut,
                        200,
                        "OK",
                        JSONObject().put("ok", true).toString(),
                        extraHeaders = mapOf("Set-Cookie" to cookie)
                    )
                } else {
                    try { Thread.sleep(450L) } catch (_: Exception) {}
                    writeJsonResponse(
                        rawOut,
                        401,
                        "Unauthorized",
                        JSONObject().put("ok", false).put("error", "Wrong password").toString()
                    )
                }
            }
            head.method == "POST" && head.path == "/api/logout" -> {
                val cookieToken = parseCookies(head.headers["cookie"])["host_session"]
                if (cookieToken != null && activeSessionTokens.remove(cookieToken)) {
                    onActiveSessionsChanged(activeSessionTokens.size)
                }
                writeJsonResponse(
                    rawOut,
                    200,
                    "OK",
                    JSONObject().put("ok", true).toString(),
                    extraHeaders = mapOf("Set-Cookie" to "host_session=; Path=/; Max-Age=0; HttpOnly")
                )
            }
            head.method == "GET" && head.path == "/api/state" -> {
                val authed = isAuthenticated(head)
                val obj = JSONObject()
                obj.put("authenticated", authed)
                obj.put("passwordRequired", passwordEnabled)
                if (authed) {
                    val tArr = JSONArray()
                    texts.forEach { t ->
                        tArr.put(
                            JSONObject()
                                .put("id", t.id)
                                .put("title", t.title)
                                .put("text", t.text)
                                .put("sender", t.sender)
                                .put("createdAt", t.createdAt)
                        )
                    }
                    val sArr = JSONArray()
                    sharedFiles.forEach { f ->
                        sArr.put(
                            JSONObject()
                                .put("id", f.id)
                                .put("name", f.name)
                                .put("sizeBytes", f.sizeBytes)
                                .put("mimeType", f.mimeType)
                        )
                    }
                    val rArr = JSONArray()
                    receivedFiles.forEach { f ->
                        rArr.put(
                            JSONObject()
                                .put("id", f.id)
                                .put("name", f.name)
                                .put("sizeBytes", f.sizeBytes)
                                .put("displayPath", f.displayPath)
                        )
                    }
                    obj.put("texts", tArr)
                    obj.put("sharedFiles", sArr)
                    obj.put("receivedFiles", rArr)
                    obj.put("screen", buildScreenStatusJson(head))
                }
                writeJsonResponse(rawOut, 200, "OK", obj.toString())
            }
            !isAuthenticated(head) -> {
                writeJsonResponse(rawOut, 401, "Unauthorized", JSONObject().put("error", "Locked").toString())
            }
            head.method == "POST" && head.path == "/api/text" -> {
                val bodyBytes = readExactBody(rawIn, head.bodyPrefix, contentLength.coerceAtMost(2 * 1024 * 1024L))
                val parsed = try {
                    JSONObject(String(bodyBytes, Charsets.UTF_8))
                } catch (_: Exception) { null }
                val title = parsed?.optString("title", "")?.trim().orEmpty()
                val txt = parsed?.optString("text", "").orEmpty()
                if (txt.isNotBlank() || title.isNotBlank()) {
                    val item = SharedTextItem(
                        id = UUID.randomUUID().toString().take(8),
                        title = title,
                        text = txt,
                        sender = "Desktop",
                        createdAt = System.currentTimeMillis()
                    )
                    texts.add(0, item)
                    onTextsChanged(texts.toList())
                    onDesktopTextArrived(txt.ifBlank { title })
                }
                writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", true).toString())
            }
            head.method == "DELETE" && head.path == "/api/text" -> {
                val id = head.query["id"] ?: ""
                if (id.isNotEmpty()) {
                    texts.removeAll { it.id == id }
                    onTextsChanged(texts.toList())
                }
                writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", true).toString())
            }
            head.method == "POST" && head.path == "/api/upload" -> {
                val rawName = head.query["name"] ?: "file_${System.currentTimeMillis()}"
                val safeName = sanitizeFilename(rawName)
                val totalSize = (head.query["size"]?.toLongOrNull() ?: contentLength).coerceAtLeast(0L)
                handleStreamingUpload(rawIn, rawOut, head.bodyPrefix, contentLength, safeName, totalSize)
            }
            head.method == "GET" && head.path.startsWith("/api/shared/") -> {
                val fileId = head.path.removePrefix("/api/shared/")
                val item = sharedFiles.find { it.id == fileId }
                if (item == null) {
                    writeJsonResponse(rawOut, 404, "Not Found", JSONObject().put("error", "File not found").toString())
                } else {
                    streamSharedFile(rawOut, item, head.headers["range"])
                }
            }
            head.method == "POST" && head.path == "/api/screen/login" -> {
                val bodyBytes = readExactBody(rawIn, head.bodyPrefix, contentLength.coerceAtMost(4096L))
                val entered = try {
                    JSONObject(String(bodyBytes, Charsets.UTF_8)).optString("password", "")
                } catch (_: Exception) { "" }

                if (!screenPasswordEnabled || constantTimeEquals(entered, screenPassword)) {
                    val token = generateToken()
                    activeScreenTokens.add(token)
                    val cookie = "host_screen_session=$token; Path=/; HttpOnly; SameSite=Lax"
                    writeJsonResponse(
                        rawOut,
                        200,
                        "OK",
                        JSONObject().put("ok", true).toString(),
                        extraHeaders = mapOf("Set-Cookie" to cookie)
                    )
                } else {
                    try { Thread.sleep(450L) } catch (_: Exception) {}
                    writeJsonResponse(
                        rawOut,
                        401,
                        "Unauthorized",
                        JSONObject().put("ok", false).put("error", "Wrong screen password").toString()
                    )
                }
            }
            head.method == "POST" && head.path == "/api/screen/logout" -> {
                val tok = parseCookies(head.headers["cookie"])["host_screen_session"]
                if (tok != null) activeScreenTokens.remove(tok)
                writeJsonResponse(
                    rawOut,
                    200,
                    "OK",
                    JSONObject().put("ok", true).toString(),
                    extraHeaders = mapOf("Set-Cookie" to "host_screen_session=; Path=/; Max-Age=0; HttpOnly")
                )
            }
            head.method == "GET" && head.path == "/api/screen/stream" -> {
                if (!isScreenAuthenticated(head)) {
                    writeJsonResponse(rawOut, 401, "Unauthorized", JSONObject().put("error", "Screen locked").toString())
                } else {
                    streamMjpeg(socket, rawOut)
                }
            }
            head.method == "POST" && head.path == "/api/screen/config" -> {
                if (!isScreenAuthenticated(head)) {
                    writeJsonResponse(rawOut, 401, "Unauthorized", JSONObject().put("error", "Screen locked").toString())
                } else {
                    val bodyBytes = readExactBody(rawIn, head.bodyPrefix, contentLength.coerceAtMost(4096L))
                    val obj = try { JSONObject(String(bodyBytes, Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
                    val mirror = screenMirror
                    val fps = obj.optInt("fps", mirror?.targetFps ?: 15).coerceIn(1, 30)
                    val q = obj.optInt("quality", mirror?.jpegQuality ?: 65).coerceIn(25, 95)
                    val maxW = obj.optInt("maxWidth", mirror?.maxWidth ?: 720).coerceIn(360, 1080)
                    onScreenSettingsFromWeb(fps, q, maxW)
                    writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", true).toString())
                }
            }
            head.method == "POST" && head.path == "/api/screen/touch" -> {
                if (!isScreenAuthenticated(head)) {
                    writeJsonResponse(rawOut, 401, "Unauthorized", JSONObject().put("error", "Screen locked").toString())
                } else {
                    handleRemoteTouch(rawIn, rawOut, head.bodyPrefix, contentLength)
                }
            }
            head.method == "POST" && head.path == "/api/screen/nav" -> {
                if (!isScreenAuthenticated(head)) {
                    writeJsonResponse(rawOut, 401, "Unauthorized", JSONObject().put("error", "Screen locked").toString())
                } else {
                    handleRemoteNav(rawIn, rawOut, head.bodyPrefix, contentLength)
                }
            }
            head.method == "POST" && head.path == "/api/screen/type" -> {
                if (!isScreenAuthenticated(head)) {
                    writeJsonResponse(rawOut, 401, "Unauthorized", JSONObject().put("error", "Screen locked").toString())
                } else {
                    handleRemoteType(rawIn, rawOut, head.bodyPrefix, contentLength)
                }
            }
            else -> {
                writeJsonResponse(rawOut, 404, "Not Found", JSONObject().put("error", "Unknown endpoint").toString())
            }
        }
    }

    private fun isAuthenticated(head: HttpRequestHead): Boolean {
        if (!passwordEnabled) return true
        val token = parseCookies(head.headers["cookie"])["host_session"] ?: return false
        return activeSessionTokens.contains(token)
    }

    private fun isScreenAuthenticated(head: HttpRequestHead): Boolean {
        if (!isAuthenticated(head)) return false
        if (!screenPasswordEnabled) return true
        val token = parseCookies(head.headers["cookie"])["host_screen_session"] ?: return false
        return activeScreenTokens.contains(token)
    }

    private fun buildScreenStatusJson(head: HttpRequestHead): JSONObject {
        val mirror = screenMirror
        return JSONObject()
            .put("active", mirror?.isRunning() == true)
            .put("authenticated", isScreenAuthenticated(head))
            .put("passwordRequired", screenPasswordEnabled)
            .put("controlEnabled", screenControlEnabled)
            .put("accessibilityActive", AccessibilityDispatcher.isServiceActive(context))
            .put("fps", mirror?.targetFps ?: 15)
            .put("quality", mirror?.jpegQuality ?: 65)
            .put("maxWidth", mirror?.maxWidth ?: 720)
            .put("screenWidth", mirror?.realScreenWidth ?: 1080)
            .put("screenHeight", mirror?.realScreenHeight ?: 2400)
    }

    private fun streamMjpeg(socket: Socket, rawOut: BufferedOutputStream) {
        val mirror = screenMirror
        if (mirror == null || !mirror.isRunning()) {
            writeJsonResponse(rawOut, 503, "Service Unavailable", JSONObject().put("error", "Screen mirror not active").toString())
            return
        }

        try { socket.soTimeout = 0 } catch (_: Exception) {}
        activeScreenSockets.add(socket)
        onScreenViewersChanged(mirror.addViewer())

        try {
            val head = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: multipart/x-mixed-replace; boundary=omniframe\r\n" +
                "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
                "Pragma: no-cache\r\n" +
                "Connection: close\r\n\r\n"
            rawOut.write(head.toByteArray(Charsets.ISO_8859_1))
            rawOut.flush()

            var lastSeq = -1L
            while (running.get() && mirror.isRunning() && !socket.isClosed) {
                val (seq, bytes) = if (lastSeq < 0L) {
                    val cur = mirror.getLatestFrame()
                    if (cur.second != null) cur else mirror.waitForNextFrame(cur.first, 1000L)
                } else {
                    mirror.waitForNextFrame(lastSeq, 1000L)
                }

                if (!running.get() || !mirror.isRunning()) break
                if (bytes == null) continue

                lastSeq = seq
                val partHead = "--omniframe\r\nContent-Type: image/jpeg\r\nContent-Length: ${bytes.size}\r\n\r\n"
                rawOut.write(partHead.toByteArray(Charsets.ISO_8859_1))
                rawOut.write(bytes)
                rawOut.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                rawOut.flush()
            }
        } catch (_: Exception) {
        } finally {
            activeScreenSockets.remove(socket)
            onScreenViewersChanged(mirror.removeViewer())
        }
    }

    private fun handleRemoteTouch(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        prefix: ByteArray,
        contentLength: Long
    ) {
        if (!screenControlEnabled) {
            writeJsonResponse(rawOut, 403, "Forbidden", JSONObject().put("ok", false).put("error", "Remote control disabled on phone").toString())
            return
        }
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            writeJsonResponse(rawOut, 412, "Precondition Failed", JSONObject().put("ok", false).put("needsAccessibility", true).put("error", "Enable Omni Accessibility on phone").toString())
            return
        }
        val bodyBytes = readExactBody(rawIn, prefix, contentLength.coerceAtMost(4096L))
        val obj = try { JSONObject(String(bodyBytes, Charsets.UTF_8)) } catch (_: Exception) {
            writeJsonResponse(rawOut, 400, "Bad Request", JSONObject().put("ok", false).toString())
            return
        }

        val w = (screenMirror?.realScreenWidth ?: 1080).toFloat()
        val h = (screenMirror?.realScreenHeight ?: 2400).toFloat()
        val type = obj.optString("type", "tap")
        val x1 = (obj.optDouble("x1", 0.5).toFloat().coerceIn(0f, 1f)) * w
        val y1 = (obj.optDouble("y1", 0.5).toFloat().coerceIn(0f, 1f)) * h

        val ok = when (type) {
            "long_press" -> AccessibilityDispatcher.dispatchLongPress(x1, y1, 700L)
            "swipe" -> {
                val x2 = (obj.optDouble("x2", 0.5).toFloat().coerceIn(0f, 1f)) * w
                val y2 = (obj.optDouble("y2", 0.5).toFloat().coerceIn(0f, 1f)) * h
                val dur = obj.optLong("durationMs", 280L).coerceIn(90L, 1200L)
                AccessibilityDispatcher.dispatchSwipe(x1, y1, x2, y2, dur)
            }
            else -> AccessibilityDispatcher.dispatchTap(x1, y1, 65L)
        }
        writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", ok).toString())
    }

    private fun handleRemoteNav(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        prefix: ByteArray,
        contentLength: Long
    ) {
        if (!screenControlEnabled) {
            writeJsonResponse(rawOut, 403, "Forbidden", JSONObject().put("ok", false).put("error", "Remote control disabled on phone").toString())
            return
        }
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            writeJsonResponse(rawOut, 412, "Precondition Failed", JSONObject().put("ok", false).put("needsAccessibility", true).put("error", "Enable Omni Accessibility on phone").toString())
            return
        }
        val bodyBytes = readExactBody(rawIn, prefix, contentLength.coerceAtMost(2048L))
        val actionName = try {
            JSONObject(String(bodyBytes, Charsets.UTF_8)).optString("action", "")
        } catch (_: Exception) { "" }

        val globalAction = when (actionName) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> -1
        }
        val ok = if (globalAction >= 0) AccessibilityDispatcher.performGlobalAction(globalAction) else false
        writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", ok).toString())
    }

    private fun handleRemoteType(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        prefix: ByteArray,
        contentLength: Long
    ) {
        if (!screenControlEnabled) {
            writeJsonResponse(rawOut, 403, "Forbidden", JSONObject().put("ok", false).put("error", "Remote control disabled on phone").toString())
            return
        }
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            writeJsonResponse(rawOut, 412, "Precondition Failed", JSONObject().put("ok", false).put("needsAccessibility", true).put("error", "Enable Omni Accessibility on phone").toString())
            return
        }
        val bodyBytes = readExactBody(rawIn, prefix, contentLength.coerceAtMost(32768L))
        val obj = try { JSONObject(String(bodyBytes, Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
        val text = obj.optString("text", "")
        val submit = obj.optBoolean("submit", false)
        val ok = if (text.isNotEmpty()) AccessibilityDispatcher.typeTextIntoTarget(null, text, submit) else false
        writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", ok).toString())
    }

    private fun isScreenAuthenticated(head: HttpRequestHead): Boolean {
        if (!isAuthenticated(head)) return false
        if (!screenPasswordEnabled) return true
        val token = parseCookies(head.headers["cookie"])["host_screen_session"] ?: return false
        return activeScreenTokens.contains(token)
    }

    private fun buildScreenStatusJson(head: HttpRequestHead): JSONObject {
        val mirror = screenMirror
        return JSONObject()
            .put("active", mirror?.isRunning() == true)
            .put("authenticated", isScreenAuthenticated(head))
            .put("passwordRequired", screenPasswordEnabled)
            .put("controlEnabled", screenControlEnabled)
            .put("accessibilityActive", AccessibilityDispatcher.isServiceActive(context))
            .put("fps", mirror?.targetFps ?: 15)
            .put("quality", mirror?.jpegQuality ?: 65)
            .put("maxWidth", mirror?.maxWidth ?: 720)
            .put("screenWidth", mirror?.realScreenWidth ?: 1080)
            .put("screenHeight", mirror?.realScreenHeight ?: 2400)
    }

    private fun streamMjpeg(socket: Socket, rawOut: BufferedOutputStream) {
        val mirror = screenMirror
        if (mirror == null || !mirror.isRunning()) {
            writeJsonResponse(rawOut, 503, "Service Unavailable", JSONObject().put("error", "Screen mirror not active").toString())
            return
        }

        try { socket.soTimeout = 0 } catch (_: Exception) {}
        activeScreenSockets.add(socket)
        onScreenViewersChanged(mirror.addViewer())

        try {
            val head = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: multipart/x-mixed-replace; boundary=omniframe\r\n" +
                "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
                "Pragma: no-cache\r\n" +
                "Connection: close\r\n\r\n"
            rawOut.write(head.toByteArray(Charsets.ISO_8859_1))
            rawOut.flush()

            var lastSeq = -1L
            while (running.get() && mirror.isRunning() && !socket.isClosed) {
                val (seq, bytes) = if (lastSeq < 0L) {
                    val cur = mirror.getLatestFrame()
                    if (cur.second != null) cur else mirror.waitForNextFrame(cur.first, 1000L)
                } else {
                    mirror.waitForNextFrame(lastSeq, 1000L)
                }

                if (!running.get() || !mirror.isRunning()) break
                if (bytes == null) continue

                lastSeq = seq
                val partHead = "--omniframe\r\nContent-Type: image/jpeg\r\nContent-Length: ${bytes.size}\r\n\r\n"
                rawOut.write(partHead.toByteArray(Charsets.ISO_8859_1))
                rawOut.write(bytes)
                rawOut.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                rawOut.flush()
            }
        } catch (_: Exception) {
        } finally {
            activeScreenSockets.remove(socket)
            onScreenViewersChanged(mirror.removeViewer())
        }
    }

    private fun handleRemoteTouch(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        prefix: ByteArray,
        contentLength: Long
    ) {
        if (!screenControlEnabled) {
            writeJsonResponse(rawOut, 403, "Forbidden", JSONObject().put("ok", false).put("error", "Remote control disabled on phone").toString())
            return
        }
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            writeJsonResponse(rawOut, 412, "Precondition Failed", JSONObject().put("ok", false).put("needsAccessibility", true).put("error", "Enable Omni Accessibility on phone").toString())
            return
        }
        val bodyBytes = readExactBody(rawIn, prefix, contentLength.coerceAtMost(4096L))
        val obj = try { JSONObject(String(bodyBytes, Charsets.UTF_8)) } catch (_: Exception) {
            writeJsonResponse(rawOut, 400, "Bad Request", JSONObject().put("ok", false).toString())
            return
        }

        val w = (screenMirror?.realScreenWidth ?: 1080).toFloat()
        val h = (screenMirror?.realScreenHeight ?: 2400).toFloat()
        val type = obj.optString("type", "tap")
        val x1 = (obj.optDouble("x1", 0.5).toFloat().coerceIn(0f, 1f)) * w
        val y1 = (obj.optDouble("y1", 0.5).toFloat().coerceIn(0f, 1f)) * h

        val ok = when (type) {
            "long_press" -> AccessibilityDispatcher.dispatchLongPress(x1, y1, 700L)
            "swipe" -> {
                val x2 = (obj.optDouble("x2", 0.5).toFloat().coerceIn(0f, 1f)) * w
                val y2 = (obj.optDouble("y2", 0.5).toFloat().coerceIn(0f, 1f)) * h
                val dur = obj.optLong("durationMs", 280L).coerceIn(90L, 1200L)
                AccessibilityDispatcher.dispatchSwipe(x1, y1, x2, y2, dur)
            }
            else -> AccessibilityDispatcher.dispatchTap(x1, y1, 65L)
        }
        writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", ok).toString())
    }

    private fun handleRemoteNav(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        prefix: ByteArray,
        contentLength: Long
    ) {
        if (!screenControlEnabled) {
            writeJsonResponse(rawOut, 403, "Forbidden", JSONObject().put("ok", false).put("error", "Remote control disabled on phone").toString())
            return
        }
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            writeJsonResponse(rawOut, 412, "Precondition Failed", JSONObject().put("ok", false).put("needsAccessibility", true).put("error", "Enable Omni Accessibility on phone").toString())
            return
        }
        val bodyBytes = readExactBody(rawIn, prefix, contentLength.coerceAtMost(2048L))
        val actionName = try {
            JSONObject(String(bodyBytes, Charsets.UTF_8)).optString("action", "")
        } catch (_: Exception) { "" }

        val globalAction = when (actionName) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> -1
        }
        val ok = if (globalAction >= 0) AccessibilityDispatcher.performGlobalAction(globalAction) else false
        writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", ok).toString())
    }

    private fun handleRemoteType(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        prefix: ByteArray,
        contentLength: Long
    ) {
        if (!screenControlEnabled) {
            writeJsonResponse(rawOut, 403, "Forbidden", JSONObject().put("ok", false).put("error", "Remote control disabled on phone").toString())
            return
        }
        if (!AccessibilityDispatcher.isServiceActive(context)) {
            writeJsonResponse(rawOut, 412, "Precondition Failed", JSONObject().put("ok", false).put("needsAccessibility", true).put("error", "Enable Omni Accessibility on phone").toString())
            return
        }
        val bodyBytes = readExactBody(rawIn, prefix, contentLength.coerceAtMost(32768L))
        val obj = try { JSONObject(String(bodyBytes, Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
        val text = obj.optString("text", "")
        val submit = obj.optBoolean("submit", false)
        val ok = if (text.isNotEmpty()) AccessibilityDispatcher.typeTextIntoTarget(null, text, submit) else false
        writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", ok).toString())
    }

    private fun handleStreamingUpload(
        rawIn: InputStream,
        rawOut: BufferedOutputStream,
        bodyPrefix: ByteArray,
        contentLength: Long,
        safeName: String,
        expectedSize: Long
    ) {
        if (contentLength < 0L) {
            writeJsonResponse(rawOut, 400, "Bad Request", JSONObject().put("error", "Missing Content-Length").toString())
            return
        }

        onLog("Incoming upload '$safeName' ($contentLength bytes)")
        val target = openUploadDestination(safeName)
        if (target == null) {
            onLog("Upload failed: cannot open destination for '$safeName'")
            writeJsonResponse(rawOut, 500, "Server Error", JSONObject().put("error", "Cannot create file in Downloads").toString())
            return
        }

        val startedAt = System.currentTimeMillis()
        var transferred = 0L
        var lastEmitMs = startedAt
        var success = false
        var errorMsg: String? = null

        try {
            target.outStream.use { out ->
                if (bodyPrefix.isNotEmpty() && contentLength > 0L) {
                    val toWrite = minOf(bodyPrefix.size.toLong(), contentLength).toInt()
                    out.write(bodyPrefix, 0, toWrite)
                    transferred += toWrite
                }

                val buf = ByteArray(128 * 1024)
                while (transferred < contentLength) {
                    val want = minOf(buf.size.toLong(), contentLength - transferred).toInt()
                    val n = rawIn.read(buf, 0, want)
                    if (n < 0) break
                    if (n == 0) continue
                    out.write(buf, 0, n)
                    transferred += n

                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 200L) {
                        lastEmitMs = now
                        val elapsedSec = ((now - startedAt).coerceAtLeast(100L)) / 1000.0
                        onTransferProgress(
                            ActiveTransfer(
                                fileName = safeName,
                                direction = "Receiving",
                                bytesTransferred = transferred,
                                totalBytes = expectedSize,
                                speedBps = (transferred / elapsedSec).toLong()
                            )
                        )
                    }
                }
                out.flush()
            }
            success = transferred >= contentLength
            if (!success) {
                errorMsg = "Incomplete stream ($transferred / $contentLength bytes)"
            }
        } catch (e: Exception) {
            success = false
            errorMsg = e.message ?: e.javaClass.simpleName
        } finally {
            onTransferProgress(null)
            target.finalize(success)
        }

        if (success) {
            onLog("Upload complete: '${target.finalName}' ($transferred bytes)")
            val savedItem = ReceivedFileItem(
                id = UUID.randomUUID().toString().take(8),
                name = target.finalName,
                sizeBytes = transferred,
                displayPath = target.displayPath,
                uriString = target.uri?.toString(),
                filePath = target.filePath,
                receivedAt = System.currentTimeMillis()
            )
            receivedFiles.add(0, savedItem)
            onReceivedFilesChanged(receivedFiles.toList())
            writeJsonResponse(rawOut, 200, "OK", JSONObject().put("ok", true).put("bytes", transferred).toString())
        } else {
            onLog("Upload failed for '$safeName': $errorMsg")
            writeJsonResponse(
                rawOut,
                500,
                "Upload Failed",
                JSONObject().put("ok", false).put("error", errorMsg ?: "Upload failed").toString()
            )
        }
    }

    private class UploadDestination(
        val finalName: String,
        val displayPath: String,
        val outStream: OutputStream,
        val uri: Uri?,
        val filePath: String?,
        val finalize: (Boolean) -> Unit
    )

    private fun openUploadDestination(safeName: String): UploadDestination? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Host")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    val os = resolver.openOutputStream(uri)
                    if (os != null) {
                        return UploadDestination(
                            finalName = safeName,
                            displayPath = "Downloads/Host/$safeName",
                            outStream = os,
                            uri = uri,
                            filePath = null
                        ) { ok ->
                            try {
                                if (ok) {
                                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                                    resolver.update(uri, done, null, null)
                                } else {
                                    resolver.delete(uri, null, null)
                                }
                            } catch (_: Exception) {}
                        }
                    } else {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }

        // Fallback for Android 8-9 or restricted profiles
        val hostDir = try {
            val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            File(dl, "Host").apply { mkdirs() }
        } catch (_: Exception) {
            File(pluginDataDir, "received").apply { mkdirs() }
        }
        val destFile = uniqueFile(hostDir, safeName)
        return try {
            val fos = FileOutputStream(destFile)
            UploadDestination(
                finalName = destFile.name,
                displayPath = destFile.absolutePath,
                outStream = fos,
                uri = null,
                filePath = destFile.absolutePath
            ) { ok ->
                if (!ok) {
                    try { destFile.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
            val fallbackDir = File(pluginDataDir, "received").apply { mkdirs() }
            val fallbackFile = uniqueFile(fallbackDir, safeName)
            try {
                val fos = FileOutputStream(fallbackFile)
                UploadDestination(
                    finalName = fallbackFile.name,
                    displayPath = fallbackFile.absolutePath,
                    outStream = fos,
                    uri = null,
                    filePath = fallbackFile.absolutePath
                ) { ok ->
                    if (!ok) try { fallbackFile.delete() } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun streamSharedFile(rawOut: BufferedOutputStream, item: SharedFileItem, rangeHeader: String?) {
        val uri = Uri.parse(item.uriString)
        val total = item.sizeBytes
        var start = 0L
        var end = (total - 1L).coerceAtLeast(0L)
        var isRange = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=") && total > 0L) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val parts = spec.split("-")
            if (parts.size == 2) {
                val s = parts[0].toLongOrNull()
                val e = parts[1].toLongOrNull()
                if (s != null) {
                    start = s.coerceIn(0L, total - 1L)
                    end = (e ?: (total - 1L)).coerceIn(start, total - 1L)
                    isRange = true
                } else if (e != null) {
                    start = (total - e).coerceAtLeast(0L)
                    end = total - 1L
                    isRange = true
                }
            }
        }

        val contentLen = if (total > 0L) (end - start + 1L) else -1L
        val pfd = try { context.contentResolver.openFileDescriptor(uri, "r") } catch (_: Exception) { null }
        val inputStream: InputStream? = if (pfd != null) {
            val fis = FileInputStream(pfd.fileDescriptor)
            if (start > 0L) {
                try {
                    fis.channel.position(start)
                } catch (_: Exception) {
                    skipFully(fis, start)
                }
            }
            fis
        } else {
            val s = try { context.contentResolver.openInputStream(uri) } catch (_: Exception) { null }
            if (s != null && start > 0L) skipFully(s, start)
            s
        }

        if (inputStream == null) {
            try { pfd?.close() } catch (_: Exception) {}
            writeJsonResponse(rawOut, 404, "Not Found", JSONObject().put("error", "Source file unavailable").toString())
            return
        }

        val headerSb = StringBuilder()
        if (isRange && contentLen >= 0L) {
            headerSb.append("HTTP/1.1 206 Partial Content\r\n")
            headerSb.append("Content-Range: bytes $start-$end/$total\r\n")
        } else {
            headerSb.append("HTTP/1.1 200 OK\r\n")
        }
        headerSb.append("Content-Type: ${item.mimeType.ifBlank { "application/octet-stream" }}\r\n")
        headerSb.append("Accept-Ranges: bytes\r\n")
        val safeHeaderName = item.name.replace("\"", "_")
        headerSb.append("Content-Disposition: attachment; filename=\"$safeHeaderName\"\r\n")
        if (contentLen >= 0L) {
            headerSb.append("Content-Length: $contentLen\r\n")
        }
        headerSb.append("Connection: close\r\n\r\n")
        rawOut.write(headerSb.toString().toByteArray(Charsets.ISO_8859_1))

        val startedAt = System.currentTimeMillis()
        var sent = 0L
        var lastEmit = startedAt
        try {
            inputStream.use { ins ->
                val buf = ByteArray(128 * 1024)
                var remaining = if (contentLen >= 0L) contentLen else Long.MAX_VALUE
                while (remaining > 0L && running.get()) {
                    val want = minOf(buf.size.toLong(), remaining).toInt()
                    val n = ins.read(buf, 0, want)
                    if (n < 0) break
                    rawOut.write(buf, 0, n)
                    sent += n
                    if (contentLen >= 0L) remaining -= n

                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 200L) {
                        lastEmit = now
                        val sec = ((now - startedAt).coerceAtLeast(100L)) / 1000.0
                        onTransferProgress(
                            ActiveTransfer(
                                fileName = item.name,
                                direction = "Sending",
                                bytesTransferred = sent,
                                totalBytes = if (contentLen > 0L) contentLen else total,
                                speedBps = (sent / sec).toLong()
                            )
                        )
                    }
                }
                rawOut.flush()
            }
        } catch (_: Exception) {
        } finally {
            try { pfd?.close() } catch (_: Exception) {}
            onTransferProgress(null)
        }
    }

    private fun readHttpHead(input: InputStream): HttpRequestHead? {
        val headerBuf = ByteArrayOutputStream(2048)
        val tmp = ByteArray(4096)
        var headerEndIdx = -1
        while (headerBuf.size() < 32768) {
            val n = input.read(tmp)
            if (n < 0) break
            headerBuf.write(tmp, 0, n)
            val arr = headerBuf.toByteArray()
            headerEndIdx = findHeaderEnd(arr)
            if (headerEndIdx >= 0) {
                val headStr = String(arr, 0, headerEndIdx, Charsets.ISO_8859_1)
                val bodyStart = headerEndIdx + 4
                val prefix = if (bodyStart < arr.size) arr.copyOfRange(bodyStart, arr.size) else ByteArray(0)
                return parseHeadString(headStr, prefix)
            }
        }
        return null
    }

    private fun findHeaderEnd(arr: ByteArray): Int {
        for (i in 0..(arr.size - 4)) {
            if (arr[i] == 13.toByte() && arr[i + 1] == 10.toByte() && arr[i + 2] == 13.toByte() && arr[i + 3] == 10.toByte()) {
                return i
            }
        }
        return -1
    }

    private fun parseHeadString(headStr: String, prefix: ByteArray): HttpRequestHead? {
        val lines = headStr.split("\r\n")
        if (lines.isEmpty()) return null
        val reqParts = lines[0].split(" ")
        if (reqParts.size < 2) return null

        val method = reqParts[0].uppercase()
        val rawTarget = reqParts[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val query = HashMap<String, String>()
        if (qIdx >= 0 && qIdx + 1 < rawTarget.length) {
            rawTarget.substring(qIdx + 1).split("&").forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = urlDecode(pair.substring(0, eq))
                    val v = urlDecode(pair.substring(eq + 1))
                    query[k] = v
                }
            }
        }

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon > 0) {
                headers[lines[i].substring(0, colon).trim().lowercase()] = lines[i].substring(colon + 1).trim()
            }
        }
        return HttpRequestHead(method, path, query, headers, prefix)
    }

    private fun readExactBody(input: InputStream, prefix: ByteArray, length: Long): ByteArray {
        if (length <= 0L) return ByteArray(0)
        val target = length.toInt()
        val out = ByteArrayOutputStream(target)
        val preCount = minOf(prefix.size, target)
        if (preCount > 0) out.write(prefix, 0, preCount)
        val buf = ByteArray(4096)
        while (out.size() < target) {
            val want = minOf(buf.size, target - out.size())
            val n = input.read(buf, 0, want)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun writeJsonResponse(
        out: BufferedOutputStream,
        code: Int,
        statusText: String,
        json: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        writeBytesResponse(out, code, statusText, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8), extraHeaders)
    }

    private fun writeBytesResponse(
        out: BufferedOutputStream,
        code: Int,
        statusText: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $statusText\r\n")
        sb.append("Content-Type: $contentType\r\n")
        sb.append("Content-Length: ${body.size}\r\n")
        sb.append("Cache-Control: no-store\r\n")
        extraHeaders.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    private fun parseCookies(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val map = HashMap<String, String>()
        raw.split(";").forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) {
                map[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
            }
        }
        return map
    }

    private fun skipFully(ins: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = ins.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val r = ins.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (r < 0) break
                remaining -= r
            }
        }
    }

    private fun sanitizeFilename(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace("..", "_")
            .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            .trim()
        return base.ifEmpty { "file_${System.currentTimeMillis()}" }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$idx$ext")
            idx++
        }
        return candidate
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }

    private fun urlDecode(s: String): String {
        return try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }
    }
}