package com.omni.plugin.player

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class SubtitlePreset(
    val id: Int,
    val name: String,
    val textColor: Color,
    val bgColor: Color,
    val hasOutline: Boolean
)

data class SubtitleResult(
    val fileId: Long,
    val releaseName: String,
    val language: String,
    val downloadCount: Int,
    val rating: Double,
    val fileName: String
)

data class SubtitleSearchResponse(
    val results: List<SubtitleResult>,
    val error: String? = null
)
data class WhisperSegment(
    val startSec: Double,
    val endSec: Double,
    val text: String
)

data class WhisperTranscriptionResult(
    val fullText: String,
    val segments: List<WhisperSegment>
)

val SUBTITLE_PRESETS = listOf(
    SubtitlePreset(0, "Default Box", Color.White, Color(0xCC000000), false),
    SubtitlePreset(1, "Solid Black", Color.White, Color.Black, false),
    SubtitlePreset(2, "Cinema Yellow", Color(0xFFFFEB3B), Color(0xCC000000), false),
    SubtitlePreset(3, "Outline", Color.White, Color.Transparent, true)
)

val SUBTITLE_PALETTE = listOf(
    Color(0xFFFFFFFF), // White
    Color(0xFF000000), // Black
    Color(0xFFFFEB3B), // Yellow
    Color(0xFF00E676), // Green
    Color(0xFFFF1744), // Red
    Color(0xFF00E5FF), // Cyan
    Color(0xFF2979FF), // Blue
    Color(0xFFFFC107), // Amber/Gold
    Color(0xFFFF9100), // Orange
    Color(0xFFD500F9)  // Purple
)

class SubtitleState {
    var isEnabled by mutableStateOf(true)
    var currentSubtitleName by mutableStateOf<String?>(null)
    var rawSrtContent by mutableStateOf<String?>(null)
    var cues by mutableStateOf<List<SubtitleCue>>(emptyList())
    var delaySec by mutableFloatStateOf(0.0f)
    var yFraction by mutableFloatStateOf(0.08f) // Vertical offset from bottom (0.04 to 0.85)

    // Styling State (Screenshot 1)
    var selectedPresetId by mutableIntStateOf(0)
    var fontColor by mutableStateOf(Color.White)
    var fontSizeSp by mutableFloatStateOf(22f)
    var hasOutline by mutableStateOf(false)
    var boxColor by mutableStateOf(Color(0xCC000000))

    fun applyPreset(preset: SubtitlePreset) {
        selectedPresetId = preset.id
        fontColor = preset.textColor
        boxColor = preset.bgColor
        hasOutline = preset.hasOutline
    }

    fun selectColor(color: Color) {
        fontColor = color
        selectedPresetId = -1
    }

    fun resetSize() {
        fontSizeSp = 22f
    }

    fun loadStylePrefs(context: Context) {
        try {
            val prefs = context.getSharedPreferences("omni_player_prefs", Context.MODE_PRIVATE)
            selectedPresetId = prefs.getInt("sub_preset_id", 0)
            fontColor = Color(prefs.getInt("sub_font_color", Color.White.toArgb()))
            fontSizeSp = prefs.getFloat("sub_font_size", 22f).coerceIn(14f, 36f)
            hasOutline = prefs.getBoolean("sub_has_outline", false)
            boxColor = Color(prefs.getInt("sub_box_color", Color(0xCC000000).toArgb()))
        } catch (_: Exception) {}
    }

    fun saveStylePrefs(context: Context) {
        try {
            context.getSharedPreferences("omni_player_prefs", Context.MODE_PRIVATE)
                .edit()
                .putInt("sub_preset_id", selectedPresetId)
                .putInt("sub_font_color", fontColor.toArgb())
                .putFloat("sub_font_size", fontSizeSp)
                .putBoolean("sub_has_outline", hasOutline)
                .putInt("sub_box_color", boxColor.toArgb())
                .apply()
        } catch (_: Exception) {}
    }

    fun loadSrtText(text: String, name: String) {
        rawSrtContent = text
        cues = SrtParser.parse(text)
        currentSubtitleName = name
        isEnabled = true
    }

    fun clearSubtitle() {
        cues = emptyList()
        currentSubtitleName = null
        rawSrtContent = null
        delaySec = 0.0f
        yFraction = 0.08f
    }

    fun getCurrentCue(currentPositionMs: Long): String? {
        if (!isEnabled || cues.isEmpty()) return null
        val effectivePosition = currentPositionMs + (delaySec * 1000f).toLong()
        return cues.firstOrNull { effectivePosition in it.startMs..it.endMs }?.text
    }

