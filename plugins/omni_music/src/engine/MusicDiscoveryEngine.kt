package com.omni.plugin.music.engine

import androidx.compose.ui.graphics.Color
import com.omni.plugin.music.models.TrackItem
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class MoodTile(
    val title: String,
    val genreKey: String,
    val searchQuery: String,
    val accent: Color,
    val emoji: String
)

data class DiscoveryShelf(
    val title: String,
    val subtitle: String,
    val tracks: List<TrackItem>
)

object MusicDiscoveryEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"

    val genres = listOf(
        "All",
        "Top Hits",
        "Hip-Hop",
        "Pop",
        "R&B / Soul",
        "Afrobeats",
        "Lo-Fi & Chill",
        "Rock",
        "Electronic",
        "Workout"
    )

    val moodTiles = listOf(
        MoodTile("Global Top Hits", "Top Hits", "top global music hits official audio", Color(0xFF1DB954), "🔥"),
        MoodTile("Late Night Lo-Fi", "Lo-Fi & Chill", "lofi chill beats study relax", Color(0xFF8957E5), "🌙"),
        MoodTile("Hip-Hop & Trap", "Hip-Hop", "hip hop rap hits official audio", Color(0xFFDA3633), "🎤"),
        MoodTile("Pop Anthems", "Pop", "pop music hits official audio", Color(0xFF1F6FEB), "✨"),
        MoodTile("Smooth R&B", "R&B / Soul", "r&b soul music hits official audio", Color(0xFFD29922), "🎷"),
        MoodTile("Workout Energy", "Workout", "workout gym music mix hits", Color(0xFFE5534B), "⚡")
    )

    val homeShelves = listOf(
        DiscoveryShelf(
            title = "Trending Worldwide",
            subtitle = "Most streamed anthems right now",
            tracks = listOf(
                TrackItem("4NRXx6U8ABQ", "Blinding Lights", "The Weeknd", "3:22", "https://img.youtube.com/vi/4NRXx6U8ABQ/hqdefault.jpg"),
                TrackItem("JGwWNGJdvx8", "Shape of You", "Ed Sheeran", "3:53", "https://img.youtube.com/vi/JGwWNGJdvx8/hqdefault.jpg"),
                TrackItem("kJQP7kiw5Fk", "Despacito", "Luis Fonsi ft. Daddy Yankee", "4:41", "https://img.youtube.com/vi/kJQP7kiw5Fk/hqdefault.jpg"),
                TrackItem("TUVcZfQe-Kw", "Levitating", "Dua Lipa", "3:23", "https://img.youtube.com/vi/TUVcZfQe-Kw/hqdefault.jpg"),
                TrackItem("7wtfhZwyrcc", "Believer", "Imagine Dragons", "3:24", "https://img.youtube.com/vi/7wtfhZwyrcc/hqdefault.jpg"),
                TrackItem("DyDfgMOUjCI", "bad guy", "Billie Eilish", "3:14", "https://img.youtube.com/vi/DyDfgMOUjCI/hqdefault.jpg")
            )
        ),
        DiscoveryShelf(
            title = "Chill & Late Night",
            subtitle = "Smooth R&B, acoustic & lo-fi vibes",
            tracks = listOf(
                TrackItem("5qap5aO4i9A", "Lofi Hip Hop Radio", "Lofi Girl", "LIVE", "https://img.youtube.com/vi/5qap5aO4i9A/hqdefault.jpg"),
                TrackItem("lp-EO5I60KA", "Thinking Out Loud", "Ed Sheeran", "4:41", "https://img.youtube.com/vi/lp-EO5I60KA/hqdefault.jpg"),
                TrackItem("k4V3Mo61fJM", "Fix You", "Coldplay", "4:55", "https://img.youtube.com/vi/k4V3Mo61fJM/hqdefault.jpg"),
                TrackItem("450p7goxZqg", "All of Me", "John Legend", "4:29", "https://img.youtube.com/vi/450p7goxZqg/hqdefault.jpg"),
                TrackItem("YQHsXMglC9A", "Hello", "Adele", "6:06", "https://img.youtube.com/vi/YQHsXMglC9A/hqdefault.jpg"),
                TrackItem("09R8_2nJtjg", "Sugar", "Maroon 5", "5:01", "https://img.youtube.com/vi/09R8_2nJtjg/hqdefault.jpg")
            )
        ),
        DiscoveryShelf(
            title = "Upbeat & High Energy",
            subtitle = "Feel-good bangers & rhythm",
            tracks = listOf(
                TrackItem("OPf0YbXqDm0", "Uptown Funk", "Mark Ronson ft. Bruno Mars", "4:30", "https://img.youtube.com/vi/OPf0YbXqDm0/hqdefault.jpg"),
                TrackItem("ZbZSe6N_BXs", "Happy", "Pharrell Williams", "4:00", "https://img.youtube.com/vi/ZbZSe6N_BXs/hqdefault.jpg"),
                TrackItem("fRh_vgS2dFE", "Sorry", "Justin Bieber", "3:25", "https://img.youtube.com/vi/fRh_vgS2dFE/hqdefault.jpg"),
                TrackItem("2Vv-BfVoq4g", "Perfect", "Ed Sheeran", "4:23", "https://img.youtube.com/vi/2Vv-BfVoq4g/hqdefault.jpg"),
                TrackItem("SlPhMPnQ58k", "Memories", "Maroon 5", "3:15", "https://img.youtube.com/vi/SlPhMPnQ58k/hqdefault.jpg"),
                TrackItem("CevxZvSJLk8", "Roar", "Katy Perry", "4:29", "https://img.youtube.com/vi/CevxZvSJLk8/hqdefault.jpg")
            )
        ),
        DiscoveryShelf(
            title = "Timeless Legends",
            subtitle = "Iconic tracks that never miss",
            tracks = listOf(
                TrackItem("fJ9rUzIMcZQ", "Bohemian Rhapsody", "Queen", "5:55", "https://img.youtube.com/vi/fJ9rUzIMcZQ/hqdefault.jpg"),
                TrackItem("hTWKbfoikeg", "Smells Like Teen Spirit", "Nirvana", "4:38", "https://img.youtube.com/vi/hTWKbfoikeg/hqdefault.jpg"),
                TrackItem("Zi_XLOBDo_Y", "Billie Jean", "Michael Jackson", "4:55", "https://img.youtube.com/vi/Zi_XLOBDo_Y/hqdefault.jpg"),
                TrackItem("1w7OgIMMRc4", "Sweet Child O' Mine", "Guns N' Roses", "5:02", "https://img.youtube.com/vi/1w7OgIMMRc4/hqdefault.jpg"),
                TrackItem("60ItHLz5WEA", "Faded", "Alan Walker", "3:32", "https://img.youtube.com/vi/60ItHLz5WEA/hqdefault.jpg"),
                TrackItem("nfWlot6h_JM", "Shake It Off", "Taylor Swift", "4:02", "https://img.youtube.com/vi/nfWlot6h_JM/hqdefault.jpg")
            )
        )
    )

    val allCuratedTracks: List<TrackItem> by lazy {
        homeShelves.flatMap { it.tracks }.distinctBy { it.id }
    }
    val videoCategories = listOf(
        "All",
        "Trending",
        "Podcasts",
        "Tech",
        "Gaming",
        "Science",
        "Sports",
        "Comedy"
    )

    val videoHomeCurated = listOf(
        TrackItem("aqz-KE-bpKQ", "Big Buck Bunny 4K Feature", "Blender Foundation", "10:34", "https://img.youtube.com/vi/aqz-KE-bpKQ/hqdefault.jpg"),
        TrackItem("EngW7tLk6R8", "Inside Modern Computer Hardware", "Tech Insights", "12:18", "https://img.youtube.com/vi/EngW7tLk6R8/hqdefault.jpg"),
        TrackItem("8jPQjjsBbIc", "How to Stay Calm Under Pressure", "TED Talks", "12:20", "https://img.youtube.com/vi/8jPQjjsBbIc/hqdefault.jpg"),
        TrackItem("arj7oStGLkU", "Inside the Mind of a Master Procrastinator", "TED", "14:04", "https://img.youtube.com/vi/arj7oStGLkU/hqdefault.jpg"),
        TrackItem("aircAruvnKk", "But What Is a Neural Network?", "3Blue1Brown", "19:13", "https://img.youtube.com/vi/aircAruvnKk/hqdefault.jpg"),
        TrackItem("linlz7-Pnvw", "Switzerland in 8K Ultra HD", "Scenic Relaxation", "15:42", "https://img.youtube.com/vi/linlz7-Pnvw/hqdefault.jpg")
    )
    fun fetchAutocompleteSuggestions(query: String): List<String> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        return try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val raw = resp.body?.string() ?: return emptyList()
                val arr = JSONArray(raw)
                val suggestionsArr = arr.optJSONArray(1) ?: return emptyList()
                val out = mutableListOf<String>()
                for (i in 0 until minOf(suggestionsArr.length(), 7)) {
                    val item = suggestionsArr.optString(i, "").trim()
                    if (item.isNotEmpty()) out.add(item)
                }
                out
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun search(query: String, logger: (String, String) -> Unit): Pair<List<TrackItem>, String?> {
        val clean = query.trim()
        if (clean.isEmpty()) return Pair(emptyList(), null)

        // Tier 1: Direct YouTube Innertube Search API (fast, clean JSON, no third-party server needed)
        try {
            val ytApiResults = searchYouTubeInnertube(clean, logger)
            if (ytApiResults.isNotEmpty()) {
                logger("MUSIC_SEARCH", "✅ Direct YouTube API returned ${ytApiResults.size} track(s) for '$clean'.")
                return Pair(ytApiResults, null)
            }
        } catch (e: Exception) {
            logger("MUSIC_SEARCH_WARN", "Tier 1 YouTube API failed: ${e.message}")
        }

        // Tier 2: Direct YouTube HTML ytInitialData extraction
        try {
            val ytHtmlResults = searchYouTubeHtml(clean, logger)
            if (ytHtmlResults.isNotEmpty()) {
                logger("MUSIC_SEARCH", "✅ Direct YouTube HTML returned ${ytHtmlResults.size} track(s) for '$clean'.")
                return Pair(ytHtmlResults, null)
            }
        } catch (e: Exception) {
            logger("MUSIC_SEARCH_WARN", "Tier 2 YouTube HTML failed: ${e.message}")
        }

        // Tier 3: Piped / Invidious public mirror pool
        val mirrorResults = searchMirrors(clean, logger)
        if (mirrorResults.isNotEmpty()) {
            logger("MUSIC_SEARCH", "✅ Mirror fallback returned ${mirrorResults.size} track(s).")
            return Pair(mirrorResults, null)
        }

        return Pair(emptyList(), "No search results found or network unavailable. Try another query or paste a YouTube link.")
    }

    private fun searchYouTubeInnertube(query: String, logger: (String, String) -> Unit): List<TrackItem> {
        val bodyJson = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20241120.01.00")
                    put("hl", "en")
                    put("gl", "US")
                })
            })
            put("query", query)
        }

        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", WEB_USER_AGENT)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                logger("MUSIC_SEARCH_WARN", "YouTube Innertube HTTP ${resp.code}")
                return emptyList()
            }
            val raw = resp.body?.string() ?: return emptyList()
            val root = JSONObject(raw)
            val list = mutableListOf<TrackItem>()
            extractVideoRenderers(root, list)
            return list.distinctBy { it.id }.take(25)
        }
    }

    private fun searchYouTubeHtml(query: String, logger: (String, String) -> Unit): List<TrackItem> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://www.youtube.com/results?search_query=$encoded")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                logger("MUSIC_SEARCH_WARN", "YouTube HTML HTTP ${resp.code}")
                return emptyList()
            }
            val html = resp.body?.string() ?: return emptyList()
            val marker = "var ytInitialData = "
            val startIdx = html.indexOf(marker)
            val altMarker = "window[\"ytInitialData\"] = "
            val actualStart = if (startIdx >= 0) startIdx + marker.length else {
                val alt = html.indexOf(altMarker)
                if (alt >= 0) alt + altMarker.length else -1
            }
            if (actualStart < 0) return emptyList()

            val endIdx = html.indexOf(";</script>", actualStart)
            if (endIdx <= actualStart) return emptyList()

            val jsonText = html.substring(actualStart, endIdx).trim()
            val root = JSONObject(jsonText)
            val list = mutableListOf<TrackItem>()
            extractVideoRenderers(root, list)
            return list.distinctBy { it.id }.take(25)
        }
    }

    private fun extractVideoRenderers(node: Any?, out: MutableList<TrackItem>) {
        if (out.size >= 30 || node == null) return
        when (node) {
            is JSONObject -> {
                val vr = node.optJSONObject("videoRenderer")
                if (vr != null) {
                    parseVideoRenderer(vr)?.let { out.add(it) }
                } else {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key == "adSlotRenderer" || key == "reelShelfRenderer") continue
                        extractVideoRenderers(node.opt(key), out)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractVideoRenderers(node.opt(i), out)
                }
            }
        }
    }

    private fun parseVideoRenderer(vr: JSONObject): TrackItem? {
        val videoId = vr.optString("videoId", "").trim()
        if (videoId.length != 11) return null

        val title = extractText(vr.optJSONObject("title")) ?: return null
        val artist = extractText(vr.optJSONObject("ownerText"))
            ?: extractText(vr.optJSONObject("longBylineText"))
            ?: extractText(vr.optJSONObject("shortBylineText"))
            ?: "YouTube Artist"
        val duration = vr.optJSONObject("lengthText")?.optString("simpleText", "")?.ifBlank { null }
            ?: extractText(vr.optJSONObject("lengthText"))
            ?: "LIVE"

        return TrackItem(
            id = videoId,
            title = title,
            artist = artist,
            durationText = duration,
            thumbnailUrl = "https://img.youtube.com/vi/$videoId/hqdefault.jpg"
        )
    }

    private fun extractText(obj: JSONObject?): String? {
        if (obj == null) return null
        val simple = obj.optString("simpleText", "").trim()
        if (simple.isNotEmpty()) return simple
        val runs = obj.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "") ?: "")
        }
        return sb.toString().trim().ifEmpty { null }
    }

    private fun searchMirrors(query: String, logger: (String, String) -> Unit): List<TrackItem> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val pipedMirrors = listOf(
            "https://pipedapi.kavin.rocks/search?q=$encoded&filter=music_songs",
            "https://pipedapi.adminforge.de/search?q=$encoded&filter=music_songs"
        )
        for (url in pipedMirrors) {
            try {
                val req = Request.Builder().url(url).header("User-Agent", WEB_USER_AGENT).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string() ?: "{}")
                        val items = json.optJSONArray("items") ?: JSONArray()
                        val list = mutableListOf<TrackItem>()
                        for (i in 0 until minOf(items.length(), 20)) {
                            val o = items.optJSONObject(i) ?: continue
                            val itemUrl = o.optString("url", "")
                            val id = itemUrl.substringAfter("v=").take(11)
                            if (id.length == 11) {
                                val durSec = o.optInt("duration", 0)
                                val dur = if (durSec > 0) String.format(Locale.US, "%02d:%02d", durSec / 60, durSec % 60) else ""
                                list.add(
                                    TrackItem(
                                        id = id,
                                        title = o.optString("title", "Unknown"),
                                        artist = o.optString("uploaderName", "Artist"),
                                        durationText = dur,
                                        thumbnailUrl = "https://img.youtube.com/vi/$id/hqdefault.jpg"
                                    )
                                )
                            }
                        }
                        if (list.isNotEmpty()) return list
                    }
                }
            } catch (e: Exception) {
                logger("MUSIC_SEARCH_WARN", "Piped mirror failed ($url): ${e.message}")
            }
        }

        val invidiousMirrors = listOf(
            "https://inv.nadeko.net/api/v1/search?q=$encoded&type=video",
            "https://invidious.nerdvpn.de/api/v1/search?q=$encoded&type=video"
        )
        for (url in invidiousMirrors) {
            try {
                val req = Request.Builder().url(url).header("User-Agent", WEB_USER_AGENT).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string() ?: "[]")
                        val list = mutableListOf<TrackItem>()
                        for (i in 0 until minOf(arr.length(), 20)) {
                            val o = arr.optJSONObject(i) ?: continue
                            val id = o.optString("videoId", "")
                            if (id.length == 11) {
                                val sec = o.optInt("lengthSeconds", 0)
                                val dur = if (sec > 0) String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60) else ""
                                list.add(
                                    TrackItem(
                                        id = id,
                                        title = o.optString("title", "Unknown"),
                                        artist = o.optString("author", "Artist"),
                                        durationText = dur,
                                        thumbnailUrl = "https://img.youtube.com/vi/$id/hqdefault.jpg"
                                    )
                                )
                            }
                        }
                        if (list.isNotEmpty()) return list
                    }
                }
            } catch (e: Exception) {
                logger("MUSIC_SEARCH_WARN", "Invidious mirror failed ($url): ${e.message}")
            }
        }
        return emptyList()
    }
}