package com.omni.plugin.player

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume
data class StudyTermEntry(
    val phrase: String,
    val category: String = "Idiom",
    val meaning: String,
    val nuance: String = ""
)

data class StudyMoment(
    val id: String = UUID.randomUUID().toString(),
    val startMs: Long,
    val endMs: Long,
    val clipStartMs: Long,
    val clipEndMs: Long,
    val subtitleText: String,
    val targetPhrase: String,
    val meaning: String,
    val sceneNuance: String = "",
    val category: String = "Idiom",
    val mastered: Boolean = false,
    val starred: Boolean = false,
    val terms: List<StudyTermEntry> = emptyList()
) {
    val effectiveTerms: List<StudyTermEntry>
        get() = if (terms.isNotEmpty()) {
            terms
        } else {
            listOf(
                StudyTermEntry(
                    phrase = targetPhrase,
                    category = category,
                    meaning = meaning,
                    nuance = sceneNuance
                )
            )
        }

    fun resolveClipStart(deck: StudyReelDeck): Long {
        return if (deck.isExportedBundle) clipStartMs else (startMs - deck.padBeforeMs).coerceAtLeast(0L)
    }

    fun resolveClipEnd(deck: StudyReelDeck): Long {
        return if (deck.isExportedBundle) clipEndMs else (endMs + deck.padAfterMs).coerceAtLeast(startMs + 600L)
    }
}

data class StudyReelDeck(
    val id: String = "reel_${System.currentTimeMillis()}",
    val title: String,
    val sourceVideoId: Long,
    val sourceVideoUri: String,
    val sourceVideoPath: String,
    val isExportedBundle: Boolean = false,
    val exportedFileName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val lastMomentId: String? = null,
    val padBeforeMs: Long = 350L,
    val padAfterMs: Long = 450L,
    val moments: List<StudyMoment> = emptyList()
)