    fun getSurroundingContext(currentPositionMs: Long, radius: Int = 2): String {
        if (cues.isEmpty()) return ""
        val effectivePosition = currentPositionMs + (delaySec * 1000f).toLong()
        val currentIndex = cues.indexOfFirst { effectivePosition in it.startMs..it.endMs }
        if (currentIndex < 0) return ""

        val startIdx = (currentIndex - radius).coerceAtLeast(0)
        val endIdx = (currentIndex + radius).coerceAtMost(cues.lastIndex)
        return cues.subList(startIdx, endIdx + 1).joinToString("\n") { cue ->
            val prefix = if (cue == cues[currentIndex]) "▶ (Current Line) " else "- "
            "$prefix${cue.text.replace("\n", " ")}"
        }
    }
}

object GroqAiService {
    private const val GROQ_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
    private const val MODEL_NAME = "qwen/qwen3.8-27b"
    private const val KEY_FILE_NAME = "groq_api_key.txt"
    private const val PROMPT_FILE_NAME = "groq_system_prompt.txt"

    const val DEFAULT_SYSTEM_PROMPT = "You are a blunt, unfiltered dictionary and slang translator for movie dialogue. Tell the user directly and plainly what the line or word means in everyday English. When a line contains profanity, vulgarity, sexual references, street slang, or harsh insults, state the exact explicit meaning openly—never euphemize, beat around the bush, soften, censor, or moralize. Keep it concise (1-2 sentences) with zero filler."

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun getApiKey(context: Context): String? {
        return try {
            val file = File(context.filesDir, KEY_FILE_NAME)
            if (file.exists()) file.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() } else null
        } catch (_: Exception) { null }
    }

    fun saveApiKey(context: Context, key: String) {
        try {
            val file = File(context.filesDir, KEY_FILE_NAME)
            file.writeText(key.trim(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun getSystemPrompt(context: Context): String {
        return try {
            val file = File(context.filesDir, PROMPT_FILE_NAME)
            if (file.exists()) {
                file.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() } ?: DEFAULT_SYSTEM_PROMPT
            } else {
                DEFAULT_SYSTEM_PROMPT
            }
        } catch (_: Exception) { DEFAULT_SYSTEM_PROMPT }
    }

    fun saveSystemPrompt(context: Context, prompt: String) {
        try {
            val file = File(context.filesDir, PROMPT_FILE_NAME)
            val cleaned = prompt.trim()
            if (cleaned.isEmpty()) {
                if (file.exists()) file.delete()
            } else {
                file.writeText(cleaned, Charsets.UTF_8)
            }
        } catch (_: Exception) {}
    }

    fun isKeyConfigured(context: Context): Boolean = !getApiKey(context).isNullOrBlank()

    suspend fun explainDialogue(context: Context, currentCue: String): String = withContext(Dispatchers.IO) {
        val prompt = """
            Line: "$currentCue"

            State directly and plainly what this exact line means.
        """.trimIndent()
        queryGroq(context, prompt)
    }

    suspend fun explainWord(context: Context, targetWord: String, currentCue: String): String = withContext(Dispatchers.IO) {
        val prompt = """
            Line: "$currentCue"
            Word/Term: "$targetWord"

            Explain this word or slang term in 2 short bullet points:
            1. Direct Meaning: Standard or street definition (1 short line).
            2. In This Line: Exactly what it means as used here.
        """.trimIndent()
        queryGroq(context, prompt)
    }
    private val studyHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun extractStudyJson(
        context: Context,
        systemPrompt: String,
        userPrompt: String
    ): String = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context) ?: throw IllegalStateException("Groq API key not set.")
        val root = JSONObject().apply {
            put("model", MODEL_NAME)
            put("temperature", 0.2)
            put("max_tokens", 4096)

            val messages = org.json.JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            }
            put("messages", messages)
        }

        val body = root.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(GROQ_ENDPOINT)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()

        val resp = studyHttpClient.newCall(req).execute()
        val respBody = resp.body?.string() ?: ""
        if (!resp.isSuccessful) {
            val errorMsg = try {
                JSONObject(respBody).optJSONObject("error")?.optString("message")
            } catch (_: Exception) { null }
            throw IllegalStateException(errorMsg ?: "Groq Error (HTTP ${resp.code})")
        }
        val json = JSONObject(respBody)
        val choices = json.optJSONArray("choices")
        if (choices != null && choices.length() > 0) {
            choices.getJSONObject(0).getJSONObject("message").getString("content").trim()
        } else {
            "[]"
        }
    }

    private fun queryGroq(context: Context, userPrompt: String): String {
        val apiKey = getApiKey(context) ?: throw IllegalStateException("Groq API key not set. Please enter your key.")
        val systemPrompt = getSystemPrompt(context)

        val root = JSONObject().apply {
            put("model", MODEL_NAME)
            put("temperature", 0.2)
            put("max_tokens", 250)

            val messages = org.json.JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            }
            put("messages", messages)
        }

        val mediaType = "application/json; charset=utf-8".toMediaType()
        val body = root.toString().toRequestBody(mediaType)

        val req = Request.Builder()
            .url(GROQ_ENDPOINT)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()

        val resp = httpClient.newCall(req).execute()
        val respBody = resp.body?.string() ?: ""

        if (!resp.isSuccessful) {
            val errorMsg = try {
                JSONObject(respBody).optJSONObject("error")?.optString("message")
            } catch (_: Exception) { null }
            throw IllegalStateException(errorMsg ?: "Groq Error (HTTP ${resp.code})")
        }

        val json = JSONObject(respBody)
        val choices = json.optJSONArray("choices")
        return if (choices != null && choices.length() > 0) {
            val msgObj = choices.getJSONObject(0).getJSONObject("message")
            msgObj.getString("content").trim()
        } else {
            "No explanation returned."
        }
    }
    suspend fun transcribeAudio(
        context: Context,
        audioFile: File,
        model: String = "whisper-large-v3-turbo"
    ): WhisperTranscriptionResult = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context) ?: throw IllegalStateException("Groq API key not set. Please enter your key in AI Settings.")

        val requestBody = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart(
                "file",
                audioFile.name,
                audioFile.asRequestBody("audio/wav".toMediaType())
            )
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "verbose_json")
            .build()

        val req = Request.Builder()
            .url("https://api.groq.com/openai/v1/audio/transcriptions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(requestBody)
            .build()

        val resp = httpClient.newCall(req).execute()
        val respBody = resp.body?.string() ?: ""

        if (!resp.isSuccessful) {
            val errorMsg = try {
                JSONObject(respBody).optJSONObject("error")?.optString("message")
            } catch (_: Exception) { null }
            throw IllegalStateException(errorMsg ?: "Groq Whisper Error (HTTP ${resp.code})")
        }

        val json = JSONObject(respBody)
        val fullText = json.optString("text", "").trim()
        val segmentsList = mutableListOf<WhisperSegment>()
        val segArr = json.optJSONArray("segments")
        if (segArr != null) {
            for (i in 0 until segArr.length()) {
                val seg = segArr.getJSONObject(i)
                segmentsList.add(
                    WhisperSegment(
                        startSec = seg.optDouble("start", 0.0),
                        endSec = seg.optDouble("end", 0.0),
                        text = seg.optString("text", "").trim()
                    )
                )
            }
        }
        WhisperTranscriptionResult(fullText, segmentsList)
    }
}

