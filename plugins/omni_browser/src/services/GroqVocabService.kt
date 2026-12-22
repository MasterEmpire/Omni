package com.omni.plugin.browser.services

import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.models.VocabCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class GroqVocabService(
    private val bridge: HostBridge
) {
    companion object {
        private val DEFAULT_GROQ_MODELS = listOf(
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b"
        )
        @Volatile
        private var discoveredGroqModel: String? = null
    }

    fun starterCards(topic: String): List<VocabCard> {
        val now = System.currentTimeMillis()
        return listOf(
            VocabCard(
                id = "starter_1",
                phrase = "Cut to the chase",
                meaning = "Skip the unnecessary setup and get straight to the main point.",
                tone = "Casual / Direct",
                example1 = "Let's cut to the chase—did the patch work or not?",
                example2 = "She skipped the small talk and cut straight to the chase.",
                topic = topic,
                distractors = listOf(
                    "Take a long detour before making a decision",
                    "Cancel a plan right before it starts",
                    "Repeat the same story twice"
                ),
                createdAt = now
            ),
            VocabCard(
                id = "starter_2",
                phrase = "Ballpark figure",
                meaning = "A rough, quick estimate rather than an exact number.",
                tone = "Conversational / Work",
                example1 = "Just give me a ballpark figure for how long this build takes.",
                example2 = "I don't need exact cents—a ballpark is fine.",
                topic = topic,
                distractors = listOf(
                    "An official final invoice",
                    "A sports stadium capacity limit",
                    "A strict deadline that cannot move"
                ),
                createdAt = now - 1
            ),
            VocabCard(
                id = "starter_3",
                phrase = "Play it by ear",
                meaning = "Decide what to do as things happen instead of following a rigid plan.",
                tone = "Everyday Idiom",
                example1 = "We don't know if it'll rain later, so let's play it by ear.",
                example2 = "I didn't script the call—I'll just play it by ear.",
                topic = topic,
                distractors = listOf(
                    "Follow strict written instructions step by step",
                    "Ignore everyone else's advice",
                    "Memorize a song without sheet music"
                ),
                createdAt = now - 2
            ),
            VocabCard(
                id = "starter_4",
                phrase = "Wrap your head around",
                meaning = "Finally understand something complicated or surprising.",
                tone = "Spoken / Expressive",
                example1 = "It took me a minute to wrap my head around how fast that ran.",
                example2 = "I still can't wrap my head around why they changed the layout.",
                topic = topic,
                distractors = listOf(
                    "Forget something important on purpose",
                    "Refuse to listen to an explanation",
                    "Fall asleep while reading"
                ),
                createdAt = now - 3
            ),
            VocabCard(
                id = "starter_5",
                phrase = "On the same page",
                meaning = "Agreeing on the plan or sharing the exact same understanding.",
                tone = "Sharp / Work",
                example1 = "Before we start, let's make sure we're on the same page.",
                example2 = "Once they talked it through, everyone was finally on the same page.",
                topic = topic,
                distractors = listOf(
                    "Reading two completely different books",
                    "Arguing over small details",
                    "Working on separate shifts"
                ),
                createdAt = now - 4
            ),
            VocabCard(
                id = "starter_6",
                phrase = "Bite the bullet",
                meaning = "Force yourself to do something difficult or unpleasant you've been putting off.",
                tone = "Everyday Idiom",
                example1 = "I finally bit the bullet and cleaned up the messy settings page.",
                example2 = "Stop stalling and just bite the bullet.",
                topic = topic,
                distractors = listOf(
                    "Celebrate early before finishing work",
                    "Avoid a tough task forever",
                    "Whisper a secret to a friend"
                ),
                createdAt = now - 5
            )
        )
    }

    suspend fun generateBatch(
        topic: String,
        excludePhrases: Collection<String>,
        groqApiKey: String,
        geminiApiKey: String,
        count: Int = 18
    ): Result<List<VocabCard>> = withContext(Dispatchers.IO) {
        val cleanGroq = groqApiKey.trim()
        val cleanGemini = geminiApiKey.trim()
        if (cleanGroq.isEmpty() && cleanGemini.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Groq or Gemini API key configured. Add a Groq API key in Settings."))
        }

        suspend fun requestBatch(targetCount: Int, extraExclude: Collection<String>): Result<List<VocabCard>> {
            val prompt = buildPrompt(topic, extraExclude, targetCount)
            if (cleanGroq.isNotEmpty()) {
                val groqRes = fetchFromGroq(cleanGroq, prompt, topic, targetCount)
                if (groqRes.isSuccess) return groqRes
                if (cleanGemini.isEmpty()) return groqRes
                bridge.log("VOCAB_GROQ", "Groq failed (${groqRes.exceptionOrNull()?.message}), falling back to Gemini key...")
            }
            return fetchFromGemini(cleanGemini, prompt, topic, targetCount)
        }

        val firstRes = requestBatch(count, excludePhrases)
        val firstCards = firstRes.getOrElse { return@withContext firstRes }
        if (firstCards.size >= 10 || count < 10) {
            return@withContext Result.success(firstCards)
        }

        // Auto top-up if the model skimped (< 10 cards) so decks always come back rich
        val remaining = (count - firstCards.size).coerceAtLeast(10)
        bridge.log("VOCAB_GROQ", "First batch returned only ${firstCards.size} card(s); auto-fetching $remaining more...")
        val combinedExclude = excludePhrases + firstCards.map { it.phrase }
        val topUpRes = requestBatch(remaining, combinedExclude)
        val merged = topUpRes.getOrNull()?.let { extra ->
            (firstCards + extra).distinctBy { it.phrase.lowercase(Locale.US) }
        } ?: firstCards
        Result.success(merged)
    }

    private fun buildPrompt(topic: String, excludePhrases: Collection<String>, count: Int): String {
        val avoidList = excludePhrases
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .takeLast(80)
            .joinToString(", ")

        return buildString {
            appendLine("Generate AT LEAST $count distinct, fresh, practical, natural modern English expressions, idioms, phrasal verbs, or sharp vocabulary words for the topic: \"$topic\".")
            appendLine("STRICT REQUIREMENT: The \"cards\" array MUST contain $count items (never stop early at 3, 4, or 5 items). Keep each field punchy and concise (1 short sentence per field) so all $count items fit cleanly.")
            appendLine("Avoid boring textbook definitions and avoid overused beginner clichés.")
            if (avoidList.isNotEmpty()) {
                appendLine("Do NOT repeat any of these already-seen phrases: $avoidList")
            }
            appendLine("Return ONLY valid JSON with a top-level \"cards\" array of $count objects. Each object must have:")
            appendLine("- \"phrase\": short English expression or word")
            appendLine("- \"meaning\": clear, concise 1-sentence plain-English meaning")
            appendLine("- \"tone\": short label like \"Casual\", \"Sharp / Work\", \"Slang\", or \"Expressive\"")
            appendLine("- \"example1\": short natural spoken sentence using the phrase")
            appendLine("- \"example2\": a second short realistic example in a different situation")
            appendLine("- \"distractors\": array of 3 concise plausible-sounding WRONG meanings (similar length to meaning)")
        }
    }

    private fun fetchFromGroq(apiKey: String, prompt: String, topic: String, targetCount: Int): Result<List<VocabCard>> {
        val candidates = buildList {
            discoveredGroqModel?.let { add(it) }
            DEFAULT_GROQ_MODELS.forEach { if (it !in this) add(it) }
        }

        var lastError = "Groq request failed"
        var triedDiscovery = false

        for (modelId in candidates) {
            val res = callGroqChat(apiKey, modelId, prompt, topic, targetCount)
            if (res.isSuccess) return res
            val errMsg = res.exceptionOrNull()?.message ?: "Unknown Groq error"
            lastError = errMsg

            val isModelIssue = errMsg.contains("model", ignoreCase = true) ||
                errMsg.contains("decommission", ignoreCase = true) ||
                errMsg.contains("not_found", ignoreCase = true) ||
                errMsg.contains("404")

            if (isModelIssue && !triedDiscovery) {
                triedDiscovery = true
                val liveModel = discoverBestGroqModel(apiKey)
                if (liveModel != null && liveModel !in candidates) {
                    discoveredGroqModel = liveModel
                    val retryRes = callGroqChat(apiKey, liveModel, prompt, topic, targetCount)
                    if (retryRes.isSuccess) return retryRes
                    lastError = retryRes.exceptionOrNull()?.message ?: lastError
                }
            }

            if (errMsg.contains("401") || errMsg.contains("invalid_api_key", ignoreCase = true)) {
                return Result.failure(IllegalStateException("Invalid Groq API key (401). Check Settings."))
            }
        }

        return Result.failure(IllegalStateException(lastError))
    }

    private fun callGroqChat(apiKey: String, modelId: String, prompt: String, topic: String, targetCount: Int): Result<List<VocabCard>> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("model", modelId)
                put("temperature", 0.9)
                put("max_tokens", 8192)
                put("response_format", JSONObject().put("type", "json_object"))
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", "You are a sharp native English coach. Always return valid JSON with a \"cards\" array containing the FULL requested number of items ($targetCount items). Never stop early or output a short list.")
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }

            conn = (URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json")
            }

            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""

            if (code !in 200..299) {
                val apiMsg = try {
                    JSONObject(body).optJSONObject("error")?.optString("message", body) ?: body
                } catch (_: Exception) { body }
                return Result.failure(IllegalStateException("Groq ($code): ${apiMsg.take(140)}"))
            }

            val content = JSONObject(body)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")

            val parsed = parseCardsJson(content, topic)
            if (parsed.isEmpty()) {
                Result.failure(IllegalStateException("Groq returned 0 valid cards"))
            } else {
                bridge.log("VOCAB_GROQ", "✅ Fetched ${parsed.size} vocab cards via $modelId ($topic)")
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun discoverBestGroqModel(apiKey: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val arr = JSONObject(body).optJSONArray("data") ?: return null
            val ids = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "")
                val lower = id.lowercase(Locale.US)
                if (id.isNotBlank() &&
                    !lower.contains("whisper") &&
                    !lower.contains("guard") &&
                    !lower.contains("tts") &&
                    !lower.contains("orpheus") &&
                    !lower.contains("safeguard")
                ) {
                    ids.add(id)
                }
            }
            ids.firstOrNull { it.contains("gpt-oss-20b", true) }
                ?: ids.firstOrNull { it.contains("gpt-oss", true) }
                ?: ids.firstOrNull { it.contains("llama", true) }
                ?: ids.firstOrNull { it.contains("qwen", true) }
                ?: ids.firstOrNull()
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun fetchFromGemini(apiKey: String, prompt: String, topic: String, targetCount: Int): Result<List<VocabCard>> {
        var conn: HttpURLConnection? = null
        return try {
            val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$encodedKey"
            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                }))
                put("generationConfig", JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.9)
                    put("maxOutputTokens", 8192)
                })
            }

            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("Gemini ($code): ${body.take(140)}"))
            }

            val text = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")

            val parsed = parseCardsJson(text, topic)
            if (parsed.isEmpty()) Result.failure(IllegalStateException("Gemini returned 0 valid cards"))
            else Result.success(parsed)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun parseCardsJson(rawText: String, topic: String): List<VocabCard> {
        val cleaned = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val cardsArr: JSONArray = try {
            if (cleaned.startsWith("[")) {
                JSONArray(cleaned)
            } else {
                val obj = JSONObject(cleaned)
                obj.optJSONArray("cards")
                    ?: obj.optJSONArray("items")
                    ?: obj.optJSONArray("expressions")
                    ?: JSONArray()
            }
        } catch (_: Exception) {
            val start = cleaned.indexOf('[')
            val end = cleaned.lastIndexOf(']')
            if (start >= 0 && end > start) {
                try { JSONArray(cleaned.substring(start, end + 1)) } catch (_: Exception) { JSONArray() }
            } else JSONArray()
        }

        val now = System.currentTimeMillis()
        val list = mutableListOf<VocabCard>()
        for (i in 0 until cardsArr.length()) {
            val item = cardsArr.optJSONObject(i) ?: continue
            val phrase = item.optString("phrase", item.optString("expression", "")).trim()
            val meaning = item.optString("meaning", item.optString("definition", "")).trim()
            if (phrase.isEmpty() || meaning.isEmpty()) continue

            val distList = mutableListOf<String>()
            item.optJSONArray("distractors")?.let { dArr ->
                for (j in 0 until dArr.length()) {
                    val d = dArr.optString(j, "").trim()
                    if (d.isNotEmpty() && !d.equals(meaning, ignoreCase = true)) distList.add(d)
                }
            }
            if (distList.isEmpty()) {
                listOf("wrong1", "wrong2", "wrong3").forEach { key ->
                    val d = item.optString(key, "").trim()
                    if (d.isNotEmpty() && !d.equals(meaning, ignoreCase = true)) distList.add(d)
                }
            }

            list.add(
                VocabCard(
                    phrase = phrase,
                    meaning = meaning,
                    tone = item.optString("tone", "Conversational").trim().ifEmpty { "Conversational" },
                    example1 = item.optString("example1", item.optString("example", "")).trim(),
                    example2 = item.optString("example2", "").trim(),
                    topic = topic,
                    distractors = distList.take(3),
                    status = "NEW",
                    createdAt = now - i
                )
            )
        }
        return list
    }
}