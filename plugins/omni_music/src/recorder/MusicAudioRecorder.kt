package com.omni.plugin.music.recorder

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.omni.hub.api.HostBridge
import com.omni.plugin.music.models.ActiveRecordingTake
import com.omni.plugin.music.models.DiscardInfo
import com.omni.plugin.music.models.RecorderState
import com.omni.plugin.music.models.SavingInfo
import com.omni.plugin.music.models.TrackItem
import com.omni.plugin.music.models.TranscodeJob
import com.omni.plugin.music.models.VaultTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs

class MusicAudioRecorder {

    var mediaProjection: MediaProjection? = null
        private set
    private var audioRecord: AudioRecord? = null
    private var recordThread: Thread? = null

    var isArmed by mutableStateOf(false)
    var isRecording by mutableStateOf(false)
    var userDeclinedThisSession by mutableStateOf(false)
    var hasPromptedThisSession by mutableStateOf(false)
    var needsReArmAfterRevoke by mutableStateOf(false)
    var recorderState by mutableStateOf(RecorderState.IDLE)

    var activeSavingInfo by mutableStateOf<SavingInfo?>(null)
    var lastDiscardInfo by mutableStateOf<DiscardInfo?>(null)
    var savedCount by mutableIntStateOf(0)
    var discardedCount by mutableIntStateOf(0)
    var vaultRefreshSignal by mutableIntStateOf(0)

    @Volatile private var activeTake: ActiveRecordingTake? = null
    @Volatile private var recordedBytesCount = 0L
    @Volatile private var dynamicExpectedDurationMs = 0L
    @Volatile private var wasInterrupted = false
    @Volatile private var isVoluntaryProjectionStop = false
    @Volatile private var lastCompletedTrackId = ""
    @Volatile private var lastCompletedTimeMs = 0L
    @Volatile private var currentPlaybackIsPlaying = false
    @Volatile private var pauseDebounceJob: Job? = null

    private var activeContext: Context? = null
    private var activeBridge: HostBridge? = null
    private var projectionCallback: MediaProjection.Callback? = null

    private val recordLock = Any()
    private val takeWriteLock = Any()
    @Volatile private var keepCaptureLoopAlive = false
    private val transcodeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val transcodeDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var isPromptInFlight = false

    fun attach(context: Context, bridge: HostBridge) {
        activeContext = context.applicationContext
        activeBridge = bridge
    }

    fun getVaultDirectory(context: Context): File {
        val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val publicVault = File(musicDir, "Omni Music")
        if (!publicVault.exists()) publicVault.mkdirs()
        if (publicVault.canWrite()) return publicVault

        val appMusic = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        return File(appMusic ?: context.filesDir, "Omni Music").apply { if (!exists()) mkdirs() }
    }

    fun getStagingDirectory(context: Context): File {
        return File(context.cacheDir, "music_staging").apply { if (!exists()) mkdirs() }
    }

    fun sanitizeFilename(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Unknown" }
    }

    fun buildVaultFilename(artist: String, title: String): String {
        return "${sanitizeFilename(artist)} - ${sanitizeFilename(title)}"
    }

    fun isTrackInVault(context: Context, artist: String, title: String): Boolean {
        val vaultDir = getVaultDirectory(context)
        val baseName = buildVaultFilename(artist, title)
        val m4a = File(vaultDir, "$baseName.m4a")
        val webm = File(vaultDir, "$baseName.webm")
        val opus = File(vaultDir, "$baseName.opus")
        val wav = File(vaultDir, "$baseName.wav")
        return (m4a.exists() && m4a.length() > 1000L) ||
            (webm.exists() && webm.length() > 1000L) ||
            (opus.exists() && opus.length() > 1000L) ||
            (wav.exists() && wav.length() > 44L)
    }