object PlaybackHistoryManager {
    private const val HISTORY_FILE_NAME = "omni_player_history.json"
    private val cache = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private var isLoaded = false

    private fun ensureLoaded(context: Context) {
        if (isLoaded) return
        try {
            val file = File(context.filesDir, HISTORY_FILE_NAME)
            if (file.exists()) {
                val json = JSONObject(file.readText(Charsets.UTF_8))
                json.keys().forEach { key ->
                    cache[key] = json.getJSONObject(key)
                }
            }
            isLoaded = true
        } catch (_: Exception) {}
    }

    fun saveVideoState(
        context: Context,
        videoId: String,
        positionMs: Long,
        subtitleName: String?,
        rawSrtText: String?,
        delaySec: Float,
        yFraction: Float,
        isEnabled: Boolean
    ) {
        ensureLoaded(context)
        try {
            var localSrtPath: String? = null
            if (!rawSrtText.isNullOrBlank()) {
                val subDir = File(context.filesDir, "saved_subtitles")
                if (!subDir.exists()) subDir.mkdirs()
                val subFile = File(subDir, "sub_${videoId}.srt")
                subFile.writeText(rawSrtText, Charsets.UTF_8)
                localSrtPath = subFile.absolutePath
            }

            val obj = JSONObject().apply {
                put("positionMs", positionMs)
                put("subtitleName", subtitleName ?: "")
                put("localSrtPath", localSrtPath ?: "")
                put("delaySec", delaySec.toDouble())
                put("yFraction", yFraction.toDouble())
                put("isEnabled", isEnabled)
                put("updatedAt", System.currentTimeMillis())
            }
            cache[videoId] = obj

            val root = JSONObject()
            cache.forEach { (k, v) -> root.put(k, v) }
            File(context.filesDir, HISTORY_FILE_NAME).writeText(root.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun getSavedState(context: Context, videoId: String): JSONObject? {
        ensureLoaded(context)
        return cache[videoId]
    }

    fun getAllHistory(context: Context): Map<String, JSONObject> {
        ensureLoaded(context)
        return cache.toMap()
    }

    fun getSavedSubtitle(context: Context, videoId: String): Pair<String, String>? {
        val state = getSavedState(context, videoId) ?: return null
        val path = state.optString("localSrtPath", "")
        val name = state.optString("subtitleName", "")
        if (path.isNotEmpty()) {
            val file = File(path)
            if (file.exists() && file.length() > 0) {
                return Pair(name.ifEmpty { file.name }, file.readText(Charsets.UTF_8))
            }
        }
        return null
    }
}

object AudioSnippetExtractor {
    suspend fun extractAudioSlice(
        context: Context,
        videoUri: Uri,
        videoPath: String,
        startMs: Long,
        durationMs: Long = 30_000L
    ): File? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var outFile: File? = null
        try {
            try {
                extractor.setDataSource(context, videoUri, null)
            } catch (_: Exception) {
                if (videoPath.isNotEmpty()) {
                    extractor.setDataSource(videoPath)
                } else {
                    return@withContext null
                }
            }

            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIdx < 0 || audioFormat == null) {
                extractor.release()
                return@withContext null
            }

            extractor.selectTrack(audioTrackIdx)
            val startUs = (startMs.coerceAtLeast(0L)) * 1000L
            val endUs = startUs + (durationMs * 1000L)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: ""
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(audioFormat, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false
            val rawPcmStream = java.io.ByteArrayOutputStream(1024 * 512)

            var sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val timeoutUs = 10_000L
            val startTime = System.currentTimeMillis()
            val maxWaitMs = 5000L

            while (!outputEos && (System.currentTimeMillis() - startTime < maxWaitMs)) {
                if (!inputEos) {
                    val inIdx = decoder.dequeueInputBuffer(timeoutUs)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            val sampleTimeUs = extractor.sampleTime

                            if (sampleSize < 0 || sampleTimeUs > endUs) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                if (outIdx >= 0) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputEos = true
                    }
                    val outBuf = decoder.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val chunk = ByteArray(bufferInfo.size)
                        outBuf.get(chunk)
                        rawPcmStream.write(chunk)
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFormat = decoder.outputFormat
                    sampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channelCount = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }

            val pcmBytes = rawPcmStream.toByteArray()
            if (pcmBytes.isEmpty()) return@withContext null

            val downsampledPcm = downsampleTo16kMono(pcmBytes, sampleRate, channelCount)
            outFile = File(context.cacheDir, "omni_sync_snippet_${System.currentTimeMillis()}.wav")
            writeWavFile(outFile, downsampledPcm, 16000, 1)
            outFile
        } catch (e: Exception) {
            null
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun downsampleTo16kMono(inputPcm: ByteArray, inputSampleRate: Int, channels: Int): ByteArray {
        val totalShorts = inputPcm.size / 2
        val shortBuf = java.nio.ByteBuffer.wrap(inputPcm).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val inShorts = ShortArray(totalShorts)
        shortBuf.get(inShorts)

        val frameCount = totalShorts / channels
        val monoShorts = ShortArray(frameCount)
        for (i in 0 until frameCount) {
            var sum = 0
            for (c in 0 until channels) {
                sum += inShorts[i * channels + c]
            }
            monoShorts[i] = (sum / channels).toShort()
        }

        if (inputSampleRate == 16000) {
            val outBuf = java.nio.ByteBuffer.allocate(monoShorts.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (s in monoShorts) outBuf.putShort(s)
            return outBuf.array()
        }

        val targetSampleRate = 16000
        val targetCount = ((frameCount.toLong() * targetSampleRate) / inputSampleRate).toInt()
        val outBuf = java.nio.ByteBuffer.allocate(targetCount * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until targetCount) {
            val srcIdx = ((i.toLong() * inputSampleRate) / targetSampleRate).toInt().coerceIn(0, frameCount - 1)
            outBuf.putShort(monoShorts[srcIdx])
        }
        return outBuf.array()
    }

    private fun writeWavFile(file: File, pcmData: ByteArray, sampleRate: Int, channels: Int) {
        val totalDataLen = pcmData.size + 36
        val byteRate = sampleRate * channels * 2
        val header = ByteArray(44)

        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0 // PCM
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * 2).toByte(); header[33] = 0
        header[34] = 16; header[35] = 0 // 16 bits
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (pcmData.size and 0xff).toByte()
        header[41] = ((pcmData.size shr 8) and 0xff).toByte()
        header[42] = ((pcmData.size shr 16) and 0xff).toByte()
        header[43] = ((pcmData.size shr 24) and 0xff).toByte()

        FileOutputStream(file).use { fos ->
            fos.write(header)
            fos.write(pcmData)
        }
    }
}

object SubtitleMatcher {
    private val FILLER_WORDS = setOf(
        "yeah", "yes", "no", "okay", "ok", "hey", "hello", "hi", "what",
        "oh", "uh", "um", "ah", "right", "sure", "well", "look", "man",
        "the", "a", "an", "and", "or", "but", "in", "on", "at", "to", "for"
    )

    private fun normalize(str: String): String {
        return str.lowercase(java.util.Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun getSignificantWords(text: String): List<String> {
        return normalize(text).split(" ").filter { it.length > 2 && !FILLER_WORDS.contains(it) }
    }

    fun findBestSyncOffset(
        cues: List<SubtitleCue>,
        whisperResult: WhisperTranscriptionResult,
        audioStartMs: Long
    ): Float? {
        if (cues.isEmpty()) return null

        // 1. Anti-Garbage Gate: Must contain at least 3 significant words
        val totalSignificantWords = getSignificantWords(whisperResult.fullText)
        if (totalSignificantWords.size < 3) {
            return null
        }

        // 2. Proximity Tiering:
        // Pass 1: Local window (±4 minutes from current playback timestamp)
        // Pass 2: Extended window (±10 minutes)
        // Pass 3: Global movie search (strictly requires multi-sentence agreement)
        val localWindowMs = 4 * 60 * 1000L
        val extendedWindowMs = 10 * 60 * 1000L

        val pass1Cues = cues.filter { kotlin.math.abs(it.startMs - audioStartMs) <= localWindowMs }
        val pass2Cues = cues.filter { kotlin.math.abs(it.startMs - audioStartMs) <= extendedWindowMs }

        // Tier 1: Local
        val pass1Offset = matchCuesWithThreshold(pass1Cues, whisperResult, audioStartMs, minConfidence = 0.5)
        if (pass1Offset != null) return pass1Offset

        // Tier 2: Extended
        val pass2Offset = matchCuesWithThreshold(pass2Cues, whisperResult, audioStartMs, minConfidence = 0.65)
        if (pass2Offset != null) return pass2Offset

        // Tier 3: Global (Requires 2+ distinct sentences agreeing on the exact same offset)
        return matchCuesWithThreshold(cues, whisperResult, audioStartMs, minConfidence = 0.85, requireMultiMatch = true)
    }

    private fun matchCuesWithThreshold(
        candidateCues: List<SubtitleCue>,
        whisperResult: WhisperTranscriptionResult,
        audioStartMs: Long,
        minConfidence: Double,
        requireMultiMatch: Boolean = false
    ): Float? {
        if (candidateCues.isEmpty()) return null

        val candidateOffsets = mutableListOf<Float>()

        for (seg in whisperResult.segments) {
            val normSeg = normalize(seg.text)
            val segWords = getSignificantWords(seg.text)
            if (segWords.size < 2 && normSeg.length < 8) continue

            val audioSpokenTimeMs = audioStartMs + (seg.startSec * 1000.0).toLong()

            var bestCue: SubtitleCue? = null
            var bestScore = 0.0

            for (cue in candidateCues) {
                val normCue = normalize(cue.text)
                if (normCue.isEmpty()) continue

                val score = when {
                    normCue == normSeg -> 1.0
                    normCue.contains(normSeg) || normSeg.contains(normCue) -> 0.88
                    else -> {
                        val cueWords = getSignificantWords(cue.text).toSet()
                        val common = segWords.count { cueWords.contains(it) }
                        if (common >= 2) common.toDouble() / maxOf(segWords.size, cueWords.size) else 0.0
                    }
                }

                if (score > bestScore && score >= minConfidence) {
                    bestScore = score
                    bestCue = cue
                }
            }

            if (bestCue != null) {
                val offsetSec = (bestCue.startMs - audioSpokenTimeMs) / 1000f
                candidateOffsets.add(offsetSec)
            }
        }

        // Fallback: If segments didn't match, check full transcript text
        if (candidateOffsets.isEmpty() && !requireMultiMatch && whisperResult.fullText.isNotBlank()) {
            val normFull = normalize(whisperResult.fullText)
            val fullWords = getSignificantWords(whisperResult.fullText)
            if (fullWords.size >= 4) {
                for (cue in candidateCues) {
                    val normCue = normalize(cue.text)
                    if (normCue.length > 12 && normFull.contains(normCue)) {
                        val approxAudioTimeMs = audioStartMs + 10_000L
                        return (cue.startMs - approxAudioTimeMs) / 1000f
                    }
                }
            }
        }

        if (candidateOffsets.isEmpty()) return null

        // Group offsets within 1.2s tolerance
        val clusters = mutableListOf<MutableList<Float>>()
        for (off in candidateOffsets) {
            val cluster = clusters.firstOrNull { c -> kotlin.math.abs(c.average().toFloat() - off) <= 1.2f }
            if (cluster != null) {
                cluster.add(off)
            } else {
                clusters.add(mutableListOf(off))
            }
        }

        val bestCluster = clusters.maxByOrNull { it.size } ?: return null

        // Enforce multi-sentence fingerprint agreement for wide searches
        if (requireMultiMatch && bestCluster.size < 2) {
            return null
        }

        return (bestCluster.average().toFloat() * 10f).toInt() / 10f
    }
}

object SrtParser {
    fun parse(text: String): List<SubtitleCue> {
        val list = mutableListOf<SubtitleCue>()
        val normalized = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n")
        val blocks = normalized.split(Regex("\n{2,}"))
        for (block in blocks) {
            val trimmedBlock = block.trim()
            if (trimmedBlock.isEmpty() ||
                trimmedBlock.startsWith("WEBVTT", ignoreCase = true) ||
                trimmedBlock.startsWith("NOTE", ignoreCase = true)
            ) continue

            val lines = trimmedBlock.lines()
            val timeIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeIdx < 0 || timeIdx >= lines.lastIndex) continue

            val timeLine = lines[timeIdx]
            val parts = timeLine.split("-->")
            if (parts.size != 2) continue
            val startToken = parts[0].trim().split(Regex("\\s+")).firstOrNull() ?: continue
            val endToken = parts[1].trim().split(Regex("\\s+")).firstOrNull() ?: continue
            val startMs = parseTimestamp(startToken)
            val endMs = parseTimestamp(endToken)
            if (startMs < 0 || endMs < 0) continue

            val textLines = lines.subList(timeIdx + 1, lines.size)
            val cleanText = textLines.joinToString("\n").replace(Regex("<[^>]*>"), "").trim()
            if (cleanText.isNotEmpty()) {
                list.add(SubtitleCue(startMs, endMs, cleanText))
            }
        }
        return list.sortedBy { it.startMs }
    }

    private fun parseTimestamp(raw: String): Long {
        return try {
            val clean = raw.replace(',', '.')
            val parts = clean.split(":")
            if (parts.size == 3) {
                val h = parts[0].toLong()
                val m = parts[1].toLong()
                val s = parts[2].toDouble()
                (h * 3600_000L + m * 60_000L + (s * 1000.0).toLong())
            } else if (parts.size == 2) {
                val m = parts[0].toLong()
                val s = parts[1].toDouble()
                (m * 60_000L + (s * 1000.0).toLong())
            } else -1L
        } catch (_: Exception) {
            -1L
        }
    }
}

object OpenSubtitlesService {
    private const val API_KEY = "VuCEklcyZnuRhoVIdcIsosQJgrehqeE2"
    private const val USER_AGENT = "OmniPlayer/1.0"
    private const val BASE_URL = "https://api.opensubtitles.com/api/v1"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun cleanTitle(rawName: String): String {
        var name = rawName.substringBeforeLast(".")
        val junk = Regex("(?i)\\b(720p|1080p|2160p|4k|bluray|blu-ray|web-dl|webrip|hdrip|hdtv|x264|x265|hevc|aac|dts|ac3|10bit|remux)\\b")
        name = junk.replace(name, " ")
        name = name.replace(Regex("[._\\-]+"), " ")
        return name.replace(Regex("\\s+"), " ").trim()
    }

    suspend fun search(query: String, langCode: String): SubtitleSearchResponse = withContext(Dispatchers.IO) {
        val list = mutableListOf<SubtitleResult>()
        try {
            val encodedQ = URLEncoder.encode(query, "UTF-8")
            val langParam = if (langCode == "all") "" else "&languages=$langCode"
            val url = "$BASE_URL/subtitles?query=$encodedQ$langParam"

            val req = Request.Builder()
                .url(url)
                .addHeader("Api-Key", API_KEY)
                .addHeader("User-Agent", USER_AGENT)
                .addHeader("Accept", "application/json")
                .build()

            val resp = httpClient.newCall(req).execute()
            val rawBody = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                val msg = try {
                    JSONObject(rawBody).optString("message").takeIf { it.isNotBlank() }
                } catch (_: Exception) { null }
                val errText = when (resp.code) {
                    429 -> "Rate limit reached (HTTP 429). Wait a moment and retry."
                    401, 403 -> "OpenSubtitles auth rejected (HTTP ${resp.code})."
                    else -> msg ?: "Search failed (HTTP ${resp.code})."
                }
                return@withContext SubtitleSearchResponse(emptyList(), errText)
            }

            val json = JSONObject(if (rawBody.isBlank()) "{}" else rawBody)
            val arr = json.optJSONArray("data")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val attr = item.optJSONObject("attributes") ?: continue
                    val filesArr = attr.optJSONArray("files")
                    val firstFile = filesArr?.optJSONObject(0)
                    val fileId = firstFile?.optLong("file_id") ?: continue
                    val fileName = firstFile.optString("file_name", "sub.srt")
                    val release = attr.optString("release", attr.optString("feature_details_title", fileName))
                    val lang = attr.optString("language", "en")
                    val dlCount = attr.optInt("download_count", 0)
                    val rating = attr.optDouble("ratings", 0.0)

                    list.add(
                        SubtitleResult(
                            fileId = fileId,
                            releaseName = release,
                            language = lang,
                            downloadCount = dlCount,
                            rating = rating,
                            fileName = fileName
                        )
                    )
                }
            }
            SubtitleSearchResponse(list, null)
        } catch (e: Exception) {
            SubtitleSearchResponse(emptyList(), e.localizedMessage ?: "Network error while searching subtitles")
        }
    }

    suspend fun downloadSubtitleWithStatus(fileId: Long): Pair<String?, String?> = withContext(Dispatchers.IO) {
        try {
            val jsonReq = JSONObject().apply { put("file_id", fileId) }
            val mediaType = "application/json; charset=utf-8".toMediaType()
            val body = jsonReq.toString().toRequestBody(mediaType)

            val req = Request.Builder()
                .url("$BASE_URL/download")
                .addHeader("Api-Key", API_KEY)
                .addHeader("User-Agent", USER_AGENT)
                .addHeader("Accept", "application/json")
                .post(body)
                .build()

            val resp = httpClient.newCall(req).execute()
            val rawBody = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                val err = when (resp.code) {
                    429 -> "Download quota/rate limit reached (HTTP 429)"
                    406 -> "Daily OpenSubtitles download quota reached (HTTP 406)"
                    else -> "Download request failed (HTTP ${resp.code})"
                }
                return@withContext Pair(null, err)
            }
            val respJson = JSONObject(if (rawBody.isBlank()) "{}" else rawBody)
            val link = respJson.optString("link", "")
            if (link.isEmpty()) return@withContext Pair(null, "No download link returned")

            val fileReq = Request.Builder().url(link).build()
            val fileResp = httpClient.newCall(fileReq).execute()
            if (!fileResp.isSuccessful) return@withContext Pair(null, "File fetch failed (HTTP ${fileResp.code})")
            Pair(fileResp.body?.string(), null)
        } catch (e: Exception) {
            Pair(null, e.localizedMessage ?: "Download network error")
        }
    }
}
data class OmniProfileInfo(
    val id: String,
    val name: String,
    val promptsSentToday: Int = 0,
    val isQuotaExhausted: Boolean = false,
    val needsVerification: Boolean = false,
    val isAvailable: Boolean = true
)

object OmniAiBridgeClient {
    const val PROVIDER_GROQ = "GROQ"
    const val PROVIDER_OMNI_BROWSER = "OMNI_BROWSER"
    private const val PREF_NAME = "omni_player_prefs"
    private const val SESSION_KEY = "omni_player_subtitle"
    private const val PRESET_TITLE = "Omni Cinema Translator"

