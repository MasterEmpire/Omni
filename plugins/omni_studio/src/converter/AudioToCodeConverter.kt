package com.omni.plugin.studio.converter

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.omni.plugin.studio.dsp.StudioAudioEngine
import com.omni.plugin.studio.model.StudioNoteEvent
import com.omni.plugin.studio.model.StudioSong
import com.omni.plugin.studio.model.StudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class ConversionMode {
    HYBRID_LOSSLESS,
    PURE_NOTE_CODE
}

data class ConversionResult(
    val song: StudioSong,
    val slices: Map<String, ShortArray>,
    val originalWavFile: File,
    val durationSec: Double,
    val summary: String
)

object AudioToCodeConverter {
    private const val TARGET_SR = StudioAudioEngine.SAMPLE_RATE
    private const val MAX_SECONDS = 45

    private val NOTE_NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

    private fun midiToNoteName(midi: Int): String {
        val name = NOTE_NAMES[((midi % 12) + 12) % 12]
        val octave = (midi / 12) - 1
        return "$name$octave"
    }

    suspend fun convertUriToSong(
        context: Context,
        uri: Uri,
        displayName: String,
        mode: ConversionMode,
        workDir: File,
        onStatus: (String) -> Unit
    ): ConversionResult = withContext(Dispatchers.Default) {
        onStatus("Decoding stereo audio stream...")
        val stereo44k = decodeToStereo44k(context, uri)
        val totalFrames = stereo44k.size / 2
        if (totalFrames <= 0) {
            throw IllegalArgumentException("Could not decode any audio frames from this file.")
        }

        val mono44k = ShortArray(totalFrames) { i ->
            ((stereo44k[i * 2].toInt() + stereo44k[i * 2 + 1].toInt()) / 2).toShort()
        }

        val durationSec = totalFrames.toDouble() / TARGET_SR
        onStatus("Saving stereo reference WAV for A/B compare...")
        val originalWav = File(workDir, "original_reference.wav")
        writeStereoWav(stereo44k, originalWav)

        onStatus("Detecting natural BPM & musical bar grid...")
        val bpm = estimateBpm(mono44k)
        val onsets = detectOnsets(mono44k)

        onStatus("Extracting musical rhythm, bass, chords & lead map...")
        val drumEvents = extractDrumEvents(mono44k, onsets)
        val bassEvents = extractBassEvents(mono44k)
        val (chordEvents, melodyEvents) = extractChordsAndMelody(mono44k)

        if (mode == ConversionMode.HYBRID_LOSSLESS) {
            onStatus("Slicing stereo stem along beat grid with AI X-Ray tags...")
            val slices = LinkedHashMap<String, ShortArray>()
            val sliceEvents = mutableListOf<StudioNoteEvent>()

            // Snap cut boundaries near each beat (or half-bar if fast) for clean, AI-readable chunks
            val beatSec = 60.0 / bpm
            val stepSec = if (beatSec < 0.55) beatSec * 2.0 else beatSec
            val stepFrames = (stepSec * TARGET_SR).toInt()
            val searchRadius = (TARGET_SR * 0.09).toInt()

            val boundaries = mutableListOf(0)
            var gridPos = stepFrames
            while (gridPos < totalFrames - (TARGET_SR * 0.25).toInt()) {
                val nearestOnset = onsets.minByOrNull { abs(it - gridPos) }
                val target = if (nearestOnset != null && abs(nearestOnset - gridPos) <= searchRadius) {
                    nearestOnset
                } else {
                    gridPos
                }
                val snapped = snapZeroCrossing(mono44k, target)
                if (snapped - boundaries.last() >= (TARGET_SR * 0.25).toInt()) {
                    boundaries.add(snapped)
                }
                gridPos += stepFrames
            }
            boundaries.add(totalFrames)

            for (i in 0 until boundaries.size - 1) {
                val fStart = boundaries[i]
                val fEnd = boundaries[i + 1]
                if (fEnd <= fStart) continue

                val tStart = fStart.toDouble() / TARGET_SR
                val tEnd = fEnd.toDouble() / TARGET_SR
                val id = "slice_$i"

                slices[id] = stereo44k.copyOfRange(fStart * 2, fEnd * 2)

                // Compute bar.beat label cleanly without "1.5" rollover
                val beatIndex = (tStart / beatSec).roundToInt()
                val barNum = (beatIndex / 4) + 1
                val beatNum = (beatIndex % 4) + 1
                val barLabel = "$barNum.$beatNum"

                val desc = describeWindow(tStart, tEnd, drumEvents, bassEvents, chordEvents, melodyEvents)

                sliceEvents += StudioNoteEvent(
                    startSec = tStart,
                    durSec = tEnd - tStart,
                    midi = 60,
                    velocity = 127,
                    sliceId = id,
                    rate = 1.0f,
                    bar = barLabel,
                    desc = desc
                )
            }

            val song = StudioSong(
                title = "${displayName.substringBeforeLast('.')} [100% Stereo Hybrid]",
                bpm = bpm,
                swing = 0f,
                durationSec = durationSec,
                reverbMix = 0f,
                delayMix = 0f,
                tracks = listOf(
                    StudioTrack(
                        id = "audio_slices",
                        name = "Original Stereo Stem (${slices.size} beat slices)",
                        role = "audio_slice",
                        gmProgram = 0,
                        channel = 0,
                        volume = 1.0f,
                        muted = false,
                        events = sliceEvents
                    ),
                    StudioTrack("ref_drums", "AI Ref: Detected Drums (Muted)", "drums", gmProgram = 0, channel = 9, volume = 0.85f, muted = true, events = drumEvents),
                    StudioTrack("ref_bass", "AI Ref: Detected Bass (Muted)", "bass", gmProgram = 33, channel = 1, volume = 0.90f, muted = true, events = bassEvents),
                    StudioTrack("ref_chords", "AI Ref: Detected Chords (Muted)", "chords", gmProgram = 4, channel = 0, volume = 0.80f, muted = true, events = chordEvents),
                    StudioTrack("ref_melody", "AI Ref: Detected Lead (Muted)", "melody", gmProgram = 73, channel = 2, volume = 0.85f, muted = true, events = melodyEvents)
                )
            )

            return@withContext ConversionResult(
                song = song,
                slices = slices,
                originalWavFile = originalWav,
                durationSec = durationSec,
                summary = "100% Stereo Hybrid ($bpm BPM): ${slices.size} beat-aligned stereo slices + X-Ray chord/drum/lead map for AI."
            )
        }

        val song = StudioSong(
            title = "${displayName.substringBeforeLast('.')} [SF2 Note Code]",
            bpm = bpm,
            swing = 0f,
            durationSec = durationSec,
            reverbMix = 0.28f,
            delayMix = 0.16f,
            tracks = listOf(
                StudioTrack("drums", "Detected Drums", "drums", gmProgram = 0, channel = 9, volume = 0.85f, events = drumEvents),
                StudioTrack("bass", "Extracted Bass", "bass", gmProgram = 33, channel = 1, volume = 0.90f, events = bassEvents),
                StudioTrack("chords", "Extracted Harmony", "chords", gmProgram = 4, channel = 0, volume = 0.82f, events = chordEvents),
                StudioTrack("melody", "Extracted Lead", "melody", gmProgram = 73, channel = 2, volume = 0.88f, events = melodyEvents)
            )
        )

        ConversionResult(
            song = song,
            slices = emptyMap(),
            originalWavFile = originalWav,
            durationSec = durationSec,
            summary = "Pure Note Code ($bpm BPM): ${drumEvents.size} drum hits, ${bassEvents.size} bass notes, ${chordEvents.size} chord notes, ${melodyEvents.size} lead notes."
        )
    }

