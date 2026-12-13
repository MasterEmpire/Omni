package com.omni.plugin.studio.dsp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.omni.plugin.studio.model.StudioNoteEvent
import com.omni.plugin.studio.model.StudioSong
import com.omni.plugin.studio.model.StudioTrack
import com.omni.plugin.studio.model.SynthPatch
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

data class SampledInstrument(
    val id: String,
    val name: String,
    val rootMidi: Int,
    val stereoPcm: ShortArray
)

class StudioAudioEngine {
    companion object {
        const val SAMPLE_RATE = 44100
    }

    @Volatile
    var soundFont: SoundFontBank? = null

    private val sliceBank = java.util.concurrent.ConcurrentHashMap<String, ShortArray>()
    private val instrumentBank = java.util.concurrent.ConcurrentHashMap<String, SampledInstrument>()
    private var playJob: Job? = null

    fun setSliceBank(slices: Map<String, ShortArray>) {
        sliceBank.clear()
        sliceBank.putAll(slices)
    }

    fun setInstrumentBank(instruments: Map<String, SampledInstrument>) {
        instrumentBank.clear()
        instrumentBank.putAll(instruments)
    }

    fun putInstrument(inst: SampledInstrument) {
        instrumentBank[inst.id] = inst
    }

    fun getInstrumentList(): List<SampledInstrument> = instrumentBank.values.sortedBy { it.name }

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

                // 2. Custom Sampled Instrument (User-captured sound playable across all notes)
                val sampledInst = if (track.role == "sampler" || track.samplerId != null) {
                    track.samplerId?.let { instrumentBank[it] }
                } else null
                if (sampledInst != null && sampledInst.stereoPcm.size >= 4) {
                    renderSampledInstrumentNote(
                        sampledInst, ev.midi, ev.glideFromMidi, startFrame, ev.durSec, velGain,
                        panL, panR, dryL, dryR, wetSendL, wetSendR, totalFrames
                    )
                    continue
                }

                // 3. AI-Tunable Parametric Synth Patch (Custom sound recipes defined in JSON)
                if (track.role == "synth" || track.synth != null) {
                    val patch = track.synth ?: SynthPatch()
                    renderCustomSynthNote(
                        patch, ev.midi, ev.glideFromMidi, startFrame, ev.durSec, velGain,
                        panL, panR, dryL, dryR, wetSendL, wetSendR, totalFrames
                    )
                    continue
                }

                // 4. Loaded SoundFont2 Bank (with proper filter, attenuation, offsets, and ADSR)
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
                    // 5. Built-in Studio Synth Fallback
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
        val scale = if (isDrum) 0.0 else (region.scaleTuning / 100.0)
        val semitoneShift = (midi - rootKey) * scale + region.coarseTune + (region.fineTune - header.pitchCorrection) / 100.0
        val baseStep = (header.sampleRate.toDouble() / SAMPLE_RATE) * 2.0.pow(semitoneShift / 12.0)

        val atkFrames = (region.attackSec * SAMPLE_RATE).toInt().coerceAtLeast(48)
        val decFrames = (region.decaySec * SAMPLE_RATE).toInt().coerceAtLeast(48)
        val holdFrames = (durSec * SAMPLE_RATE).toInt().coerceAtLeast(128)
        val relFrames = (region.releaseSec.coerceIn(0.06f, 2.2f) * SAMPLE_RATE).toInt()
        val noteTotal = minOf(holdFrames + relFrames, totalFrames - startFrame)

        val sStart = (header.start + region.startOffset).coerceIn(0, sf.samples.size - 1)
        val sEnd = (header.end + region.endOffset).coerceIn(sStart + 1, sf.samples.size)
        val loopStart = (header.loopStart + region.loopStartOffset).coerceIn(sStart, sEnd - 1)
        val loopEnd = (header.loopEnd + region.loopEndOffset).coerceIn(loopStart + 1, sEnd)
        val hasLoop = (region.loopMode == 1 || region.loopMode == 3) && (loopEnd - loopStart) > 16

        // 2-pole lowpass coefficient from SF2 initialFilterFc
        val fc = region.filterCutoffHz.coerceIn(50f, 18000f)
        val applyFilter = fc < 14000f
        val alpha = (1.0 - exp(-2.0 * PI * fc / SAMPLE_RATE)).toFloat().coerceIn(0.005f, 0.99f)
        var lp1 = 0f
        var lp2 = 0f