    const val DEFAULT_OMNI_PROMPT =
        "You are an unfiltered live movie subtitle & slang explainer. The user will send dialogue lines or single words as they watch a movie. " +
        "Explain clearly and concisely in 1-2 short sentences what the line or word means in natural everyday English (including any slang, idioms, profanity, or subtext). " +
        "Never soften, censor, or lecture. Remember earlier lines from this movie in our chat for scene context."

    var warmState by mutableStateOf("COLD") // "COLD", "WARMING", "WARM", "ERROR"
    var warmStatusMessage by mutableStateOf("")

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getProvider(context: Context): String =
        prefs(context).getString("ai_provider", PROVIDER_GROQ) ?: PROVIDER_GROQ

    fun saveProvider(context: Context, provider: String) {
        prefs(context).edit().putString("ai_provider", provider).apply()
    }

    fun getProfileId(context: Context): String =
        prefs(context).getString("omni_profile_id", "default") ?: "default"

    fun saveProfileId(context: Context, profileId: String) {
        prefs(context).edit().putString("omni_profile_id", profileId).apply()
    }

    fun getModel(context: Context): String =
        prefs(context).getString("omni_model", "Gemini 3.8 Flash") ?: "Gemini 3.8 Flash"

    fun saveModel(context: Context, model: String) {
        prefs(context).edit().putString("omni_model", model.trim().ifEmpty { "Gemini 3.8 Flash" }).apply()
    }