    /**
     * Automatically pops permission dialog once on launch unless already armed or declined this session.
     */
    fun requestAutoArm(context: Context, bridge: HostBridge, forceManual: Boolean = false, onComplete: (Boolean) -> Unit = {}) {
        attach(context, bridge)
        if (isArmed && mediaProjection != null) {
            onComplete(true)
            return
        }
        if (!forceManual && (userDeclinedThisSession || hasPromptedThisSession)) {
            onComplete(false)
            return
        }
        if (isPromptInFlight) {
            onComplete(false)
            return
        }
        if (!forceManual && !isDeviceInteractiveAndUnlocked(context)) {
            bridge.log("MUSIC_REC", "⏳ Screen locked/off -> Deferring re-arm prompt until resume.")
            onComplete(false)
            return
        }

        if (!forceManual) {
            hasPromptedThisSession = true
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            userDeclinedThisSession = true
            recorderState = RecorderState.DECLINED
            bridge.log("MUSIC_REC", "Internal audio capture requires Android 10+. Streaming only.")
            onComplete(false)
            return
        }

        isPromptInFlight = true
        bridge.requestPermission(android.Manifest.permission.RECORD_AUDIO) { audioGranted ->
            if (!audioGranted) {
                isPromptInFlight = false
                userDeclinedThisSession = true
                isArmed = false
                recorderState = RecorderState.DECLINED
                bridge.log("MUSIC_REC", "Record Audio denied -> Playing music only.")
                onComplete(false)
                return@requestPermission
            }

            bridge.requestMediaProjection { resultCode, data ->
                if (resultCode == Activity.RESULT_OK && data != null) {
                    bridge.startProjectionService(
                        resultCode = resultCode,
                        data = data,
                        title = "Omni Music Tape Deck",
                        message = "Ready to archive played tracks offline"
                    ) { mp ->
                        isPromptInFlight = false
                        if (mp != null) {
                            registerProjectionCallback(mp)
                            mediaProjection = mp
                            isArmed = true
                            userDeclinedThisSession = false
                            needsReArmAfterRevoke = false
                            recorderState = RecorderState.ARMED_LISTENING
                            bridge.acquireWakeLock("OmniMusicRecorder")
                            bridge.log("MUSIC_REC", "🎙️ Auto-capture armed! Songs played from 0:00 will save offline.")
                            bridge.showToast("🎙️ Tape Armed: Tracks saved automatically!")
                            onComplete(true)
                        } else {
                            userDeclinedThisSession = true
                            needsReArmAfterRevoke = false
                            isArmed = false
                            recorderState = RecorderState.DECLINED
                            bridge.log("MUSIC_REC_WARN", "MediaProjection returned null. Playing music only.")
                            onComplete(false)
                        }
                    }
                } else {
                    isPromptInFlight = false
                    userDeclinedThisSession = true
                    needsReArmAfterRevoke = false
                    isArmed = false
                    recorderState = RecorderState.DECLINED
                    bridge.log("MUSIC_REC", "MediaProjection declined by Mister X -> Streaming only.")
                    onComplete(false)
                }
            }
        }
    }