    private fun describeWindow(
        tStart: Double,
        tEnd: Double,
        drums: List<StudioNoteEvent>,
        bass: List<StudioNoteEvent>,
        chords: List<StudioNoteEvent>,
        melody: List<StudioNoteEvent>
    ): String {
        val parts = mutableListOf<String>()

        val hits = drums.filter { it.startSec >= tStart - 0.03 && it.startSec < tEnd }
            .map {
                when (it.midi) {
                    36 -> "Kick"
                    38 -> "Snare"
                    else -> "Hat"
                }
            }.distinct()
        if (hits.isNotEmpty()) parts += hits.joinToString("+")

        val bassNote = bass.firstOrNull { it.startSec < tEnd && (it.startSec + it.durSec) > tStart }
        if (bassNote != null) parts += "Bass ${midiToNoteName(bassNote.midi)}"

        val chordNotes = chords.filter { it.startSec < tEnd && (it.startSec + it.durSec) > tStart }
            .map { NOTE_NAMES[((it.midi % 12) + 12) % 12] }
            .distinct()
            .take(3)
        if (chordNotes.isNotEmpty()) parts += "Chord(${chordNotes.joinToString("-")})"

        val leadNotes = melody.filter { it.startSec < tEnd && (it.startSec + it.durSec) > tStart }
            .map { midiToNoteName(it.midi) }
            .distinct()
            .take(3)
        if (leadNotes.isNotEmpty()) parts += "Lead ${leadNotes.joinToString("->")}"

        return if (parts.isEmpty()) "Sustained groove" else parts.joinToString(" | ")
    }

