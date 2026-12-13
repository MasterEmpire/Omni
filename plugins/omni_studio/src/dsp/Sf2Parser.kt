package com.omni.plugin.studio.dsp

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

data class Sf2SampleHeader(
    val name: String,
    val start: Int,
    val end: Int,
    val loopStart: Int,
    val loopEnd: Int,
    val sampleRate: Int,
    val originalPitch: Int,
    val pitchCorrection: Int
)

data class Sf2Region(
    val keyLow: Int,
    val keyHigh: Int,
    val velLow: Int,
    val velHigh: Int,
    val sampleIndex: Int,
    val rootKeyOverride: Int,
    val coarseTune: Int,
    val fineTune: Int,
    val loopMode: Int,
    val pan: Float,
    val attackSec: Float,
    val decaySec: Float,
    val sustainLevel: Float,
    val releaseSec: Float
)

data class Sf2Preset(
    val name: String,
    val bank: Int,
    val program: Int,
    val regions: List<Sf2Region>
)

class SoundFontBank(
    val fileName: String,
    val samples: ShortArray,
    val sampleHeaders: List<Sf2SampleHeader>,
    val presets: List<Sf2Preset>
) {
    private val presetLookup = presets.associateBy { (it.bank shl 8) or it.program }

    fun findRegion(bank: Int, program: Int, midiKey: Int, velocity: Int): Sf2Region? {
        val preset = presetLookup[(bank shl 8) or program]
            ?: presets.find { it.bank == bank && it.program == 0 }
            ?: presets.find { it.bank == 0 && it.program == program }
            ?: presets.firstOrNull()
            ?: return null

        return preset.regions.firstOrNull {
            midiKey in it.keyLow..it.keyHigh && velocity in it.velLow..it.velHigh
        } ?: preset.regions.firstOrNull { midiKey in it.keyLow..it.keyHigh }
            ?: preset.regions.firstOrNull()
    }
}

object Sf2Parser {
    private data class Phdr(val name: String, val preset: Int, val bank: Int, val bagIdx: Int)
    private data class Bag(val genIdx: Int, val modIdx: Int)
    private data class Gen(val oper: Int, val rawAmount: Int)
    private data class Inst(val name: String, val bagIdx: Int)

    private fun readAscii(buf: ByteBuffer, len: Int): String {
        val bytes = ByteArray(len)
        buf.get(bytes)
        val zero = bytes.indexOf(0)
        val end = if (zero >= 0) zero else len
        return String(bytes, 0, end, Charsets.US_ASCII).trim()
    }

    private fun readTag(buf: ByteBuffer): String {
        val b = ByteArray(4)
        buf.get(b)
        return String(b, Charsets.US_ASCII)
    }

    private fun timecentsToSec(tc: Int): Float {
        if (tc <= -12000) return 0.002f
        return 2.0.pow(tc / 1200.0).toFloat().coerceIn(0.002f, 12.0f)
    }