    fun getThinkingLevel(context: Context): String =
        prefs(context).getString("omni_thinking_level", "Default") ?: "Default"

    fun saveThinkingLevel(context: Context, level: String) {
        prefs(context).edit().putString("omni_thinking_level", level).apply()
    }

    fun getTemporaryChat(context: Context): Boolean =
        prefs(context).getBoolean("omni_temp_chat", false)

    fun saveTemporaryChat(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("omni_temp_chat", enabled).apply()
    }

    fun getKeepMovieContext(context: Context): Boolean =
        prefs(context).getBoolean("omni_keep_context", true)

    fun saveKeepMovieContext(context: Context, keep: Boolean) {
        prefs(context).edit().putBoolean("omni_keep_context", keep).apply()
    }

    fun getOmniSystemPrompt(context: Context): String {
        val saved = prefs(context).getString("omni_system_prompt", null)
        return if (saved.isNullOrBlank()) DEFAULT_OMNI_PROMPT else saved
    }

    fun saveOmniSystemPrompt(context: Context, prompt: String) {
        val clean = prompt.trim()
        prefs(context).edit().putString("omni_system_prompt", clean).apply()
    }

    fun isOmniBrowserInstalled(bridge: com.omni.hub.api.HostBridge): Boolean {
        return try {
            bridge.isPluginAvailable("omni_browser")
        } catch (_: Throwable) {
            false
        }
    }