        var pos = sStart.toDouble()
        val glideFrames = (0.09 * SAMPLE_RATE).toInt()
        val wetAmt = if (isDrum) 0.14f else 0.36f
        val gainScale = velGain * region.attenuationGain * 1.15f
        var envAtRelease = region.sustainLevel

        for (i in 0 until noteTotal) {
            val step = if (glideFrom != null && i < glideFrames && !isDrum) {
                val ratio = i.toDouble() / glideFrames
                val curMidi = glideFrom + (midi - glideFrom) * ratio
                val curShift = (curMidi - rootKey) * scale + region.coarseTune + (region.fineTune - header.pitchCorrection) / 100.0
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
            var sampleVal = (s0 + (s1 - s0) * frac) / 32768f

            if (applyFilter) {
                lp1 += alpha * (sampleVal - lp1)
                lp2 += alpha * (lp1 - lp2)
                sampleVal = lp2
            }

            val env = when {
                i < atkFrames -> i.toFloat() / atkFrames
                i < atkFrames + decFrames && i < holdFrames -> {
                    val dRatio = (i - atkFrames).toFloat() / decFrames
                    (1f - (1f - region.sustainLevel) * dRatio).also { envAtRelease = it }
                }
                i < holdFrames -> region.sustainLevel.also { envAtRelease = it }
                else -> {
                    val rRatio = (i - holdFrames).toFloat() / relFrames
                    (envAtRelease * (1f - rRatio)).coerceAtLeast(0f)
                }
            }

            val outSample = sampleVal * env * gainScale
            val outIdx = startFrame + i
            dryL[outIdx] += outSample * panL
            dryR[outIdx] += outSample * panR
            wetL[outIdx] += outSample * panL * wetAmt
            wetR[outIdx] += outSample * panR * wetAmt

            pos += step
        }
    }

