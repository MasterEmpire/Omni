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
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import okhttp3.Call
import okhttp3.Response as OkHttpResponse
import java.io.InputStream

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

    fun warmUp() {
        runCatching { ensureInitialized() }
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }
    fun createChunkedHttpDataSourceFactory(): DataSource.Factory {
        return DataSource.Factory { ChunkedYouTubeDataSource(httpClient) }
    }

    fun downloadAudioStream(
        stream: ResolvedAudioStream,
        targetDir: File,
        baseFilename: String,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        logger: (String, String) -> Unit = { _, _ -> }
    ): File? {
        val ext = when {
            stream.formatName.contains("M4A", ignoreCase = true) || stream.formatName.contains("MP4", ignoreCase = true) -> "m4a"
            stream.formatName.contains("WEBM", ignoreCase = true) || stream.formatName.contains("OPUS", ignoreCase = true) -> "webm"
            else -> "m4a"
        }
        targetDir.mkdirs()
        val finalFile = File(targetDir, "$baseFilename.$ext")
        val partFile = File(targetDir, ".$baseFilename.${System.currentTimeMillis()}.part")
        val chunkSize = 512L * 1024L

        try {
            FileOutputStream(partFile).use { out ->
                var offset = 0L
                var totalLen = -1L
                var usePlainGet = false
                var finished = false

                while (!finished) {
                    if (isCancelled()) {
                        partFile.delete()
                        return null
                    }
                    val reqBuilder = OkHttpRequest.Builder()
                        .url(stream.url)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
                    if (!usePlainGet) {
                        val end = if (totalLen > 0L) minOf(offset + chunkSize - 1L, totalLen - 1L) else (offset + chunkSize - 1L)
                        reqBuilder.header("Range", "bytes=$offset-$end")
                    }

                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code == 416) {
                            finished = true
                            return@use
                        }
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code}")
                        }
                        val contentRange = resp.header("Content-Range")
                        if (resp.code == 206 && contentRange != null) {
                            val slashIdx = contentRange.lastIndexOf('/')
                            if (slashIdx >= 0) {
                                contentRange.substring(slashIdx + 1).trim().toLongOrNull()?.let {
                                    if (it > 0L) totalLen = it
                                }
                            }
                        } else if (resp.code == 200) {
                            usePlainGet = true
                            val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                            if (cl > 0L) totalLen = cl
                        }

                        val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty response body")
                        val buf = ByteArray(16 * 1024)
                        var readInChunk = 0L
                        while (true) {
                            if (isCancelled()) {
                                partFile.delete()
                                return null
                            }
                            val n = bodyStream.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            offset += n
                            readInChunk += n
                            if (totalLen > 0L) {
                                onProgress((offset.toFloat() / totalLen.toFloat()).coerceIn(0f, 1f))
                            }
                        }

                        if (usePlainGet || readInChunk == 0L || (totalLen > 0L && offset >= totalLen)) {
                            finished = true
                        }
                    }
                }
                out.flush()
            }

            if (partFile.length() < 4096L) {
                val len = partFile.length()
                partFile.delete()
                logger("AUDIO_DL_ERR", "Downloaded file too small ($len bytes)")
                return null
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            onProgress(1f)
            return finalFile
        } catch (e: Exception) {
            logger("AUDIO_DL_ERR", "Direct download failed for '$baseFilename': ${e.message}")
            runCatching { partFile.delete() }
            return null
        }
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