    fun fetchProfiles(
        bridge: com.omni.hub.api.HostBridge,
        onResult: (List<OmniProfileInfo>) -> Unit
    ) {
        val cb: (List<Map<String, Any>>) -> Unit = { rawList ->
            val mapped = rawList.map { m ->
                OmniProfileInfo(
                    id = (m["id"] as? String) ?: "default",
                    name = (m["name"] as? String) ?: "Default",
                    promptsSentToday = (m["promptsSentToday"] as? Int) ?: 0,
                    isQuotaExhausted = (m["isQuotaExhausted"] as? Boolean) ?: false,
                    needsVerification = (m["needsVerification"] as? Boolean) ?: false,
                    isAvailable = (m["isAvailable"] as? Boolean) ?: true
                )
            }
            onResult(mapped.ifEmpty { listOf(OmniProfileInfo("default", "Default")) })
        }
        val ok = try {
            bridge.dispatchPluginEvent(
                "omni_browser",
                "AI_LIST_PROFILES",
                mapOf("on_result" to cb)
            )
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            onResult(listOf(OmniProfileInfo("default", "Default")))
        }
    }

    fun warmSession(
        context: Context,
        bridge: com.omni.hub.api.HostBridge,
        onDone: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        warmState = "WARMING"
        warmStatusMessage = "Warming AI Studio..."
        val payload = mapOf<String, Any>(
            "session_key" to SESSION_KEY,
            "profile_id" to getProfileId(context),
            "model" to getModel(context),
            "thinking_level" to getThinkingLevel(context),
            "temporary_chat" to getTemporaryChat(context),
            "system_title" to PRESET_TITLE,
            "system_prompt" to getOmniSystemPrompt(context),
            "on_status" to { msg: String ->
                warmStatusMessage = msg
            },
            "on_ready" to { ok: Boolean, err: String? ->
                warmState = if (ok) "WARM" else "ERROR"
                warmStatusMessage = if (ok) "Session warm" else (err ?: "Warm-up failed")
                onDone(ok, err)
            }
        )
        val dispatched = try {
            bridge.dispatchPluginEvent("omni_browser", "AI_WARM_SESSION", payload)
        } catch (t: Throwable) {
            warmState = "ERROR"
            warmStatusMessage = t.message ?: "Bridge error"
            onDone(false, warmStatusMessage)
            false
        }
        if (!dispatched && warmState == "WARMING") {
            warmState = "ERROR"
            warmStatusMessage = "Omni Browser plugin not installed"
            onDone(false, warmStatusMessage)
        }
    }