    private fun renderCustomSynthNote(
        patch: SynthPatch,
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
        val targetFreq = midiToFreq(midi.toDouble())
        val startFreq = if (glideFrom != null) midiToFreq(glideFrom.toDouble()) else targetFreq

        val atkFrames = (patch.attackSec * SAMPLE_RATE).toInt().coerceAtLeast(32)
        val decFrames = (patch.decaySec * SAMPLE_RATE).toInt().coerceAtLeast(48)
        val holdFrames = (durSec * SAMPLE_RATE).toInt().coerceAtLeast(128)
        val relFrames = (patch.releaseSec * SAMPLE_RATE).toInt().coerceAtLeast(64)
        val noteTotal = minOf(holdFrames + relFrames, totalFrames - startFrame)
        val glideFrames = (patch.glideSec * SAMPLE_RATE).toInt().coerceAtLeast(1)

        val detuneMul = 2.0.pow(patch.chorusCents / 1200.0)
        val lpAlpha = (1.0 - exp(-2.0 * PI * patch.brightnessHz / SAMPLE_RATE)).toFloat().coerceIn(0.01f, 0.99f)

        // Bandpass coefficients for breathy pink-noise air layer
        val airOmega = (2.0 * PI * patch.airFreqHz / SAMPLE_RATE)
        val airSin = sin(airOmega).toFloat()
        val airCos = kotlin.math.cos(airOmega).toFloat()
        val airAlpha = airSin / (2f * 2.1f)
        val b0 = airAlpha
        val b2 = -airAlpha
        val a0 = 1f + airAlpha
        val a1 = -2f * airCos
        val a2 = 1f - airAlpha
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f

        // Paul Kellet pink noise state
        var pk0 = 0f; var pk1 = 0f; var pk2 = 0f
        var rng = 48271 + midi * 313

        var phaseL = 0.0
        var phaseR = 0.0
        var lpL1 = 0f; var lpL2 = 0f
        var lpR1 = 0f; var lpR2 = 0f
        var envAtRelease = patch.sustain

        fun oscShape(ph: Double, t: Double): Float {
            return when (patch.waveform) {
                "sine" -> sin(ph).toFloat()
                "saw" -> {
                    val p = (ph / (2.0 * PI)) % 1.0
                    ((2.0 * p - 1.0) * 0.55 + sin(ph) * 0.35).toFloat()
                }
                "bell" -> (sin(ph) * 0.65 + sin(ph * 2.0) * 0.25 * exp(-t * 3.0) + sin(ph * 3.0) * 0.14 * exp(-t * 6.0)).toFloat()
                "pluck" -> (sin(ph) * 0.6 + sin(ph * 2.0) * 0.32 * exp(-t * 4.5) + sin(ph * 4.0) * 0.15 * exp(-t * 9.0)).toFloat()
                "fm_rhodes" -> {
                    val mod = sin(ph * 4.0) * exp(-t * 12.0) * 1.25
                    (sin(ph + mod) * 0.72 + sin(ph * 2.0) * 0.20 * exp(-t * 2.2)).toFloat()
                }
                "organ" -> (sin(ph) * 0.55 + sin(ph * 2.0) * 0.30 + sin(ph * 3.0) * 0.16 + sin(ph * 4.0) * 0.08).toFloat()
                else -> (sin(ph) * 0.76 + sin(ph * 2.0) * 0.20 + sin(ph * 3.0) * 0.06).toFloat() // "warm"
            }
        }

        for (i in 0 until noteTotal) {
            val t = i.toDouble() / SAMPLE_RATE
            val baseF = if (glideFrom != null && i < glideFrames) {
                startFreq + (targetFreq - startFreq) * (i.toDouble() / glideFrames)
            } else targetFreq

            val vibRamp = ((t - 0.18) / 0.3).coerceIn(0.0, 1.0)
            val vib = 1.0 + patch.vibratoDepth * vibRamp * sin(2.0 * PI * patch.vibratoHz * t)
            val f = baseF * vib

            phaseL += (2.0 * PI * f / detuneMul) / SAMPLE_RATE
            phaseR += (2.0 * PI * f * detuneMul) / SAMPLE_RATE

            var sigL = oscShape(phaseL, t)
            var sigR = oscShape(phaseR, t)

            if (patch.octaveBlend > 0.01f) {
                val octL = sin(phaseL * 2.0).toFloat() * patch.octaveBlend
                val octR = sin(phaseR * 2.0).toFloat() * patch.octaveBlend
                sigL += octL
                sigR += octR
            }

            lpL1 += lpAlpha * (sigL - lpL1)
            lpL2 += lpAlpha * (lpL1 - lpL2)
            lpR1 += lpAlpha * (sigR - lpR1)
            lpR2 += lpAlpha * (lpR1 - lpR2)

            var outL = lpL2
            var outR = lpR2

            if (patch.airMix > 0.01f) {
                rng = (rng * 1664525 + 1013904223)
                val white = ((rng ushr 16) / 65536f) * 2f - 1f
                pk0 = 0.99765f * pk0 + white * 0.0990460f
                pk1 = 0.96300f * pk1 + white * 0.2965164f
                pk2 = 0.57000f * pk2 + white * 1.0526913f
                val pink = (pk0 + pk1 + pk2 + white * 0.1848f) * 0.15f

                val bp = (b0 * pink + b2 * x2 - a1 * y1 - a2 * y2) / a0
                x2 = x1; x1 = pink; y2 = y1; y1 = bp
                val air = bp * patch.airMix * 1.6f
                outL += air
                outR += air
            }

            val env = when {
                i < atkFrames -> i.toFloat() / atkFrames
                i < atkFrames + decFrames && i < holdFrames -> {
                    val dRatio = (i - atkFrames).toFloat() / decFrames
                    (1f - (1f - patch.sustain) * dRatio).also { envAtRelease = it }
                }
                i < holdFrames -> patch.sustain.also { envAtRelease = it }
                else -> {
                    val rRatio = (i - holdFrames).toFloat() / relFrames
                    (envAtRelease * (1f - rRatio)).coerceAtLeast(0f)
                }
            }

            val finalL = outL * env * velGain * 0.85f
            val finalR = outR * env * velGain * 0.85f
            val idx = startFrame + i
            dryL[idx] += finalL * panL
            dryR[idx] += finalR * panR
            wetL[idx] += finalL * panL * 0.44f
            wetR[idx] += finalR * panR * 0.44f
        }
    }

