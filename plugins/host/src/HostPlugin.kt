package com.omni.plugin.host

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.AccessibilityDispatcher
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.plugin.host.model.HostUiState
import com.omni.plugin.host.model.SharedFileItem
import com.omni.plugin.host.model.SharedTextItem
import com.omni.plugin.host.server.LocalHostServer
import com.omni.plugin.host.server.NetworkAddressHelper
import com.omni.plugin.host.server.ScreenMirrorEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class HostPlugin : PluginEntry() {

    private var appContext: Context? = null
    private var hostBridge: HostBridge? = null
    private var server: LocalHostServer? = null
    private var screenMirror: ScreenMirrorEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var uiState by mutableStateOf(HostUiState())

    private fun ensureInitialized(context: Context, bridge: HostBridge) {
        val ctx = context.applicationContext
        appContext = ctx
        hostBridge = bridge

        if (server == null) {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedPort = prefs.getInt(KEY_PORT, 7777).coerceIn(1024, 65535)
            val savedPwEnabled = prefs.getBoolean(KEY_PW_ENABLED, true)
            var savedPw = prefs.getString(KEY_PASSWORD, null)
            if (savedPw.isNullOrBlank()) {
                savedPw = generatePin()
                prefs.edit().putString(KEY_PASSWORD, savedPw).apply()
            }
            val savedAutoCopy = prefs.getBoolean(KEY_AUTO_COPY, true)
            val savedScrPwEnabled = prefs.getBoolean(KEY_SCREEN_PW_ENABLED, true)
            var savedScrPw = prefs.getString(KEY_SCREEN_PW, null)
            if (savedScrPw.isNullOrBlank()) {
                savedScrPw = generateScreenPass()
                prefs.edit().putString(KEY_SCREEN_PW, savedScrPw).apply()
            }
            val savedScrCtrl = prefs.getBoolean(KEY_SCREEN_CONTROL, true)
            val savedFps = prefs.getInt(KEY_SCREEN_FPS, 15).coerceIn(5, 30)
            val savedQuality = prefs.getInt(KEY_SCREEN_QUALITY, 65).coerceIn(25, 95)
            val savedMaxW = prefs.getInt(KEY_SCREEN_MAX_WIDTH, 720).coerceIn(360, 1080)
            val savedKeepAwake = prefs.getBoolean(KEY_KEEP_SCREEN_AWAKE, true)

            val mirror = ScreenMirrorEngine(
                context = ctx,
                onStopped = {
                    mainHandler.post {
                        applyKeepScreenAwake(hostBridge, false)
                        uiState = uiState.copy(screenMirrorActive = false, screenActualFps = 0, screenViewersCount = 0)
                        hostBridge?.stopProjectionService()
                        if (server?.isRunning() == true) {
                            val primary = uiState.endpoints.firstOrNull()?.ip ?: "hotspot-ip"
                            hostBridge?.startForegroundTask("Host Active", "http://$primary:${uiState.port}")
                        }
                    }
                },
                onStats = { actualFps, _, _ ->
                    mainHandler.post {
                        uiState = uiState.copy(screenActualFps = actualFps)
                    }
                },
                onLog = { msg -> bridge.log("HOST_SCREEN", msg) }
            )
            screenMirror = mirror

            val srv = LocalHostServer(
                context = ctx,
                pluginDataDir = File(bridge.getPluginDir()),
                onTextsChanged = { list ->
                    savePersistedTexts(bridge, list)
                    mainHandler.post { uiState = uiState.copy(texts = list) }
                },
                onDesktopTextArrived = { txt ->
                    mainHandler.post {
                        if (uiState.autoCopyIncomingText) {
                            hostBridge?.copyToClipboard(txt)
                        }
                        hostBridge?.vibrate(40L)
                        hostBridge?.showToast("Received text from desktop")
                    }
                },
                onReceivedFilesChanged = { list ->
                    mainHandler.post {
                        uiState = uiState.copy(receivedFiles = list)
                        hostBridge?.vibrate(50L)
                        hostBridge?.showToast("Saved ${list.firstOrNull()?.name ?: "file"} to Downloads/Host")
                    }
                },
                onActiveSessionsChanged = { count ->
                    mainHandler.post { uiState = uiState.copy(activeSessionsCount = count) }
                },
                onTransferProgress = { transfer ->
                    mainHandler.post { uiState = uiState.copy(activeTransfer = transfer) }
                },
                onServerStoppedUnexpectedly = { err ->
                    mainHandler.post {
                        hostBridge?.releaseWakeLock()
                        hostBridge?.stopForegroundTask()
                        uiState = uiState.copy(isRunning = false, statusError = err)
                    }
                },
                onLog = { msg -> bridge.log("HOST", msg) },
                screenMirror = mirror,
                onScreenSettingsFromWeb = { fps, q, maxW ->
                    mainHandler.post {
                        saveScreenStreamConfig(fps, q, maxW)
                    }
                },
                onScreenViewersChanged = { cnt ->
                    mainHandler.post {
                        uiState = uiState.copy(screenViewersCount = cnt)
                    }
                }
            )
            srv.screenPasswordEnabled = savedScrPwEnabled
            srv.screenPassword = savedScrPw
            srv.screenControlEnabled = savedScrCtrl

            val loadedTexts = loadPersistedTexts(bridge)
            srv.texts.addAll(loadedTexts)
            server = srv

            uiState = uiState.copy(
                port = savedPort,
                passwordEnabled = savedPwEnabled,
                password = savedPw,
                autoCopyIncomingText = savedAutoCopy,
                endpoints = NetworkAddressHelper.discoverEndpoints(),
                texts = loadedTexts,
                screenPasswordEnabled = savedScrPwEnabled,
                screenPassword = savedScrPw,
                screenControlEnabled = savedScrCtrl,
                screenFps = savedFps,
                screenQuality = savedQuality,
                screenMaxWidth = savedMaxW,
                accessibilityActive = AccessibilityDispatcher.isServiceActive(ctx),
                keepScreenAwake = savedKeepAwake,
                canDrawOverlays = bridge.canDrawOverlays()
            )
        } else {
            refreshEndpoints()
        }
    }

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        ensureInitialized(context, bridge)
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF0A0D12),
                        surface = Color(0xFF131822),
                        primary = Color(0xFF3B82F6)
                    )
                ) {
                    HostScreen(
                        state = uiState,
                        onToggleServer = { toggleServer(bridge) },
                        onRefreshNetwork = { refreshEndpoints() },
                        onCopyLink = { url -> bridge.copyToClipboard(url) },
                        onCopyPassword = { bridge.copyToClipboard(uiState.password) },
                        onCopyScreenPassword = { bridge.copyToClipboard(uiState.screenPassword) },
                        onUpdateScreenPassword = { enabled, newPw ->
                            updateScreenPasswordOnly(bridge, enabled, newPw)
                        },
                        onToggleKeepScreenAwake = { enabled ->
                            toggleKeepScreenAwake(bridge, enabled)
                        },
                        onRequestOverlayPermission = {
                            bridge.requestOverlayPermission()
                        },
                        onToggleScreenMirror = { toggleScreenMirror(bridge) },
                        onLockScreenViewers = {
                            server?.dropScreenSessions()
                            bridge.showToast("Screen viewers locked")
                        },
                        onOpenAccessibilitySettings = {
                            AccessibilityDispatcher.openAccessibilitySettings(context)
                        },
                        onOpenHotspotSettings = { openHotspotSettings(bridge) },
                        onDropBrowserSessions = {
                            server?.dropAllBrowserSessions()
                            bridge.showToast("All browser sessions locked")
                        },
                        onUpdateSettings = { port, pwEnabled, pw, autoCopy, scrPwEn, scrPw, scrCtrl, fps, qual, maxW ->
                            updateSettings(bridge, port, pwEnabled, pw, autoCopy, scrPwEn, scrPw, scrCtrl, fps, qual, maxW)
                        },
                        onSendText = { title, txt -> addPhoneText(bridge, title, txt) },
                        onCopyTextItem = { txt -> bridge.copyToClipboard(txt) },
                        onDeleteTextItem = { id -> deleteTextItem(bridge, id) },
                        onPickFilesToShare = { pickFilesForDesktop(bridge) },
                        onRemoveSharedFile = { id -> removeSharedFile(id) },
                        onClearAll = { clearAllSharedData(bridge) },
                        onClose = { bridge.close() }
                    )
                }
            }
        }
    }

    override fun onStop(context: Context) {
        stopScreenMirrorInternal()
        stopServerInternal()
    }

    override fun onSystemEvent(event: String, payload: Map<String, Any>) {
        if (event == "FORCE_TEARDOWN") {
            stopScreenMirrorInternal()
            stopServerInternal()
        }
    }

    private fun refreshEndpoints() {
        val ctx = appContext
        val bridge = hostBridge
        uiState = uiState.copy(
            endpoints = NetworkAddressHelper.discoverEndpoints(),
            accessibilityActive = AccessibilityDispatcher.isServiceActive(ctx),
            canDrawOverlays = bridge?.canDrawOverlays() ?: false
        )
    }

    private fun updateScreenPasswordOnly(bridge: HostBridge, enabled: Boolean, rawPw: String) {
        val ctx = appContext ?: return
        val cleanPw = rawPw.trim().ifEmpty { generateScreenPass() }
        val changed = enabled != uiState.screenPasswordEnabled || cleanPw != uiState.screenPassword

        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SCREEN_PW_ENABLED, enabled)
            .putString(KEY_SCREEN_PW, cleanPw)
            .apply()

        server?.let { srv ->
            srv.screenPasswordEnabled = enabled
            srv.screenPassword = cleanPw
            if (changed) srv.dropScreenSessions()
        }

        uiState = uiState.copy(
            screenPasswordEnabled = enabled,
            screenPassword = cleanPw
        )
        bridge.showToast("Screen password updated")
    }

    private fun toggleKeepScreenAwake(bridge: HostBridge, enabled: Boolean) {
        val ctx = appContext ?: return
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_KEEP_SCREEN_AWAKE, enabled)
            .apply()

        val hasOverlay = bridge.canDrawOverlays()
        uiState = uiState.copy(
            keepScreenAwake = enabled,
            canDrawOverlays = hasOverlay
        )

        if (uiState.screenMirrorActive) {
            applyKeepScreenAwake(bridge, enabled)
        }

        if (enabled && !hasOverlay) {
            bridge.showToast("Grant overlay permission to keep screen awake across all apps")
        }
    }

    private fun applyKeepScreenAwake(bridge: HostBridge?, keepOn: Boolean) {
        val ctx = appContext ?: return
        val b = bridge ?: return
        if (keepOn) {
            if (b.canDrawOverlays()) {
                val pixel = View(ctx).apply { alpha = 0.01f }
                b.showOverlay(
                    tag = TAG_KEEP_SCREEN_ON_OVERLAY,
                    view = pixel,
                    width = 1,
                    height = 1,
                    gravity = Gravity.TOP or Gravity.START,
                    x = 0,
                    y = 0,
                    focusable = false,
                    touchable = false
                )
            }
            mainHandler.post {
                val win = (b as? Any)?.let { findHostActivityWindow() }
                win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        } else {
            b.dismissOverlay(TAG_KEEP_SCREEN_ON_OVERLAY)
            mainHandler.post {
                findHostActivityWindow()?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private fun findHostActivityWindow(): android.view.Window? {
        var ctx: Context? = appContext
        while (ctx is android.content.ContextWrapper) {
            if (ctx is Activity) return ctx.window
            ctx = ctx.baseContext
        }
        return null
    }

    private fun toggleScreenMirror(bridge: HostBridge) {
        if (screenMirror?.isRunning() == true) {
            stopScreenMirrorInternal()
            bridge.showToast("Screen mirror stopped")
            return
        }

        val launchMirror = {
            bridge.requestMediaProjection { resultCode, data ->
                if (resultCode != Activity.RESULT_OK || data == null) {
                    bridge.showToast("Screen share permission cancelled")
                    return@requestMediaProjection
                }

                // Auto-start HTTP server if offline so browser can connect right away
                val srv = server
                if (srv != null && !srv.isRunning()) {
                    refreshEndpoints()
                    val res = srv.start(uiState.port, uiState.passwordEnabled, uiState.password)
                    if (res.isSuccess) {
                        bridge.acquireWakeLock("HostServer")
                        uiState = uiState.copy(isRunning = true, statusError = null)
                    } else {
                        bridge.showToast("Could not start Host on port ${uiState.port}")
                        return@requestMediaProjection
                    }
                }

                val primary = uiState.endpoints.firstOrNull()?.ip ?: "hotspot-ip"
                bridge.startProjectionService(
                    resultCode = resultCode,
                    data = data,
                    title = "Host Screen Mirror",
                    message = "Streaming locally at http://$primary:${uiState.port}"
                ) { projection ->
                    if (projection == null) {
                        bridge.showToast("Failed starting screen capture service")
                        return@startProjectionService
                    }
                    screenMirror?.start(
                        mediaProjection = projection,
                        fps = uiState.screenFps,
                        quality = uiState.screenQuality,
                        maxW = uiState.screenMaxWidth
                    )
                    if (uiState.keepScreenAwake) {
                        applyKeepScreenAwake(bridge, true)
                    }
                    uiState = uiState.copy(
                        screenMirrorActive = true,
                        accessibilityActive = AccessibilityDispatcher.isServiceActive(appContext),
                        canDrawOverlays = bridge.canDrawOverlays()
                    )
                    bridge.vibrate(45L)
                    bridge.showToast("Screen Mirror live in Phone Screen tab!")
                }
            }
        }

        if (Build.VERSION.SDK_INT >= 33 && !bridge.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            bridge.requestPermission(Manifest.permission.POST_NOTIFICATIONS) {
                launchMirror()
            }
        } else {
            launchMirror()
        }
    }

    private fun stopScreenMirrorInternal() {
        applyKeepScreenAwake(hostBridge, false)
        screenMirror?.stop()
        server?.dropScreenSessions()
        hostBridge?.stopProjectionService()
        if (server?.isRunning() == true) {
            val primary = uiState.endpoints.firstOrNull()?.ip ?: "hotspot-ip"
            hostBridge?.startForegroundTask("Host Active", "http://$primary:${uiState.port}")
        }
        mainHandler.post {
            uiState = uiState.copy(screenMirrorActive = false, screenActualFps = 0, screenViewersCount = 0)
        }
    }

    private fun saveScreenStreamConfig(fps: Int, quality: Int, maxW: Int) {
        val ctx = appContext ?: return
        val cleanFps = fps.coerceIn(5, 30)
        val cleanQual = quality.coerceIn(25, 95)
        val cleanMaxW = maxW.coerceIn(360, 1080)
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SCREEN_FPS, cleanFps)
            .putInt(KEY_SCREEN_QUALITY, cleanQual)
            .putInt(KEY_SCREEN_MAX_WIDTH, cleanMaxW)
            .apply()
        screenMirror?.updateConfig(cleanFps, cleanQual, cleanMaxW)
        uiState = uiState.copy(
            screenFps = cleanFps,
            screenQuality = cleanQual,
            screenMaxWidth = cleanMaxW
        )
    }

    private fun toggleServer(bridge: HostBridge) {
        val srv = server ?: return
        if (srv.isRunning()) {
            stopServerInternal()
            bridge.showToast("Host stopped")
            return
        }

        val startBlock = {
            refreshEndpoints()
            val res = srv.start(uiState.port, uiState.passwordEnabled, uiState.password)
            if (res.isSuccess) {
                bridge.acquireWakeLock("HostServer")
                val primary = uiState.endpoints.firstOrNull()?.ip ?: "hotspot-ip"
                bridge.startForegroundTask("Host Active", "http://$primary:${uiState.port}")
                uiState = uiState.copy(isRunning = true, statusError = null)
                bridge.vibrate(45L)
            } else {
                val msg = res.exceptionOrNull()?.message ?: "Could not start on port ${uiState.port}"
                uiState = uiState.copy(isRunning = false, statusError = msg)
                bridge.showToast("Port ${uiState.port} busy: try another port")
            }
        }

        if (Build.VERSION.SDK_INT >= 33 && !bridge.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            bridge.requestPermission(Manifest.permission.POST_NOTIFICATIONS) {
                startBlock()
            }
        } else {
            startBlock()
        }
    }

    private fun stopServerInternal() {
        stopScreenMirrorInternal()
        server?.stop()
        hostBridge?.releaseWakeLock()
        hostBridge?.stopForegroundTask()
        mainHandler.post {
            uiState = uiState.copy(isRunning = false, activeTransfer = null)
        }
    }

    private fun updateSettings(
        bridge: HostBridge,
        newPort: Int,
        pwEnabled: Boolean,
        newPw: String,
        autoCopy: Boolean,
        scrPwEnabled: Boolean,
        newScrPw: String,
        scrControl: Boolean,
        fps: Int,
        quality: Int,
        maxW: Int
    ) {
        val ctx = appContext ?: return
        val cleanPort = newPort.coerceIn(1024, 65535)
        val cleanPw = newPw.trim().ifEmpty { generatePin() }
        val cleanScrPw = newScrPw.trim().ifEmpty { generateScreenPass() }
        val cleanFps = fps.coerceIn(5, 30)
        val cleanQual = quality.coerceIn(25, 95)
        val cleanMaxW = maxW.coerceIn(360, 1080)

        val portChanged = cleanPort != uiState.port
        val pwChanged = cleanPw != uiState.password || pwEnabled != uiState.passwordEnabled
        val scrPwChanged = cleanScrPw != uiState.screenPassword || scrPwEnabled != uiState.screenPasswordEnabled

        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_PORT, cleanPort)
            .putBoolean(KEY_PW_ENABLED, pwEnabled)
            .putString(KEY_PASSWORD, cleanPw)
            .putBoolean(KEY_AUTO_COPY, autoCopy)
            .putBoolean(KEY_SCREEN_PW_ENABLED, scrPwEnabled)
            .putString(KEY_SCREEN_PW, cleanScrPw)
            .putBoolean(KEY_SCREEN_CONTROL, scrControl)
            .putInt(KEY_SCREEN_FPS, cleanFps)
            .putInt(KEY_SCREEN_QUALITY, cleanQual)
            .putInt(KEY_SCREEN_MAX_WIDTH, cleanMaxW)
            .apply()

        server?.let { srv ->
            srv.passwordEnabled = pwEnabled
            srv.password = cleanPw
            srv.screenPasswordEnabled = scrPwEnabled
            srv.screenPassword = cleanScrPw
            srv.screenControlEnabled = scrControl
            if (pwChanged) srv.dropAllBrowserSessions()
            else if (scrPwChanged) srv.dropScreenSessions()
        }
        screenMirror?.updateConfig(cleanFps, cleanQual, cleanMaxW)

        uiState = uiState.copy(
            port = cleanPort,
            passwordEnabled = pwEnabled,
            password = cleanPw,
            autoCopyIncomingText = autoCopy,
            screenPasswordEnabled = scrPwEnabled,
            screenPassword = cleanScrPw,
            screenControlEnabled = scrControl,
            screenFps = cleanFps,
            screenQuality = cleanQual,
            screenMaxWidth = cleanMaxW
        )

        if (portChanged && server?.isRunning() == true) {
            stopServerInternal()
            toggleServer(bridge)
        }
        bridge.showToast("Host settings saved")
    }

    private fun addPhoneText(bridge: HostBridge, rawTitle: String, rawBody: String) {
        val cleanTitle = rawTitle.trim()
        val cleanBody = rawBody.trim()
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return
        val srv = server ?: return
        val item = SharedTextItem(
            id = UUID.randomUUID().toString().take(8),
            title = cleanTitle,
            text = cleanBody,
            sender = "Phone",
            createdAt = System.currentTimeMillis()
        )
        srv.texts.add(0, item)
        val snap = srv.texts.toList()
        savePersistedTexts(bridge, snap)
        uiState = uiState.copy(texts = snap)
    }

    private fun deleteTextItem(bridge: HostBridge, id: String) {
        val srv = server ?: return
        srv.texts.removeAll { it.id == id }
        val snap = srv.texts.toList()
        savePersistedTexts(bridge, snap)
        uiState = uiState.copy(texts = snap)
    }

    private fun pickFilesForDesktop(bridge: HostBridge) {
        val ctx = appContext ?: return
        bridge.pickFiles("*/*", allowMultiple = true) { uris ->
            if (uris.isEmpty()) return@pickFiles
            val srv = server ?: return@pickFiles
            for (uri in uris) {
                try {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}

                val (name, size) = queryUriMeta(ctx, uri)
                val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
                val item = SharedFileItem(
                    id = UUID.randomUUID().toString().take(8),
                    name = name,
                    sizeBytes = size,
                    mimeType = mime,
                    uriString = uri.toString(),
                    addedAt = System.currentTimeMillis()
                )
                if (srv.sharedFiles.none { it.uriString == item.uriString }) {
                    srv.sharedFiles.add(0, item)
                }
            }
            uiState = uiState.copy(sharedFiles = srv.sharedFiles.toList())
            bridge.showToast("Added ${uris.size} file(s) to Host")
        }
    }

    private fun removeSharedFile(id: String) {
        val srv = server ?: return
        srv.sharedFiles.removeAll { it.id == id }
        uiState = uiState.copy(sharedFiles = srv.sharedFiles.toList())
    }

    private fun clearAllSharedData(bridge: HostBridge) {
        val srv = server ?: return
        srv.texts.clear()
        srv.sharedFiles.clear()
        srv.receivedFiles.clear()
        savePersistedTexts(bridge, emptyList())
        uiState = uiState.copy(
            texts = emptyList(),
            sharedFiles = emptyList(),
            receivedFiles = emptyList()
        )
        bridge.showToast("Cleared shared files & text")
    }

    private fun openHotspotSettings(bridge: HostBridge) {
        val opened = bridge.runIntent(Settings.ACTION_WIRELESS_SETTINGS, null, null)
        if (!opened) {
            bridge.runIntent(Settings.ACTION_WIFI_SETTINGS, null, null)
        }
    }

    private fun queryUriMeta(ctx: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        val n = cursor.getString(nameIdx)
                        if (!n.isNullOrBlank()) name = n
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {}
        return name to size
    }

    private fun savePersistedTexts(bridge: HostBridge, list: List<SharedTextItem>) {
        try {
            val arr = JSONArray()
            list.take(80).forEach { t ->
                arr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("title", t.title)
                        .put("text", t.text)
                        .put("sender", t.sender)
                        .put("createdAt", t.createdAt)
                )
            }
            bridge.saveFile(TEXTS_FILE, arr.toString().toByteArray(Charsets.UTF_8))
        } catch (_: Exception) {}
    }

    private fun loadPersistedTexts(bridge: HostBridge): List<SharedTextItem> {
        return try {
            val bytes = bridge.readFile(TEXTS_FILE) ?: return emptyList()
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val out = ArrayList<SharedTextItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    SharedTextItem(
                        id = o.getString("id"),
                        title = o.optString("title", ""),
                        text = o.optString("text", ""),
                        sender = o.optString("sender", "Phone"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val PREFS_NAME = "omni_host_prefs"
        private const val KEY_PORT = "host_port"
        private const val KEY_PW_ENABLED = "host_pw_enabled"
        private const val KEY_PASSWORD = "host_password"
        private const val KEY_AUTO_COPY = "host_auto_copy"
        private const val KEY_SCREEN_PW_ENABLED = "host_screen_pw_enabled"
        private const val KEY_SCREEN_PW = "host_screen_pw"
        private const val KEY_SCREEN_CONTROL = "host_screen_control"
        private const val KEY_SCREEN_FPS = "host_screen_fps"
        private const val KEY_SCREEN_QUALITY = "host_screen_quality"
        private const val KEY_SCREEN_MAX_WIDTH = "host_screen_max_width"
        private const val KEY_KEEP_SCREEN_AWAKE = "host_keep_screen_awake"
        private const val TAG_KEEP_SCREEN_ON_OVERLAY = "host_keep_screen_on"
        private const val TEXTS_FILE = "shared_texts.json"

        fun generatePin(): String {
            val r = SecureRandom()
            return (1000 + r.nextInt(9000)).toString()
        }

        fun generateScreenPass(): String {
            val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            val r = SecureRandom()
            return (1..6).map { chars[r.nextInt(chars.length)] }.joinToString("")
        }
    }
}

@Composable
private fun HostScreen(
    state: HostUiState,
    onToggleServer: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onCopyLink: (String) -> Unit,
    onCopyPassword: () -> Unit,
    onCopyScreenPassword: () -> Unit,
    onUpdateScreenPassword: (enabled: Boolean, newPw: String) -> Unit,
    onToggleKeepScreenAwake: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onToggleScreenMirror: () -> Unit,
    onLockScreenViewers: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenHotspotSettings: () -> Unit,
    onDropBrowserSessions: () -> Unit,
    onUpdateSettings: (port: Int, pwEnabled: Boolean, pw: String, autoCopy: Boolean, scrPwEn: Boolean, scrPw: String, scrCtrl: Boolean, fps: Int, qual: Int, maxW: Int) -> Unit,
    onSendText: (String, String) -> Unit,
    onCopyTextItem: (String) -> Unit,
    onDeleteTextItem: (String) -> Unit,
    onPickFilesToShare: () -> Unit,
    onRemoveSharedFile: (String) -> Unit,
    onClearAll: () -> Unit,
    onClose: () -> Unit
) {
    var showSettings by remember { mutableStateOf(false) }
    var showScreenPwDialog by remember { mutableStateOf(false) }
    var draftTitle by remember { mutableStateOf("") }
    var draftText by remember { mutableStateOf("") }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshNetwork()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0D12))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (state.isRunning) Color(0xFF22C55E) else Color(0xFF64748B))
                )
                Text("Host", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF131822),
                    border = BorderStroke(1.dp, Color(0xFF252E42))
                ) {
                    Text(
                        text = if (state.isRunning) "LIVE :${state.port}" else "OFFLINE",
                        color = if (state.isRunning) Color(0xFF22C55E) else Color(0xFF94A3B8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRefreshNetwork) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Network", tint = Color(0xFF94A3B8))
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFF94A3B8))
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF94A3B8))
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Server Control & Consistent Link Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF131822),
                    border = BorderStroke(
                        1.dp,
                        if (state.isRunning) Color(0xFF22C55E).copy(alpha = 0.45f) else Color(0xFF252E42)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (state.isRunning) "Server Running" else "Ready to Host",
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (state.isRunning) {
                                        "${state.activeSessionsCount} browser session(s) unlocked"
                                    } else {
                                        "Turn on Hotspot, Wi-Fi, or USB Tethering"
                                    },
                                    color = Color(0xFF8B9BB4),
                                    fontSize = 12.sp
                                )
                            }

                            Button(
                                onClick = onToggleServer,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.isRunning) Color(0xFFEF4444) else Color(0xFF22C55E)
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (state.isRunning) "Stop" else "Start Host",
                                    color = if (state.isRunning) Color.White else Color(0xFF052E16),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (!state.statusError.isNullOrBlank()) {
                            Text(
                                text = "Error: ${state.statusError}",
                                color = Color(0xFFEF4444),
                                fontSize = 12.sp
                            )
                        }

                        if (state.endpoints.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFF59E0A).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFF59E0A).copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "No Hotspot / Wi-Fi / USB link detected yet.",
                                        color = Color(0xFFF59E0A),
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = onOpenHotspotSettings) {
                                        Text("Hotspot", color = Color(0xFF3B82F6), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        } else {
                            state.endpoints.forEach { ep ->
                                val url = "http://${ep.ip}:${state.port}"
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF1A2130),
                                    border = BorderStroke(1.dp, Color(0xFF252E42)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onCopyLink(url) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = ep.label.uppercase(),
                                                color = if (ep.isHotspotLikely) Color(0xFF22C55E) else Color(0xFF8B9BB4),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = url,
                                                color = Color(0xFF60A5FA),
                                                fontSize = 15.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Text("COPY", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        // Password & Kick Sessions Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { if (state.passwordEnabled) onCopyPassword() }
                                    .padding(vertical = 4.dp)
                            ) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = if (state.passwordEnabled) Color(0xFFF59E0B) else Color(0xFF64748B),
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (state.passwordEnabled) "Password: ${state.password}" else "Password Lock: OFF",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontFamily = if (state.passwordEnabled) FontFamily.Monospace else FontFamily.Default,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (state.activeSessionsCount > 0) {
                                    Text(
                                        text = "Lock Browsers",
                                        color = Color(0xFFEF4444),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clickable { onDropBrowserSessions() }
                                            .padding(horizontal = 4.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = "Edit",
                                    color = Color(0xFF3B82F6),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clickable { showSettings = true }
                                        .padding(horizontal = 4.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Sleek Phone Screen Mirror & Remote Control Deck
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF131822),
                    border = BorderStroke(
                        1.dp,
                        if (state.screenMirrorActive) Color(0xFF3B82F6).copy(alpha = 0.55f) else Color(0xFF252E42)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (state.screenMirrorActive) "📱 Screen Mirror Live" else "📱 Phone Screen Mirror",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (state.screenMirrorActive) {
                                        "${state.screenFps} FPS cap • ${state.screenActualFps} FPS live • ${state.screenViewersCount} viewer(s)"
                                    } else {
                                        "${state.screenFps} FPS • ${state.screenMaxWidth}p • Separate Password"
                                    },
                                    color = if (state.screenMirrorActive) Color(0xFF60A5FA) else Color(0xFF8B9BB4),
                                    fontSize = 11.sp
                                )
                            }

                            Button(
                                onClick = onToggleScreenMirror,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.screenMirrorActive) Color(0xFFEF4444) else Color(0xFF3B82F6)
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (state.screenMirrorActive) "Stop" else "Start Mirror",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { if (state.screenPasswordEnabled) onCopyScreenPassword() }
                                    .padding(vertical = 2.dp)
                            ) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = if (state.screenPasswordEnabled) Color(0xFF3B82F6) else Color(0xFF64748B),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = if (state.screenPasswordEnabled) "Screen Key: ${state.screenPassword}" else "Screen Key: OFF",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontFamily = if (state.screenPasswordEnabled) FontFamily.Monospace else FontFamily.Default,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (state.screenMirrorActive) {
                                    Text(
                                        text = "Lock Viewers",
                                        color = Color(0xFFEF4444),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clickable { onLockScreenViewers() }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = "Edit",
                                    color = Color(0xFF3B82F6),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clickable { showScreenPwDialog = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }

                        HorizontalDivider(color = Color(0xFF1F2937))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Keep Screen Awake",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Prevents phone from turning off while sharing",
                                    color = Color(0xFF8B9BB4),
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = state.keepScreenAwake,
                                onCheckedChange = onToggleKeepScreenAwake
                            )
                        }

                        if (state.keepScreenAwake && !state.canDrawOverlays) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF3B82F6).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFF3B82F6).copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onRequestOverlayPermission() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Grant Overlay permission to stay awake in other apps",
                                        color = Color(0xFF93C5FD),
                                        fontSize = 11.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("Grant", color = Color(0xFF60A5FA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (state.screenControlEnabled && !state.accessibilityActive) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFF59E0A).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFF59E0A).copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenAccessibilitySettings() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Enable Omni Accessibility for remote clicks/swipes",
                                        color = Color(0xFFF59E0A),
                                        fontSize = 11.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("Enable", color = Color(0xFF60A5FA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Live Transfer Progress Card
            state.activeTransfer?.let { tr ->
                item {
                    val pct = if (tr.totalBytes > 0L) {
                        ((tr.bytesTransferred.toDouble() / tr.totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    } else 0
                    val ratio = if (tr.totalBytes > 0L) {
                        (tr.bytesTransferred.toFloat() / tr.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF131822),
                        border = BorderStroke(1.dp, Color(0xFF3B82F6).copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${tr.direction}: ${tr.fileName}",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "$pct% • ${formatBytes(tr.speedBps)}/s",
                                    color = Color(0xFF22C55E),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            LinearProgressIndicator(
                                progress = { ratio },
                                color = Color(0xFF22C55E),
                                trackColor = Color(0xFF1A2130),
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }
            }

            // Instant Text Drop Card
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF131822),
                    border = BorderStroke(1.dp, Color(0xFF252E42)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Send Text to Desktop", color = Color(0xFF8B9BB4), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = draftTitle,
                            onValueChange = { draftTitle = it },
                            placeholder = { Text("Title (optional)", color = Color(0xFF64748B), fontSize = 13.sp) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF3B82F6),
                                unfocusedBorderColor = Color(0xFF252E42)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { draftText = it },
                            placeholder = { Text("Paste link, code, or message...", color = Color(0xFF64748B), fontSize = 13.sp) },
                            maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF3B82F6),
                                unfocusedBorderColor = Color(0xFF252E42)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(
                                onClick = {
                                    onSendText(draftTitle, draftText)
                                    draftTitle = ""
                                    draftText = ""
                                },
                                enabled = draftText.isNotBlank() || draftTitle.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Send Text", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Shared Texts History
            if (state.texts.isNotEmpty()) {
                item {
                    Text(
                        "Text Feed (${state.texts.size})",
                        color = Color(0xFF8B9BB4),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                items(state.texts, key = { "txt_${it.id}" }) { t ->
                    var expanded by remember(t.id) { mutableStateOf(false) }
                    val isLong = remember(t.text) {
                        t.text.length > 260 || t.text.count { it == '\n' } >= 5
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF131822),
                        border = BorderStroke(1.dp, Color(0xFF252E42)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${t.sender} • ${formatTime(t.createdAt)}",
                                    color = if (t.sender == "Desktop") Color(0xFF22C55E) else Color(0xFF60A5FA),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color(0xFF1A2130),
                                        border = BorderStroke(1.dp, Color(0xFF252E42)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onCopyTextItem(t.text.ifBlank { t.title }) }
                                    ) {
                                        Text(
                                            text = "Copy",
                                            color = Color(0xFF60A5FA),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteTextItem(t.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete",
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            if (t.title.isNotBlank()) {
                                Text(
                                    text = t.title,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (t.text.isNotBlank()) {
                                Text(
                                    text = t.text,
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    maxLines = if (expanded) Int.MAX_VALUE else 6,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (isLong) {
                                Text(
                                    text = if (expanded) "Show less" else "Show more (${t.text.length} chars)",
                                    color = Color(0xFF60A5FA),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { expanded = !expanded }
                                        .padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Share Files from Phone -> PC
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Phone → Desktop (${state.sharedFiles.size})",
                        color = Color(0xFF8B9BB4),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Button(
                        onClick = onPickFilesToShare,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6FEB)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pick Files", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (state.sharedFiles.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF131822),
                        border = BorderStroke(1.dp, Color(0xFF252E42)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Tap Pick Files to let your desktop download files directly from your phone.",
                            color = Color(0xFF64748B),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(state.sharedFiles, key = { "sf_${it.id}" }) { f ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF131822),
                        border = BorderStroke(1.dp, Color(0xFF252E42)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            val isSendingNow = state.activeTransfer?.direction == "Sending" && state.activeTransfer.fileName == f.name
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sizeLabel = if (f.sizeBytes >= 0) formatBytes(f.sizeBytes) else "Ready"
                                Text(
                                    text = if (isSendingNow) "$sizeLabel • Sending to desktop..." else "$sizeLabel • Ready for desktop to download",
                                    color = if (isSendingNow) Color(0xFF22C55E) else Color(0xFF8B9BB4),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onRemoveSharedFile(f.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove", tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // Received Files from PC -> Phone
            if (state.receivedFiles.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Received in Downloads/Host (${state.receivedFiles.size})",
                            color = Color(0xFF8B9BB4),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Clear List",
                            color = Color(0xFFEF4444),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { onClearAll() }
                        )
                    }
                }
                items(state.receivedFiles, key = { "rf_${it.id}" }) { rf ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF131822),
                        border = BorderStroke(1.dp, Color(0xFF22C55E).copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rf.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${formatBytes(rf.sizeBytes)} • ${rf.displayPath}", color = Color(0xFF8B9BB4), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(20.dp)) }
        }
    }

    if (showScreenPwDialog) {
        ScreenPasswordEditDialog(
            enabled = state.screenPasswordEnabled,
            password = state.screenPassword,
            onDismiss = { showScreenPwDialog = false },
            onSave = { en, pw ->
                onUpdateScreenPassword(en, pw)
                showScreenPwDialog = false
            }
        )
    }

    if (showSettings) {
        HostSettingsDialog(
            state = state,
            onDismiss = { showSettings = false },
            onSave = { port, pwEnabled, pw, autoCopy, scrPwEn, scrPw, scrCtrl, fps, qual, maxW ->
                onUpdateSettings(port, pwEnabled, pw, autoCopy, scrPwEn, scrPw, scrCtrl, fps, qual, maxW)
                showSettings = false
            }
        )
    }
}

@Composable
private fun ScreenPasswordEditDialog(
    enabled: Boolean,
    password: String,
    onDismiss: () -> Unit,
    onSave: (Boolean, String) -> Unit
) {
    var pwEnabled by remember { mutableStateOf(enabled) }
    var pwStr by remember { mutableStateOf(password) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131822),
        title = { Text("Screen Sharing Password", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Require Screen Password", color = Color.White, fontSize = 14.sp)
                    Switch(checked = pwEnabled, onCheckedChange = { pwEnabled = it })
                }

                if (pwEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = pwStr,
                            onValueChange = { pwStr = it },
                            label = { Text("Screen Password") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { pwStr = HostPlugin.generateScreenPass() }) {
                            Text("New", color = Color(0xFF3B82F6), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(pwEnabled, pwStr) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E))
            ) {
                Text("Save", color = Color(0xFF052E16), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF8B9BB4)) }
        }
    )
}

@Composable
private fun HostSettingsDialog(
    state: HostUiState,
    onDismiss: () -> Unit,
    onSave: (port: Int, pwEnabled: Boolean, pw: String, autoCopy: Boolean, scrPwEn: Boolean, scrPw: String, scrCtrl: Boolean, fps: Int, qual: Int, maxW: Int) -> Unit
) {
    var portStr by remember { mutableStateOf(state.port.toString()) }
    var pwEnabled by remember { mutableStateOf(state.passwordEnabled) }
    var pwStr by remember { mutableStateOf(state.password) }
    var autoCopy by remember { mutableStateOf(state.autoCopyIncomingText) }
    var scrPwEnabled by remember { mutableStateOf(state.screenPasswordEnabled) }
    var scrPwStr by remember { mutableStateOf(state.screenPassword) }
    var scrControl by remember { mutableStateOf(state.screenControlEnabled) }
    var fpsVal by remember { mutableIntStateOf(state.screenFps) }
    var qualVal by remember { mutableIntStateOf(state.screenQuality) }
    var maxWVal by remember { mutableIntStateOf(state.screenMaxWidth) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131822),
        title = { Text("Host Settings", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = portStr,
                        onValueChange = { portStr = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("Fixed Port (1024 - 65535)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Require Host Password", color = Color.White, fontSize = 14.sp)
                        Switch(checked = pwEnabled, onCheckedChange = { pwEnabled = it })
                    }
                }

                if (pwEnabled) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = pwStr,
                                onValueChange = { pwStr = it },
                                label = { Text("Host Password") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { pwStr = HostPlugin.generatePin() }) {
                                Text("New", color = Color(0xFF3B82F6), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto-copy Desktop Text", color = Color.White, fontSize = 14.sp)
                        Switch(checked = autoCopy, onCheckedChange = { autoCopy = it })
                    }
                }

                item { HorizontalDivider(color = Color(0xFF252E42)) }

                item {
                    Text("Screen Mirror & Control", color = Color(0xFF60A5FA), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Separate Screen Password", color = Color.White, fontSize = 14.sp)
                        Switch(checked = scrPwEnabled, onCheckedChange = { scrPwEnabled = it })
                    }
                }

                if (scrPwEnabled) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = scrPwStr,
                                onValueChange = { scrPwStr = it },
                                label = { Text("Unique Screen Key") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { scrPwStr = HostPlugin.generateScreenPass() }) {
                                Text("New", color = Color(0xFF3B82F6), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Allow Remote Touch & Keys", color = Color.White, fontSize = 14.sp)
                        Switch(checked = scrControl, onCheckedChange = { scrControl = it })
                    }
                }

                item {
                    Text("Target Frame Rate (FPS)", color = Color(0xFF8B9BB4), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(5, 10, 15, 20, 30).forEach { f ->
                            val sel = fpsVal == f
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) Color(0xFF3B82F6) else Color(0xFF1A2130),
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { fpsVal = f }
                            ) {
                                Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                                    Text("$f", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                item {
                    Text("Stream Quality", color = Color(0xFF8B9BB4), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(40 to "Fast", 65 to "Balanced", 85 to "Crisp").forEach { (q, lbl) ->
                            val sel = qualVal == q
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) Color(0xFF3B82F6) else Color(0xFF1A2130),
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { qualVal = q }
                            ) {
                                Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                                    Text(lbl, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                item {
                    Text("Resolution Width", color = Color(0xFF8B9BB4), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(480 to "480p", 720 to "720p", 960 to "960p").forEach { (w, lbl) ->
                            val sel = maxWVal == w
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (sel) Color(0xFF3B82F6) else Color(0xFF1A2130),
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { maxWVal = w }
                            ) {
                                Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                                    Text(lbl, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val p = (portStr.toIntOrNull() ?: 7777).coerceIn(1024, 65535)
                    onSave(p, pwEnabled, pwStr, autoCopy, scrPwEnabled, scrPwStr, scrControl, fpsVal, qualVal, maxWVal)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E))
            ) {
                Text("Save", color = Color(0xFF052E16), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF8B9BB4)) }
        }
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "0 B"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

private fun formatTime(ts: Long): String {
    return SimpleDateFormat("HH:mm", Locale.US).format(Date(ts))
}