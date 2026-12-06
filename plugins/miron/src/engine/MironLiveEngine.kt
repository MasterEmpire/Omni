package com.omni.plugin.miron.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Base64
import com.omni.hub.api.HostBridge
import com.omni.plugin.miron.model.FeedItemType
import com.omni.plugin.miron.model.LiveFeedItem
import com.omni.plugin.miron.model.MironConfig
import com.omni.plugin.miron.model.MironSessionState
import com.omni.plugin.miron.services.MironLogBuffer
import com.omni.plugin.miron.services.OmniToolRouter
import com.omni.plugin.miron.services.MironMemoryManager
import com.omni.plugin.miron.services.ScreenCaptureEngine
import com.omni.plugin.miron.services.SupabaseKeyVault
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Collections
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

class MironLiveEngine(
    private val context: Context,
    private val bridge: HostBridge,
    private val scope: CoroutineScope,
    private val toolRouter: OmniToolRouter,
    private val memoryManager: MironMemoryManager? = null,
    private val onStateChanged: (MironSessionState, String) -> Unit,
    private val onAmplitudeChanged: (micLevel: Float, speakerLevel: Float) -> Unit,
    private val onFeedEvent: (LiveFeedItem) -> Unit
) {
    companion object {
        private const val HOST = "generativelanguage.googleapis.com"
        private const val PORT = 443
        private const val MIC_SAMPLE_RATE = 16000
        private const val SPK_SAMPLE_RATE = 24000
    }

    private var sessionJob: Job? = null
    private var micCaptureJob: Job? = null
    private var screenStreamJob: Job? = null
    @Volatile private var activeSocket: SSLSocket? = null
    @Volatile private var activeOutput: BufferedOutputStream? = null
    @Volatile private var activeAudioTrack: AudioTrack? = null
    @Volatile private var activeAudioRecord: AudioRecord? = null
    @Volatile private var activeAec: AcousticEchoCanceler? = null
    @Volatile private var activeNs: NoiseSuppressor? = null
    @Volatile private var activePcmChannel: Channel<ByteArray>? = null
    @Volatile private var lastSpeakerAudioMs: Long = 0L
    private val activeToolCount = AtomicInteger(0)
    private val cancelledCallIds = Collections.synchronizedSet(HashSet<String>())
    @Volatile private var lastLeasedGeminiKey: String? = null
    @Volatile private var latestResumeHandle: String? = null
    @Volatile private var latestBootMemoryBlock: String = ""
    @Volatile private var userRequestedStop: Boolean = false
    @Volatile private var shouldAutoResume: Boolean = false

    @Volatile var isMuted: Boolean = false
    @Volatile var isScreenStreaming: Boolean = false
        private set
    @Volatile var currentState: MironSessionState = MironSessionState.IDLE
        private set
    @Volatile private var previousAudioMode: Int? = null
    @Volatile var loudspeakerEnabled: Boolean = true
        private set

    fun setLoudspeaker(enabled: Boolean) {
        loudspeakerEnabled = enabled
        if (currentState != MironSessionState.IDLE && currentState != MironSessionState.ERROR) {
            applyAudioRouting(enabled)
        }
    }

    private fun applyAudioRouting(useSpeaker: Boolean) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (previousAudioMode == null) {
                previousAudioMode = am.mode
            }
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = am.availableCommunicationDevices
                if (useSpeaker) {
                    val spk = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (spk != null) am.setCommunicationDevice(spk)
                } else {
                    val preferred = devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                    if (preferred != null) am.setCommunicationDevice(preferred) else am.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = useSpeaker
            }
            MironLogBuffer.log(bridge, "AUDIO", "Audio route -> ${if (useSpeaker) "MAIN SPEAKER" else "EARPIECE"}")
        } catch (e: Exception) {
            MironLogBuffer.log(bridge, "AUDIO_ERR", "Audio route failed: ${e.message}")
        }
    }

    private fun restoreAudioRouting() {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            previousAudioMode?.let { am.mode = it }
            previousAudioMode = null
        } catch (_: Exception) {}
    }

    fun startSession(config: MironConfig) {
        stopSession()
        isMuted = false
        loudspeakerEnabled = config.useLoudspeaker
        activeToolCount.set(0)
        applyAudioRouting(config.useLoudspeaker)
        MironLogBuffer.log(bridge, "SESSION", "Starting session model=${config.modelId} composio=${config.composioEnabled}")
        bridge.acquireWakeLock("MironLive")
        if (config.backgroundKeepAlive) {
            bridge.startForegroundTask("Miron Live", "Connected to ${config.modelId}")
        }
        userRequestedStop = false
        latestResumeHandle = null
        shouldAutoResume = false
        cancelledCallIds.clear()

        sessionJob = scope.launch(Dispatchers.IO) {
            var socket: SSLSocket? = null
            var audioTrack: AudioTrack? = null
            val pcmChannel = Channel<ByteArray>(Channel.UNLIMITED)
            activePcmChannel = pcmChannel
            var speakerJob: Job? = null

            try {
                // 1. Sync MCP Tools if any enabled
                updateState(MironSessionState.LEASING_KEY, "Syncing Connectors & Leasing Gemini Key...")
                val endpoints = toolRouter.buildActiveEndpoints(config)
                if (endpoints.isNotEmpty() && toolRouter.cachedMcpTools.isEmpty()) {
                    val (synced, logs) = toolRouter.syncAllMcpServers(config)
                    logs.forEach { line ->
                        emitFeed(FeedItemType.SYSTEM, "Connector Sync", line)
                    }
                    bridge.log("MIRON", "Synced ${synced.size} MCP tool(s) prior to session start")
                }

                // 2. Lease API Key from Supabase RPC & Load Cognitive Boot Context
                val lease = SupabaseKeyVault.leaseGeminiKey(config)
                if (!lease.success || lease.apiKey.isBlank()) {
                    emitFeed(FeedItemType.ERROR, "Key Lease Failed", lease.message)
                    updateState(MironSessionState.ERROR, lease.message)
                    return@launch
                }
                lastLeasedGeminiKey = lease.apiKey
                emitFeed(
                    FeedItemType.SYSTEM,
                    "Vault Unlocked",
                    "${lease.source}${if (lease.keyId != null) " (Key #${lease.keyId})" else ""}"
                )

                val bootMemoryBlock = if (config.memoryEnabled && memoryManager != null && config.modelId != "gemini-4-live-translate") {
                    memoryManager.beginSession(config)
                    val bootCtx = memoryManager.loadBootContext(config)
                    val formatted = memoryManager.formatBootContextForPrompt(bootCtx)
                    MironLogBuffer.log(
                        bridge,
                        "MEMORY",
                        "Boot loaded: work=${bootCtx.working.size}, sem=${bootCtx.semantic.size}, procCat=${bootCtx.proceduralCatalog.size}, epCat=${bootCtx.episodicCatalog.size}, sess=${bootCtx.recentSessions.size}"
                    )
                    formatted
                } else ""
                latestBootMemoryBlock = bootMemoryBlock

                // 3. Initialize AudioTrack once (survives seamless sessionResumption reconnects)
                audioTrack = createAudioTrack()
                activeAudioTrack = audioTrack
                audioTrack.play()

                speakerJob = launch(Dispatchers.IO) {
                    try {
                        for (pcm in pcmChannel) {
                            if (!isActive) break
                            lastSpeakerAudioMs = System.currentTimeMillis()
                            val amp = computeRmsAmplitude(pcm)
                            emitAmplitude(0f, amp)
                            var offset = 0
                            while (offset < pcm.size && isActive) {
                                val written = audioTrack.write(pcm, offset, pcm.size - offset)
                                if (written <= 0) break
                                offset += written
                                lastSpeakerAudioMs = System.currentTimeMillis()
                            }
                        }
                    } catch (_: Exception) {}
                }

                var reconnectAttempts = 0
                while (isActive && !userRequestedStop) {
                    val isResume = !latestResumeHandle.isNullOrBlank()
                    updateState(
                        MironSessionState.CONNECTING,
                        if (isResume) "Resuming live link..." else "Connecting to ${config.modelId}..."
                    )

                    socket = openWebSocket(lease.apiKey)
                    activeSocket = socket
                    val dis = DataInputStream(BufferedInputStream(socket.inputStream, 32768))
                    val out = BufferedOutputStream(socket.outputStream, 32768)
                    activeOutput = out

                    val setupJson = buildSetupPayload(config, bootMemoryBlock, latestResumeHandle)
                    sendFrame(out, 0x01, setupJson.toByteArray(Charsets.UTF_8))
                    MironLogBuffer.log(
                        bridge,
                        "WS_SETUP",
                        "Sent setup (${setupJson.length} bytes, model=${config.modelId}, resume=${isResume})"
                    )

                    val fragBuffer = ByteArrayOutputStream()
                    var fragOpcode = -1
                    var setupDone = false
                    var consecutiveTimeouts = 0
                    var fatalApiError = false

                    val userTranscriptBuf = StringBuilder()
                    val mironTranscriptBuf = StringBuilder()
                    val thoughtBuf = StringBuilder()

                    while (isActive && !socket.isClosed && !userRequestedStop) {
                        val b0: Int
                        val b1: Int
                        try {
                            b0 = dis.readUnsignedByte()
                            b1 = dis.readUnsignedByte()
                            consecutiveTimeouts = 0
                        } catch (ste: SocketTimeoutException) {
                            consecutiveTimeouts++
                            if (consecutiveTimeouts < 6) {
                                try {
                                    sendFrame(out, 0x09, byteArrayOf())
                                    continue
                                } catch (_: Exception) {
                                    throw ste
                                }
                            }
                            throw ste
                        } catch (_: EOFException) {
                            break
                        }

                        val fin = (b0 and 0x80) != 0
                        val opcode = b0 and 0x0F
                        val masked = (b1 and 0x80) != 0
                        var payloadLen = (b1 and 0x7F).toLong()
                        if (payloadLen == 126L) {
                            payloadLen = dis.readUnsignedShort().toLong()
                        } else if (payloadLen == 127L) {
                            payloadLen = dis.readLong()
                        }
                        if (payloadLen < 0L || payloadLen > 32L * 1024L * 1024L) {
                            throw IllegalStateException("Invalid WS frame size: $payloadLen")
                        }

                        val maskKey = if (masked) ByteArray(4).also { dis.readFully(it) } else null
                        val frameBytes = ByteArray(payloadLen.toInt())
                        if (frameBytes.isNotEmpty()) {
                            dis.readFully(frameBytes)
                            if (maskKey != null) {
                                for (i in frameBytes.indices) {
                                    frameBytes[i] = (frameBytes[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                                }
                            }
                        }

                        if (opcode == 0x08) {
                            val code = if (frameBytes.size >= 2) ((frameBytes[0].toInt() and 0xFF) shl 8) or (frameBytes[1].toInt() and 0xFF) else 1000
                            val reason = if (frameBytes.size > 2) String(frameBytes, 2, frameBytes.size - 2, Charsets.UTF_8) else ""
                            MironLogBuffer.log(bridge, "WS_CLOSE", "code=$code reason='$reason'")
                            if (code != 1000 && reason.isNotEmpty() && !shouldAutoResume) {
                                emitFeed(FeedItemType.ERROR, "Session Closed ($code)", reason)
                            }
                            if (code == 1007 || code == 1008) {
                                fatalApiError = true
                            }
                            break
                        } else if (opcode == 0x09) {
                            sendFrame(out, 0x0A, frameBytes)
                            continue
                        } else if (opcode == 0x0A) {
                            continue
                        }

                        val messageBytes: ByteArray? = if (opcode == 0x01 || opcode == 0x02) {
                            if (fin) frameBytes else {
                                fragBuffer.reset()
                                fragBuffer.write(frameBytes)
                                fragOpcode = opcode
                                null
                            }
                        } else if (opcode == 0x00 && fragOpcode != -1) {
                            fragBuffer.write(frameBytes)
                            if (fin) {
                                fragOpcode = -1
                                fragBuffer.toByteArray()
                            } else null
                        } else null

                        if (messageBytes == null) continue
                        val msg = try { JSONObject(String(messageBytes, Charsets.UTF_8)) } catch (_: Exception) { continue }

                        if (msg.has("error")) {
                            val errObj = msg.optJSONObject("error")
                            val errMsg = errObj?.optString("message") ?: msg.optString("error", "API Error")
                            MironLogBuffer.log(bridge, "WS_ERR", msg.toString())
                            emitFeed(FeedItemType.ERROR, "Gemini Live Error", errMsg)
                            updateState(MironSessionState.ERROR, errMsg)
                            fatalApiError = true
                            break
                        }

                        if (!setupDone && msg.has("setupComplete")) {
                            setupDone = true
                            reconnectAttempts = 0
                            MironLogBuffer.log(bridge, "WS_READY", "setupComplete received for ${config.modelId}")
                            val readyLabel = if (config.modelId == "gemini-4-live-translate") {
                                "Translating -> ${config.translateTargetLanguage.uppercase()}"
                            } else {
                                "Listening • ${config.modelId}"
                            }
                            updateState(MironSessionState.LISTENING, readyLabel)
                            if (!isResume) {
                                emitFeed(
                                    FeedItemType.SYSTEM,
                                    "Miron Online",
                                    if (config.modelId == "gemini-4-live-translate") {
                                        "Live translation active (${config.translateTargetLanguage.uppercase()})."
                                    } else {
                                        "Gemini 4 Live open (${config.thinkingLevel}). Speak anytime."
                                    }
                                )
                            } else {
                                emitFeed(FeedItemType.SYSTEM, "Link Resumed", "Continued seamlessly with full context.")
                            }
                            if (!isMuted && activeAudioRecord == null) {
                                startMicCapture()
                            }
                            continue
                        }

                        // Session Resumption Handle Tracking
                        if (msg.has("sessionResumptionUpdate")) {
                            val sru = msg.optJSONObject("sessionResumptionUpdate")
                            if (sru != null) {
                                val resumable = if (sru.has("resumable")) sru.optBoolean("resumable", false) else null
                                val newHandle = sru.optString("newHandle", "").trim()
                                if (resumable == false) {
                                    latestResumeHandle = null
                                } else if (newHandle.isNotEmpty()) {
                                    latestResumeHandle = newHandle
                                }
                            }
                        }

                        // Server GoAway Warning (arm auto-resume)
                        if (msg.has("goAway")) {
                            val ga = msg.optJSONObject("goAway")
                            val timeLeft = ga?.optString("timeLeft", "") ?: ""
                            MironLogBuffer.log(bridge, "WS_GOAWAY", "goAway timeLeft=$timeLeft")
                            if (config.sessionResumptionEnabled && !latestResumeHandle.isNullOrBlank()) {
                                shouldAutoResume = true
                                emitFeed(FeedItemType.SYSTEM, "Refreshing Link", "Session window rotating ($timeLeft) — seamless handover ready.")
                            }
                        }

                        // Tool Call Cancellation on User Barge-In
                        if (msg.has("toolCallCancellation")) {
                            val ids = msg.optJSONObject("toolCallCancellation")?.optJSONArray("ids")
                            if (ids != null) {
                                for (i in 0 until ids.length()) {
                                    val cid = ids.optString(i, "")
                                    if (cid.isNotBlank()) cancelledCallIds.add(cid)
                                }
                                MironLogBuffer.log(bridge, "TOOL_CANCEL", "Cancelled ${ids.length()} pending tool call(s)")
                            }
                        }

                        // Handle Asynchronous Non-Blocking Tool Calls (while Miron keeps talking!)
                        if (msg.has("toolCall")) {
                            val toolCallObj = msg.optJSONObject("toolCall")
                            val fnCalls = toolCallObj?.optJSONArray("functionCalls")
                            MironLogBuffer.log(bridge, "TOOL_CALL", toolCallObj?.toString() ?: "empty")
                            if (fnCalls != null && fnCalls.length() > 0) {
                                activeToolCount.incrementAndGet()
                                updateState(MironSessionState.THINKING, "Working in background (${fnCalls.length()} tool)...")
                                launch(Dispatchers.IO) {
                                    try {
                                        val responses = JSONArray()
                                        for (i in 0 until fnCalls.length()) {
                                            val fc = fnCalls.optJSONObject(i) ?: continue
                                            val callId = fc.optString("id", "call_$i")
                                            if (cancelledCallIds.remove(callId)) continue
                                            val fnName = fc.optString("name", "")
                                            val fnArgs = fc.optJSONObject("args") ?: JSONObject()

                                            emitFeed(
                                                FeedItemType.TOOL_CALL,
                                                "Executing $fnName",
                                                fnArgs.toString().take(220)
                                            )

                                            val outcome = toolRouter.executeToolCall(fnName, fnArgs, config)
                                            if (cancelledCallIds.remove(callId)) continue

                                            val btnLabel = when {
                                                outcome.connectUrl == "omni://notification_settings" -> "Enable Notification Access"
                                                outcome.connectUrl == "omni://accessibility_settings" -> "Enable Accessibility Service"
                                                outcome.connectUrl != null -> "Tap to Connect App"
                                                else -> null
                                            }

                                            emitFeed(
                                                FeedItemType.TOOL_RESULT,
                                                "Result • $fnName",
                                                outcome.summaryText,
                                                actionUrl = outcome.connectUrl,
                                                actionLabel = btnLabel
                                            )

                                            responses.put(JSONObject().apply {
                                                put("id", callId)
                                                put("name", fnName)
                                                put("response", outcome.responseJson)
                                            })
                                        }
                                        if (responses.length() > 0) {
                                            val respPayload = JSONObject().put(
                                                "toolResponse",
                                                JSONObject().put("functionResponses", responses)
                                            ).toString()
                                            sendFrame(out, 0x01, respPayload.toByteArray(Charsets.UTF_8))
                                            MironLogBuffer.log(bridge, "TOOL_RESP", "Sent ${responses.length()} response(s)")
                                        }
                                    } catch (e: Exception) {
                                        bridge.log("MIRON_WS_ERR", "Failed sending toolResponse: ${e.message}")
                                    } finally {
                                        activeToolCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                                    }
                                }
                            }
                        }

                        val serverContent = msg.optJSONObject("serverContent") ?: continue

                        // Handle Barge-In Interruption
                        if (serverContent.optBoolean("interrupted", false)) {
                            while (pcmChannel.tryReceive().isSuccess) { /* drain queued audio */ }
                            try {
                                audioTrack.pause()
                                audioTrack.flush()
                                audioTrack.play()
                            } catch (_: Exception) {}
                            flushTranscriptIfNeeded(FeedItemType.MIRON, "Miron", mironTranscriptBuf)
                            flushTranscriptIfNeeded(FeedItemType.THOUGHT, "Thought Trace", thoughtBuf)
                            updateState(MironSessionState.LISTENING, "Listening...")
                        }

                        // Input Speech Transcription
                        val inTrans = serverContent.optJSONObject("inputTranscription")
                        val inText = inTrans?.optString("text", "") ?: ""
                        if (inText.isNotEmpty()) {
                            userTranscriptBuf.append(inText)
                        }

                        // Output Speech Transcription
                        val outTrans = serverContent.optJSONObject("outputTranscription")
                        val outText = outTrans?.optString("text", "") ?: ""
                        if (outText.isNotEmpty()) {
                            flushTranscriptIfNeeded(FeedItemType.USER, "You", userTranscriptBuf)
                            mironTranscriptBuf.append(outText)
                        }

                        // Model Turn (Thoughts + Audio + Text)
                        val modelTurn = serverContent.optJSONObject("modelTurn")
                        if (modelTurn != null) {
                            flushTranscriptIfNeeded(FeedItemType.USER, "You", userTranscriptBuf)
                            val parts = modelTurn.optJSONArray("parts")
                            if (parts != null) {
                                for (i in 0 until parts.length()) {
                                    val part = parts.optJSONObject(i) ?: continue
                                    val isThought = part.optBoolean("thought", false)
                                    val partText = part.optString("text", "")
                                    if (partText.isNotEmpty()) {
                                        if (isThought) {
                                            thoughtBuf.append(partText)
                                            updateState(MironSessionState.THINKING, "Thinking deeply...")
                                        } else {
                                            mironTranscriptBuf.append(partText)
                                        }
                                    }

                                    val inlineData = part.optJSONObject("inlineData") ?: continue
                                    val b64 = inlineData.optString("data", "")
                                    if (b64.isNotEmpty()) {
                                        flushTranscriptIfNeeded(FeedItemType.THOUGHT, "Thought Trace", thoughtBuf)
                                        val pcm = Base64.decode(b64, Base64.DEFAULT)
                                        if (pcm.isNotEmpty()) {
                                            lastSpeakerAudioMs = System.currentTimeMillis()
                                            updateState(MironSessionState.SPEAKING, "Speaking...")
                                            pcmChannel.trySend(pcm)
                                        }
                                    }
                                }
                            }
                        }

                        // Gemini 4 Live Background Thinking State Machine:
                        // turnComplete only ends an intermediate utterance when interactionStatus == IN_PROGRESS!
                        val interactionStatus = serverContent.optString("interactionStatus", "")
                        val turnComplete = serverContent.optBoolean("turnComplete", false)
                        if (turnComplete) {
                            flushTranscriptIfNeeded(FeedItemType.USER, "You", userTranscriptBuf)
                            flushTranscriptIfNeeded(FeedItemType.THOUGHT, "Thought Trace", thoughtBuf)
                            flushTranscriptIfNeeded(FeedItemType.MIRON, "Miron", mironTranscriptBuf)
                            if (interactionStatus.equals("IN_PROGRESS", ignoreCase = true)) {
                                updateState(MironSessionState.THINKING, "Working in background...")
                            } else {
                                updateState(MironSessionState.LISTENING, "Listening...")
                                emitAmplitude(0f, 0f)
                            }
                        } else if (interactionStatus.equals("IDLE", ignoreCase = true)) {
                            flushTranscriptIfNeeded(FeedItemType.THOUGHT, "Thought Trace", thoughtBuf)
                            flushTranscriptIfNeeded(FeedItemType.MIRON, "Miron", mironTranscriptBuf)
                            if (currentState == MironSessionState.THINKING || currentState == MironSessionState.SPEAKING) {
                                updateState(MironSessionState.LISTENING, "Listening...")
                                emitAmplitude(0f, 0f)
                            }
                        }
                    }

                    try { socket.close() } catch (_: Exception) {}
                    activeSocket = null
                    activeOutput = null

                    val canResume = !userRequestedStop &&
                        !fatalApiError &&
                        config.sessionResumptionEnabled &&
                        !latestResumeHandle.isNullOrBlank() &&
                        (shouldAutoResume || reconnectAttempts < 2)

                    if (canResume) {
                        shouldAutoResume = false
                        reconnectAttempts++
                        delay(280L)
                    } else {
                        break
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                bridge.log("MIRON_ERR", "Live session failed: ${e.message}")
                emitFeed(FeedItemType.ERROR, "Connection Error", e.message ?: "Unknown WebSocket error")
                updateState(MironSessionState.ERROR, e.message?.take(70) ?: "Connection failed")
            } finally {
                pcmChannel.close()
                stopMicCapture()
                restoreAudioRouting()
                if (config.memoryEnabled && memoryManager != null && config.modelId != "gemini-4-live-translate") {
                    val keyCopy = lastLeasedGeminiKey
                    CoroutineScope(Dispatchers.IO).launch {
                        memoryManager.finalizeSessionSummary(config, keyCopy)
                    }
                }
                activePcmChannel = null
                try { speakerJob?.cancel() } catch (_: Exception) {}
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Exception) {}
                activeAudioTrack = null
                try { socket?.close() } catch (_: Exception) {}
                activeSocket = null
                activeOutput = null
                bridge.releaseWakeLock()
                if (config.backgroundKeepAlive) {
                    bridge.stopForegroundTask()
                }
                emitAmplitude(0f, 0f)
                if (currentState != MironSessionState.ERROR) {
                    updateState(MironSessionState.IDLE, "Ready")
                }
            }
        }
    }
    fun sendVideoFrame(jpegBytes: ByteArray) {
        val out = activeOutput ?: return
        if (jpegBytes.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            try {
                val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
                val json = """{"realtimeInput":{"video":{"data":"$b64","mimeType":"image/jpeg"}}}"""
                sendFrame(out, 0x01, json.toByteArray(Charsets.UTF_8))
            } catch (_: Exception) {}
        }
    }

    fun sendContextUpdate(config: MironConfig) {
        val out = activeOutput ?: return
        if (config.modelId == "gemini-4-live-translate") return
        scope.launch(Dispatchers.IO) {
            try {
                val cu = JSONObject()
                val fullInstruction = (config.systemInstruction + latestBootMemoryBlock).trim()
                if (fullInstruction.isNotBlank()) {
                    cu.put(
                        "systemInstruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", fullInstruction)))
                    )
                }
                val toolsArr = toolRouter.buildGeminiToolsArray(config)
                cu.put("tools", toolsArr)
                val payload = JSONObject().put("contextUpdate", cu).toString()
                sendFrame(out, 0x01, payload.toByteArray(Charsets.UTF_8))
                MironLogBuffer.log(bridge, "WS_CTX_UPD", "Pushed live contextUpdate mid-session")
                emitFeed(FeedItemType.SYSTEM, "Live Brain Updated", "Updated system instruction & tools without disconnecting.")
            } catch (e: Exception) {
                MironLogBuffer.log(bridge, "WS_ERR", "contextUpdate failed: ${e.message}")
            }
        }
    }

    fun startScreenStream(
        screenEngine: ScreenCaptureEngine,
        onStreamStateChanged: (Boolean) -> Unit
    ) {
        if (currentState == MironSessionState.IDLE || currentState == MironSessionState.ERROR) {
            bridge.showToast("Connect Miron live first to stream screen")
            onStreamStateChanged(false)
            return
        }
        screenStreamJob?.cancel()
        screenStreamJob = scope.launch(Dispatchers.IO) {
            val ready = screenEngine.ensureProjection()
            if (!ready) {
                isScreenStreaming = false
                withContext(Dispatchers.Main) { onStreamStateChanged(false) }
                return@launch
            }
            isScreenStreaming = true
            withContext(Dispatchers.Main) { onStreamStateChanged(true) }
            MironLogBuffer.log(bridge, "VISION", "Live 1 FPS screen stream started")
            emitFeed(FeedItemType.SYSTEM, "Vision Active", "Streaming screen to Miron at 1 FPS.")

            try {
                while (isActive && activeSocket?.isClosed == false && isScreenStreaming) {
                    val jpeg = screenEngine.captureJpegBytes(quality = 60)
                    if (jpeg != null && jpeg.isNotEmpty()) {
                        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
                        val out = activeOutput
                        if (out != null) {
                            val json = """{"realtimeInput":{"video":{"data":"$b64","mimeType":"image/jpeg"}}}"""
                            sendFrame(out, 0x01, json.toByteArray(Charsets.UTF_8))
                        }
                    }
                    delay(1000L)
                }
            } catch (_: CancellationException) {
            } finally {
                isScreenStreaming = false
                withContext(Dispatchers.Main) { onStreamStateChanged(false) }
                MironLogBuffer.log(bridge, "VISION", "Live screen stream stopped")
            }
        }
    }

    fun stopScreenStream(screenEngine: ScreenCaptureEngine? = null, onStreamStateChanged: ((Boolean) -> Unit)? = null) {
        isScreenStreaming = false
        screenStreamJob?.cancel()
        screenStreamJob = null
        if (screenEngine != null) {
            screenEngine.stop()
        }
        onStreamStateChanged?.let { cb ->
            scope.launch(Dispatchers.Main) { cb(false) }
        }
    }
    fun sendTextMessage(text: String) {
        val clean = text.trim()
        val out = activeOutput ?: return
        if (clean.isEmpty()) return

        emitFeed(FeedItemType.USER, "You", clean)
        scope.launch(Dispatchers.IO) {
            try {
                val payload = JSONObject().put(
                    "clientContent",
                    JSONObject()
                        .put("turns", JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("parts", JSONArray().put(JSONObject().put("text", clean)))
                        ))
                        .put("turnComplete", true)
                ).toString()
                sendFrame(out, 0x01, payload.toByteArray(Charsets.UTF_8))
                updateState(MironSessionState.THINKING, "Thinking...")
            } catch (e: Exception) {
                emitFeed(FeedItemType.ERROR, "Send Failed", e.message ?: "Could not send text")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture() {
        stopMicCapture()
        val sock = activeSocket ?: return
        val out = activeOutput ?: return
        try {
            val rec = createAudioRecord()
            activeAudioRecord = rec
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching { activeAec = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }
            }
            if (NoiseSuppressor.isAvailable()) {
                runCatching { activeNs = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }
            }
            rec.startRecording()

            micCaptureJob = scope.launch(Dispatchers.IO) {
                val chunkBuf = ByteArray(2048)
                while (isActive && !sock.isClosed && !isMuted) {
                    val currentOut = activeOutput ?: break
                    val currentSock = activeSocket ?: break
                    if (currentSock.isClosed) break
                    val read = rec.read(chunkBuf, 0, chunkBuf.size)
                    if (read > 0) {
                        val echoShieldActive = loudspeakerEnabled && (
                            currentState == MironSessionState.SPEAKING ||
                                (System.currentTimeMillis() - lastSpeakerAudioMs < 420L)
                            )
                        if (echoShieldActive) {
                            emitAmplitude(0f, 0f)
                            continue
                        }
                        val slice = if (read == chunkBuf.size) chunkBuf else chunkBuf.copyOf(read)
                        val amp = computeRmsAmplitude(slice)
                        if (currentState == MironSessionState.LISTENING || currentState == MironSessionState.THINKING) {
                            emitAmplitude(amp, 0f)
                        }
                        val b64 = Base64.encodeToString(slice, Base64.NO_WRAP)
                        val json = """{"realtimeInput":{"audio":{"data":"$b64","mimeType":"audio/pcm;rate=$MIC_SAMPLE_RATE"}}}"""
                        sendFrame(currentOut, 0x01, json.toByteArray(Charsets.UTF_8))
                    }
                }
            }
        } catch (e: Exception) {
            MironLogBuffer.log(bridge, "MIC_ERR", "Mic start failed: ${e.message}")
        }
    }

    private fun stopMicCapture() {
        try { micCaptureJob?.cancel() } catch (_: Exception) {}
        micCaptureJob = null
        try { activeAec?.release() } catch (_: Exception) {}
        activeAec = null
        try { activeNs?.release() } catch (_: Exception) {}
        activeNs = null
        try {
            activeAudioRecord?.stop()
            activeAudioRecord?.release()
        } catch (_: Exception) {}
        activeAudioRecord = null
    }

    fun interruptSpeech() {
        while (activePcmChannel?.tryReceive()?.isSuccess == true) {}
        try {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.play()
        } catch (_: Exception) {}
        lastSpeakerAudioMs = 0L
        if (currentState == MironSessionState.SPEAKING || currentState == MironSessionState.THINKING) {
            updateState(MironSessionState.LISTENING, "Listening...")
        }
        MironLogBuffer.log(bridge, "AUDIO", "Speech output interrupted by user")
    }

    fun toggleMute(): Boolean {
        val next = !isMuted
        isMuted = next
        if (next) {
            stopMicCapture()
            val out = activeOutput
            if (out != null) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        sendFrame(out, 0x01, """{"realtimeInput":{"audioStreamEnd":true}}""".toByteArray(Charsets.UTF_8))
                    }
                }
            }
            emitAmplitude(0f, 0f)
            MironLogBuffer.log(bridge, "MIC", "Hardware mic stopped & audioStreamEnd sent")
        } else {
            if (currentState != MironSessionState.IDLE && currentState != MironSessionState.ERROR) {
                startMicCapture()
                MironLogBuffer.log(bridge, "MIC", "Hardware mic restarted")
            }
        }
        return next
    }

    fun stopSession() {
        userRequestedStop = true
        latestResumeHandle = null
        shouldAutoResume = false
        sessionJob?.cancel()
        sessionJob = null
        activeToolCount.set(0)
        stopMicCapture()
        stopScreenStream()
        restoreAudioRouting()
        activePcmChannel?.close()
        activePcmChannel = null
        try { activeAudioTrack?.pause(); activeAudioTrack?.flush(); activeAudioTrack?.release() } catch (_: Exception) {}
        activeAudioTrack = null
        try { activeSocket?.close() } catch (_: Exception) {}
        activeSocket = null
        activeOutput = null
        bridge.releaseWakeLock()
        bridge.stopForegroundTask()
        emitAmplitude(0f, 0f)
        updateState(MironSessionState.IDLE, "Ready")
    }

    private fun flushTranscriptIfNeeded(type: FeedItemType, title: String, sb: StringBuilder) {
        val txt = sb.toString().trim()
        if (txt.isNotEmpty()) {
            sb.setLength(0)
            MironLogBuffer.log(bridge, type.name, txt)
            if (type == FeedItemType.USER || type == FeedItemType.MIRON) {
                memoryManager?.recordTurn(type.name, txt)
            }
            emitFeed(type, title, txt)
        }
    }

    private fun buildSetupPayload(
        config: MironConfig,
        bootMemoryBlock: String = "",
        resumeHandle: String? = null
    ): String {
        val isTranslate = config.modelId == "gemini-4-live-translate"
        val isGemini4 = config.modelId.startsWith("gemini-4-live")

        val genConfig = JSONObject().apply {
            put("responseModalities", JSONArray().put("AUDIO"))

            val hasVoice = config.voiceName.isNotBlank() && !(isTranslate && config.voiceName == "AUTO")
            val hasLang = !isTranslate && config.languageCode.isNotBlank()
            if (hasVoice || hasLang) {
                put("speechConfig", JSONObject().apply {
                    if (hasVoice) {
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().apply {
                                put("voiceName", config.voiceName)
                            })
                        })
                    }
                    if (hasLang) {
                        put("languageCode", config.languageCode)
                    }
                })
            }

            if (isTranslate) {
                put("translationConfig", JSONObject().apply {
                    put("targetLanguageCode", config.translateTargetLanguage.ifBlank { "en" })
                    put("echoTargetLanguage", config.translateEchoTarget)
                })
            } else {
                if (isGemini4 && config.mediaResolution.isNotBlank()) {
                    put("mediaResolution", config.mediaResolution)
                }

                if (config.modelId == "gemini-4-live") {
                    val lvl = config.thinkingLevel.uppercase()
                    if (lvl in listOf("LOW", "MEDIUM", "HIGH")) {
                        put("thinkingConfig", JSONObject().apply {
                            put("thinkingLevel", lvl)
                            put("includeThoughts", config.includeThoughts)
                        })
                    } else {
                        put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL"))
                    }
                } else if (config.modelId.contains("extended-thinking")) {
                    val lvl = if (config.thinkingLevel == "MINIMAL") "LOW" else config.thinkingLevel
                    put("thinkingConfig", JSONObject().apply {
                        put("thinkingLevel", lvl)
                        put("includeThoughts", config.includeThoughts)
                    })
                }
            }
        }

        val modelResource = if (config.modelId.startsWith("models/")) config.modelId else "models/${config.modelId}"
        val setup = JSONObject().apply {
            put("model", modelResource)
            put("generationConfig", genConfig)
            put("inputAudioTranscription", JSONObject())
            put("outputAudioTranscription", JSONObject())
            put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))

            if (config.sessionResumptionEnabled) {
                put(
                    "sessionResumption",
                    if (!resumeHandle.isNullOrBlank()) JSONObject().put("handle", resumeHandle) else JSONObject()
                )
            }

            if (!isTranslate) {
                if (config.modelId == "gemini-4-live") {
                    put("proactivity", JSONObject().apply {
                        put("proactiveAudio", true)
                        put("proactiveVideo", config.proactiveVideo)
                    })
                }

                val vadStart: String
                val vadEnd: String
                val vadPad: Int
                val vadSil: Int
                val vadHandling: String
                when (config.vadMode) {
                    "SENSITIVE" -> {
                        vadStart = "START_SENSITIVITY_HIGH"
                        vadEnd = "END_SENSITIVITY_HIGH"
                        vadPad = 120
                        vadSil = 350
                        vadHandling = "START_OF_ACTIVITY_INTERRUPTS"
                    }
                    "NOISY_ROOM" -> {
                        vadStart = "START_SENSITIVITY_LOW"
                        vadEnd = "END_SENSITIVITY_LOW"
                        vadPad = 300
                        vadSil = 850
                        vadHandling = "START_OF_ACTIVITY_INTERRUPTS"
                    }
                    "NO_INTERRUPT" -> {
                        vadStart = "START_SENSITIVITY_HIGH"
                        vadEnd = "END_SENSITIVITY_HIGH"
                        vadPad = 200
                        vadSil = 600
                        vadHandling = "NO_INTERRUPTION"
                    }
                    else -> {
                        vadStart = "START_SENSITIVITY_HIGH"
                        vadEnd = "END_SENSITIVITY_HIGH"
                        vadPad = 200
                        vadSil = 550
                        vadHandling = "START_OF_ACTIVITY_INTERRUPTS"
                    }
                }
                val coverage = if (config.proactiveVideo) {
                    "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO"
                } else {
                    config.turnCoverage.ifBlank { "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO" }
                }
                put("realtimeInputConfig", JSONObject().apply {
                    put("activityHandling", vadHandling)
                    put("turnCoverage", coverage)
                    put("automaticActivityDetection", JSONObject().apply {
                        put("disabled", false)
                        put("startOfSpeechSensitivity", vadStart)
                        put("endOfSpeechSensitivity", vadEnd)
                        put("prefixPaddingMs", vadPad)
                        put("silenceDurationMs", vadSil)
                    })
                })
            }

            val fullInstruction = if (isTranslate) {
                config.translateHint.trim()
            } else {
                (config.systemInstruction + bootMemoryBlock).trim()
            }
            if (fullInstruction.isNotBlank()) {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", fullInstruction)))
                })
            }

            if (!isTranslate) {
                val toolsArr = toolRouter.buildGeminiToolsArray(config)
                if (toolsArr.length() > 0) {
                    put("tools", toolsArr)
                }
            }
        }

        return JSONObject().put("setup", setup).toString()
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            MIC_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        return AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MIC_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
    }

    private fun createAudioTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            SPK_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SPK_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf * 4, SPK_SAMPLE_RATE))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun openWebSocket(apiKey: String): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = (factory.createSocket(HOST, PORT) as SSLSocket).apply {
            soTimeout = 30000
            startHandshake()
        }

        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val encodedApiKey = URLEncoder.encode(apiKey, "UTF-8")
        val path = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$encodedApiKey"

        val handshake = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(HOST).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }

        val out = socket.outputStream
        out.write(handshake.toByteArray(Charsets.US_ASCII))
        out.flush()

        val input = socket.inputStream
        val headerBuf = ByteArrayOutputStream()
        var state = 0
        while (headerBuf.size() < 16384) {
            val b = input.read()
            if (b == -1) throw EOFException("Server closed connection during WebSocket handshake")
            headerBuf.write(b)
            state = when {
                (state == 0 || state == 2) && b == '\r'.code -> state + 1
                state == 1 && b == '\n'.code -> 2
                state == 3 && b == '\n'.code -> 4
                else -> 0
            }
            if (state == 4) break
        }

        val headersText = String(headerBuf.toByteArray(), Charsets.UTF_8)
        val statusLine = headersText.lineSequence().firstOrNull() ?: ""
        if (!statusLine.contains(" 101 ")) {
            socket.close()
            throw IllegalStateException("WebSocket rejected: $statusLine")
        }
        return socket
    }

    private fun sendFrame(out: BufferedOutputStream, opcode: Int, payload: ByteArray) {
        val len = payload.size
        val header = ByteArrayOutputStream()
        header.write(0x80 or (opcode and 0x0F))
        when {
            len < 126 -> header.write(0x80 or len)
            len <= 65535 -> {
                header.write(0x80 or 126)
                header.write((len ushr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(0x80 or 127)
                val l = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    header.write(((l ushr shift) and 0xFFL).toInt())
                }
            }
        }
        val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
        header.write(mask)
        val masked = ByteArray(len)
        for (i in 0 until len) {
            masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        synchronized(out) {
            out.write(header.toByteArray())
            out.write(masked)
            out.flush()
        }
    }

    private fun computeRmsAmplitude(pcm16: ByteArray): Float {
        if (pcm16.size < 2) return 0f
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < pcm16.size) {
            val sample = ((pcm16[i + 1].toInt() shl 8) or (pcm16[i].toInt() and 0xFF)).toShort().toDouble()
            sumSq += sample * sample
            count++
            i += 4 // downsample by 2x for zero overhead
        }
        if (count == 0) return 0f
        val rms = sqrt(sumSq / count)
        return (rms / 9000.0).toFloat().coerceIn(0f, 1f)
    }

    private fun updateState(state: MironSessionState, statusMsg: String) {
        currentState = state
        scope.launch(Dispatchers.Main) {
            onStateChanged(state, statusMsg)
        }
    }

    private fun emitAmplitude(mic: Float, spk: Float) {
        scope.launch(Dispatchers.Main) {
            onAmplitudeChanged(mic, spk)
        }
    }

    private fun emitFeed(
        type: FeedItemType,
        title: String,
        body: String,
        actionUrl: String? = null,
        actionLabel: String? = null
    ) {
        val item = LiveFeedItem(
            id = UUID.randomUUID().toString(),
            type = type,
            title = title,
            body = body,
            actionUrl = actionUrl,
            actionLabel = actionLabel
        )
        scope.launch(Dispatchers.Main) {
            onFeedEvent(item)
        }
    }
}