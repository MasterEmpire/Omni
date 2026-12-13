package com.omni.plugin.studio.dsp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.omni.plugin.studio.model.StudioSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

class StudioAudioEngine {
    companion object {
        const val SAMPLE_RATE = 44100
    }

    @Volatile
    var soundFont: SoundFontBank? = null

    private val sliceBank = java.util.concurrent.ConcurrentHashMap<String, ShortArray>()
    private var playJob: Job? = null

    fun setSliceBank(slices: Map<String, ShortArray>) {
        sliceBank.clear()
        sliceBank.putAll(slices)
    }

    fun getSliceCount(): Int = sliceBank.size

    fun stop() {
        playJob?.cancel()
        playJob = null
    }

    private fun midiToFreq(midi: Double): Double = 440.0 * 2.0.pow((midi - 69.0) / 12.0)

    private fun sliceIndex(id: String?): Int? {
        if (id == null || !id.startsWith("slice_")) return null
        return id.removePrefix("slice_").toIntOrNull()
    }

    /**
     * Renders the entire StudioSong into stereo interleaved 16-bit PCM floats [-1, 1]
     * using SoundFont2 samples (when loaded), extracted hybrid audio slices, and
     * studio FM/wavetable fallbacks + stereo algorithmic plate reverb & delay.
     */
    suspend fun renderToStereoPcm(song: StudioSong): ShortArray = withContext(Dispatchers.Default) {
        val totalFrames = (song.durationSec * SAMPLE_RATE).toInt().coerceIn(SAMPLE_RATE, SAMPLE_RATE * 180)
        val dryL = FloatArray(totalFrames)
        val dryR = FloatArray(totalFrames)
        val wetSendL = FloatArray(totalFrames)
        val wetSendR = FloatArray(totalFrames)

        val sf = soundFont
        val anySolo = song.tracks.any { it.solo }

        for (track in song.tracks) {
            if (track.muted) continue
            if (anySolo && !track.solo) continue

            val isDrum = track.channel == 9 || track.role == "drums"
            val trackGain = track.volume * 0.55f

            for (evIdx in track.events.indices) {
                val ev = track.events[evIdx]
                val startFrame = (ev.startSec * SAMPLE_RATE).toInt().coerceAtLeast(0)
                if (startFrame >= totalFrames) continue

                val velGain = (ev.velocity / 127f) * trackGain
                val pan = track.pan.coerceIn(-1f, 1f)
                val panL = kotlin.math.sqrt(((1f - pan) * 0.5f).toDouble()).toFloat()
                val panR = kotlin.math.sqrt(((1f + pan) * 0.5f).toDouble()).toFloat()

                // 1. Hybrid Stereo Audio Slice (100% unity stereo playback when unedited, rate-scalable for AI edits)
                val slice = ev.sliceId?.let { sliceBank[it] }
                if (slice != null && slice.size >= 2) {
                    val sliceFrames = slice.size / 2
                    val rate = ev.rate.coerceIn(0.25f, 3.0f)
                    val requestedOutFrames = (ev.durSec * SAMPLE_RATE).toInt().coerceAtLeast(1)
                    val maxSrcOutFrames = ((sliceFrames - 1) / rate).toInt().coerceAtLeast(1)
                    val durFrames = minOf(requestedOutFrames, maxSrcOutFrames, totalFrames - startFrame)

                    val curIdx = sliceIndex(ev.sliceId)
                    val prevEv = if (evIdx > 0) track.events[evIdx - 1] else null
                    val prevIdx = sliceIndex(prevEv?.sliceId)
                    val nextEv = if (evIdx + 1 < track.events.size) track.events[evIdx + 1] else null
                    val nextIdx = sliceIndex(nextEv?.sliceId)

                    val isContigPrev = curIdx != null && prevIdx != null && curIdx == prevIdx + 1 &&
                        rate == 1.0f && prevEv!!.rate == 1.0f &&
                        abs((prevEv.startSec + prevEv.durSec) - ev.startSec) < 0.005
                    val isContigNext = curIdx != null && nextIdx != null && nextIdx == curIdx + 1 &&
                        rate == 1.0f && nextEv!!.rate == 1.0f &&
                        abs((ev.startSec + ev.durSec) - nextEv.startSec) < 0.005

                    val fadeInFrames = if (isContigPrev) 0 else minOf(176, durFrames / 4)
                    val fadeOutFrames = if (isContigNext) 0 else minOf(176, durFrames / 4)

                    val unityGain = track.volume * (ev.velocity / 127f)
                    val sGainL = unityGain * min(1f, 1f - pan)
                    val sGainR = unityGain * min(1f, 1f + pan)
                    val revSendAmt = if (song.reverbMix > 0.01f) 0.35f else 0f

                    if (rate == 1.0f) {
                        for (i in 0 until durFrames) {
                            var env = 1f
                            if (fadeInFrames > 0 && i < fadeInFrames) env = i.toFloat() / fadeInFrames
                            else if (fadeOutFrames > 0 && i > durFrames - fadeOutFrames) env = (durFrames - i).toFloat() / fadeOutFrames

                            val sL = (slice[i * 2] / 32768f) * sGainL * env
                            val sR = (slice[i * 2 + 1] / 32768f) * sGainR * env
                            val idx = startFrame + i
                            dryL[idx] += sL
                            dryR[idx] += sR
                            if (revSendAmt > 0f) {
                                wetSendL[idx] += sL * revSendAmt
                                wetSendR[idx] += sR * revSendAmt
                            }
                        }
                    } else {
                        for (i in 0 until durFrames) {
                            var env = 1f
                            if (fadeInFrames > 0 && i < fadeInFrames) env = i.toFloat() / fadeInFrames
                            else if (fadeOutFrames > 0 && i > durFrames - fadeOutFrames) env = (durFrames - i).toFloat() / fadeOutFrames

                            val srcPos = i * rate.toDouble()
                            val f0 = srcPos.toInt().coerceIn(0, sliceFrames - 1)
                            val f1 = (f0 + 1).coerceAtMost(sliceFrames - 1)
                            val frac = (srcPos - f0).toFloat()

                            val l0 = slice[f0 * 2].toFloat()
                            val l1 = slice[f1 * 2].toFloat()
                            val r0 = slice[f0 * 2 + 1].toFloat()
                            val r1 = slice[f1 * 2 + 1].toFloat()

                            val sL = ((l0 + (l1 - l0) * frac) / 32768f) * sGainL * env
                            val sR = ((r0 + (r1 - r0) * frac) / 32768f) * sGainR * env
                            val idx = startFrame + i
                            dryL[idx] += sL
                            dryR[idx] += sR
                            if (revSendAmt > 0f) {
                                wetSendL[idx] += sL * revSendAmt
                                wetSendR[idx] += sR * revSendAmt
                            }
                        }
                    }
                    continue
                }

                // 2. Check Loaded SoundFont2 Bank
                val bank = if (isDrum) 128 else 0
                val region = sf?.findRegion(bank, track.gmProgram, ev.midi, ev.velocity)
                val header = if (region != null && region.sampleIndex in sf.sampleHeaders.indices) {
                    sf.sampleHeaders[region.sampleIndex]
                } else null

                if (sf != null && region != null && header != null && header.end > header.start) {
                    renderSf2Note(
                        sf, region, header, ev.midi, ev.glideFromMidi,
                        startFrame, ev.durSec, velGain,
                        panL, panR, isDrum, dryL, dryR, wetSendL, wetSendR, totalFrames
                    )
                } else {
                    // 3. Built-in Studio Synth Fallback (Rhodes FM, Flute, Bass, Pad, Punchy Drums)
                    renderSynthFallbackNote(
                        track.role, track.gmProgram, isDrum,
                        ev.midi, ev.glideFromMidi, startFrame, ev.durSec, velGain,
                        panL, panR, dryL, dryR, wetSendL, wetSendR, totalFrames
                    )
                }
            }
        }

        // Apply Algorithmic Stereo Plate Reverb + Delay
        val out = ShortArray(totalFrames * 2)
        val revMix = song.reverbMix.coerceIn(0f, 0.9f)
        val delMix = song.delayMix.coerceIn(0f, 0.9f)

        val dTimes = intArrayOf(1063, 1309, 1601, 1913)
        val combBufs = Array(4) { FloatArray(dTimes[it]) }
        val combPos = IntArray(4)
        val combLp = FloatArray(4)

        val echoLen = (SAMPLE_RATE * 0.375).toInt()
        val echoBufL = FloatArray(echoLen)
        val echoBufR = FloatArray((SAMPLE_RATE * 0.562).toInt())
        var ePosL = 0
        var ePosR = 0
        var eLpL = 0f
        var eLpR = 0f

        for (i in 0 until totalFrames) {
            val inWet = (wetSendL[i] + wetSendR[i]) * 0.5f

            var revL = 0f
            var revR = 0f
            for (c in 0 until 4) {
                val pos = combPos[c]
                val delayed = combBufs[c][pos]
                combLp[c] = combLp[c] * 0.35f + delayed * 0.65f
                combBufs[c][pos] = inWet * 0.42f + combLp[c] * 0.78f
                combPos[c] = (pos + 1) % dTimes[c]
                if (c % 2 == 0) revL += delayed else revR += delayed
            }

            val dOutL = echoBufL[ePosL]
            val dOutR = echoBufR[ePosR]
            eLpL = eLpL * 0.4f + dOutL * 0.6f
            eLpR = eLpR * 0.4f + dOutR * 0.6f
            echoBufL[ePosL] = wetSendL[i] * 0.45f + eLpR * 0.34f
            echoBufR[ePosR] = wetSendR[i] * 0.45f + eLpL * 0.32f
            ePosL = (ePosL + 1) % echoBufL.size
            ePosR = (ePosR + 1) % echoBufR.size

            val mixL = dryL[i] + revL * revMix * 0.45f + dOutL * delMix * 0.5f
            val mixR = dryR[i] + revR * revMix * 0.45f + dOutR * delMix * 0.5f

            // Bit-transparent passthrough below 0.98, soft ceiling above 0.98
            val limL = if (abs(mixL) <= 0.98f) mixL else (0.98 * tanh((mixL / 0.98f).toDouble())).toFloat()
            val limR = if (abs(mixR) <= 0.98f) mixR else (0.98 * tanh((mixR / 0.98f).toDouble())).toFloat()

            out[i * 2] = (limL * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (limR * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        out
    }

    private fun renderSf2Note(
        sf: SoundFontBank,
        region: Sf2Region,
        header: Sf2SampleHeader,
        midi: Int,
        glideFrom: Int?,
        startFrame: Int,
        durSec: Double,
        velGain: Float,
        panL: Float,
        panR: Float,
        isDrum: Boolean,
        dryL: FloatArray,
        dryR: FloatArray,
        wetL: FloatArray,
        wetR: FloatArray,
        totalFrames: Int
    ) {
        val rootKey = if (region.rootKeyOverride in 0..127) region.rootKeyOverride else header.originalPitch
        val semitoneShift = if (isDrum) 0.0 else (midi - rootKey) + region.coarseTune + (region.fineTune - header.pitchCorrection) / 100.0
        val baseStep = (header.sampleRate.toDouble() / SAMPLE_RATE) * 2.0.pow(semitoneShift / 12.0)

        val atkFrames = (region.attackSec * SAMPLE_RATE).toInt().coerceAtLeast(32)
        val holdFrames = (durSec * SAMPLE_RATE).toInt().coerceAtLeast(128)
        val relFrames = (region.releaseSec.coerceIn(0.08f, 1.4f) * SAMPLE_RATE).toInt()
        val noteTotal = minOf(holdFrames + relFrames, totalFrames - startFrame)

        val sStart = header.start.coerceIn(0, sf.samples.size - 1)
        val sEnd = header.end.coerceIn(sStart + 1, sf.samples.size)
        val loopStart = header.loopStart.coerceIn(sStart, sEnd - 1)
        val loopEnd = header.loopEnd.coerceIn(loopStart + 1, sEnd)
        val hasLoop = (region.loopMode == 1 || region.loopMode == 3) && (loopEnd - loopStart) > 8

        var pos = sStart.toDouble()
        val glideFrames = (0.09 * SAMPLE_RATE).toInt()
        val wetAmt = if (isDrum) 0.16f else 0.42f

        for (i in 0 until noteTotal) {
            val step = if (glideFrom != null && i < glideFrames && !isDrum) {
                val ratio = i.toDouble() / glideFrames
                val curMidi = glideFrom + (midi - glideFrom) * ratio
                val curShift = (curMidi - rootKey) + region.coarseTune + (region.fineTune - header.pitchCorrection) / 100.0
                (header.sampleRate.toDouble() / SAMPLE_RATE) * 2.0.pow(curShift / 12.0)
            } else baseStep

            if (hasLoop && pos >= loopEnd) {
                pos = loopStart + ((pos - loopStart) % (loopEnd - loopStart))
            } else if (pos >= sEnd - 2) {
                break
            }

            val idx0 = pos.toInt()
            val frac = (pos - idx0).toFloat()
            val s0 = sf.samples[idx0].toFloat()
            val s1 = sf.samples[(idx0 + 1).coerceAtMost(sEnd - 1)].toFloat()
            val sampleVal = (s0 + (s1 - s0) * frac) / 32768f

            val env = when {
                i < atkFrames -> i.toFloat() / atkFrames
                i < holdFrames -> 1f
                else -> (1f - ((i - holdFrames).toFloat() / relFrames)).coerceAtLeast(0f)
            }

            val outSample = sampleVal * env * velGain * 1.3f
            val outIdx = startFrame + i
            dryL[outIdx] += outSample * panL
            dryR[outIdx] += outSample * panR
            wetL[outIdx] += outSample * panL * wetAmt
            wetR[outIdx] += outSample * panR * wetAmt

            pos += step
        }
    }

    private fun renderSynthFallbackNote(
        role: String,
        gmProgram: Int,
        isDrum: Boolean,
        midi: Int,
        glideFrom: Int?,
        startFrame: Int,
        durSec: Double,
        velGain: Float,
        panL: Float,
        panR: Float,
        dryL: FloatArray,
        dryR: FloatArray,
        wetL: FloatArray,
        wetR: FloatArray,
        totalFrames: Int
    ) {
        if (isDrum) {
            renderSynthDrum(midi, startFrame, velGain, dryL, dryR, wetL, wetR, totalFrames)
            return
        }

        val targetFreq = midiToFreq(midi.toDouble())
        val startFreq = if (glideFrom != null) midiToFreq(glideFrom.toDouble()) else targetFreq
        val isBass = role == "bass" || gmProgram in 32..39
        val isPad = role == "pad" || gmProgram in 88..95 || gmProgram in 48..55
        val isFlute = role == "melody" || gmProgram in 72..79

        val atkFrames = when {
            isPad -> (0.85 * SAMPLE_RATE).toInt()
            isFlute -> (0.08 * SAMPLE_RATE).toInt()
            isBass -> (0.015 * SAMPLE_RATE).toInt()
            else -> (0.006 * SAMPLE_RATE).toInt()
        }
        val holdFrames = (durSec * SAMPLE_RATE).toInt()
        val relFrames = if (isPad) (0.9 * SAMPLE_RATE).toInt() else (0.38 * SAMPLE_RATE).toInt()
        val noteTotal = minOf(holdFrames + relFrames, totalFrames - startFrame)
        val glideFrames = (0.08 * SAMPLE_RATE).toInt()

        var phase = 0.0
        var lpState = 0f
        var rng = 1234567 + midi * 997

        for (i in 0 until noteTotal) {
            val t = i.toDouble() / SAMPLE_RATE
            val baseF = if (glideFrom != null && i < glideFrames) {
                startFreq + (targetFreq - startFreq) * (i.toDouble() / glideFrames)
            } else targetFreq

            val vib = if (isFlute && t > 0.2) 1.0 + 0.0045 * sin(2.0 * PI * 5.2 * t) else 1.0
            val f = baseF * vib
            phase += (2.0 * PI * f) / SAMPLE_RATE

            val sig: Float = when {
                isBass -> {
                    val s = sin(phase) * 0.78 + sin(phase * 2.0) * 0.28 + sin(phase * 3.0) * 0.08
                    s.toFloat() * 0.85f
                }
                isFlute -> {
                    rng = (rng * 1664525 + 1013904223)
                    val noise = ((rng ushr 16) / 65536f) * 2f - 1f
                    val core = sin(phase) * 0.72 + sin(phase * 2.0) * 0.24 + sin(phase * 3.0) * 0.10
                    (core.toFloat() + noise * 0.045f) * 0.75f
                }
                isPad -> {
                    val s = sin(phase) * 0.55 + sin(phase * 1.004) * 0.35 + sin(phase * 2.0) * 0.22
                    s.toFloat() * 0.45f
                }
                else -> {
                    // Rhodes / Plucked Harp FM tine + warm body
                    val tineDecay = exp(-t * 14.0)
                    val mod = sin(phase * 4.0) * tineDecay * 1.35
                    val body = sin(phase + mod) * 0.72 + sin(phase * 2.0) * 0.22 * exp(-t * 2.5)
                    val decay = exp(-t * 1.15)
                    (body * decay).toFloat() * 0.85f
                }
            }

            // Gentle tonal lowpass
            val cutoffCoeff = if (isBass) 0.14f else if (isPad) 0.28f else 0.52f
            lpState += cutoffCoeff * (sig - lpState)

            val env = when {
                i < atkFrames -> i.toFloat() / atkFrames
                i < holdFrames -> 1f
                else -> (1f - ((i - holdFrames).toFloat() / relFrames)).coerceAtLeast(0f)
            }

            val outSample = lpState * env * velGain
            val wetAmt = if (isBass) 0.08f else if (isPad) 0.6f else 0.38f
            val idx = startFrame + i
            dryL[idx] += outSample * panL
            dryR[idx] += outSample * panR
            wetL[idx] += outSample * panL * wetAmt
            wetR[idx] += outSample * panR * wetAmt
        }
    }

    private fun renderSynthDrum(
        midi: Int,
        startFrame: Int,
        velGain: Float,
        dryL: FloatArray,
        dryR: FloatArray,
        wetL: FloatArray,
        wetR: FloatArray,
        totalFrames: Int
    ) {
        var rng = 98765 + midi * 31
        when (midi) {
            35, 36 -> { // Kick
                val dur = minOf((0.28 * SAMPLE_RATE).toInt(), totalFrames - startFrame)
                var phase = 0.0
                for (i in 0 until dur) {
                    val t = i.toDouble() / SAMPLE_RATE
                    val f = 45.0 + 115.0 * exp(-t * 42.0)
                    phase += (2.0 * PI * f) / SAMPLE_RATE
                    val s = (sin(phase) * exp(-t * 9.5)).toFloat() * velGain * 1.2f
                    dryL[startFrame + i] += s
                    dryR[startFrame + i] += s
                }
            }
            37, 38, 39, 40 -> { // Snare / Rim
                val dur = minOf((0.18 * SAMPLE_RATE).toInt(), totalFrames - startFrame)
                var phase = 0.0
                var hp = 0f
                var prev = 0f
                for (i in 0 until dur) {
                    val t = i.toDouble() / SAMPLE_RATE
                    phase += (2.0 * PI * (180.0 + 160.0 * exp(-t * 50.0))) / SAMPLE_RATE
                    rng = (rng * 1664525 + 1013904223)
                    val white = ((rng ushr 16) / 65536f) * 2f - 1f
                    hp = 0.72f * (hp + white - prev)
                    prev = white
                    val tone = sin(phase) * exp(-t * 28.0) * 0.55
                    val snap = hp * exp(-t * 18.0) * 0.75
                    val s = (tone + snap).toFloat() * velGain * 0.9f
                    dryL[startFrame + i] += s
                    dryR[startFrame + i] += s
                    wetL[startFrame + i] += s * 0.25f
                    wetR[startFrame + i] += s * 0.25f
                }
            }
            else -> { // Hi-Hat / Percussion
                val isOpen = midi == 46 || midi == 49
                val dur = minOf(((if (isOpen) 0.28 else 0.06) * SAMPLE_RATE).toInt(), totalFrames - startFrame)
                var hp = 0f
                var prev = 0f
                for (i in 0 until dur) {
                    val t = i.toDouble() / SAMPLE_RATE
                    rng = (rng * 1664525 + 1013904223)
                    val white = ((rng ushr 16) / 65536f) * 2f - 1f
                    hp = 0.85f * (hp + white - prev)
                    prev = white
                    val s = (hp * exp(-t * (if (isOpen) 11.0 else 55.0))).toFloat() * velGain * 0.52f
                    dryL[startFrame + i] += s * 0.65f
                    dryR[startFrame + i] += s * 0.78f
                    wetL[startFrame + i] += s * 0.18f
                    wetR[startFrame + i] += s * 0.18f
                }
            }
        }
    }

    fun play(
        scope: CoroutineScope,
        song: StudioSong,
        loop: Boolean,
        onPositionSec: (Double) -> Unit,
        onCompleted: () -> Unit
    ) {
        stop()
        playJob = scope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            try {
                val pcm = renderToStereoPcm(song)
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(8192)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                track.play()
                val chunkShorts = 2048

                do {
                    var offset = 0
                    while (offset < pcm.size && isActive) {
                        val count = minOf(chunkShorts, pcm.size - offset)
                        val written = track.write(pcm, offset, count)
                        if (written <= 0) break
                        offset += written
                        val sec = (offset / 2).toDouble() / SAMPLE_RATE
                        withContext(Dispatchers.Main) { onPositionSec(sec) }
                    }
                } while (loop && isActive)

                if (isActive) {
                    withContext(Dispatchers.Main) { onCompleted() }
                }
            } catch (_: CancellationException) {
                // Stopped normally
            } finally {
                try {
                    track?.pause()
                    track?.flush()
                    track?.release()
                } catch (_: Exception) {}
            }
        }
    }

    suspend fun exportWavFile(song: StudioSong, outFile: File): File = withContext(Dispatchers.IO) {
        val pcm = renderToStereoPcm(song)
        outFile.parentFile?.mkdirs()
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(2)
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 4)
            putShort(4)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBytes = ByteArray(dataSize)
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)

        FileOutputStream(outFile).use { fos ->
            fos.write(header)
            fos.write(pcmBytes)
        }
        outFile
    }
}