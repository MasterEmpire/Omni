package com.omni.plugin.studio.model

import org.json.JSONArray
import org.json.JSONObject

data class SynthPatch(
    val waveform: String = "warm", // "warm", "sine", "saw", "pluck", "bell", "fm_rhodes", "organ"
    val brightnessHz: Float = 3200f,
    val attackSec: Float = 0.04f,
    val decaySec: Float = 0.45f,
    val sustain: Float = 0.72f,
    val releaseSec: Float = 0.38f,
    val airMix: Float = 0.0f,
    val airFreqHz: Float = 1750f,
    val chorusCents: Float = 6.0f,
    val vibratoHz: Float = 4.8f,
    val vibratoDepth: Float = 0.0035f,
    val glideSec: Float = 0.09f,
    val octaveBlend: Float = 0.0f
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("waveform", waveform)
        put("brightnessHz", brightnessHz.toDouble())
        put("attackSec", attackSec.toDouble())
        put("decaySec", decaySec.toDouble())
        put("sustain", sustain.toDouble())
        put("releaseSec", releaseSec.toDouble())
        put("airMix", airMix.toDouble())
        put("airFreqHz", airFreqHz.toDouble())
        put("chorusCents", chorusCents.toDouble())
        put("vibratoHz", vibratoHz.toDouble())
        put("vibratoDepth", vibratoDepth.toDouble())
        put("glideSec", glideSec.toDouble())
        put("octaveBlend", octaveBlend.toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject?): SynthPatch? {
            if (obj == null) return null
            return SynthPatch(
                waveform = obj.optString("waveform", "warm"),
                brightnessHz = obj.optDouble("brightnessHz", 3200.0).toFloat().coerceIn(120f, 16000f),
                attackSec = obj.optDouble("attackSec", 0.04).toFloat().coerceIn(0.002f, 4.0f),
                decaySec = obj.optDouble("decaySec", 0.45).toFloat().coerceIn(0.02f, 6.0f),
                sustain = obj.optDouble("sustain", 0.72).toFloat().coerceIn(0.01f, 1.0f),
                releaseSec = obj.optDouble("releaseSec", 0.38).toFloat().coerceIn(0.03f, 5.0f),
                airMix = obj.optDouble("airMix", 0.0).toFloat().coerceIn(0f, 0.75f),
                airFreqHz = obj.optDouble("airFreqHz", 1750.0).toFloat().coerceIn(350f, 7000f),
                chorusCents = obj.optDouble("chorusCents", 6.0).toFloat().coerceIn(0f, 30f),
                vibratoHz = obj.optDouble("vibratoHz", 4.8).toFloat().coerceIn(0.5f, 12f),
                vibratoDepth = obj.optDouble("vibratoDepth", 0.0035).toFloat().coerceIn(0f, 0.03f),
                glideSec = obj.optDouble("glideSec", 0.09).toFloat().coerceIn(0.005f, 0.6f),
                octaveBlend = obj.optDouble("octaveBlend", 0.0).toFloat().coerceIn(0f, 0.6f)
            )
        }
    }
}

data class StudioNoteEvent(
    val startSec: Double,
    val durSec: Double,
    val midi: Int,
    val velocity: Int = 96,
    val glideFromMidi: Int? = null,
    val sliceId: String? = null,
    val rate: Float = 1.0f,
    val bar: String? = null,
    val desc: String? = null
)

data class StudioTrack(
    val id: String,
    val name: String,
    val role: String, // "chords", "melody", "bass", "drums", "pad", "synth", "sampler", "audio_slice"
    val gmProgram: Int = 0, // 0=Grand Piano, 4=Rhodes, 33=Finger Bass, 73=Flute, 89=Warm Pad
    val channel: Int = 0,   // 9 = General MIDI Percussion
    val volume: Float = 0.85f,
    val pan: Float = 0f,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val synth: SynthPatch? = null,
    val samplerId: String? = null,
    val events: List<StudioNoteEvent> = emptyList()
)