    private fun renderSampledInstrumentNote(
        inst: SampledInstrument,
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
        val totalSrcFrames = inst.stereoPcm.size / 2
        if (totalSrcFrames < 32) return

        val baseStep = 2.0.pow((midi - inst.rootMidi) / 12.0)
        val atkFrames = (0.045 * SAMPLE_RATE).toInt()
        val holdFrames = (durSec * SAMPLE_RATE).toInt().coerceAtLeast(128)
        val relFrames = (0.35 * SAMPLE_RATE).toInt()
        val noteTotal = minOf(holdFrames + relFrames, totalFrames - startFrame)
        val glideFrames = (0.09 * SAMPLE_RATE).toInt()

        // Smooth inner loop segment (20%..80% of sample) if sustained longer than snippet
        val loopA = (totalSrcFrames * 0.2).toInt()
        val loopB = (totalSrcFrames * 0.8).toInt().coerceAtLeast(loopA + 64)
        val loopLen = loopB - loopA
        val xfadeLen = minOf(880, loopLen / 4)

        var pos = 0.0
        for (i in 0 until noteTotal) {
            val step = if (glideFrom != null && i < glideFrames) {
                val curMidi = glideFrom + (midi - glideFrom) * (i.toDouble() / glideFrames)
                2.0.pow((curMidi - inst.rootMidi) / 12.0)
            } else baseStep

            if (pos >= loopB) {
                pos = loopA + ((pos - loopA) % loopLen)
            }

            val f0 = pos.toInt().coerceIn(0, totalSrcFrames - 1)
            val f1 = (f0 + 1).coerceAtMost(totalSrcFrames - 1)
            val frac = (pos - f0).toFloat()

            var sL = (inst.stereoPcm[f0 * 2] + (inst.stereoPcm[f1 * 2] - inst.stereoPcm[f0 * 2]) * frac) / 32768f
            var sR = (inst.stereoPcm[f0 * 2 + 1] + (inst.stereoPcm[f1 * 2 + 1] - inst.stereoPcm[f0 * 2 + 1]) * frac) / 32768f

            // Equal-power loop seam smoothing
            val distToEnd = loopB - pos
            if (xfadeLen > 0 && distToEnd < xfadeLen && distToEnd >= 0) {
                val w = (distToEnd / xfadeLen).toFloat().coerceIn(0f, 1f)
                val wrapFrame = (loopA + (xfadeLen - distToEnd).toInt()).coerceIn(0, totalSrcFrames - 1)
                val wL = inst.stereoPcm[wrapFrame * 2] / 32768f
                val wR = inst.stereoPcm[wrapFrame * 2 + 1] / 32768f
                sL = sL * w + wL * (1f - w)
                sR = sR * w + wR * (1f - w)
            }

            val env = when {
                i < atkFrames -> i.toFloat() / atkFrames
                i < holdFrames -> 1f
                else -> (1f - ((i - holdFrames).toFloat() / relFrames)).coerceAtLeast(0f)
            }

            val outL = sL * env * velGain * 1.1f
            val outR = sR * env * velGain * 1.1f
            val idx = startFrame + i
            dryL[idx] += outL * panL
            dryR[idx] += outR * panR
            wetL[idx] += outL * panL * 0.36f
            wetR[idx] += outR * panR * 0.36f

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

    fun previewInstrument(scope: CoroutineScope, instrument: SampledInstrument) {
        val song = StudioSong(
            title = "Preview: ${instrument.name}",
            bpm = 90,
            durationSec = 3.2,
            reverbMix = 0.34f,
            delayMix = 0.18f,
            tracks = listOf(
                StudioTrack(
                    id = "preview",
                    name = instrument.name,
                    role = "sampler",
                    samplerId = instrument.id,
                    volume = 1.0f,
                    events = listOf(
                        StudioNoteEvent(0.05, 0.75, instrument.rootMidi, 105),
                        StudioNoteEvent(0.85, 0.75, instrument.rootMidi + 4, 105, glideFromMidi = instrument.rootMidi),
                        StudioNoteEvent(1.65, 1.10, instrument.rootMidi + 7, 108, glideFromMidi = instrument.rootMidi + 4)
                    )
                )
            )
        )
        play(scope, song, false, {}, {})
    }
}