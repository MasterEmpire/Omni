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

    suspend fun convertUriToSong(
        context: Context,
        uri: Uri,
        displayName: String,
        mode: ConversionMode,
        workDir: File,
        onStatus: (String) -> Unit
    ): ConversionResult = withContext(Dispatchers.Default) {
        onStatus("Decoding audio stream...")
        val mono44k = decodeToMono44k(context, uri)
        if (mono44k.isEmpty()) {
            throw IllegalArgumentException("Could not decode any audio frames from this file.")
        }

        val durationSec = mono44k.size.toDouble() / TARGET_SR
        onStatus("Saving reference WAV for A/B compare...")
        val originalWav = File(workDir, "original_reference.wav")
        writeMonoWav(mono44k, originalWav)

        onStatus("Detecting BPM & rhythmic transients...")
        val bpm = estimateBpm(mono44k)
        val onsets = detectOnsets(mono44k)

        if (mode == ConversionMode.HYBRID_LOSSLESS) {
            onStatus("Slicing ${onsets.size} zero-crossing audio segments...")
            val slices = LinkedHashMap<String, ShortArray>()
            val events = mutableListOf<StudioNoteEvent>()

            val boundaries = mutableListOf(0)
            onsets.forEach { samplePos ->
                if (samplePos - boundaries.last() >= (TARGET_SR * 0.14).toInt()) {
                    boundaries.add(snapZeroCrossing(mono44k, samplePos))
                }
            }
            if (mono44k.size - boundaries.last() > 1000) {
                boundaries.add(mono44k.size)
            } else {
                boundaries[boundaries.lastIndex] = mono44k.size
            }

            for (i in 0 until boundaries.size - 1) {
                val a = boundaries[i]
                val b = boundaries[i + 1]
                if (b <= a) continue
                val id = "slice_$i"
                slices[id] = mono44k.copyOfRange(a, b)
                events += StudioNoteEvent(
                    startSec = a.toDouble() / TARGET_SR,
                    durSec = (b - a).toDouble() / TARGET_SR,
                    midi = 60,
                    velocity = 112,
                    sliceId = id
                )
            }

            val song = StudioSong(
                title = "${displayName.substringBeforeLast('.')} [Hybrid Code]",
                bpm = bpm,
                swing = 0f,
                durationSec = durationSec,
                reverbMix = 0.04f,
                delayMix = 0.0f,
                tracks = listOf(
                    StudioTrack(
                        id = "audio_slices",
                        name = "Original Sliced Stem (${slices.size} hits)",
                        role = "audio_slice",
                        gmProgram = 0,
                        channel = 0,
                        volume = 1.0f,
                        events = events
                    )
                )
            )
            return@withContext ConversionResult(
                song = song,
                slices = slices,
                originalWavFile = originalWav,
                durationSec = durationSec,
                summary = "Hybrid Mode: ${slices.size} exact audio slices mapped at $bpm BPM. 100% timbre preserved & AI-rearrangeable."
            )
        }

        // PURE_NOTE_CODE Mode: Drums + YIN Bass + FFT Chords & Melody
        onStatus("Extracting drums, bassline & polyphonic chords...")
        val drumEvents = extractDrumEvents(mono44k, onsets)
        val bassEvents = extractBassEvents(mono44k)
        val (chordEvents, melodyEvents) = extractChordsAndMelody(mono44k)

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

    private fun decodeToMono44k(context: Context, uri: Uri): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val chunks = mutableListOf<ShortArray>()
        var totalDecodedSamples = 0
        var srcSampleRate = TARGET_SR
        var srcChannels = 1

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
            srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var isInputDone = false
            var isOutputDone = false
            val maxSrcSamples = MAX_SECONDS * srcSampleRate * srcChannels

            while (!isOutputDone && totalDecodedSamples < maxSrcSamples) {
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

                        val monoChunk = if (srcChannels <= 1) raw else ShortArray(raw.size / srcChannels) { idx ->
                            var sum = 0
                            for (ch in 0 until srcChannels) sum += raw[idx * srcChannels + ch]
                            (sum / srcChannels).toShort()
                        }
                        chunks += monoChunk
                        totalDecodedSamples += raw.size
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

        val totalMono = chunks.sumOf { it.size }
        val merged = ShortArray(totalMono)
        var pos = 0
        chunks.forEach { ch ->
            System.arraycopy(ch, 0, merged, pos, ch.size)
            pos += ch.size
        }

        if (srcSampleRate == TARGET_SR || merged.isEmpty()) return merged

        val outLen = ((merged.size.toDouble() / srcSampleRate) * TARGET_SR).toInt()
        val ratio = merged.size.toDouble() / outLen
        return ShortArray(outLen) { i ->
            val srcPos = i * ratio
            val i0 = srcPos.toInt().coerceIn(0, merged.size - 1)
            val i1 = (i0 + 1).coerceAtMost(merged.size - 1)
            val f = srcPos - i0
            (merged[i0] + (merged[i1] - merged[i0]) * f).roundToInt().toShort()
        }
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
        if (nFrames < 32) return 90
        val env = DoubleArray(nFrames) { f ->
            var sum = 0.0
            val off = f * hop
            val end = minOf(off + hop, pcm.size)
            for (i in off until end) sum += abs(pcm[i] / 32768.0)
            sum / hop
        }

        val fps = TARGET_SR.toDouble() / hop
        var bestBpm = 90
        var bestScore = -1.0
        for (bpm in 65..155) {
            val lag = ((60.0 / bpm) * fps).roundToInt()
            if (lag <= 0 || lag >= nFrames / 2) continue
            var score = 0.0
            for (i in 0 until nFrames - lag) {
                score += env[i] * env[i + lag]
            }
            if (score > bestScore) {
                bestScore = score
                bestBpm = bpm
            }
        }
        return bestBpm
    }

    private fun extractDrumEvents(pcm: ShortArray, onsets: List<Int>): List<StudioNoteEvent> {
        val events = mutableListOf<StudioNoteEvent>()
        for (pos in onsets) {
            val end = minOf(pos + 2048, pcm.size)
            if (end - pos < 256) continue
            var lowE = 0.0
            var highE = 0.0
            var lp = 0.0
            var prev = 0.0
            for (i in pos until end) {
                val x = pcm[i] / 32768.0
                lp += 0.04 * (x - lp) // ~280Hz lowband
                val hp = x - prev
                prev = x
                lowE += lp * lp
                highE += hp * hp
            }
            val t = pos.toDouble() / TARGET_SR
            val vel = ((sqrt((lowE + highE) / (end - pos)) * 420.0)).roundToInt().coerceIn(55, 118)
            when {
                lowE > highE * 1.4 -> events += StudioNoteEvent(t, 0.22, 36, vel) // Kick
                highE > lowE * 2.2 -> events += StudioNoteEvent(t, 0.08, 42, (vel * 0.85).toInt()) // Closed Hat
                else -> events += StudioNoteEvent(t, 0.16, 38, vel) // Snare
            }
        }
        return events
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

        val rawNotes = mutableListOf<Triple<Double, Int, Int>>() // time, midi, vel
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
        val hop = 4096 // ~93ms resolution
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

    private fun writeMonoWav(pcm: ShortArray, outFile: File) {
        outFile.parentFile?.mkdirs()
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(TARGET_SR)
            putInt(TARGET_SR * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
        val bytes = ByteArray(dataSize)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
        FileOutputStream(outFile).use {
            it.write(header)
            it.write(bytes)
        }
    }
}