    fun parse(file: File): SoundFontBank {
        val bytes = file.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        if (readTag(buf) != "RIFF") throw IllegalArgumentException("Not a valid RIFF file")
        buf.int // riff size
        if (readTag(buf) != "sfbk") throw IllegalArgumentException("Not a valid SoundFont2 (sfbk) file")

        var samples = ShortArray(0)
        val phdrs = mutableListOf<Phdr>()
        val pbags = mutableListOf<Bag>()
        val pgens = mutableListOf<Gen>()
        val insts = mutableListOf<Inst>()
        val ibags = mutableListOf<Bag>()
        val igens = mutableListOf<Gen>()
        val shdrs = mutableListOf<Sf2SampleHeader>()

        fun parseChunkRange(endLimit: Int) {
            while (buf.position() + 8 <= endLimit) {
                val id = readTag(buf)
                val size = buf.int.toLong() and 0xFFFFFFFFL
                val payloadStart = buf.position()
                val nextPos = (payloadStart + size + (size and 1L)).toInt().coerceAtMost(endLimit)

                if (id == "LIST") {
                    val listType = readTag(buf)
                    if (listType == "sdta" || listType == "pdta") {
                        parseChunkRange(nextPos)
                    }
                } else {
                    when (id) {
                        "smpl" -> {
                            val count = (size / 2L).toInt()
                            val arr = ShortArray(count)
                            buf.asShortBuffer().get(arr)
                            samples = arr
                        }
                        "phdr" -> {
                            val count = (size / 38L).toInt()
                            for (i in 0 until count) {
                                val name = readAscii(buf, 20)
                                val preset = buf.short.toInt() and 0xFFFF
                                val bank = buf.short.toInt() and 0xFFFF
                                val bagNdx = buf.short.toInt() and 0xFFFF
                                buf.position(buf.position() + 12)
                                phdrs += Phdr(name, preset, bank, bagNdx)
                            }
                        }
                        "pbag" -> {
                            val count = (size / 4L).toInt()
                            for (i in 0 until count) {
                                pbags += Bag(buf.short.toInt() and 0xFFFF, buf.short.toInt() and 0xFFFF)
                            }
                        }
                        "pgen" -> {
                            val count = (size / 4L).toInt()
                            for (i in 0 until count) {
                                pgens += Gen(buf.short.toInt() and 0xFFFF, buf.short.toInt() and 0xFFFF)
                            }
                        }
                        "inst" -> {
                            val count = (size / 22L).toInt()
                            for (i in 0 until count) {
                                insts += Inst(readAscii(buf, 20), buf.short.toInt() and 0xFFFF)
                            }
                        }
                        "ibag" -> {
                            val count = (size / 4L).toInt()
                            for (i in 0 until count) {
                                ibags += Bag(buf.short.toInt() and 0xFFFF, buf.short.toInt() and 0xFFFF)
                            }
                        }
                        "igen" -> {
                            val count = (size / 4L).toInt()
                            for (i in 0 until count) {
                                igens += Gen(buf.short.toInt() and 0xFFFF, buf.short.toInt() and 0xFFFF)
                            }
                        }
                        "shdr" -> {
                            val count = (size / 46L).toInt()
                            for (i in 0 until count) {
                                val name = readAscii(buf, 20)
                                val start = buf.int
                                val end = buf.int
                                val loopStart = buf.int
                                val loopEnd = buf.int
                                val sr = buf.int
                                val pitch = buf.get().toInt() and 0xFF
                                val corr = buf.get().toInt()
                                buf.short // link
                                buf.short // type
                                shdrs += Sf2SampleHeader(name, start, end, loopStart, loopEnd, sr, pitch, corr)
                            }
                        }
                    }
                }
                buf.position(nextPos)
            }
        }

        parseChunkRange(bytes.size)

        // Build instrument regions
        val instRegionsMap = HashMap<Int, List<Sf2Region>>()
        for (iIdx in 0 until (insts.size - 1)) {
            val bagStart = insts[iIdx].bagIdx
            val bagEnd = insts[iIdx + 1].bagIdx.coerceAtMost(ibags.size - 1)
            if (bagStart >= bagEnd) continue

            var globalGens: List<Gen> = emptyList()
            val regions = mutableListOf<Sf2Region>()

            for (b in bagStart until bagEnd) {
                val gStart = ibags[b].genIdx
                val gEnd = ibags[b + 1].genIdx.coerceAtMost(igens.size)
                val bagGens = if (gStart < gEnd) igens.subList(gStart, gEnd) else emptyList()
                val sampleGen = bagGens.lastOrNull { it.oper == 53 }

                if (b == bagStart && sampleGen == null) {
                    globalGens = bagGens
                    continue
                }
                if (sampleGen == null) continue

                val merged = HashMap<Int, Int>()
                globalGens.forEach { merged[it.oper] = it.rawAmount }
                bagGens.forEach { merged[it.oper] = it.rawAmount }

                val keyRange = merged[43] ?: 0x7F00
                val velRange = merged[44] ?: 0x7F00
                val susCb = (merged[37] ?: 0).coerceIn(0, 1000)

                regions += Sf2Region(
                    keyLow = keyRange and 0xFF,
                    keyHigh = (keyRange shr 8) and 0xFF,
                    velLow = velRange and 0xFF,
                    velHigh = (velRange shr 8) and 0xFF,
                    sampleIndex = sampleGen.rawAmount,
                    rootKeyOverride = merged[58] ?: -1,
                    coarseTune = (merged[51]?.toShort()?.toInt() ?: 0),
                    fineTune = (merged[52]?.toShort()?.toInt() ?: 0),
                    loopMode = (merged[54] ?: 0) and 0x3,
                    pan = ((merged[17]?.toShort()?.toInt() ?: 0) / 500f).coerceIn(-1f, 1f),
                    attackSec = timecentsToSec(merged[34]?.toShort()?.toInt() ?: -12000),
                    decaySec = timecentsToSec(merged[36]?.toShort()?.toInt() ?: -12000),
                    sustainLevel = (1f - (susCb / 1000f)).coerceIn(0.05f, 1f),
                    releaseSec = timecentsToSec(merged[38]?.toShort()?.toInt() ?: -3600).coerceAtLeast(0.05f)
                )
            }
            instRegionsMap[iIdx] = regions
        }

        // Build presets
        val presets = mutableListOf<Sf2Preset>()
        for (pIdx in 0 until (phdrs.size - 1)) {
            val ph = phdrs[pIdx]
            val bagStart = ph.bagIdx
            val bagEnd = phdrs[pIdx + 1].bagIdx.coerceAtMost(pbags.size - 1)
            if (bagStart >= bagEnd) continue

            var globalGens: List<Gen> = emptyList()
            val outRegions = mutableListOf<Sf2Region>()

            for (b in bagStart until bagEnd) {
                val gStart = pbags[b].genIdx
                val gEnd = pbags[b + 1].genIdx.coerceAtMost(pgens.size)
                val bagGens = if (gStart < gEnd) pgens.subList(gStart, gEnd) else emptyList()
                val instGen = bagGens.lastOrNull { it.oper == 41 }

                if (b == bagStart && instGen == null) {
                    globalGens = bagGens
                    continue
                }
                if (instGen == null) continue

                val merged = HashMap<Int, Int>()
                globalGens.forEach { merged[it.oper] = it.rawAmount }
                bagGens.forEach { merged[it.oper] = it.rawAmount }

                val pKeyRange = merged[43] ?: 0x7F00
                val pVelRange = merged[44] ?: 0x7F00
                val pKeyLo = pKeyRange and 0xFF
                val pKeyHi = (pKeyRange shr 8) and 0xFF
                val pVelLo = pVelRange and 0xFF
                val pVelHi = (pVelRange shr 8) and 0xFF
                val coarseOffset = merged[51]?.toShort()?.toInt() ?: 0
                val fineOffset = merged[52]?.toShort()?.toInt() ?: 0

                val baseRegions = instRegionsMap[instGen.rawAmount] ?: continue
                for (r in baseRegions) {
                    val kLo = maxOf(r.keyLow, pKeyLo)
                    val kHi = minOf(r.keyHigh, pKeyHi)
                    val vLo = maxOf(r.velLow, pVelLo)
                    val vHi = minOf(r.velHigh, pVelHi)
                    if (kLo <= kHi && vLo <= vHi) {
                        outRegions += r.copy(
                            keyLow = kLo,
                            keyHigh = kHi,
                            velLow = vLo,
                            velHigh = vHi,
                            coarseTune = r.coarseTune + coarseOffset,
                            fineTune = r.fineTune + fineOffset
                        )
                    }
                }
            }

            if (outRegions.isNotEmpty()) {
                presets += Sf2Preset(ph.name, ph.bank, ph.preset, outRegions)
            }
        }

        return SoundFontBank(file.name, samples, shdrs, presets)
    }
}