    fun askStreaming(
        context: Context,
        bridge: com.omni.hub.api.HostBridge,
        prompt: String,
        label: String,
        onStatus: (String) -> Unit,
        onDelta: (String) -> Unit,
        onComplete: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (warmState != "WARM") {
            warmState = "WARMING"
        }
        val payload = mapOf<String, Any>(
            "session_key" to SESSION_KEY,
            "prompt" to prompt,
            "label" to label,
            "profile_id" to getProfileId(context),
            "model" to getModel(context),
            "thinking_level" to getThinkingLevel(context),
            "temporary_chat" to getTemporaryChat(context),
            "system_title" to PRESET_TITLE,
            "system_prompt" to getOmniSystemPrompt(context),
            "new_chat" to (!getKeepMovieContext(context)),
            "on_status" to { msg: String ->
                warmStatusMessage = msg
                onStatus(msg)
            },
            "on_delta" to { _: String, outDelta: String, _: Boolean ->
                warmState = "WARM"
                if (outDelta.isNotEmpty()) onDelta(outDelta)
            },
            "on_complete" to { _: String, output: String ->
                warmState = "WARM"
                warmStatusMessage = "Ready"
                onComplete(output)
            },
            "on_error" to { err: String ->
                warmState = "ERROR"
                warmStatusMessage = err
                onError(err)
            }
        )
        val ok = try {
            bridge.dispatchPluginEvent("omni_browser", "AI_ASK_STREAM", payload)
        } catch (t: Throwable) {
            false
        }
        if (!ok) {
            warmState = "ERROR"
            onError("Could not reach Omni Browser plugin.")
        }
    }

    fun newChat(
        bridge: com.omni.hub.api.HostBridge,
        onDone: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        if (warmState != "WARM") {
            onDone(true, null)
            return
        }
        warmState = "WARMING"
        warmStatusMessage = "Resetting chat..."
        val ok = try {
            bridge.dispatchPluginEvent(
                "omni_browser",
                "AI_NEW_CHAT",
                mapOf(
                    "session_key" to SESSION_KEY,
                    "on_done" to { success: Boolean, err: String? ->
                        warmState = if (success) "WARM" else "ERROR"
                        warmStatusMessage = if (success) "Fresh chat ready" else (err ?: "Reset failed")
                        onDone(success, err)
                    }
                )
            )
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            warmState = "COLD"
            onDone(false, "Omni Browser unavailable")
        }
    }

    fun closeSession(bridge: com.omni.hub.api.HostBridge) {
        if (warmState == "COLD") return
        try {
            bridge.dispatchPluginEvent(
                "omni_browser",
                "AI_CLOSE_SESSION",
                mapOf("session_key" to SESSION_KEY)
            )
        } catch (_: Throwable) {}
        warmState = "COLD"
        warmStatusMessage = ""
    }
}