data class StudioSong(
    val title: String,
    val bpm: Int = 80,
    val swing: Float = 0.0f,
    val durationSec: Double = 15.0,
    val reverbMix: Float = 0.28f,
    val delayMix: Float = 0.22f,
    val soundfontName: String = "TimGM6mb.sf2",
    val tracks: List<StudioTrack> = emptyList()
) {
    fun toJsonString(pretty: Boolean = true): String {
        val root = JSONObject().apply {
            put("title", title)
            put("bpm", bpm)
            put("swing", swing.toDouble())
            put("durationSec", (durationSec * 1000.0).toLong() / 1000.0)
            put("reverbMix", reverbMix.toDouble())
            put("delayMix", delayMix.toDouble())
            put("soundfontName", soundfontName)
            put("tracks", JSONArray().apply {
                tracks.forEach { tr ->
                    put(JSONObject().apply {
                        put("id", tr.id)
                        put("name", tr.name)
                        put("role", tr.role)
                        put("gmProgram", tr.gmProgram)
                        put("channel", tr.channel)
                        put("volume", tr.volume.toDouble())
                        put("pan", tr.pan.toDouble())
                        put("muted", tr.muted)
                        put("solo", tr.solo)
                        if (tr.synth != null) put("synth", tr.synth.toJson())
                        if (tr.samplerId != null) put("samplerId", tr.samplerId)
                        put("events", JSONArray().apply {
                            tr.events.forEach { ev ->
                                put(JSONObject().apply {
                                    if (ev.bar != null) put("bar", ev.bar)
                                    if (ev.desc != null) put("desc", ev.desc)
                                    put("t", (ev.startSec * 1000.0).toLong() / 1000.0)
                                    put("d", (ev.durSec * 1000.0).toLong() / 1000.0)
                                    put("m", ev.midi)
                                    put("v", ev.velocity)
                                    if (ev.glideFromMidi != null) put("g", ev.glideFromMidi)
                                    if (ev.sliceId != null) put("s", ev.sliceId)
                                    if (ev.rate != 1.0f) put("r", ((ev.rate * 1000f).toInt() / 1000.0))
                                })
                            }
                        })
                    })
                }
            })
        }
        return if (pretty) root.toString(2) else root.toString()
    }

    companion object {
        fun fromJsonString(raw: String): StudioSong {
            val obj = JSONObject(raw)
            val tracksArr = obj.optJSONArray("tracks") ?: JSONArray()
            val tracks = mutableListOf<StudioTrack>()
            for (i in 0 until tracksArr.length()) {
                val t = tracksArr.getJSONObject(i)
                val evArr = t.optJSONArray("events") ?: JSONArray()
                val events = mutableListOf<StudioNoteEvent>()
                for (j in 0 until evArr.length()) {
                    val e = evArr.getJSONObject(j)
                    events.add(
                        StudioNoteEvent(
                            startSec = e.optDouble("t", e.optDouble("startSec", 0.0)),
                            durSec = e.optDouble("d", e.optDouble("durSec", 0.25)).coerceAtLeast(0.03),
                            midi = e.optInt("m", e.optInt("midi", 60)).coerceIn(0, 127),
                            velocity = e.optInt("v", e.optInt("velocity", 96)).coerceIn(1, 127),
                            glideFromMidi = if (e.has("g") && !e.isNull("g")) e.optInt("g") else null,
                            sliceId = if (e.has("s") && !e.isNull("s")) e.optString("s") else null,
                            rate = e.optDouble("r", e.optDouble("rate", 1.0)).toFloat().coerceIn(0.25f, 3.0f),
                            bar = if (e.has("bar") && !e.isNull("bar")) e.optString("bar") else null,
                            desc = if (e.has("desc") && !e.isNull("desc")) e.optString("desc") else null
                        )
                    )
                }
                tracks.add(
                    StudioTrack(
                        id = t.optString("id", "track_$i"),
                        name = t.optString("name", "Track ${i + 1}"),
                        role = t.optString("role", "melody"),
                        gmProgram = t.optInt("gmProgram", 0).coerceIn(0, 127),
                        channel = t.optInt("channel", i.coerceAtMost(15)).coerceIn(0, 15),
                        volume = t.optDouble("volume", 0.85).toFloat().coerceIn(0f, 1.8f),
                        pan = t.optDouble("pan", 0.0).toFloat().coerceIn(-1f, 1f),
                        muted = t.optBoolean("muted", false),
                        solo = t.optBoolean("solo", false),
                        synth = SynthPatch.fromJson(t.optJSONObject("synth")),
                        samplerId = if (t.has("samplerId") && !t.isNull("samplerId")) t.optString("samplerId") else null,
                        events = events
                    )
                )
            }
            return StudioSong(
                title = obj.optString("title", "Untitled Studio Piece"),
                bpm = obj.optInt("bpm", 80).coerceIn(30, 240),
                swing = obj.optDouble("swing", 0.0).toFloat().coerceIn(0f, 0.75f),
                durationSec = obj.optDouble("durationSec", 15.0).coerceIn(1.0, 300.0),
                reverbMix = obj.optDouble("reverbMix", 0.28).toFloat().coerceIn(0f, 1f),
                delayMix = obj.optDouble("delayMix", 0.22).toFloat().coerceIn(0f, 1f),
                soundfontName = obj.optString("soundfontName", "TimGM6mb.sf2"),
                tracks = tracks
            )
        }

        fun velvetBreezePreset(): StudioSong {
            val beat = 0.75
            val bar = 3.0
            val swing = 0.022
            val drumEvents = mutableListOf<StudioNoteEvent>()
            for (b in 0 until 5) {
                val bs = b * bar
                drumEvents += StudioNoteEvent(bs + 0.0, 0.22, 36, 114) // Kick
                drumEvents += StudioNoteEvent(bs + beat * 1.5 + swing, 0.18, 36, 78)
                drumEvents += StudioNoteEvent(bs + beat * 2.5 + swing, 0.22, 36, 108)
                if (b % 2 == 1) drumEvents += StudioNoteEvent(bs + beat * 3.75 + swing, 0.18, 36, 80)

                drumEvents += StudioNoteEvent(bs + beat * 1.0 + 0.01, 0.18, 37, 94) // Rimshot
                drumEvents += StudioNoteEvent(bs + beat * 3.0 + 0.01, 0.18, 38, 100) // Snare

                for (step in 0 until 8) {
                    val isOdd = step % 2 == 1
                    val ht = bs + step * (beat * 0.5) + if (isOdd) swing else 0.0
                    val isOpen = b < 4 && step == 7
                    drumEvents += StudioNoteEvent(ht, if (isOpen) 0.24 else 0.06, if (isOpen) 46 else 42, if (isOdd) 58 else 86)
                }
            }

            fun chord(notes: List<Int>, start: Double, dur: Double): List<StudioNoteEvent> =
                notes.mapIndexed { idx, m -> StudioNoteEvent(start + idx * 0.016, dur, m, 84) }

            val rhodesEvents = mutableListOf<StudioNoteEvent>().apply {
                addAll(chord(listOf(58, 65, 68, 72, 73), 0.0, 2.8))
                addAll(chord(listOf(55, 61, 65, 67, 72), 3.0, 2.8))
                addAll(chord(listOf(56, 63, 67, 70, 72), 6.0, 2.8))
                addAll(chord(listOf(53, 60, 63, 67, 68), 9.0, 1.45))
                addAll(chord(listOf(52, 58, 63, 67, 72), 10.5, 1.4))
                addAll(chord(listOf(58, 65, 68, 72, 73), 12.0, 2.7))
            }

            val bassEvents = listOf(
                StudioNoteEvent(0.0, 1.05, 46, 104), StudioNoteEvent(1.15, 0.65, 46, 86), StudioNoteEvent(1.9, 1.0, 41, 96),
                StudioNoteEvent(3.0, 1.05, 39, 106), StudioNoteEvent(4.15, 0.65, 39, 86), StudioNoteEvent(4.9, 1.0, 44, 96),
                StudioNoteEvent(6.0, 1.05, 44, 106), StudioNoteEvent(7.15, 0.65, 44, 88), StudioNoteEvent(7.9, 1.0, 43, 96),
                StudioNoteEvent(9.0, 1.4, 41, 104), StudioNoteEvent(10.5, 1.4, 36, 102),
                StudioNoteEvent(12.0, 2.5, 46, 100)
            )

            val fluteEvents = listOf(
                StudioNoteEvent(0.35, 0.55, 80, 96, glideFromMidi = 77),
                StudioNoteEvent(1.05, 0.45, 77, 88),
                StudioNoteEvent(1.65, 0.95, 75, 96, glideFromMidi = 77),
                StudioNoteEvent(3.35, 0.55, 79, 96, glideFromMidi = 75),
                StudioNoteEvent(4.05, 0.50, 80, 92),
                StudioNoteEvent(4.70, 0.90, 84, 104, glideFromMidi = 80),
                StudioNoteEvent(6.35, 0.65, 82, 100, glideFromMidi = 84),
                StudioNoteEvent(7.15, 0.55, 80, 94),
                StudioNoteEvent(7.85, 0.95, 79, 94),
                StudioNoteEvent(9.35, 0.50, 77, 90, glideFromMidi = 79),
                StudioNoteEvent(10.0, 0.50, 80, 96),
                StudioNoteEvent(10.65, 1.05, 82, 102, glideFromMidi = 80),
                StudioNoteEvent(12.35, 2.1, 80, 94, glideFromMidi = 82)
            )

            val padEvents = listOf(68, 72, 75, 79).map { m ->
                StudioNoteEvent(6.0, 8.2, m, 64)
            }

            return StudioSong(
                title = "Velvet Breeze (80 BPM)",
                bpm = 80,
                swing = 0.55f,
                durationSec = 15.0,
                reverbMix = 0.28f,
                delayMix = 0.22f,
                tracks = listOf(
                    StudioTrack("drums", "Neo-Soul Drums", "drums", gmProgram = 0, channel = 9, volume = 0.95f, events = drumEvents),
                    StudioTrack("rhodes", "Vintage Rhodes", "chords", gmProgram = 4, channel = 0, volume = 0.85f, pan = -0.1f, events = rhodesEvents),
                    StudioTrack("bass", "Fingered Bass", "bass", gmProgram = 33, channel = 1, volume = 0.92f, events = bassEvents),
                    StudioTrack("flute", "Breathy Flute", "melody", gmProgram = 73, channel = 2, volume = 0.86f, pan = 0.08f, events = fluteEvents),
                    StudioTrack("pad", "Warm Pad Swell", "pad", gmProgram = 89, channel = 3, volume = 0.55f, events = padEvents)
                )
            )
        }

        fun celestialDriftPreset(): StudioSong {
            val harpNotes = listOf(
                60 to 0.25, 67 to 0.85, 70 to 1.45, 74 to 2.05, 75 to 2.65, 70 to 3.4, 67 to 4.1, 74 to 4.8, 72 to 5.4,
                56 to 6.0, 63 to 6.5, 67 to 7.0, 72 to 7.5, 74 to 8.05, 75 to 8.75, 72 to 9.45, 67 to 10.15, 74 to 10.85, 75 to 11.45,
                63 to 12.0, 70 to 12.42, 74 to 12.84, 77 to 13.26, 79 to 13.7, 82 to 14.25, 79 to 14.85, 77 to 15.4,
                63 to 16.0, 68 to 16.42, 72 to 16.84, 75 to 17.26, 79 to 17.68,
                62 to 18.0, 70 to 18.42, 72 to 18.84, 75 to 19.26, 77 to 19.68, 82 to 20.25, 77 to 20.85, 74 to 21.45, 72 to 22.1, 70 to 22.8,
                63 to 23.5, 70 to 24.15, 77 to 24.8, 79 to 25.5, 86 to 26.25, 87 to 27.1
            ).map { (m, t) -> StudioNoteEvent(t, 3.0, m, 90) }

            val padEvents = mutableListOf<StudioNoteEvent>().apply {
                listOf(48, 55, 58, 62, 63).forEach { add(StudioNoteEvent(0.0, 5.8, it, 68)) }
                listOf(44, 51, 55, 60, 62).forEach { add(StudioNoteEvent(5.9, 5.9, it, 70)) }
                listOf(51, 58, 62, 65, 67).forEach { add(StudioNoteEvent(11.9, 5.9, it, 74)) }
                listOf(53, 58, 60, 63, 67).forEach { add(StudioNoteEvent(17.9, 5.4, it, 78)) }
                listOf(51, 58, 62, 65, 67).forEach { add(StudioNoteEvent(23.4, 4.6, it, 62)) }
            }

            val fluteLead = listOf(
                StudioNoteEvent(2.2, 1.9, 79, 88),
                StudioNoteEvent(4.1, 0.95, 77, 84, 79),
                StudioNoteEvent(5.05, 1.0, 75, 86, 77),
                StudioNoteEvent(6.1, 1.9, 74, 92, 75),
                StudioNoteEvent(8.0, 1.7, 75, 96, 74),
                StudioNoteEvent(9.7, 1.15, 79, 98, 75),
                StudioNoteEvent(10.85, 1.25, 82, 102, 79),
                StudioNoteEvent(12.1, 2.35, 82, 104),
                StudioNoteEvent(14.45, 0.85, 80, 96, 82),
                StudioNoteEvent(15.3, 0.9, 79, 96, 80),
                StudioNoteEvent(16.2, 0.95, 77, 98, 79),
                StudioNoteEvent(17.15, 1.0, 79, 100, 77),
                StudioNoteEvent(18.1, 1.75, 84, 106, 79),
                StudioNoteEvent(19.85, 1.35, 82, 100, 84),
                StudioNoteEvent(21.2, 1.15, 79, 92, 82),
                StudioNoteEvent(22.35, 1.25, 77, 88, 79),
                StudioNoteEvent(23.6, 3.0, 75, 80, 77)
            )

            val bassEvents = listOf(
                StudioNoteEvent(0.05, 5.95, 36, 92),
                StudioNoteEvent(6.0, 6.0, 32, 94),
                StudioNoteEvent(12.0, 6.0, 39, 96),
                StudioNoteEvent(18.0, 2.8, 38, 96),
                StudioNoteEvent(20.8, 2.8, 34, 98),
                StudioNoteEvent(23.5, 4.4, 39, 84)
            )

            return StudioSong(
                title = "Celestial Drift (30s E♭)",
                bpm = 60,
                swing = 0f,
                durationSec = 30.0,
                reverbMix = 0.44f,
                delayMix = 0.30f,
                tracks = listOf(
                    StudioTrack("piano", "Felt Harp / Piano", "chords", gmProgram = 46, channel = 0, volume = 0.88f, events = harpNotes),
                    StudioTrack("pad", "Nebula Strings", "pad", gmProgram = 89, channel = 1, volume = 0.72f, events = padEvents),
                    StudioTrack("lead", "Celestial Flute", "melody", gmProgram = 73, channel = 2, volume = 0.88f, events = fluteLead),
                    StudioTrack("bass", "Warm Sub Bass", "bass", gmProgram = 32, channel = 3, volume = 0.84f, events = bassEvents)
                )
            )
        }
        fun silkWhisperPreset(): StudioSong {
            val beat = 0.88235
            val drumEvents = mutableListOf<StudioNoteEvent>()
            for (b in 0 until 8) {
                val bs = b * (beat * 4.0)
                drumEvents += StudioNoteEvent(bs, 0.22, 36, 98)
                drumEvents += StudioNoteEvent(bs + beat, 0.16, 37, 78)
                drumEvents += StudioNoteEvent(bs + beat * 1.5, 0.06, 42, 48)
                drumEvents += StudioNoteEvent(bs + beat * 2.0, 0.22, 36, 90)
                drumEvents += StudioNoteEvent(bs + beat * 2.5, 0.06, 42, 44)
                drumEvents += StudioNoteEvent(bs + beat * 3.0, 0.18, 38, 84)
                drumEvents += StudioNoteEvent(bs + beat * 3.5, 0.08, 42, 56)
            }

            fun chord(notes: List<Int>, start: Double, dur: Double): List<StudioNoteEvent> =
                notes.mapIndexed { idx, m -> StudioNoteEvent(start + idx * 0.018, dur, m, 74) }

            val rhodesEvents = mutableListOf<StudioNoteEvent>().apply {
                for (rep in 0 until 2) {
                    val off = rep * 14.118
                    addAll(chord(listOf(53, 58, 60, 65, 68), off + 0.0, 3.3))
                    addAll(chord(listOf(56, 60, 63, 67, 70), off + 3.529, 3.3))
                    addAll(chord(listOf(53, 60, 63, 68), off + 7.059, 1.65))
                    addAll(chord(listOf(51, 55, 58, 62), off + 8.824, 1.65))
                    addAll(chord(listOf(48, 55, 58, 63), off + 10.588, 1.65))
                    addAll(chord(listOf(53, 56, 58, 65), off + 12.353, 1.65))
                }
            }

            val bassEvents = mutableListOf<StudioNoteEvent>().apply {
                for (rep in 0 until 2) {
                    val off = rep * 14.118
                    add(StudioNoteEvent(off + 0.0, 1.65, 34, 94))
                    add(StudioNoteEvent(off + 1.765, 1.65, 34, 88))
                    add(StudioNoteEvent(off + 3.529, 1.65, 44, 96))
                    add(StudioNoteEvent(off + 5.294, 1.65, 44, 90))
                    add(StudioNoteEvent(off + 7.059, 1.65, 41, 96))
                    add(StudioNoteEvent(off + 8.824, 1.65, 39, 94))
                    add(StudioNoteEvent(off + 10.588, 1.65, 36, 98))
                    add(StudioNoteEvent(off + 12.353, 1.65, 34, 92))
                }
            }

            val whisperPatch = SynthPatch(
                waveform = "warm",
                brightnessHz = 2150f,
                attackSec = 0.095f,
                decaySec = 0.55f,
                sustain = 0.68f,
                releaseSec = 0.52f,
                airMix = 0.24f,
                airFreqHz = 1650f,
                chorusCents = 8.5f,
                vibratoHz = 4.6f,
                vibratoDepth = 0.0038f,
                glideSec = 0.11f,
                octaveBlend = 0.10f
            )

            val whisperLead = listOf(
                StudioNoteEvent(0.441, 0.90, 65, 86),
                StudioNoteEvent(1.380, 1.05, 72, 92, 65),
                StudioNoteEvent(2.500, 0.90, 68, 86, 72),
                StudioNoteEvent(3.750, 0.95, 75, 94, 68),
                StudioNoteEvent(4.853, 1.15, 80, 98, 75),
                StudioNoteEvent(6.176, 0.85, 79, 92, 80),
                StudioNoteEvent(7.279, 0.90, 77, 94),
                StudioNoteEvent(8.235, 0.85, 72, 88, 77),
                StudioNoteEvent(9.118, 0.80, 79, 94, 72),
                StudioNoteEvent(9.926, 0.70, 82, 98, 79),
                StudioNoteEvent(10.809, 0.90, 75, 94, 82),
                StudioNoteEvent(11.765, 0.85, 72, 88),
                StudioNoteEvent(12.647, 0.85, 65, 82, 72),
                StudioNoteEvent(13.529, 0.65, 70, 86, 65),

                StudioNoteEvent(14.559, 0.75, 65, 86),
                StudioNoteEvent(15.441, 1.05, 77, 96, 65),
                StudioNoteEvent(16.544, 0.55, 75, 90),
                StudioNoteEvent(17.132, 0.55, 72, 86),
                StudioNoteEvent(17.868, 0.95, 80, 96, 72),
                StudioNoteEvent(18.971, 1.15, 84, 100, 80),
                StudioNoteEvent(20.147, 0.55, 82, 94),
                StudioNoteEvent(20.735, 0.55, 75, 88, 82),
                StudioNoteEvent(21.397, 0.85, 77, 94),
                StudioNoteEvent(22.279, 0.85, 80, 96, 77),
                StudioNoteEvent(23.162, 0.80, 79, 92),
                StudioNoteEvent(24.044, 0.75, 70, 84, 79),
                StudioNoteEvent(24.926, 0.90, 75, 88, 70),
                StudioNoteEvent(25.950, 1.10, 68, 80, 75),
                StudioNoteEvent(27.100, 1.45, 65, 70, 68)
            )

            return StudioSong(
                title = "Silk Whisper (AI Synth Recipe)",
                bpm = 68,
                swing = 0.45f,
                durationSec = 30.0,
                reverbMix = 0.44f,
                delayMix = 0.28f,
                tracks = listOf(
                    StudioTrack("drums", "Soft Pocket Drums", "drums", gmProgram = 0, channel = 9, volume = 0.82f, events = drumEvents),
                    StudioTrack("rhodes", "Warm Rhodes Chords", "chords", gmProgram = 4, channel = 0, volume = 0.78f, pan = -0.1f, events = rhodesEvents),
                    StudioTrack("bass", "Sub Fingered Bass", "bass", gmProgram = 33, channel = 1, volume = 0.88f, events = bassEvents),
                    StudioTrack("silk_whisper", "AI Silk Whisper Lead", "synth", gmProgram = 73, channel = 2, volume = 0.94f, pan = 0.05f, synth = whisperPatch, events = whisperLead)
                )
            )
        }
    }
}

object GmInstruments {
    val presets = listOf(
        0 to "Acoustic Grand Piano",
        4 to "Electric Piano (Rhodes)",
        11 to "Vibraphone",
        13 to "Xylophone / Bell",
        24 to "Nylon Guitar",
        32 to "Acoustic Bass",
        33 to "Fingered Electric Bass",
        38 to "Synth Bass",
        40 to "Violin",
        46 to "Orchestral Harp",
        48 to "String Ensemble",
        52 to "Choir Aahs",
        73 to "Flute",
        80 to "Square Synth Lead",
        88 to "New Age Pad",
        89 to "Warm Pad"
    )

    fun nameFor(program: Int, channel: Int): String {
        if (channel == 9) return "GM Drum Kit"
        return presets.find { it.first == program }?.second ?: "GM #$program"
    }
}