    private fun decodeToStereo44k(context: Context, uri: Uri): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val chunks = mutableListOf<ShortArray>()
        var totalDecodedFrames = 0
        var srcSampleRate = TARGET_SR
        var srcChannels = 2

        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                throw IllegalArgumentException("No audio track found in selected file.")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            srcSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_SR
            srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var isInputDone = false
            var isOutputDone = false
            val maxSrcFrames = MAX_SECONDS * srcSampleRate

            while (!isOutputDone && totalDecodedFrames < maxSrcFrames) {
                if (!isInputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isInputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val raw = ShortArray(shortBuf.remaining())
                        shortBuf.get(raw)

                        val chCount = srcChannels.coerceAtLeast(1)
                        val framesInChunk = raw.size / chCount
                        val stereoChunk = ShortArray(framesInChunk * 2)
                        if (chCount == 1) {
                            for (i in 0 until framesInChunk) {
                                stereoChunk[i * 2] = raw[i]
                                stereoChunk[i * 2 + 1] = raw[i]
                            }
                        } else {
                            for (i in 0 until framesInChunk) {
                                stereoChunk[i * 2] = raw[i * chCount]
                                stereoChunk[i * 2 + 1] = raw[i * chCount + 1]
                            }
                        }
                        chunks += stereoChunk
                        totalDecodedFrames += framesInChunk
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isOutputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcSampleRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) srcChannels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }

        val totalShorts = chunks.sumOf { it.size }
        val merged = ShortArray(totalShorts)
        var pos = 0
        chunks.forEach { ch ->
            System.arraycopy(ch, 0, merged, pos, ch.size)
            pos += ch.size
        }

        if (srcSampleRate == TARGET_SR || merged.isEmpty()) return merged