private class ChunkedYouTubeDataSource(
    private val client: OkHttpClient
) : BaseDataSource(true) {

    companion object {
        private const val CHUNK_SIZE = 512L * 1024L
        private const val FIREFOX_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    }

    private var currentUri: Uri? = null
    private var opened = false
    private var currentPosition = 0L
    private var totalLength = -1L
    private var maxEndPosition = -1L
    private var chunkRemaining = -1L
    private var serverIgnoresRanges = false

    private var activeCall: Call? = null
    private var activeResponse: OkHttpResponse? = null
    private var activeStream: InputStream? = null

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        currentPosition = dataSpec.position
        totalLength = -1L
        chunkRemaining = -1L
        serverIgnoresRanges = false
        maxEndPosition = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.position + dataSpec.length
        } else {
            -1L
        }

        transferInitializing(dataSpec)
        val hasChunk = openChunkWithRetry(currentPosition)
        opened = true
        transferStarted(dataSpec)

        if (!hasChunk) return 0L
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            return if (totalLength > 0L) {
                minOf(dataSpec.length, (totalLength - currentPosition).coerceAtLeast(0L))
            } else {
                dataSpec.length
            }
        }
        return if (totalLength > 0L) {
            (totalLength - currentPosition).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (maxEndPosition > 0L && currentPosition >= maxEndPosition) return C.RESULT_END_OF_INPUT
        if (totalLength > 0L && currentPosition >= totalLength) return C.RESULT_END_OF_INPUT

        while (true) {
            if (activeStream == null || chunkRemaining == 0L) {
                closeActiveStream()
                if (serverIgnoresRanges && totalLength <= 0L) return C.RESULT_END_OF_INPUT
                if (!openChunkWithRetry(currentPosition)) return C.RESULT_END_OF_INPUT
            }

            var toRead = length
            if (chunkRemaining > 0L) {
                toRead = minOf(toRead.toLong(), chunkRemaining).toInt()
            }
            if (maxEndPosition > 0L) {
                val left = (maxEndPosition - currentPosition).coerceAtLeast(0L)
                if (left == 0L) return C.RESULT_END_OF_INPUT
                toRead = minOf(toRead.toLong(), left).toInt()
            }

            val n = activeStream!!.read(buffer, offset, toRead)
            if (n < 0) {
                closeActiveStream()
                if (serverIgnoresRanges) return C.RESULT_END_OF_INPUT
                continue
            }
            currentPosition += n
            if (chunkRemaining > 0L) chunkRemaining -= n
            bytesTransferred(n)
            return n
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        try {
            activeCall?.cancel()
        } catch (_: Exception) {}
        activeCall = null
        closeActiveStream()
        if (opened) {
            opened = false
            transferEnded()
        }
        currentUri = null
        totalLength = -1L
        maxEndPosition = -1L
        chunkRemaining = -1L
        serverIgnoresRanges = false
    }

    private fun openChunkWithRetry(pos: Long): Boolean {
        var lastErr: IOException? = null
        for (attempt in 0..1) {
            try {
                return openChunkAt(pos)
            } catch (e: IOException) {
                lastErr = e
                closeActiveStream()
                if (attempt == 0) {
                    try { Thread.sleep(120L) } catch (_: InterruptedException) { break }
                }
            }
        }
        throw lastErr ?: IOException("Chunk load failed")
    }

    private fun openChunkAt(pos: Long): Boolean {
        closeActiveStream()
        if (totalLength > 0L && pos >= totalLength) return false
        if (maxEndPosition > 0L && pos >= maxEndPosition) return false

        val uri = currentUri ?: throw IOException("Missing URI")
        var chunkEnd = pos + CHUNK_SIZE - 1L
        if (totalLength > 0L) chunkEnd = minOf(chunkEnd, totalLength - 1L)
        if (maxEndPosition > 0L) chunkEnd = minOf(chunkEnd, maxEndPosition - 1L)
        if (chunkEnd < pos) return false

        val reqBuilder = OkHttpRequest.Builder()
            .url(uri.toString())
            .header("User-Agent", FIREFOX_UA)
        if (!serverIgnoresRanges) {
            reqBuilder.header("Range", "bytes=$pos-$chunkEnd")
        }

        val call = client.newCall(reqBuilder.build())
        activeCall = call
        val resp = call.execute()

        if (resp.code == 416) {
            resp.close()
            totalLength = pos
            return false
        }
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw IOException("HTTP $code")
        }

        val body = resp.body
        if (body == null) {
            resp.close()
            throw IOException("Empty response body")
        }

        if (resp.code == 206) {
            val contentRange = resp.header("Content-Range")
            if (contentRange != null) {
                val slashIdx = contentRange.lastIndexOf('/')
                if (slashIdx >= 0) {
                    contentRange.substring(slashIdx + 1).trim().toLongOrNull()?.let {
                        if (it > 0L) totalLength = it
                    }
                }
            }
            val bodyLen = body.contentLength()
            chunkRemaining = if (bodyLen > 0L) bodyLen else (chunkEnd - pos + 1L)
        } else {
            serverIgnoresRanges = true
            val bodyLen = body.contentLength()
            if (pos == 0L && bodyLen > 0L) totalLength = bodyLen
            chunkRemaining = bodyLen
        }

        activeResponse = resp
        activeStream = body.byteStream()
        return true
    }

    private fun closeActiveStream() {
        try { activeStream?.close() } catch (_: Exception) {}
        try { activeResponse?.close() } catch (_: Exception) {}
        activeStream = null
        activeResponse = null
    }
}