    private fun registerProjectionCallback(projection: MediaProjection) {
        try {
            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    super.onStop()
                    if (isVoluntaryProjectionStop) {
                        isVoluntaryProjectionStop = false
                        return
                    }
                    activeBridge?.log("MUSIC_REC_STOP", "🚨 OS revoked MediaProjection (screen/permission ended).")
                    handleProjectionRevoked()
                }
            }
            projectionCallback = cb
            projection.registerCallback(cb, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            activeBridge?.log("MUSIC_REC_ERR", "Failed registering projection callback: ${e.message}")
        }
    }

    private fun isDeviceInteractiveAndUnlocked(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val interactive = pm?.isInteractive ?: true
            val locked = km?.isKeyguardLocked ?: false
            interactive && !locked
        } catch (_: Exception) {
            true
        }
    }

    fun checkPendingReArmOnResume(context: Context, bridge: HostBridge) {
        if (needsReArmAfterRevoke && !isArmed && !userDeclinedThisSession && isDeviceInteractiveAndUnlocked(context)) {
            bridge.log("MUSIC_REC", "🔄 Resumed after sudden revocation -> Prompting to re-arm tape.")
            requestAutoArm(context, bridge)
        }
    }

    private fun handleProjectionRevoked() {
        Handler(Looper.getMainLooper()).post {
            val wasArmed = isArmed
            if (isRecording) {
                abortAndDiscard("Capture permission revoked by OS")
            }
            stopPersistentCaptureLoop()
            mediaProjection = null
            isArmed = false
            recorderState = RecorderState.IDLE
            activeBridge?.stopProjectionService()
            activeBridge?.releaseWakeLock()

            if (wasArmed && !userDeclinedThisSession) {
                hasPromptedThisSession = false
                needsReArmAfterRevoke = true
                val ctx = activeContext
                val bridge = activeBridge
                if (ctx != null && bridge != null && isDeviceInteractiveAndUnlocked(ctx)) {
                    bridge.log("MUSIC_REC", "🔄 Capture suddenly revoked while active -> Re-prompting Mister X!")
                    bridge.showToast("⚠️ Recording interrupted — please allow capture again")
                    requestAutoArm(ctx, bridge)
                } else {
                    activeBridge?.log("MUSIC_REC", "🔄 Capture revoked while screen locked/off -> Will prompt on resume.")
                }
            }
        }
    }

    fun disarm(bridge: HostBridge) {
        if (isRecording) {
            finalizeCurrentRecording(reason = "User disarmed tape deck", naturalEnd = false)
        }
        pauseDebounceJob?.cancel()
        pauseDebounceJob = null
        stopPersistentCaptureLoop()
        isArmed = false
        recorderState = RecorderState.IDLE
        isVoluntaryProjectionStop = true
        try {
            projectionCallback?.let { cb -> mediaProjection?.unregisterCallback(cb) }
            mediaProjection?.stop()
        } catch (_: Exception) {}
        projectionCallback = null
        mediaProjection = null
        bridge.stopProjectionService()
        bridge.releaseWakeLock()
        bridge.log("MUSIC_REC", "Tape deck disarmed.")
    }

    fun onTrackSwitched(newTrack: TrackItem) {
        pauseDebounceJob?.cancel()
        pauseDebounceJob = null
        if (isRecording && activeTake?.trackId != newTrack.id) {
            activeBridge?.log("MUSIC_REC", "🔄 Track switched while recording. Discarding incomplete take.")
            abortAndDiscard("Switched to '${newTrack.title}' before finishing")
        }
        lastDiscardInfo = null
        if (isArmed && mediaProjection != null) {
            recorderState = RecorderState.ARMED_LISTENING
        }
    }

    fun onUserSeeked(targetSeconds: Float) {
        if (isRecording) {
            abortAndDiscard("User seeked/scrubbed during recording")
        }
        if (isArmed && mediaProjection != null && targetSeconds > 3.5f) {
            recorderState = RecorderState.WAITING_CLEAN_START
        }
    }
    fun updateExpectedDuration(durationMs: Long) {
        if (isRecording && dynamicExpectedDurationMs <= 0L && durationMs > 0L) {
            dynamicExpectedDurationMs = durationMs
            activeBridge?.log("MUSIC_REC", "⏱️ Synced live track duration: ${durationMs}ms")
        }
    }

    fun onPlaybackState(
        context: Context,
        track: TrackItem?,
        state: Int,
        durationSec: Float,
        currentPosSec: Float,
        trackWasSeeked: Boolean
    ) {
        val ctx = activeContext ?: context.applicationContext
        if (!isArmed || mediaProjection == null || track == null) return

        when (state) {
            1 -> { // PLAYING
                currentPlaybackIsPlaying = true
                if (pauseDebounceJob?.isActive == true) {
                    pauseDebounceJob?.cancel()
                    pauseDebounceJob = null
                    activeBridge?.log("MUSIC_REC", "▶️ Playback resumed within grace window.")
                }

                if (!isRecording) {
                    if (track.id == lastCompletedTrackId && SystemClock.elapsedRealtime() - lastCompletedTimeMs < 15_000L) {
                        recorderState = RecorderState.ALREADY_EXISTS
                        return
                    }
                    if (activeSavingInfo?.title.equals(track.title, ignoreCase = true)) {
                        recorderState = RecorderState.ALREADY_EXISTS
                        return
                    }
                    if (isTrackInVault(ctx, track.artist, track.title)) {
                        recorderState = RecorderState.ALREADY_EXISTS
                        activeBridge?.log("MUSIC_REC", "Vault already contains '${track.title}'. Skipping capture.")
                        return
                    }
                    if (trackWasSeeked || currentPosSec > 3.5f) {
                        recorderState = RecorderState.WAITING_CLEAN_START
                        activeBridge?.log("MUSIC_REC", "Joined mid-track (${currentPosSec}s) or seeked. Waiting for clean 0:00.")
                        return
                    }

                    val expectedMs = if (durationSec > 0f) (durationSec * 1000L).toLong() else 0L
                    startAudioRecording(getStagingDirectory(ctx), track.id, track.title, track.artist, expectedMs)
                }
            }
            2, 3 -> { // PAUSED or BUFFERING
                currentPlaybackIsPlaying = false
                if (isRecording) {
                    val take = activeTake
                    val recordedMs = (recordedBytesCount * 1000L) / (44100 * 2 * 2)
                    val targetLen = take?.expectedDurationMs ?: 0L

                    if (state == 2 && targetLen > 0L && recordedMs >= targetLen - 4000L) {
                        finalizeCurrentRecording("Paused near natural completion", naturalEnd = true)
                    } else if (pauseDebounceJob?.isActive != true) {
                        activeBridge?.log("MUSIC_REC", "⏸️ Playback paused/buffering (${recordedMs}ms). 6s grace window armed...")
                        pauseDebounceJob = transcodeScope.launch {
                            delay(6000L)
                            if (!currentPlaybackIsPlaying && isRecording) {
                                abortAndDiscard("Playback paused/stalled past 6s grace window")
                            }
                        }
                    }
                }
            }
            0 -> { // ENDED
                currentPlaybackIsPlaying = false
                if (isRecording) {
                    finalizeCurrentRecording("Track reached natural end", naturalEnd = true)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioRecording(
        stagingDir: File,
        trackId: String,
        trackTitle: String,
        artistName: String,
        expectedDurationMs: Long
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || mediaProjection == null) return

        try {
            if (!ensurePersistentCaptureLoop()) {
                activeBridge?.log("MUSIC_REC_ERR", "Could not start persistent AudioRecord stream.")
                return
            }

            val tempFile = File(stagingDir, ".recording_${System.currentTimeMillis()}.tmp")
            val fos = FileOutputStream(tempFile)
            fos.write(ByteArray(44))

            val take = ActiveRecordingTake(
                trackId = trackId,
                trackTitle = trackTitle,
                artistName = artistName,
                expectedDurationMs = expectedDurationMs,
                tempFile = tempFile,
                outputStream = fos
            )

            synchronized(takeWriteLock) {
                activeTake = take
                recordedBytesCount = 0L
                dynamicExpectedDurationMs = expectedDurationMs
                wasInterrupted = false
                isRecording = true
                lastDiscardInfo = null
            }

            recorderState = RecorderState.RECORDING
            activeBridge?.log("MUSIC_REC", "🔴 [CAPTURE START] '$trackTitle' by '$artistName' (Target: ${expectedDurationMs}ms)")
        } catch (e: Exception) {
            activeBridge?.log("MUSIC_REC_ERR", "Failed starting take: ${e.message}")
            isRecording = false
            recorderState = if (isArmed) RecorderState.ARMED_LISTENING else RecorderState.IDLE
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensurePersistentCaptureLoop(): Boolean {
        synchronized(recordLock) {
            if (keepCaptureLoopAlive && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING && recordThread?.isAlive == true) {
                return true
            }
            val proj = mediaProjection ?: return false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false

            return try {
                val minBuf = AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val captureConfig = AudioPlaybackCaptureConfiguration.Builder(proj)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .build()

                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(44100)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()

                val record = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(minBuf * 2)
                    .build()

                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    record.release()
                    return false
                }

                audioRecord = record
                keepCaptureLoopAlive = true
                record.startRecording()

                recordThread = Thread {
                    val buffer = ByteArray(minBuf)
                    var consecutiveErrors = 0

                    while (keepCaptureLoopAlive && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        val read = record.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            consecutiveErrors = 0
                            var shouldAutoCommit = false
                            var commitReason = ""

                            synchronized(takeWriteLock) {
                                val take = activeTake
                                if (isRecording && take != null) {
                                    try {
                                        take.outputStream.write(buffer, 0, read)
                                        recordedBytesCount += read

                                        val recMs = (recordedBytesCount * 1000L) / (44100 * 2 * 2)
                                        val targetMs = dynamicExpectedDurationMs
                                        if (targetMs > 0L && recMs >= targetMs - 200L) {
                                            shouldAutoCommit = true
                                            commitReason = "Reached expected duration (${recMs}ms/${targetMs}ms)"
                                        }
                                    } catch (e: Exception) {
                                        activeBridge?.log("MUSIC_REC_ERR", "Take write error: ${e.message}")
                                    }
                                }
                            }

                            if (shouldAutoCommit) {
                                activeBridge?.log("MUSIC_REC", "🎯 [AUTO-COMMIT] $commitReason")
                                finalizeCurrentRecording(commitReason, naturalEnd = true)
                            }
                        } else if (read < 0) {
                            consecutiveErrors++
                            if (consecutiveErrors >= 5) {
                                activeBridge?.log("MUSIC_REC_ERR", "AudioRecord read failed ($read). Stopping loop.")
                                if (isRecording) abortAndDiscard("AudioRecord read error ($read)")
                                break
                            }
                            try { Thread.sleep(25) } catch (_: Exception) {}
                        }
                    }
                }.apply {
                    priority = Thread.MAX_PRIORITY
                    start()
                }
                true
            } catch (e: Exception) {
                activeBridge?.log("MUSIC_REC_ERR", "Persistent capture init failed: ${e.message}")
                false
            }
        }
    }

    private fun stopPersistentCaptureLoop() {
        synchronized(recordLock) {
            keepCaptureLoopAlive = false
            try {
                audioRecord?.stop()
                audioRecord?.release()
            } catch (_: Exception) {}
            audioRecord = null
            try {
                recordThread?.join(150)
            } catch (_: Exception) {}
            recordThread = null
        }
    }

    fun finalizeCurrentRecording(reason: String, naturalEnd: Boolean = false) {
        var jobToTranscode: TranscodeJob? = null

        pauseDebounceJob?.cancel()
        pauseDebounceJob = null

        val take: ActiveRecordingTake?
        val targetLength: Long
        synchronized(takeWriteLock) {
            if (!isRecording) return
            isRecording = false
            take = activeTake
            activeTake = null
            targetLength = if (dynamicExpectedDurationMs > 0L) dynamicExpectedDurationMs else (take?.expectedDurationMs ?: 0L)
            recordedBytesCount = 0L
            try {
                take?.outputStream?.flush()
                take?.outputStream?.close()
            } catch (_: Exception) {}
        }

        if (take == null) return

        val temp = take.tempFile
        val totalPcmBytes = (temp.length() - 44L).coerceAtLeast(0L)
        val recordedDurationMs = (totalPcmBytes * 1000L) / (44100 * 2 * 2)

        val isDurationComplete = when {
            recordedDurationMs < 5000L -> false
            targetLength <= 0L -> naturalEnd && recordedDurationMs >= 10_000L
            naturalEnd && recordedDurationMs >= (targetLength * 0.80).toLong() -> true
            else -> abs(recordedDurationMs - targetLength) <= 5000L || recordedDurationMs >= targetLength - 4000L
        }

        activeBridge?.log(
            "MUSIC_REC",
            "🏁 [FINALIZE] Reason: $reason | '${take.trackTitle}' | Recorded=${recordedDurationMs}ms | Target=${targetLength}ms | Complete=$isDurationComplete"
        )

        if (!wasInterrupted && isDurationComplete) {
            lastCompletedTrackId = take.trackId
            lastCompletedTimeMs = SystemClock.elapsedRealtime()
            val ctx = activeContext
            if (ctx != null) {
                jobToTranscode = TranscodeJob(
                    tempPcmFile = temp,
                    vaultDir = getVaultDirectory(ctx),
                    artist = take.artistName,
                    title = take.trackTitle,
                    trackId = take.trackId,
                    recordedDurationMs = recordedDurationMs,
                    targetLengthMs = targetLength
                )
            } else {
                temp.delete()
            }
            recorderState = if (isArmed) RecorderState.ARMED_LISTENING else RecorderState.IDLE
        } else {
            temp.delete()
            if (recordedDurationMs >= 3000L) {
                discardedCount++
                val failReason = if (wasInterrupted) reason else "Incomplete (${recordedDurationMs / 1000}s of ${targetLength / 1000}s)"
                lastDiscardInfo = DiscardInfo(take.trackTitle, failReason)
                recorderState = RecorderState.INTERRUPTED_DISCARDED
            } else {
                recorderState = if (isArmed) RecorderState.ARMED_LISTENING else RecorderState.IDLE
            }
        }

        jobToTranscode?.let { dispatchBackgroundTranscode(it) }
    }

    fun abortAndDiscard(reason: String) {
        pauseDebounceJob?.cancel()
        pauseDebounceJob = null

        val take: ActiveRecordingTake?
        val recordedMs: Long
        synchronized(takeWriteLock) {
            wasInterrupted = true
            isRecording = false
            take = activeTake
            activeTake = null
            recordedMs = (recordedBytesCount * 1000L) / (44100 * 2 * 2)
            recordedBytesCount = 0L
            try {
                take?.outputStream?.flush()
                take?.outputStream?.close()
            } catch (_: Exception) {}
        }

        take?.tempFile?.delete()

        if (recordedMs >= 3000L) {
            discardedCount++
            val title = take?.trackTitle ?: "Track"
            lastDiscardInfo = DiscardInfo(title, reason)
            recorderState = RecorderState.INTERRUPTED_DISCARDED
            activeBridge?.log("MUSIC_REC", "❌ Discarded '$title': $reason")
        } else {
            recorderState = if (isArmed) RecorderState.ARMED_LISTENING else RecorderState.IDLE
        }
    }
    private fun dispatchBackgroundTranscode(job: TranscodeJob) {
        val saveInfo = SavingInfo(job.title, job.artist)
        activeSavingInfo = saveInfo

        transcodeScope.launch(transcodeDispatcher) {
            try {
                val cleanArtist = sanitizeFilename(job.artist)
                val cleanTitle = sanitizeFilename(job.title)
                val finalM4a = File(job.vaultDir, "$cleanArtist - $cleanTitle.m4a")

                activeBridge?.log("MUSIC_VAULT", "⚙️ Encoding '${job.title}' to AAC 192kbps...")
                val artworkBytes = fetchArtworkBytes(job.trackId)

                val aacSuccess = encodePcmToAac(job.tempPcmFile, finalM4a, 44100, 2, 192000)
                val finalFile: File
                val savedOk: Boolean

                if (aacSuccess && finalM4a.exists() && finalM4a.length() > 1000L) {
                    job.tempPcmFile.delete()
                    savedOk = true
                    finalFile = finalM4a
                    injectMp4Metadata(finalM4a, job.title, job.artist, artworkBytes)
                } else {
                    writeWavHeader(job.tempPcmFile, 44100, 2, 16)
                    val finalWav = File(job.vaultDir, "$cleanArtist - $cleanTitle.wav")
                    savedOk = if (job.tempPcmFile.renameTo(finalWav)) true else {
                        try {
                            job.tempPcmFile.copyTo(finalWav, overwrite = true)
                            job.tempPcmFile.delete()
                            true
                        } catch (_: Exception) {
                            false
                        }
                    }
                    finalFile = finalWav
                }

                if (savedOk) {
                    savedCount++
                    vaultRefreshSignal++
                    val mbSize = String.format(Locale.US, "%.1f", finalFile.length() / (1024.0 * 1024.0))
                    activeBridge?.log("MUSIC_VAULT", "✅ Saved offline track: ${finalFile.name} ($mbSize MB)")
                    activeBridge?.showToast("💾 Saved offline: ${job.title} ($mbSize MB)")
                }
            } catch (e: Exception) {
                activeBridge?.log("MUSIC_VAULT_ERR", "Transcode error: ${e.message}")
                job.tempPcmFile.delete()
            } finally {
                if (activeSavingInfo?.title == job.title) {
                    activeSavingInfo = null
                }
            }
        }
    }

    fun fetchArtworkBytes(trackId: String): ByteArray? {
        val urls = listOf(
            "https://img.youtube.com/vi/$trackId/maxresdefault.jpg",
            "https://img.youtube.com/vi/$trackId/hqdefault.jpg"
        )
        for (thumbUrl in urls) {
            try {
                val conn = URL(thumbUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                if (conn.responseCode in 200..299) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    if (bytes.size > 2000) return bytes
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun buildBox(type: String, payload: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val size = 8 + payload.size
        val buf = ByteBuffer.allocate(size)
        buf.putInt(size)
        buf.put(typeBytes)
        buf.put(payload)
        return buf.array()
    }

    private fun buildTextDataBox(text: String): ByteArray {
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val payload = ByteBuffer.allocate(8 + textBytes.size)
        payload.putInt(1)
        payload.putInt(0)
        payload.put(textBytes)
        return buildBox("data", payload.array())
    }

    private fun buildImageDataBox(imageBytes: ByteArray): ByteArray {
        val isPng = imageBytes.size >= 8 &&
            imageBytes[0] == 0x89.toByte() && imageBytes[1] == 0x50.toByte() &&
            imageBytes[2] == 0x4E.toByte() && imageBytes[3] == 0x47.toByte()
        val typeCode = if (isPng) 14 else 13
        val payload = ByteBuffer.allocate(8 + imageBytes.size)
        payload.putInt(typeCode)
        payload.putInt(0)
        payload.put(imageBytes)
        return buildBox("data", payload.array())
    }

    fun injectMp4Metadata(m4aFile: File, title: String, artist: String, coverBytes: ByteArray?) {
        if (!m4aFile.exists() || m4aFile.length() < 16) return
        try {
            val ilstPayload = ByteArrayOutputStream()
            if (title.isNotEmpty()) ilstPayload.write(buildBox("\u00A9nam", buildTextDataBox(title)))
            if (artist.isNotEmpty()) ilstPayload.write(buildBox("\u00A9ART", buildTextDataBox(artist)))
            if (coverBytes != null && coverBytes.isNotEmpty()) ilstPayload.write(buildBox("covr", buildImageDataBox(coverBytes)))
            val ilstBox = buildBox("ilst", ilstPayload.toByteArray())

            val hdlrPayload = ByteBuffer.allocate(25).apply {
                putInt(0)
                putInt(0)
                put("mdir".toByteArray(Charsets.US_ASCII))
                put("appl".toByteArray(Charsets.US_ASCII))
                putLong(0L)
                put(0.toByte())
            }
            val hdlrBox = buildBox("hdlr", hdlrPayload.array())
            val metaPayload = ByteArrayOutputStream().apply {
                write(ByteArray(4))
                write(hdlrBox)
                write(ilstBox)
            }
            val udtaBox = buildBox("udta", buildBox("meta", metaPayload.toByteArray()))

            RandomAccessFile(m4aFile, "rw").use { raf ->
                var pos = 0L
                val fileLen = raf.length()
                while (pos < fileLen) {
                    raf.seek(pos)
                    val boxSizeInt = raf.readInt()
                    val typeBytes = ByteArray(4)
                    raf.readFully(typeBytes)
                    val boxType = String(typeBytes, Charsets.US_ASCII)
                    val boxSize = when {
                        boxSizeInt == 1 -> raf.readLong()
                        boxSizeInt == 0 -> fileLen - pos
                        else -> boxSizeInt.toLong() and 0xFFFFFFFFL
                    }
                    if (boxType == "moov") {
                        if (pos + boxSize >= fileLen) {
                            raf.seek(fileLen)
                            raf.write(udtaBox)
                            val newMoovSize = boxSize + udtaBox.size
                            raf.seek(pos)
                            if (boxSizeInt == 1) {
                                raf.writeInt(1)
                                raf.write("moov".toByteArray(Charsets.US_ASCII))
                                raf.writeLong(newMoovSize)
                            } else {
                                raf.writeInt(newMoovSize.toInt())
                            }
                        }
                        break
                    }
                    pos += boxSize
                }
            }
        } catch (e: Exception) {
            activeBridge?.log("MUSIC_VAULT_ERR", "Metadata tag injection failed: ${e.message}")
        }
    }

    private fun encodePcmToAac(
        pcmFile: File,
        outputM4aFile: File,
        sampleRate: Int = 44100,
        channels: Int = 2,
        bitRate: Int = 192000
    ): Boolean {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val mime = "audio/mp4a-latm"
            val format = MediaFormat.createAudioFormat(mime, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            codec = MediaCodec.createEncoderByType(mime)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(outputM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            var muxerStarted = false

            FileInputStream(pcmFile).use { fis ->
                if (pcmFile.length() > 44) fis.skip(44)
                val buffer = ByteArray(4096)
                val bufferInfo = MediaCodec.BufferInfo()
                var isEos = false
                var presentationTimeUs = 0L

                while (true) {
                    if (!isEos) {
                        val inIndex = codec.dequeueInputBuffer(5000)
                        if (inIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inIndex)
                            inputBuffer?.clear()
                            val bytesRead = fis.read(buffer)
                            if (bytesRead <= 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isEos = true
                            } else {
                                inputBuffer?.put(buffer, 0, bytesRead)
                                codec.queueInputBuffer(inIndex, 0, bytesRead, presentationTimeUs, 0)
                                presentationTimeUs += (bytesRead * 1_000_000L) / (sampleRate * channels * 2)
                            }
                        }
                    }

                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, 5000)
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    } else if (outIndex >= 0) {
                        val encodedData = codec.getOutputBuffer(outIndex)
                        if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    } else if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER && isEos) {
                        break
                    }
                }
            }
            return true
        } catch (e: Exception) {
            activeBridge?.log("MUSIC_VAULT_ERR", "AAC encode failed: ${e.message}")
            return false
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun writeWavHeader(file: File, sampleRate: Int = 44100, channels: Short = 2, bitsPerSample: Short = 16) {
        val totalAudioLen = (file.length() - 44L).coerceAtLeast(0L)
        val totalDataLen = totalAudioLen + 36L
        val byteRate = (sampleRate * channels * bitsPerSample / 8).toLong()
        val blockAlign = (channels * bitsPerSample / 8).toShort()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            raf.writeInt(Integer.reverseBytes(totalDataLen.toInt()))
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            raf.writeInt(Integer.reverseBytes(16))
            raf.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt())
            raf.writeShort(java.lang.Short.reverseBytes(channels).toInt())
            raf.writeInt(Integer.reverseBytes(sampleRate))
            raf.writeInt(Integer.reverseBytes(byteRate.toInt()))
            raf.writeShort(java.lang.Short.reverseBytes(blockAlign).toInt())
            raf.writeShort(java.lang.Short.reverseBytes(bitsPerSample).toInt())
            raf.writeBytes("data")
            raf.writeInt(Integer.reverseBytes(totalAudioLen.toInt()))
        }
    }

    fun scanVaultTracks(context: Context): List<VaultTrack> {
        val dir = getVaultDirectory(context)
        val staging = getStagingDirectory(context)
        cleanOrphanedTempFiles(dir)
        cleanOrphanedTempFiles(staging)

        return dir.listFiles()
            ?.filter {
                it.isFile && (
                    it.name.endsWith(".m4a", true) ||
                        it.name.endsWith(".webm", true) ||
                        it.name.endsWith(".opus", true) ||
                        it.name.endsWith(".wav", true)
                    )
            }
            ?.map { file ->
                var dur = 0L
                var artBytes: ByteArray? = null
                var metaTitle = ""
                var metaArtist = ""
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(file.absolutePath)
                    dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    metaTitle = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
                    metaArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
                    artBytes = mmr.embeddedPicture
                } catch (_: Exception) {
                } finally {
                    try { mmr.release() } catch (_: Exception) {}
                }
                val base = file.name
                    .removeSuffix(".m4a")
                    .removeSuffix(".webm")
                    .removeSuffix(".opus")
                    .removeSuffix(".wav")
                val parts = base.split(" - ", limit = 2)
                val finalArtist = metaArtist.ifBlank { parts.getOrNull(0) ?: "Unknown Artist" }
                val finalTitle = metaTitle.ifBlank { parts.getOrNull(1) ?: base }
                VaultTrack(file, file.name, finalTitle, finalArtist, file.length(), file.lastModified(), dur, artBytes)
            }
            ?.sortedByDescending { it.modifiedAt } ?: emptyList()
    }

    private fun cleanOrphanedTempFiles(dir: File) {
        try {
            val now = System.currentTimeMillis()
            val activeTempName = activeTake?.tempFile?.name
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith(".recording_") && f.name.endsWith(".tmp")) {
                    if (f.name != activeTempName && (now - f.lastModified()) > 10 * 60 * 1000L) {
                        f.delete()
                    }
                }
            }
        } catch (_: Exception) {}
    }
}