        val srcFrames = merged.size / 2
        val outFrames = ((srcFrames.toDouble() / srcSampleRate) * TARGET_SR).toInt()
        val ratio = srcFrames.toDouble() / outFrames
        val resampled = ShortArray(outFrames * 2)
        for (i in 0 until outFrames) {
            val srcPos = i * ratio
            val f0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
            val f1 = (f0 + 1).coerceAtMost(srcFrames - 1)
            val frac = srcPos - f0
            resampled[i * 2] = (merged[f0 * 2] + (merged[f1 * 2] - merged[f0 * 2]) * frac).roundToInt().toShort()
            resampled[i * 2 + 1] = (merged[f0 * 2 + 1] + (merged[f1 * 2 + 1] - merged[f0 * 2 + 1]) * frac).roundToInt().toShort()
        }
        return resampled
    }

    private fun snapZeroCrossing(pcm: ShortArray, target: Int): Int {
        val start = (target - 220).coerceAtLeast(1)
        val end = (target + 220).coerceAtMost(pcm.size - 1)
        for (i in start until end) {
            if ((pcm[i - 1] <= 0 && pcm[i] >= 0) || (pcm[i - 1] >= 0 && pcm[i] <= 0)) {
                return i
            }
        }
        return target.coerceIn(0, pcm.size - 1)
    }

    private fun detectOnsets(pcm: ShortArray): List<Int> {
        val hop = 512
        val win = 1024
        val nFrames = (pcm.size - win) / hop
        if (nFrames <= 4) return emptyList()

        val energy = DoubleArray(nFrames)
        for (f in 0 until nFrames) {
            var e = 0.0
            val off = f * hop
            for (i in 0 until win) {
                val x = pcm[off + i] / 32768.0
                e += x * x
            }
            energy[f] = sqrt(e / win)
        }

        val flux = DoubleArray(nFrames)
        var meanFlux = 0.0
        for (f in 1 until nFrames) {
            val d = (energy[f] - energy[f - 1]).coerceAtLeast(0.0)
            flux[f] = d
            meanFlux += d
        }
        meanFlux /= nFrames.coerceAtLeast(1)
        val thresh = (meanFlux * 2.1).coerceAtLeast(0.015)

        val onsets = mutableListOf<Int>()
        var lastOnsetFrame = -8
        for (f in 2 until nFrames - 1) {
            if (flux[f] > thresh && flux[f] >= flux[f - 1] && flux[f] >= flux[f + 1] && f - lastOnsetFrame >= 7) {
                onsets += f * hop
                lastOnsetFrame = f
            }
        }
        return onsets
    }

    private fun estimateBpm(pcm: ShortArray): Int {
        val hop = 512
        val nFrames = pcm.size / hop
        if (nFrames < 32) return 85
        val env = DoubleArray(nFrames) { f ->
            var sum = 0.0
            val off = f * hop
            val end = minOf(off + hop, pcm.size)
            for (i in off until end) sum += abs(pcm[i] / 32768.0)
            sum / hop
        }

        val fps = TARGET_SR.toDouble() / hop
        fun scoreFor(bpm: Int): Double {
            val lag = ((60.0 / bpm) * fps).roundToInt()
            if (lag <= 0 || lag >= nFrames / 2) return 0.0
            var sum = 0.0
            val count = nFrames - lag
            for (i in 0 until count) sum += env[i] * env[i + lag]
            return sum / count
        }

        var bestBpm = 85
        var bestScore = -1.0
        for (bpm in 62..136) {
            val s = scoreFor(bpm)
            if (s > bestScore) {
                bestScore = s
                bestBpm = bpm
            }
        }
        // Avoid double-time lock (e.g. 156 -> 78 BPM)
        if (bestBpm > 122) {
            val half = (bestBpm / 2.0).roundToInt()
            if (half in 60..118 && scoreFor(half) >= bestScore * 0.82) {
                bestBpm = half
            }
        }
        return bestBpm
    }

    private fun extractDrumEvents(pcm: ShortArray, onsets: List<Int>): List<StudioNoteEvent> {
        val events = mutableListOf<StudioNoteEvent>()
        var lastKickT = -1.0
        var lastSnareT = -1.0
        for (pos in onsets) {
            val end = minOf(pos + 2048, pcm.size)
            if (end - pos < 256) continue
            var subE = 0.0
            var midE = 0.0
            var highE = 0.0
            var lpSub = 0.0
            var lpMid = 0.0
            var prev = 0.0
            for (i in pos until end) {
                val x = pcm[i] / 32768.0
                lpSub += 0.017 * (x - lpSub) // ~120 Hz sub-bass
                lpMid += 0.16 * (x - lpMid)  // ~1.1 kHz mid
                val hp = x - prev
                prev = x
                subE += lpSub * lpSub
                midE += (lpMid - lpSub) * (lpMid - lpSub)
                highE += hp * hp
            }
            val t = pos.toDouble() / TARGET_SR
            val vel = ((sqrt((subE + midE + highE) / (end - pos)) * 420.0)).roundToInt().coerceIn(50, 118)
            when {
                subE > midE * 1.35 && subE > highE * 1.8 && (t - lastKickT) >= 0.22 -> {
                    events += StudioNoteEvent(t, 0.22, 36, vel)
                    lastKickT = t
                }
                highE > subE * 1.9 -> events += StudioNoteEvent(t, 0.08, 42, (vel * 0.8).toInt())
                (t - lastSnareT) >= 0.22 -> {
                    events += StudioNoteEvent(t, 0.16, 38, vel)
                    lastSnareT = t
                }
            }
        }
        return events
    }

    /**
     * Captures any 0.3s-2.5s sound snippet from an uploaded audio file, detects its musical pitch,
     * optionally strips low kick/bass rumble (< 200 Hz), and returns a reusable SampledInstrument.
     */
    suspend fun captureInstrumentSnippet(
        context: Context,
        uri: Uri,
        name: String,
        startSec: Float,
        lengthSec: Float,
        stripLowRumble: Boolean,
        outDir: File
    ): com.omni.plugin.studio.dsp.SampledInstrument = withContext(Dispatchers.Default) {
        val stereo44k = decodeToStereo44k(context, uri)
        val totalFrames = stereo44k.size / 2
        if (totalFrames < 1000) throw IllegalArgumentException("Audio clip too short")

        val sFrame = (startSec * TARGET_SR).toInt().coerceIn(0, (totalFrames - 2048).coerceAtLeast(0))
        val lenFrames = (lengthSec.coerceIn(0.3f, 2.5f) * TARGET_SR).toInt()
        val eFrame = (sFrame + lenFrames).coerceAtMost(totalFrames)
        if (eFrame - sFrame < 1024) throw IllegalArgumentException("Selected slice window too short")

        var snippet = stereo44k.copyOfRange(sFrame * 2, eFrame * 2)
        val snipFrames = snippet.size / 2

        if (stripLowRumble) {
            // 180 Hz stereo highpass to clean out kick/bass rumble
            val alpha = 0.975f
            var prevInL = 0f; var prevOutL = 0f
            var prevInR = 0f; var prevOutR = 0f
            for (i in 0 until snipFrames) {
                val xL = snippet[i * 2].toFloat()
                val yL = alpha * (prevOutL + xL - prevInL)
                prevInL = xL; prevOutL = yL
                snippet[i * 2] = yL.roundToInt().coerceIn(-32768, 32767).toShort()

                val xR = snippet[i * 2 + 1].toFloat()
                val yR = alpha * (prevOutR + xR - prevInR)
                prevInR = xR; prevOutR = yR
                snippet[i * 2 + 1] = yR.roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }

        // Normalize snippet to healthy peak (-2dB)
        var peak = 1
        for (s in snippet) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        val gain = (26000f / peak).coerceAtMost(4.0f)
        if (gain > 1.05f || gain < 0.95f) {
            for (i in snippet.indices) {
                snippet[i] = (snippet[i] * gain).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }

        // Detect root pitch via YIN on mono mix
        val mono = DoubleArray(snipFrames) { i ->
            (snippet[i * 2].toDouble() + snippet[i * 2 + 1].toDouble()) / 65536.0
        }
        val rootMidi = detectDominantMidi(mono)

        val safeId = "inst_" + name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "custom" }
        outDir.mkdirs()
        val wavFile = File(outDir, "$safeId.wav")
        writeStereoWav(snippet, wavFile)
        val metaFile = File(outDir, "$safeId.json")
        metaFile.writeText(
            org.json.JSONObject()
                .put("id", safeId)
                .put("name", name)
                .put("rootMidi", rootMidi)
                .toString()
        )

        com.omni.plugin.studio.dsp.SampledInstrument(safeId, name, rootMidi, snippet)
    }

    fun loadSavedInstruments(dir: File): Map<String, com.omni.plugin.studio.dsp.SampledInstrument> {
        if (!dir.exists()) return emptyMap()
        val map = LinkedHashMap<String, com.omni.plugin.studio.dsp.SampledInstrument>()
        dir.listFiles()?.filter { it.extension == "json" }?.forEach { metaFile ->
            try {
                val obj = org.json.JSONObject(metaFile.readText())
                val id = obj.getString("id")
                val name = obj.getString("name")
                val rootMidi = obj.optInt("rootMidi", 60)
                val wav = File(dir, "$id.wav")
                if (wav.exists() && wav.length() > 44) {
                    val bytes = wav.readBytes()
                    val shortCount = (bytes.size - 44) / 2
                    val pcm = ShortArray(shortCount)
                    ByteBuffer.wrap(bytes, 44, shortCount * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
                    map[id] = com.omni.plugin.studio.dsp.SampledInstrument(id, name, rootMidi, pcm)
                }
            } catch (_: Exception) {}
        }
        return map
    }

    private fun detectDominantMidi(mono: DoubleArray): Int {
        val win = minOf(4096, mono.size)
        if (win < 1024) return 60
        val start = (mono.size - win) / 2
        val minLag = TARGET_SR / 1100
        val maxLag = minOf(TARGET_SR / 65, win / 2 - 1)
        var bestLag = -1
        var bestCmnd = 1.0
        var runSum = 0.0
        for (tau in 1..maxLag) {
            var diff = 0.0
            for (j in 0 until win / 2) {
                val d = mono[start + j] - mono[start + j + tau]
                diff += d * d
            }
            runSum += diff
            val cmnd = if (runSum > 1e-9) diff * tau / runSum else 1.0
            if (tau >= minLag && cmnd < bestCmnd) {
                bestCmnd = cmnd
                bestLag = tau
            }
        }
        if (bestLag <= 0 || bestCmnd > 0.35) return 60
        val freq = TARGET_SR.toDouble() / bestLag
        return (69.0 + 12.0 * (ln(freq / 440.0) / ln(2.0))).roundToInt().coerceIn(36, 84)
    }

    private fun extractBassEvents(pcm: ShortArray): List<StudioNoteEvent> {
        val frameSamples = 2048
        val hop = 2048
        val lp = DoubleArray(pcm.size)
        var state = 0.0
        for (i in pcm.indices) {
            state += 0.032 * ((pcm[i] / 32768.0) - state)
            lp[i] = state
        }

        val rawNotes = mutableListOf<Triple<Double, Int, Int>>()
        val minLag = TARGET_SR / 220
        val maxLag = TARGET_SR / 42

        var pos = 0
        while (pos + frameSamples < lp.size) {
            var rms = 0.0
            for (i in 0 until frameSamples) rms += lp[pos + i] * lp[pos + i]
            rms = sqrt(rms / frameSamples)

            if (rms > 0.028) {
                var bestLag = -1
                var bestCmnd = 1.0
                var runningSum = 0.0
                for (tau in 1..maxLag) {
                    var diff = 0.0
                    for (j in 0 until 1024) {
                        val d = lp[pos + j] - lp[pos + j + tau]
                        diff += d * d
                    }
                    runningSum += diff
                    val cmnd = if (runningSum > 1e-9) diff * tau / runningSum else 1.0
                    if (tau >= minLag && cmnd < bestCmnd) {
                        bestCmnd = cmnd
                        bestLag = tau
                    }
                }
                if (bestLag > 0 && bestCmnd < 0.28) {
                    val freq = TARGET_SR.toDouble() / bestLag
                    val midi = (69.0 + 12.0 * (ln(freq / 440.0) / ln(2.0))).roundToInt().coerceIn(28, 56)
                    val vel = (rms * 380).roundToInt().coerceIn(60, 115)
                    rawNotes += Triple(pos.toDouble() / TARGET_SR, midi, vel)
                }
            }
            pos += hop
        }

        return mergeConsecutiveNotes(rawNotes, hop.toDouble() / TARGET_SR)
    }

    private fun extractChordsAndMelody(pcm: ShortArray): Pair<List<StudioNoteEvent>, List<StudioNoteEvent>> {
        val n = 2048
        val hop = 4096
        val hann = DoubleArray(n) { 0.5 * (1.0 - cos(2.0 * PI * it / n)) }
        val real = DoubleArray(n)
        val imag = DoubleArray(n)

        val chordEvents = mutableListOf<StudioNoteEvent>()
        val rawLead = mutableListOf<Triple<Double, Int, Int>>()

        var lastChordSig = ""
        var chordStart = 0.0
        var lastChordNotes = emptyList<Int>()

        var pos = 0
        while (pos + n < pcm.size) {
            for (i in 0 until n) {
                real[i] = (pcm[pos + i] / 32768.0) * hann[i]
                imag[i] = 0.0
            }
            fftRadix2(real, imag)

            val chroma = DoubleArray(12)
            var peakBin = -1
            var peakMag = 0.0

            val minBin = (240.0 * n / TARGET_SR).toInt()
            val maxBin = (2400.0 * n / TARGET_SR).toInt().coerceAtMost(n / 2 - 1)

            for (bin in minBin..maxBin) {
                val mag = sqrt(real[bin] * real[bin] + imag[bin] * imag[bin])
                val freq = bin.toDouble() * TARGET_SR / n
                val midi = (69.0 + 12.0 * (ln(freq / 440.0) / ln(2.0))).roundToInt()
                chroma[((midi % 12) + 12) % 12] += mag
                if (freq >= 320.0 && mag > peakMag) {
                    peakMag = mag
                    peakBin = bin
                }
            }

            val t = pos.toDouble() / TARGET_SR
            if (peakBin > 0 && peakMag > 14.0) {
                val leadFreq = peakBin.toDouble() * TARGET_SR / n
                val leadMidi = (69.0 + 12.0 * (ln(leadFreq / 440.0) / ln(2.0))).roundToInt().coerceIn(58, 92)
                val vel = (peakMag * 1.4).roundToInt().coerceIn(60, 110)
                rawLead += Triple(t, leadMidi, vel)
            }

            val topClasses = (0 until 12).sortedByDescending { chroma[it] }.take(3).sorted()
            val totalChroma = chroma.sum()
            if (totalChroma > 40.0) {
                val sig = topClasses.joinToString(",")
                if (sig != lastChordSig) {
                    if (lastChordNotes.isNotEmpty() && t - chordStart >= 0.25) {
                        lastChordNotes.forEach { m ->
                            chordEvents += StudioNoteEvent(chordStart, (t - chordStart).coerceAtLeast(0.25), m, 76)
                        }
                    }
                    lastChordSig = sig
                    chordStart = t
                    lastChordNotes = topClasses.map { pc -> 48 + pc }
                }
            }
            pos += hop
        }

        val endT = pcm.size.toDouble() / TARGET_SR
        if (lastChordNotes.isNotEmpty() && endT - chordStart >= 0.2) {
            lastChordNotes.forEach { m ->
                chordEvents += StudioNoteEvent(chordStart, endT - chordStart, m, 74)
            }
        }

        return Pair(chordEvents, mergeConsecutiveNotes(rawLead, hop.toDouble() / TARGET_SR))
    }

    private fun mergeConsecutiveNotes(raw: List<Triple<Double, Int, Int>>, stepSec: Double): List<StudioNoteEvent> {
        if (raw.isEmpty()) return emptyList()
        val out = mutableListOf<StudioNoteEvent>()
        var curStart = raw[0].first
        var curMidi = raw[0].second
        var curVel = raw[0].third
        var curEnd = curStart + stepSec

        for (i in 1 until raw.size) {
            val (t, m, v) = raw[i]
            if (m == curMidi && t - curEnd <= stepSec * 1.3) {
                curEnd = t + stepSec
                curVel = maxOf(curVel, v)
            } else {
                out += StudioNoteEvent(curStart, (curEnd - curStart).coerceAtLeast(0.12), curMidi, curVel)
                curStart = t
                curMidi = m
                curVel = v
                curEnd = t + stepSec
            }
        }
        out += StudioNoteEvent(curStart, (curEnd - curStart).coerceAtLeast(0.12), curMidi, curVel)
        return out
    }

    private fun fftRadix2(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenR = cos(ang)
            val wLenI = sin(ang)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until len / 2) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + len / 2] * wR - imag[i + k + len / 2] * wI
                    val vI = real[i + k + len / 2] * wI + imag[i + k + len / 2] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + len / 2] = uR - vR
                    imag[i + k + len / 2] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun writeStereoWav(stereoPcm: ShortArray, outFile: File) {
        outFile.parentFile?.mkdirs()
        val dataSize = stereoPcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(2)
            putInt(TARGET_SR)
            putInt(TARGET_SR * 4)
            putShort(4)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
        val bytes = ByteArray(dataSize)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(stereoPcm)
        FileOutputStream(outFile).use {
            it.write(header)
            it.write(bytes)
        }
    }
}