object StudyReelStore {
    private const val DIR_NAME = "study_reels"
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private fun dir(context: Context): File {
        val d = File(context.filesDir, DIR_NAME)
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun saveDeckAsync(context: Context, deck: StudyReelDeck) {
        val appCtx = context.applicationContext ?: context
        ioExecutor.execute {
            saveDeck(appCtx, deck)
        }
    }

    fun saveDeck(context: Context, deck: StudyReelDeck) {
        try {
            val arr = JSONArray()
            deck.moments.forEach { m ->
                val termsArr = JSONArray()
                m.terms.forEach { t ->
                    termsArr.put(JSONObject().apply {
                        put("phrase", t.phrase)
                        put("category", t.category)
                        put("meaning", t.meaning)
                        put("nuance", t.nuance)
                    })
                }
                arr.put(JSONObject().apply {
                    put("id", m.id)
                    put("startMs", m.startMs)
                    put("endMs", m.endMs)
                    put("clipStartMs", m.clipStartMs)
                    put("clipEndMs", m.clipEndMs)
                    put("subtitleText", m.subtitleText)
                    put("targetPhrase", m.targetPhrase)
                    put("meaning", m.meaning)
                    put("sceneNuance", m.sceneNuance)
                    put("category", m.category)
                    put("mastered", m.mastered)
                    put("starred", m.starred)
                    if (m.terms.isNotEmpty()) put("items", termsArr)
                })
            }
            val root = JSONObject().apply {
                put("id", deck.id)
                put("title", deck.title)
                put("sourceVideoId", deck.sourceVideoId)
                put("sourceVideoUri", deck.sourceVideoUri)
                put("sourceVideoPath", deck.sourceVideoPath)
                put("isExportedBundle", deck.isExportedBundle)
                put("exportedFileName", deck.exportedFileName ?: "")
                put("createdAt", deck.createdAt)
                put("lastMomentId", deck.lastMomentId ?: "")
                put("padBeforeMs", deck.padBeforeMs)
                put("padAfterMs", deck.padAfterMs)
                put("moments", arr)
            }
            File(dir(context), "${deck.id}.json").writeText(root.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun getDeckById(context: Context, deckId: String): StudyReelDeck? {
        return try {
            val f = File(dir(context), "${deckId}.json")
            if (f.exists()) parseDeckFile(f) else null
        } catch (_: Exception) {
            null
        }
    }

    fun getAllDecks(context: Context): List<StudyReelDeck> {
        return try {
            val files = dir(context).listFiles { f -> f.isFile && f.extension == "json" } ?: return emptyList()
            files.mapNotNull { parseDeckFile(it) }.sortedByDescending { it.createdAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getDecksForVideo(context: Context, videoId: Long, videoPath: String): List<StudyReelDeck> {
        return getAllDecks(context).filter {
            it.sourceVideoId == videoId || (videoPath.isNotEmpty() && it.sourceVideoPath == videoPath)
        }
    }

    fun deleteDeck(context: Context, deckId: String) {
        try {
            val f = File(dir(context), "${deckId}.json")
            if (f.exists()) f.delete()
        } catch (_: Exception) {}
    }

    private fun parseDeckFile(file: File): StudyReelDeck? {
        return try {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val arr = json.optJSONArray("moments") ?: JSONArray()
            val moments = mutableListOf<StudyMoment>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val termsArr = o.optJSONArray("items")
                val parsedTerms = mutableListOf<StudyTermEntry>()
                if (termsArr != null) {
                    for (j in 0 until termsArr.length()) {
                        val tObj = termsArr.optJSONObject(j) ?: continue
                        val p = tObj.optString("phrase", "").trim()
                        val m = tObj.optString("meaning", "").trim()
                        if (p.isNotEmpty() || m.isNotEmpty()) {
                            parsedTerms.add(
                                StudyTermEntry(
                                    phrase = p.ifEmpty { "Full Line" },
                                    category = tObj.optString("category", "Idiom"),
                                    meaning = m,
                                    nuance = tObj.optString("nuance", "")
                                )
                            )
                        }
                    }
                }
                moments.add(
                    StudyMoment(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        startMs = o.optLong("startMs", 0L),
                        endMs = o.optLong("endMs", 0L),
                        clipStartMs = o.optLong("clipStartMs", 0L),
                        clipEndMs = o.optLong("clipEndMs", 0L),
                        subtitleText = o.optString("subtitleText", ""),
                        targetPhrase = o.optString("targetPhrase", ""),
                        meaning = o.optString("meaning", ""),
                        sceneNuance = o.optString("sceneNuance", ""),
                        category = o.optString("category", "Idiom"),
                        mastered = o.optBoolean("mastered", false),
                        starred = o.optBoolean("starred", false),
                        terms = parsedTerms
                    )
                )
            }
            StudyReelDeck(
                id = json.optString("id", file.nameWithoutExtension),
                title = json.optString("title", "Study Reel"),
                sourceVideoId = json.optLong("sourceVideoId", -1L),
                sourceVideoUri = json.optString("sourceVideoUri", ""),
                sourceVideoPath = json.optString("sourceVideoPath", ""),
                isExportedBundle = json.optBoolean("isExportedBundle", false),
                exportedFileName = json.optString("exportedFileName", "").takeIf { it.isNotEmpty() },
                createdAt = json.optLong("createdAt", file.lastModified()),
                lastMomentId = json.optString("lastMomentId", "").takeIf { it.isNotEmpty() },
                padBeforeMs = json.optLong("padBeforeMs", 350L),
                padAfterMs = json.optLong("padAfterMs", 450L),
                moments = moments
            )
        } catch (_: Exception) {
            null
        }
    }
}
object StudyPromptBuilder {
    const val STUDY_SYSTEM_INSTRUCTION = """You are an elite C1/C2 English coach curating movie clips for an intermediate-advanced (B2/B+) learner.
Your job: scan the timestamped movie transcript and extract ONLY the genuinely valuable lines worth turning into short study clips.

STRICT FILTERING RULES:
1. SKIP all basic everyday conversation, greetings, simple commands, filler, or words a B2 speaker already knows easily.
2. EXTRACT ONLY: sharp idioms, phrasal verbs, authentic street/modern slang, cultural sayings, clever wordplay/sarcasm, and uncommon or vivid vocabulary.
3. MULTI-WORD & FULL-SENTENCE RULE:
   - If a line contains MULTIPLE good words/idioms (e.g. two rare words in one sentence), include ALL of them inside the "items" array!
   - If the ENTIRE sentence is an idiom, sarcasm, or tricky phrasing that needs explaining as a whole, set "phrase" to "FULL SENTENCE" (or the whole expression) and explain the full sentence meaning.
4. For profanity, harsh slang, or adult dialogue: explain the exact real-world meaning bluntly and plainly without euphemisms or lecturing.
5. CRITICAL JSON RULE: Inside string values ("line", "meaning", "nuance"), ALWAYS use single quotes ('...') instead of double quotes ("...") or escape them as \", so the JSON stays strictly valid.

OUTPUT FORMAT:
Return ONLY a valid JSON array (no markdown commentary outside the JSON). Each object MUST have:
- "start": exact start timestamp from the line (e.g. "00:14:22.1" or "14:22.1")
- "end": exact end timestamp from the line
- "line": the exact subtitle text
- "items": array of 1 or more objects for this line, each with:
  - "phrase": specific idiom/word inside "line", OR "FULL SENTENCE" if explaining the whole line
  - "category": one of "Idiom", "Slang", "Phrasal Verb", "Vocab", "Saying", "Full Line"
  - "meaning": blunt, plain English meaning (1-2 short sentences)
  - "nuance": short note on tone/usage in this scene"""
    fun buildFocusedInstruction(focusMode: String): String {
        val extra = when (focusMode) {
            "SLANG_IDIOMS" -> "\nEXTRA FILTER: Focus heavily on idioms, phrasal verbs, and spoken street slang; skip formal textbook vocabulary."
            "RARE_VOCAB" -> "\nEXTRA FILTER: Focus heavily on rare/vivid C1-C2 vocabulary, clever metaphors, and formal/literary phrasing."
            else -> ""
        }
        return STUDY_SYSTEM_INSTRUCTION + extra
    }

    fun compressSrtForAi(cues: List<SubtitleCue>): String {
        val sb = StringBuilder()
        for (cue in cues) {
            val cleaned = cue.text
                .replace(Regex("\\[[^\\]]*\\]"), "")
                .replace(Regex("\\([^)]*\\)"), "")
                .replace("♪", "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.length < 3) continue
            sb.append('[')
                .append(formatCompactTime(cue.startMs))
                .append('-')
                .append(formatCompactTime(cue.endMs))
                .append("] ")
                .append(cleaned)
                .append('\n')
        }
        return sb.toString().trim()
    }

    fun buildCopyPasteBundle(cues: List<SubtitleCue>, movieTitle: String, focusMode: String): String {
        val transcript = compressSrtForAi(cues)
        return buildString {
            append(buildFocusedInstruction(focusMode))
            append("\n\nMOVIE: ").append(movieTitle)
            append("\nTRANSCRIPT:\n")
            append(transcript)
        }
    }

    fun formatCompactTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSec = safe / 1000L
        val tenths = (safe % 1000L) / 100L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d.%d", h, m, s, tenths)
        } else {
            String.format(Locale.US, "%02d:%02d.%d", m, s, tenths)
        }
    }

    fun parseTimestampMs(raw: String): Long? {
        val cleaned = raw.trim().replace(',', '.').replace(Regex("[^0-9:.]"), "")
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split(":")
        return try {
            when (parts.size) {
                3 -> {
                    val h = parts[0].toLong()
                    val m = parts[1].toLong()
                    val s = parts[2].toDouble()
                    (h * 3600_000L + m * 60_000L + (s * 1000.0).toLong())
                }
                2 -> {
                    val m = parts[0].toLong()
                    val s = parts[1].toDouble()
                    (m * 60_000L + (s * 1000.0).toLong())
                }
                1 -> {
                    val valNum = parts[0].toDouble()
                    if (valNum > 30_000.0) valNum.toLong() else (valNum * 1000.0).toLong()
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
    fun parseAiMomentsJson(
        rawInput: String,
        sourceCues: List<SubtitleCue> = emptyList(),
        padBeforeMs: Long = 350L,
        padAfterMs: Long = 450L
    ): Pair<List<StudyMoment>, String?> {
        var text = rawInput.trim()
        if (text.isEmpty()) return Pair(emptyList(), "Paste or generate JSON first.")

        text = text.replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .replace('“', '"')
            .replace('”', '"')
            .trim()

        val arrayCandidate = extractJsonArray(text)
            ?: return Pair(emptyList(), "Could not find a JSON array [...] in the response.")

        val flattened = arrayCandidate.replace(Regex("\\s*\\r?\\n\\s*"), " ")

        // Pass 1: Standard strict JSONArray parse
        try {
            val arr = JSONArray(flattened)
            val strictMoments = mutableListOf<StudyMoment>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                buildFromJsonObject(obj, sourceCues, padBeforeMs, padAfterMs)?.let { strictMoments.add(it) }
            }
            if (strictMoments.isNotEmpty()) {
                return Pair(strictMoments.sortedBy { it.startMs }, null)
            }
        } catch (_: Exception) {
            // Fall through to self-healing parser below
        }

        // Pass 2: Self-healing object-by-object parser
        return parseResilientMoments(flattened, sourceCues, padBeforeMs, padAfterMs)
    }

    private fun buildFromJsonObject(
        obj: JSONObject,
        sourceCues: List<SubtitleCue>,
        padBeforeMs: Long,
        padAfterMs: Long
    ): StudyMoment? {
        val itemsArr = obj.optJSONArray("items") ?: obj.optJSONArray("terms") ?: obj.optJSONArray("highlights")
        val parsedTerms = mutableListOf<StudyTermEntry>()
        if (itemsArr != null) {
            for (j in 0 until itemsArr.length()) {
                val tObj = itemsArr.optJSONObject(j) ?: continue
                val tPhrase = tObj.optString("phrase", tObj.optString("target", tObj.optString("word", ""))).trim()
                val tMeaning = tObj.optString("meaning", tObj.optString("definition", "")).trim()
                val tNuance = tObj.optString("nuance", tObj.optString("context", "")).trim()
                val tCat = tObj.optString("category", tObj.optString("type", "Idiom")).trim().ifEmpty { "Idiom" }
                if (tPhrase.isNotEmpty() || tMeaning.isNotEmpty()) {
                    parsedTerms.add(
                        StudyTermEntry(
                            phrase = tPhrase.ifEmpty { "Full Line" },
                            category = tCat,
                            meaning = tMeaning.ifEmpty { "No definition provided." },
                            nuance = tNuance
                        )
                    )
                }
            }
        }

        return buildStudyMoment(
            startRaw = obj.optString("start", obj.optString("startTime", "")),
            startMsDirect = obj.optLong("startMs", -1L).takeIf { it >= 0L },
            endRaw = obj.optString("end", obj.optString("endTime", "")),
            endMsDirect = obj.optLong("endMs", -1L).takeIf { it >= 0L },
            line = obj.optString("line", obj.optString("subtitle", obj.optString("text", ""))),
            phrase = obj.optString("phrase", obj.optString("target", obj.optString("word", ""))),
            meaning = obj.optString("meaning", obj.optString("definition", "")),
            nuance = obj.optString("nuance", obj.optString("context", "")),
            category = obj.optString("category", obj.optString("type", "Idiom")),
            terms = parsedTerms,
            sourceCues = sourceCues,
            padBeforeMs = padBeforeMs,
            padAfterMs = padAfterMs
        )
    }

    private fun parseResilientMoments(
        flattenedArray: String,
        sourceCues: List<SubtitleCue>,
        padBeforeMs: Long,
        padAfterMs: Long
    ): Pair<List<StudyMoment>, String?> {
        val inner = flattenedArray.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .trim()
        if (inner.isEmpty()) {
            return Pair(emptyList(), "JSON array is empty.")
        }

        // Split top-level moment objects without splitting inside nested "items": [ {..}, {..} ]
        val rawBlocks = splitTopLevelObjects(inner)
        val knownKeys = "start|startTime|startMs|end|endTime|endMs|line|subtitle|text|phrase|target|word|category|type|meaning|definition|nuance|context|items|terms|highlights"
        val moments = mutableListOf<StudyMoment>()

        for (block in rawBlocks) {
            val strictParsed = try {
                buildFromJsonObject(JSONObject(block), sourceCues, padBeforeMs, padAfterMs)
            } catch (_: Exception) {
                null
            }
            if (strictParsed != null) {
                moments.add(strictParsed)
                continue
            }

            fun extractStr(target: String, vararg keys: String): String {
                for (key in keys) {
                    val rx = Regex(
                        "\"$key\"\\s*:\\s*\"([\\s\\S]*?)\"(?=\\s*,\\s*\"(?:$knownKeys)\"\\s*:|\\s*\\}|\\s*\\])",
                        RegexOption.IGNORE_CASE
                    )
                    val m = rx.find(target)
                    if (m != null) {
                        return m.groupValues[1]
                            .replace("\\\"", "\"")
                            .replace("\\n", " ")
                            .trim()
                    }
                }
                return ""
            }

            fun extractLong(target: String, vararg keys: String): Long? {
                for (key in keys) {
                    val rx = Regex("\"$key\"\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                    val m = rx.find(target)
                    if (m != null) return m.groupValues[1].toLongOrNull()
                }
                return null
            }

            // Extract nested items array if present
            val parsedTerms = mutableListOf<StudyTermEntry>()
            val itemsMatch = Regex("\"(?:items|terms|highlights)\"\\s*:\\s*\\[([\\s\\S]*?)\\]", RegexOption.IGNORE_CASE).find(block)
            if (itemsMatch != null) {
                val subBlocks = splitTopLevelObjects(itemsMatch.groupValues[1])
                for (sb in subBlocks) {
                    val tp = extractStr(sb, "phrase", "target", "word")
                    val tm = extractStr(sb, "meaning", "definition")
                    val tn = extractStr(sb, "nuance", "context")
                    val tc = extractStr(sb, "category", "type").ifEmpty { "Idiom" }
                    if (tp.isNotEmpty() || tm.isNotEmpty()) {
                        parsedTerms.add(
                            StudyTermEntry(
                                phrase = tp.ifEmpty { "Full Line" },
                                category = tc,
                                meaning = tm.ifEmpty { "No definition provided." },
                                nuance = tn
                            )
                        )
                    }
                }
            }

            buildStudyMoment(
                startRaw = extractStr(block, "start", "startTime"),
                startMsDirect = extractLong(block, "startMs"),
                endRaw = extractStr(block, "end", "endTime"),
                endMsDirect = extractLong(block, "endMs"),
                line = extractStr(block, "line", "subtitle", "text"),
                phrase = extractStr(block, "phrase", "target", "word"),
                meaning = extractStr(block, "meaning", "definition"),
                nuance = extractStr(block, "nuance", "context"),
                category = extractStr(block, "category", "type").ifEmpty { "Idiom" },
                terms = parsedTerms,
                sourceCues = sourceCues,
                padBeforeMs = padBeforeMs,
                padAfterMs = padAfterMs
            )?.let { moments.add(it) }
        }

        return if (moments.isEmpty()) {
            Pair(emptyList(), "Could not parse any valid clips from the pasted JSON.")
        } else {
            Pair(moments.sortedBy { it.startMs }, null)
        }
    }

    private fun splitTopLevelObjects(rawInner: String): List<String> {
        val result = mutableListOf<String>()
        var depth = 0
        var inQuotes = false
        var escaped = false
        var startIdx = -1

        for (i in rawInner.indices) {
            val c = rawInner[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
                continue
            }
            if (c == '"') {
                inQuotes = !inQuotes
                continue
            }
            if (!inQuotes) {
                if (c == '{') {
                    if (depth == 0) startIdx = i
                    depth++
                } else if (c == '}') {
                    depth--
                    if (depth == 0 && startIdx >= 0) {
                        result.add(rawInner.substring(startIdx, i + 1))
                        startIdx = -1
                    }
                }
            }
        }
        // Fallback if unescaped quotes threw off depth tracking
        if (result.isEmpty()) {
            val fallback = rawInner.split(Regex("\\}\\s*,\\s*\\{"))
            for (rawBlock in fallback) {
                val t = rawBlock.trim()
                if (t.isNotEmpty()) {
                    result.add(
                        buildString {
                            if (!t.startsWith("{")) append("{ ")
                            append(t)
                            if (!t.endsWith("}")) append(" }")
                        }
                    )
                }
            }
        }
        return result
    }

    private fun buildStudyMoment(
        startRaw: String,
        startMsDirect: Long?,
        endRaw: String,
        endMsDirect: Long?,
        line: String,
        phrase: String,
        meaning: String,
        nuance: String,
        category: String,
        terms: List<StudyTermEntry> = emptyList(),
        sourceCues: List<SubtitleCue>,
        padBeforeMs: Long,
        padAfterMs: Long
    ): StudyMoment? {
        val cleanLine = line.trim()
        val cleanPhrase = phrase.trim()
        if (cleanLine.isEmpty() && cleanPhrase.isEmpty() && terms.isEmpty()) return null

        var startMs = parseTimestampMs(startRaw) ?: startMsDirect
        var endMs = parseTimestampMs(endRaw) ?: endMsDirect

        if ((startMs == null || endMs == null) && cleanLine.isNotEmpty() && sourceCues.isNotEmpty()) {
            val normTarget = cleanLine.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
            val matchedCue = sourceCues.firstOrNull { cue ->
                val normCue = cue.text.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
                normCue == normTarget || (normTarget.length > 8 && (normCue.contains(normTarget) || normTarget.contains(normCue)))
            }
            if (matchedCue != null) {
                if (startMs == null) startMs = matchedCue.startMs
                if (endMs == null) endMs = matchedCue.endMs
            }
        }

        if (startMs == null) return null
        val safeEnd = (endMs ?: (startMs + 3500L)).coerceAtLeast(startMs + 1000L)
        val clipStart = (startMs - padBeforeMs).coerceAtLeast(0L)
        val clipEnd = safeEnd + padAfterMs

        val resolvedPhrase = if (terms.isNotEmpty()) {
            terms.joinToString(" • ") { it.phrase }
        } else {
            cleanPhrase.ifEmpty { cleanLine.take(36) }
        }
        val resolvedMeaning = if (terms.isNotEmpty()) {
            terms.joinToString("\n") { "${it.phrase}: ${it.meaning}" }
        } else {
            meaning.trim().ifEmpty { "No definition provided." }
        }
        val resolvedNuance = if (terms.isNotEmpty()) {
            terms.firstOrNull { it.nuance.isNotBlank() }?.nuance ?: nuance.trim()
        } else {
            nuance.trim()
        }
        val resolvedCat = if (terms.isNotEmpty()) {
            terms.first().category
        } else {
            category.trim().ifEmpty { "Idiom" }
        }

        return StudyMoment(
            startMs = startMs,
            endMs = safeEnd,
            clipStartMs = clipStart,
            clipEndMs = clipEnd,
            subtitleText = cleanLine.ifEmpty { resolvedPhrase },
            targetPhrase = resolvedPhrase,
            meaning = resolvedMeaning,
            sceneNuance = resolvedNuance,
            category = resolvedCat,
            terms = terms
        )
    }
    private fun extractJsonArray(raw: String): String? {
        if (raw.startsWith("{")) {
            try {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = obj.optJSONArray(k)
                    if (arr != null) return arr.toString()
                }
            } catch (_: Exception) {}
        }
        val firstBracket = raw.indexOf('[')
        val lastBracket = raw.lastIndexOf(']')
        if (firstBracket >= 0 && lastBracket > firstBracket) {
            return raw.substring(firstBracket, lastBracket + 1)
        }
        return null
    }
}
object StudyAiExtractor {
    suspend fun extractViaBridge(
        context: Context,
        bridge: com.omni.hub.api.HostBridge,
        cues: List<SubtitleCue>,
        movieTitle: String,
        focusMode: String,
        onStatus: (String) -> Unit
    ): Pair<List<StudyMoment>, String?> {
        val provider = OmniAiBridgeClient.getProvider(context)
        val systemInstruction = StudyPromptBuilder.buildFocusedInstruction(focusMode)

        return if (provider == OmniAiBridgeClient.PROVIDER_OMNI_BROWSER) {
            onStatus("Sending transcript to AI Studio...")
            val compressed = StudyPromptBuilder.compressSrtForAi(cues)
            val chunks = splitTranscriptChunks(compressed, maxCharsPerChunk = 28_000)
            val allMoments = mutableListOf<StudyMoment>()

            for ((idx, chunk) in chunks.withIndex()) {
                onStatus(if (chunks.size > 1) "AI Studio scanning part ${idx + 1}/${chunks.size}..." else "AI Studio extracting B2+ moments...")
                val prompt = "$systemInstruction\n\nMOVIE: $movieTitle\nTRANSCRIPT:\n$chunk"
                val rawResp = askOmniBrowserOnce(context, bridge, prompt) { st ->
                    onStatus(if (chunks.size > 1) "Part ${idx + 1}/${chunks.size}: $st" else st)
                }
                if (rawResp.second != null) {
                    return Pair(allMoments, rawResp.second)
                }
                val (parsed, err) = StudyPromptBuilder.parseAiMomentsJson(rawResp.first ?: "", cues)
                if (parsed.isNotEmpty()) {
                    allMoments.addAll(parsed)
                } else if (chunks.size == 1 && err != null) {
                    return Pair(emptyList(), err)
                }
            }
            if (allMoments.isEmpty()) {
                Pair(emptyList(), "AI did not return valid Study Reel JSON.")
            } else {
                Pair(allMoments.sortedBy { it.startMs }, null)
            }
        } else {
            if (!GroqAiService.isKeyConfigured(context)) {
                return Pair(emptyList(), "Groq API key not configured. Add key in AI Settings or use Copy-Paste mode.")
            }
            val compressed = StudyPromptBuilder.compressSrtForAi(cues)
            val chunks = splitTranscriptChunks(compressed, maxCharsPerChunk = 9_500)
            val allMoments = mutableListOf<StudyMoment>()

            for ((idx, chunk) in chunks.withIndex()) {
                onStatus("Groq scanning part ${idx + 1}/${chunks.size}...")
                try {
                    val raw = GroqAiService.extractStudyJson(
                        context = context,
                        systemPrompt = systemInstruction,
                        userPrompt = "MOVIE: $movieTitle\nTRANSCRIPT:\n$chunk"
                    )
                    val (parsed, _) = StudyPromptBuilder.parseAiMomentsJson(raw, cues)
                    allMoments.addAll(parsed)
                } catch (e: Exception) {
                    if (allMoments.isNotEmpty()) break
                    return Pair(emptyList(), e.message ?: "Groq extraction failed")
                }
            }
            if (allMoments.isEmpty()) {
                Pair(emptyList(), "No study moments could be extracted from Groq response.")
            } else {
                Pair(allMoments.sortedBy { it.startMs }, null)
            }
        }
    }

    private fun splitTranscriptChunks(transcript: String, maxCharsPerChunk: Int): List<String> {
        if (transcript.length <= maxCharsPerChunk) return listOf(transcript)
        val lines = transcript.lines()
        val chunks = mutableListOf<String>()
        val cur = StringBuilder()
        for (line in lines) {
            if (cur.length + line.length + 1 > maxCharsPerChunk && cur.isNotEmpty()) {
                chunks.add(cur.toString().trim())
                cur.clear()
            }
            cur.append(line).append('\n')
        }
        if (cur.isNotEmpty()) chunks.add(cur.toString().trim())
        return chunks
    }

    private suspend fun askOmniBrowserOnce(
        context: Context,
        bridge: com.omni.hub.api.HostBridge,
        prompt: String,
        onStatus: (String) -> Unit
    ): Pair<String?, String?> = suspendCancellableCoroutine { cont ->
        OmniAiBridgeClient.askStreaming(
            context = context,
            bridge = bridge,
            prompt = prompt,
            label = "Study Reel Extract",
            onStatus = { st -> onStatus(st) },
            onDelta = { _, -> },
            onComplete = { finalOut ->
                if (cont.isActive) cont.resume(Pair(finalOut, null))
            },
            onError = { err ->
                if (cont.isActive) cont.resume(Pair(null, err))
            }
        )
    }
}

data class ExportedStudyResult(
    val success: Boolean,
    val message: String,
    val updatedDeck: StudyReelDeck? = null,
    val exportedCount: Int = 0
)

object StudyClipExporter {

    private fun buildAacAudioSpecificConfig(sampleRate: Int, channels: Int): ByteArray {
        val freqTable = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
        val freqIdx = freqTable.indexOfFirst { it == sampleRate }.takeIf { it >= 0 } ?: 4
        val audioObjectType = 2 // AAC-LC
        val b0 = ((audioObjectType shl 3) or (freqIdx shr 1)).toByte()
        val b1 = (((freqIdx and 0x01) shl 7) or ((channels and 0x0F) shl 3)).toByte()
        return byteArrayOf(b0, b1)
    }

    suspend fun exportStitchedStudyPack(
        context: Context,
        deck: StudyReelDeck,
        momentsToExport: List<StudyMoment>,
        onProgress: (current: Int, total: Int, label: String) -> Unit
    ): ExportedStudyResult = withContext(Dispatchers.IO) {
        if (momentsToExport.isEmpty()) {
            return@withContext ExportedStudyResult(false, "No clips selected to export.")
        }

        val tempFile = File(context.cacheDir, "omni_reel_stitch_${System.currentTimeMillis()}.mp4")
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            val srcUri = runCatching { Uri.parse(deck.sourceVideoUri) }.getOrNull()
            if (!setDataSourceSafely(context, videoExtractor, srcUri, deck.sourceVideoPath)) {
                return@withContext ExportedStudyResult(false, "Cannot open source video file.")
            }
            setDataSourceSafely(context, audioExtractor, srcUri, deck.sourceVideoPath)

            val videoTrackIdx = findTrackIndex(videoExtractor, "video/")
            if (videoTrackIdx < 0) {
                return@withContext ExportedStudyResult(false, "No video track found in source.")
            }
            videoExtractor.selectTrack(videoTrackIdx)
            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)

            val audioTrackIdx = findTrackIndex(audioExtractor, "audio/")
            val rawAudioFormat = if (audioTrackIdx >= 0) {
                audioExtractor.selectTrack(audioTrackIdx)
                audioExtractor.getTrackFormat(audioTrackIdx)
            } else null

            val audioMime = rawAudioFormat?.getString(MediaFormat.KEY_MIME) ?: ""
            val isDirectAac = audioMime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)

            var muxAudioTrack = -1
            var needsAudioTranscode = false
            var targetSampleRate = 48000
            var targetChannels = 2

            if (rawAudioFormat != null) {
                if (isDirectAac) {
                    muxAudioTrack = try {
                        muxer.addTrack(rawAudioFormat)
                    } catch (_: Exception) {
                        -1
                    }
                } else {
                    targetSampleRate = if (rawAudioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        rawAudioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    } else 48000
                    targetChannels = if (rawAudioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        rawAudioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                    } else 2

                    val aacFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, targetSampleRate, targetChannels).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                        setByteBuffer("csd-0", ByteBuffer.wrap(buildAacAudioSpecificConfig(targetSampleRate, targetChannels)))
                    }
                    muxAudioTrack = try {
                        needsAudioTranscode = true
                        muxer.addTrack(aacFmt)
                    } catch (_: Exception) {
                        needsAudioTranscode = false
                        -1
                    }
                }
            }

            muxer.start()

            val bufferSize = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(1024 * 512)
            } else {
                1024 * 1024
            }
            val sampleBuf = ByteBuffer.allocateDirect(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            var runningBaseUs = 0L
            var lastVideoPtsUs = -1L
            var lastAudioPtsUs = -1L
            val realignedMoments = mutableListOf<StudyMoment>()

            for ((index, moment) in momentsToExport.withIndex()) {
                ensureActive()
                onProgress(index + 1, momentsToExport.size, moment.targetPhrase)

                val reqStartUs = moment.clipStartMs * 1000L
                val reqEndUs = moment.clipEndMs * 1000L

                videoExtractor.seekTo(reqStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val actualStartUs = videoExtractor.sampleTime
                if (actualStartUs < 0L) continue

                var actualEndUs = actualStartUs
                while (true) {
                    val sampleSize = videoExtractor.readSampleData(sampleBuf, 0)
                    if (sampleSize < 0) break
                    val sampleTimeUs = videoExtractor.sampleTime
                    if (sampleTimeUs > reqEndUs && actualEndUs > actualStartUs) break

                    val flags = if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0

                    var ptsUs = runningBaseUs + (sampleTimeUs - actualStartUs).coerceAtLeast(0L)
                    if (ptsUs <= lastVideoPtsUs) ptsUs = lastVideoPtsUs + 1L
                    lastVideoPtsUs = ptsUs

                    bufferInfo.set(0, sampleSize, ptsUs, flags)
                    muxer.writeSampleData(muxVideoTrack, sampleBuf, bufferInfo)
                    if (sampleTimeUs > actualEndUs) actualEndUs = sampleTimeUs
                    if (!videoExtractor.advance()) break
                }

                val clipSpanUs = (actualEndUs - actualStartUs).coerceAtLeast(500_000L) + 33_333L

                if (muxAudioTrack >= 0) {
                    if (!needsAudioTranscode) {
                        audioExtractor.seekTo(actualStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        while (true) {
                            val aSize = audioExtractor.readSampleData(sampleBuf, 0)
                            if (aSize < 0) break
                            val aTimeUs = audioExtractor.sampleTime
                            if (aTimeUs < actualStartUs) {
                                if (!audioExtractor.advance()) break
                                continue
                            }
                            if (aTimeUs > actualEndUs) break

                            var aPtsUs = runningBaseUs + (aTimeUs - actualStartUs)
                            if (aPtsUs <= lastAudioPtsUs) aPtsUs = lastAudioPtsUs + 1L
                            lastAudioPtsUs = aPtsUs

                            bufferInfo.set(0, aSize, aPtsUs, 0)
                            muxer.writeSampleData(muxAudioTrack, sampleBuf, bufferInfo)
                            if (!audioExtractor.advance()) break
                        }
                    } else if (rawAudioFormat != null) {
                        lastAudioPtsUs = transcodeAndMuxAudioSlice(
                            extractor = audioExtractor,
                            audioFormat = rawAudioFormat,
                            actualStartUs = actualStartUs,
                            actualEndUs = actualEndUs,
                            runningBaseUs = runningBaseUs,
                            lastAudioPtsUs = lastAudioPtsUs,
                            targetSampleRate = targetSampleRate,
                            targetChannels = targetChannels,
                            muxer = muxer,
                            muxAudioTrack = muxAudioTrack
                        )
                    }
                }

                val newClipStartMs = runningBaseUs / 1000L
                val newClipEndMs = (runningBaseUs + clipSpanUs) / 1000L
                val origCueOffsetMs = (moment.startMs - (actualStartUs / 1000L)).coerceAtLeast(0L)
                val origCueDurationMs = (moment.endMs - moment.startMs).coerceAtLeast(800L)
                val newStartMs = (newClipStartMs + origCueOffsetMs).coerceIn(newClipStartMs, newClipEndMs - 200L)
                val newEndMs = (newStartMs + origCueDurationMs).coerceAtMost(newClipEndMs)

                realignedMoments.add(
                    moment.copy(
                        startMs = newStartMs,
                        endMs = newEndMs,
                        clipStartMs = newClipStartMs,
                        clipEndMs = newClipEndMs
                    )
                )

                runningBaseUs += clipSpanUs
            }

            try { muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
            muxer = null

            if (realignedMoments.isEmpty() || !tempFile.exists() || tempFile.length() < 1024L) {
                return@withContext ExportedStudyResult(false, "Could not export any video frames.")
            }

            val cleanName = sanitizeFileName(deck.title).take(32).ifEmpty { "StudyReel" }
            val outFileName = "${cleanName}_StudyReel_${System.currentTimeMillis() % 10000}.mp4"
            val savedTarget = saveMp4ToGallery(context, tempFile, outFileName, "OmniReels")
                ?: return@withContext ExportedStudyResult(false, "Failed saving exported MP4 to Movies/OmniReels.")

            val updatedDeck = deck.copy(
                sourceVideoUri = savedTarget.first.toString(),
                sourceVideoPath = savedTarget.second,
                isExportedBundle = true,
                exportedFileName = outFileName,
                moments = realignedMoments
            )
            StudyReelStore.saveDeck(context, updatedDeck)

            ExportedStudyResult(
                success = true,
                message = "Saved Study Pack to Movies/OmniReels/$outFileName (${realignedMoments.size} clips). You can safely delete the original movie!",
                updatedDeck = updatedDeck,
                exportedCount = realignedMoments.size
            )
        } catch (e: Exception) {
            ExportedStudyResult(false, e.message ?: "Export failed")
        } finally {
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { videoExtractor.release() } catch (_: Exception) {}
            try { audioExtractor.release() } catch (_: Exception) {}
            try { if (tempFile.exists()) tempFile.delete() } catch (_: Exception) {}
        }
    }

    suspend fun exportIndividualNamedClips(
        context: Context,
        deck: StudyReelDeck,
        momentsToExport: List<StudyMoment>,
        onProgress: (current: Int, total: Int, label: String) -> Unit
    ): ExportedStudyResult = withContext(Dispatchers.IO) {
        if (momentsToExport.isEmpty()) {
            return@withContext ExportedStudyResult(false, "No clips selected.")
        }
        val cleanMovieDir = sanitizeFileName(deck.title).take(26).ifEmpty { "StudyClips" }
        var exportedCount = 0

        val srcUri = runCatching { Uri.parse(deck.sourceVideoUri) }.getOrNull()

        for ((idx, moment) in momentsToExport.withIndex()) {
            ensureActive()
            onProgress(idx + 1, momentsToExport.size, moment.targetPhrase)

            val tempFile = File(context.cacheDir, "omni_single_${System.currentTimeMillis()}.mp4")
            val videoExtractor = MediaExtractor()
            val audioExtractor = MediaExtractor()
            var muxer: MediaMuxer? = null

            try {
                if (!setDataSourceSafely(context, videoExtractor, srcUri, deck.sourceVideoPath)) continue
                setDataSourceSafely(context, audioExtractor, srcUri, deck.sourceVideoPath)

                val vIdx = findTrackIndex(videoExtractor, "video/")
                if (vIdx < 0) continue
                videoExtractor.selectTrack(vIdx)
                val vFmt = videoExtractor.getTrackFormat(vIdx)

                val aIdx = findTrackIndex(audioExtractor, "audio/")
                val aFmt = if (aIdx >= 0) {
                    audioExtractor.selectTrack(aIdx)
                    audioExtractor.getTrackFormat(aIdx)
                } else null

                val aMime = aFmt?.getString(MediaFormat.KEY_MIME) ?: ""
                val isAac = aMime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)

                val activeMuxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = activeMuxer
                val muxV = activeMuxer.addTrack(vFmt)
                var muxA = -1
                var needTranscode = false
                var sr = 48000
                var ch = 2

                if (aFmt != null) {
                    if (isAac) {
                        muxA = runCatching { activeMuxer.addTrack(aFmt) }.getOrDefault(-1)
                    } else {
                        sr = if (aFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) aFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48000
                        ch = if (aFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) aFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2) else 2
                        val encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                            setByteBuffer("csd-0", ByteBuffer.wrap(buildAacAudioSpecificConfig(sr, ch)))
                        }
                        muxA = runCatching {
                            needTranscode = true
                            activeMuxer.addTrack(encFmt)
                        }.getOrDefault(-1)
                    }
                }

                activeMuxer.start()

                val buf = ByteBuffer.allocateDirect(1024 * 1024)
                val info = MediaCodec.BufferInfo()

                videoExtractor.seekTo(moment.clipStartMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val actualStartUs = videoExtractor.sampleTime
                if (actualStartUs < 0L) continue
                val reqEndUs = moment.clipEndMs * 1000L
                var actualEndUs = actualStartUs
                var lastVPts = -1L

                while (true) {
                    val sz = videoExtractor.readSampleData(buf, 0)
                    if (sz < 0) break
                    val st = videoExtractor.sampleTime
                    if (st > reqEndUs && actualEndUs > actualStartUs) break
                    val flags = if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    var pts = (st - actualStartUs).coerceAtLeast(0L)
                    if (pts <= lastVPts) pts = lastVPts + 1L
                    lastVPts = pts
                    info.set(0, sz, pts, flags)
                    activeMuxer.writeSampleData(muxV, buf, info)
                    if (st > actualEndUs) actualEndUs = st
                    if (!videoExtractor.advance()) break
                }

                if (muxA >= 0) {
                    if (!needTranscode) {
                        audioExtractor.seekTo(actualStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        var lastAPts = -1L
                        while (true) {
                            val sz = audioExtractor.readSampleData(buf, 0)
                            if (sz < 0) break
                            val st = audioExtractor.sampleTime
                            if (st < actualStartUs) {
                                if (!audioExtractor.advance()) break
                                continue
                            }
                            if (st > actualEndUs) break
                            var pts = st - actualStartUs
                            if (pts <= lastAPts) pts = lastAPts + 1L
                            lastAPts = pts
                            info.set(0, sz, pts, 0)
                            activeMuxer.writeSampleData(muxA, buf, info)
                            if (!audioExtractor.advance()) break
                        }
                    } else if (aFmt != null) {
                        transcodeAndMuxAudioSlice(
                            extractor = audioExtractor,
                            audioFormat = aFmt,
                            actualStartUs = actualStartUs,
                            actualEndUs = actualEndUs,
                            runningBaseUs = 0L,
                            lastAudioPtsUs = -1L,
                            targetSampleRate = sr,
                            targetChannels = ch,
                            muxer = activeMuxer,
                            muxAudioTrack = muxA
                        )
                    }
                }

                runCatching { activeMuxer.stop() }
                runCatching { activeMuxer.release() }
                muxer = null

                if (tempFile.exists() && tempFile.length() > 1024L) {
                    val phraseSlug = sanitizeFileName(moment.targetPhrase).take(32).ifEmpty { "clip" }
                    val fileName = String.format(Locale.US, "%02d_%s.mp4", idx + 1, phraseSlug)
                    if (saveMp4ToGallery(context, tempFile, fileName, "OmniReels/$cleanMovieDir") != null) {
                        exportedCount++
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { videoExtractor.release() }
                runCatching { audioExtractor.release() }
                runCatching { if (tempFile.exists()) tempFile.delete() }
            }
        }

        if (exportedCount == 0) {
            ExportedStudyResult(false, "No clips could be exported for this video format.")
        } else {
            ExportedStudyResult(
                success = true,
                message = "Exported $exportedCount named clips to Movies/OmniReels/$cleanMovieDir",
                exportedCount = exportedCount
            )
        }
    }

    private fun transcodeAndMuxAudioSlice(
        extractor: MediaExtractor,
        audioFormat: MediaFormat,
        actualStartUs: Long,
        actualEndUs: Long,
        runningBaseUs: Long,
        lastAudioPtsUs: Long,
        targetSampleRate: Int,
        targetChannels: Int,
        muxer: MediaMuxer,
        muxAudioTrack: Int
    ): Long {
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var curLastPts = lastAudioPtsUs
        try {
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return curLastPts
            extractor.seekTo(actualStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(audioFormat, null, null, 0)
            decoder.start()

            val pcmStream = ByteArrayOutputStream(256 * 1024)
            val decInfo = MediaCodec.BufferInfo()
            var decInEos = false
            var decOutEos = false
            var actualDecRate = targetSampleRate
            var actualDecCh = targetChannels

            val startWall = System.currentTimeMillis()
            while (!decOutEos && System.currentTimeMillis() - startWall < 4500L) {
                if (!decInEos) {
                    val inIdx = decoder.dequeueInputBuffer(5000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sz = extractor.readSampleData(inBuf, 0)
                            val st = extractor.sampleTime
                            if (sz < 0 || st > actualEndUs) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                decInEos = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sz, st, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = decoder.dequeueOutputBuffer(decInfo, 5000L)
                if (outIdx >= 0) {
                    if (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) decOutEos = true
                    val outBuf = decoder.getOutputBuffer(outIdx)
                    if (outBuf != null && decInfo.size > 0 && decInfo.presentationTimeUs >= actualStartUs) {
                        outBuf.position(decInfo.offset)
                        outBuf.limit(decInfo.offset + decInfo.size)
                        val chunk = ByteArray(decInfo.size)
                        outBuf.get(chunk)
                        pcmStream.write(chunk)
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = decoder.outputFormat
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) actualDecRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) actualDecCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }

            val pcmData = normalizePcmChannels(pcmStream.toByteArray(), actualDecCh, targetChannels)
            if (pcmData.isEmpty()) return curLastPts

            val encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, actualDecRate, targetChannels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            val encInfo = MediaCodec.BufferInfo()
            var offset = 0
            var encInEos = false
            var encOutEos = false
            val bytesPerSec = actualDecRate * targetChannels * 2L
            var fedBytes = 0L

            while (!encOutEos) {
                if (!encInEos) {
                    val inIdx = encoder.dequeueInputBuffer(5000L)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            if (offset >= pcmData.size) {
                                encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                encInEos = true
                            } else {
                                val toCopy = minOf(inBuf.remaining(), pcmData.size - offset)
                                inBuf.put(pcmData, offset, toCopy)
                                val ptsUs = (fedBytes * 1_000_000L) / bytesPerSec.coerceAtLeast(1L)
                                encoder.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                                offset += toCopy
                                fedBytes += toCopy
                            }
                        }
                    }
                }
                val outIdx = encoder.dequeueOutputBuffer(encInfo, 5000L)
                if (outIdx >= 0) {
                    if (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encOutEos = true
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null && encInfo.size > 0 && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outBuf.position(encInfo.offset)
                        outBuf.limit(encInfo.offset + encInfo.size)
                        var pts = runningBaseUs + encInfo.presentationTimeUs
                        if (pts <= curLastPts) pts = curLastPts + 1L
                        curLastPts = pts
                        val writeInfo = MediaCodec.BufferInfo().apply {
                            set(encInfo.offset, encInfo.size, pts, 0)
                        }
                        muxer.writeSampleData(muxAudioTrack, outBuf, writeInfo)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
        }
        return curLastPts
    }

    private fun normalizePcmChannels(pcm: ByteArray, srcCh: Int, dstCh: Int): ByteArray {
        if (srcCh == dstCh || pcm.isEmpty() || srcCh <= 0) return pcm
        val totalShorts = pcm.size / 2
        val inShorts = ShortArray(totalShorts)
        ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(inShorts)
        val frames = totalShorts / srcCh
        val outShorts = ShortArray(frames * dstCh)
        for (f in 0 until frames) {
            if (dstCh == 2 && srcCh == 1) {
                val s = inShorts[f]
                outShorts[f * 2] = s
                outShorts[f * 2 + 1] = s
            } else if (dstCh == 1) {
                var sum = 0
                for (c in 0 until srcCh) sum += inShorts[f * srcCh + c]
                outShorts[f] = (sum / srcCh).toShort()
            } else {
                outShorts[f * 2] = inShorts[f * srcCh]
                outShorts[f * 2 + 1] = inShorts[f * srcCh + 1]
            }
        }
        val outBuf = ByteBuffer.allocate(outShorts.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (s in outShorts) outBuf.putShort(s)
        return outBuf.array()
    }

    private fun setDataSourceSafely(context: Context, extractor: MediaExtractor, uri: Uri?, path: String): Boolean {
        if (uri != null) {
            try {
                extractor.setDataSource(context, uri, null)
                return true
            } catch (_: Exception) {}
        }
        if (path.isNotEmpty()) {
            try {
                extractor.setDataSource(path)
                return true
            } catch (_: Exception) {}
        }
        return false
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun saveMp4ToGallery(
        context: Context,
        sourceFile: File,
        fileName: String,
        relativeSubDir: String
    ): Pair<Uri, String>? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$relativeSubDir")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out)
                    }
                } ?: return null

                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)

                var realPath = ""
                resolver.query(uri, arrayOf(MediaStore.Video.Media.DATA), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(MediaStore.Video.Media.DATA)
                        if (idx >= 0) realPath = c.getString(idx) ?: ""
                    }
                }
                Pair(uri, realPath)
            } else {
                val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                val outDir = File(moviesDir, relativeSubDir).apply { if (!exists()) mkdirs() }
                val outFile = File(outDir, fileName)
                FileInputStream(sourceFile).use { input ->
                    outFile.outputStream().use { out -> input.copyTo(out) }
                }
                MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("video/mp4"), null)
                Pair(Uri.fromFile(outFile), outFile.absolutePath)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.substringBeforeLast(".")
            .replace(Regex("[^a-zA-Z0-9._-]+"), "_")
            .trim('_')
    }
}