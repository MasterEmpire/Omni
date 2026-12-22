package com.omni.plugin.music.engine

import okhttp3.OkHttpClient
import okhttp3.Request as OkHttpRequest
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class ResolvedAudioStream(
    val url: String,
    val bitrateKbps: Int,
    val formatName: String,
    val durationSec: Long,
    val source: String
)

private class OmniNewPipeDownloader(
    private val client: OkHttpClient
) : Downloader() {

    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val reqBody = when {
            dataToSend != null -> dataToSend.toRequestBody(null)
            httpMethod.equals("POST", ignoreCase = true) || httpMethod.equals("PUT", ignoreCase = true) ->
                ByteArray(0).toRequestBody(null)
            else -> null
        }

        val reqBuilder = OkHttpRequest.Builder()
            .url(url)
            .method(httpMethod, reqBody)

        var hasUserAgent = false
        headers.forEach { (headerName, headerValues) ->
            if (headerName.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            if (headerValues.size > 1) {
                reqBuilder.removeHeader(headerName)
                headerValues.forEach { v -> reqBuilder.addHeader(headerName, v) }
            } else if (headerValues.size == 1) {
                reqBuilder.header(headerName, headerValues[0])
            }
        }
        if (!hasUserAgent) {
            reqBuilder.header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
            )
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }
            val bodyString = resp.body?.string()
            val latestUrl = resp.request.url.toString()
            return Response(
                resp.code,
                resp.message,
                resp.headers.toMultimap(),
                bodyString,
                latestUrl
            )
        }
    }
}

object NewPipeAudioResolver {
    private const val CACHE_TTL_MS = 20 * 60 * 1000L

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Volatile private var initialized = false
    private val cache = ConcurrentHashMap<String, Pair<ResolvedAudioStream, Long>>()

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            NewPipe.init(OmniNewPipeDownloader(httpClient))
            initialized = true
        }
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }

    fun resolveBestAudio(
        videoId: String,
        logger: (String, String) -> Unit
    ): ResolvedAudioStream? {
        val now = System.currentTimeMillis()
        cache[videoId]?.let { (cached, ts) ->
            if (now - ts < CACHE_TTL_MS && cached.url.isNotBlank()) {
                logger("AUDIO_EXTRACT", "⚡ Cache hit for $videoId (${cached.bitrateKbps} kbps ${cached.formatName}, ${cached.source})")
                return cached
            } else {
                cache.remove(videoId)
            }
        }

        // Tier 1: NewPipeExtractor v0.27.1 (maintained YouTube stream extraction)
        try {
            ensureInitialized()
            val watchUrl = "https://www.youtube.com/watch?v=$videoId"
            val info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)
            val usable = info.audioStreams
                .filter { it.isUrl && !it.content.isNullOrBlank() }

            val progressive = usable.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            val candidates = if (progressive.isNotEmpty()) progressive else usable

            val best = pickBalancedStream(candidates)
            if (best != null) {
                val br = best.averageBitrate.coerceAtLeast(64)
                val fmt = best.format?.name ?: "AUDIO"
                val resolved = ResolvedAudioStream(
                    url = best.content,
                    bitrateKbps = br,
                    formatName = fmt,
                    durationSec = info.duration.coerceAtLeast(0L),
                    source = "NewPipe"
                )
                cache[videoId] = Pair(resolved, now)
                logger("AUDIO_EXTRACT", "✅ NewPipe resolved $videoId -> ${br} kbps $fmt (${candidates.size} stream(s))")
                return resolved
            } else {
                logger("AUDIO_EXTRACT_WARN", "NewPipe returned 0 usable audio URLs for $videoId")
            }
        } catch (t: Throwable) {
            logger("AUDIO_EXTRACT_WARN", "NewPipe failed for $videoId: ${t.javaClass.simpleName}: ${t.message}")
        }

        // Tier 2: Piped public mirror API fallback
        val piped = resolveViaPipedMirrors(videoId, logger)
        if (piped != null) {
            cache[videoId] = Pair(piped, now)
            return piped
        }

        return null
    }

    private fun pickBalancedStream(streams: List<AudioStream>): AudioStream? {
        if (streams.isEmpty()) return null
        val preferred = streams.filter {
            val br = it.averageBitrate
            br in 48..140
        }
        val pool = if (preferred.isNotEmpty()) preferred else streams
        return pool.sortedWith(
            compareBy<AudioStream> {
                val fmtName = it.format?.name.orEmpty().uppercase()
                when {
                    fmtName.contains("M4A") -> 0
                    fmtName.contains("OPUS") || fmtName.contains("WEBMA") -> 1
                    else -> 2
                }
            }.thenBy { abs((it.averageBitrate.takeIf { b -> b > 0 } ?: 128) - 128) }
        ).firstOrNull()
    }

    private fun resolveViaPipedMirrors(
        videoId: String,
        logger: (String, String) -> Unit
    ): ResolvedAudioStream? {
        val mirrors = listOf(
            "https://pipedapi.kavin.rocks/streams/$videoId",
            "https://pipedapi.adminforge.de/streams/$videoId"
        )
        for (url in mirrors) {
            try {
                val req = OkHttpRequest.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val root = JSONObject(resp.body?.string() ?: "{}")
                    val durationSec = root.optLong("duration", 0L).coerceAtLeast(0L)
                    val arr = root.optJSONArray("audioStreams") ?: return@use
                    var bestUrl = ""
                    var bestBr = 0
                    var bestFmt = "AUDIO"
                    var bestScore = Int.MAX_VALUE

                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val streamUrl = o.optString("url", "").trim()
                        if (streamUrl.isEmpty()) continue
                        val mime = o.optString("mimeType", "").lowercase()
                        val rawBr = o.optInt("bitrate", 0)
                        val kbps = if (rawBr > 1000) rawBr / 1000 else rawBr
                        val mimePenalty = when {
                            mime.contains("mp4") -> 0
                            mime.contains("webm") -> 20
                            else -> 50
                        }
                        val brPenalty = abs((if (kbps > 0) kbps else 128) - 128)
                        val score = mimePenalty + brPenalty
                        if (score < bestScore) {
                            bestScore = score
                            bestUrl = streamUrl
                            bestBr = if (kbps > 0) kbps else 128
                            bestFmt = if (mime.contains("mp4")) "M4A" else if (mime.contains("webm")) "OPUS" else "AUDIO"
                        }
                    }

                    if (bestUrl.isNotEmpty()) {
                        logger("AUDIO_EXTRACT", "✅ Piped fallback resolved $videoId -> ${bestBr} kbps $bestFmt")
                        return ResolvedAudioStream(bestUrl, bestBr, bestFmt, durationSec, "Piped")
                    }
                }
            } catch (e: Exception) {
                logger("AUDIO_EXTRACT_WARN", "Piped fallback failed ($url): ${e.message}")
            }
        }
        return null
    }
}