package com.omni.plugin.vpn.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.omni.hub.api.OmniLogger
import com.omni.hub.api.VpnDispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.Socket
import java.util.Arrays
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

class AdultContentFilter(
    private val context: Context,
    dataDirPath: String,
    private val onStateChanged: () -> Unit = {}
) {
    private val prefs = context.applicationContext.getSharedPreferences("omni_vpn_prefs", Context.MODE_PRIVATE)
    private val blocklistFile = File(File(dataDirPath).apply { mkdirs() }, "adult_blocklist.txt")
    private val syncExecutor = Executors.newSingleThreadExecutor()
    private val syncingFlag = AtomicBoolean(false)

    @Volatile private var domainHashes: LongArray = buildBuiltinHashes()
    @Volatile var domainCount: Int = BUILTIN_ADULT_DOMAINS.size
        private set
    @Volatile var lastSyncMs: Long = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        private set
    val isSyncing: Boolean get() = syncingFlag.get()

    @Volatile private var lastAttemptMs: Long = 0L

    private val protectedClient: OkHttpClient by lazy {
        val defaultFactory = SocketFactory.getDefault()
        val vpnSafeFactory = object : SocketFactory() {
            private fun protect(s: Socket): Socket {
                if (VpnDispatcher.isServiceRunning()) {
                    VpnDispatcher.protectSocket(s)
                }
                return s
            }
            override fun createSocket(): Socket = protect(defaultFactory.createSocket())
            override fun createSocket(host: String?, port: Int): Socket = protect(defaultFactory.createSocket(host, port))
            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
                protect(defaultFactory.createSocket(host, port, localHost, localPort))
            override fun createSocket(host: InetAddress?, port: Int): Socket = protect(defaultFactory.createSocket(host, port))
            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
                protect(defaultFactory.createSocket(address, port, localAddress, localPort))
        }
        OkHttpClient.Builder()
            .socketFactory(vpnSafeFactory)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun loadFromDisk() {
        if (!blocklistFile.exists() || blocklistFile.length() == 0L) return
        try {
            val rawList = ArrayList<Long>(65_536)
            for (d in BUILTIN_ADULT_DOMAINS) {
                rawList.add(fnv1a64(d, 0, d.length))
            }
            BufferedReader(InputStreamReader(FileInputStream(blocklistFile), Charsets.UTF_8), 32768).use { reader ->
                var line = reader.readLine()
                while (line != null && rawList.size < MAX_DOMAINS) {
                    val clean = line.trim().lowercase()
                    if (clean.isNotEmpty() && clean.contains('.')) {
                        rawList.add(fnv1a64(clean, 0, clean.length))
                    }
                    line = reader.readLine()
                }
            }
            val arr = LongArray(rawList.size)
            for (i in rawList.indices) arr[i] = rawList[i]
            Arrays.sort(arr)
            domainHashes = arr
            domainCount = arr.size
            OmniLogger.log("VPN_SAFE", "Loaded ${arr.size} adult-filter domains into memory")
        } catch (e: Exception) {
            OmniLogger.log("VPN_SAFE_ERR", "Failed loading cached blocklist: ${e.message}")
        }
    }

    fun ensureReadyAndSyncAsync(force: Boolean = false) {
        syncExecutor.execute {
            if (domainCount <= BUILTIN_ADULT_DOMAINS.size && blocklistFile.exists()) {
                loadFromDisk()
                onStateChanged()
            }
            syncIfNeeded(force)
        }
    }

    fun syncIfNeededAsync(force: Boolean = false) {
        syncExecutor.execute {
            syncIfNeeded(force)
        }
    }

    private fun syncIfNeeded(force: Boolean) {
        val now = System.currentTimeMillis()
        val needsFirstDownload = !blocklistFile.exists() || blocklistFile.length() < 1024L
        val isStale = (now - lastSyncMs) >= SYNC_INTERVAL_MS
        if (!force && !needsFirstDownload && !isStale) return
        if (!force && (now - lastAttemptMs) < RETRY_COOLDOWN_MS) return
        if (!isNetworkOnline()) return
        if (!syncingFlag.compareAndSet(false, true)) return

        lastAttemptMs = now
        onStateChanged()

        try {
            val tempFile = File(blocklistFile.parentFile, "adult_blocklist.tmp")
            var downloadedCount = 0

            for (url in BLOCKLIST_URLS) {
                downloadedCount = downloadAndNormalize(url, tempFile)
                if (downloadedCount > 1000) break
            }

            if (downloadedCount > 1000 && tempFile.exists()) {
                if (blocklistFile.exists()) blocklistFile.delete()
                tempFile.renameTo(blocklistFile)
                lastSyncMs = System.currentTimeMillis()
                prefs.edit().putLong(KEY_LAST_SYNC_MS, lastSyncMs).apply()
                loadFromDisk()
                OmniLogger.log("VPN_SAFE", "Auto-synced $downloadedCount adult domains")
            } else {
                if (tempFile.exists()) tempFile.delete()
            }
        } catch (e: Exception) {
            OmniLogger.log("VPN_SAFE_ERR", "Blocklist sync failed: ${e.message}")
        } finally {
            syncingFlag.set(false)
            onStateChanged()
        }
    }

    private fun downloadAndNormalize(url: String, outFile: File): Int {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "OmniVPN/1.0")
                .build()
            protectedClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return 0
                val body = resp.body ?: return 0
                var count = 0
                BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8), 32768).use { reader ->
                    BufferedWriter(OutputStreamWriter(FileOutputStream(outFile), Charsets.UTF_8), 32768).use { writer ->
                        var raw = reader.readLine()
                        while (raw != null && count < MAX_DOMAINS) {
                            val domain = parseBlocklistLine(raw)
                            if (domain != null) {
                                writer.write(domain)
                                writer.newLine()
                                count++
                            }
                            raw = reader.readLine()
                        }
                    }
                }
                count
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun parseBlocklistLine(rawLine: String): String? {
        var s = rawLine.trim()
        if (s.isEmpty()) return null
        val first = s[0]
        if (first == '#' || first == '!' || first == ';' || first == '[') return null

        val hashComment = s.indexOf('#')
        if (hashComment > 0) s = s.substring(0, hashComment).trim()
        if (s.isEmpty()) return null

        // Strip hosts-file prefix (e.g. "0.0.0.0 example.com" or "127.0.0.1 example.com")
        if (s.startsWith("0.0.0.0") || s.startsWith("127.0.0.1") || s.startsWith("::")) {
            val parts = s.split(Regex("\\s+"))
            if (parts.size < 2) return null
            s = parts[1]
        } else if (s.contains(' ') || s.contains('\t')) {
            return null
        }

        // Strip adblock / wildcard formatting
        if (s.startsWith("||")) s = s.substring(2)
        if (s.startsWith("*.")) s = s.substring(2)
        val caret = s.indexOf('^')
        if (caret > 0) s = s.substring(0, caret)
        s = s.trim().trimEnd('.').lowercase()

        if (s.isEmpty() || !s.contains('.') || s.contains('*') || s.contains('/')) return null
        if (s == "localhost" || s == "local" || s.all { it.isDigit() || it == '.' }) return null
        return s
    }

    fun isTelegramDomain(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.trimEnd('.')?.lowercase() ?: return false
        val len = host.length
        if (len == 0 || !host.contains('.')) return false

        var idx = 0
        while (idx < len) {
            val sub = if (idx == 0) host else host.substring(idx)
            if (TELEGRAM_DOMAINS.contains(sub)) return true
            val dot = host.indexOf('.', idx)
            if (dot < 0) break
            idx = dot + 1
        }
        return false
    }

    fun isTelegramIp(ipBytes: ByteArray): Boolean {
        if (ipBytes.size == 4) {
            val b0 = ipBytes[0].toInt() and 0xFF
            val b1 = ipBytes[1].toInt() and 0xFF
            val b2 = ipBytes[2].toInt() and 0xFF
            return (b0 == 149 && b1 == 154 && (b2 and 0xF0) == 160) ||
                (b0 == 91 && b1 == 108 && ((b2 in 4..23) || (b2 in 56..59))) ||
                (b0 == 91 && b1 == 105 && (b2 and 0xFE) == 192) ||
                (b0 == 185 && b1 == 76 && b2 == 151)
        }
        if (ipBytes.size == 16) {
            val b0 = ipBytes[0].toInt() and 0xFF
            val b1 = ipBytes[1].toInt() and 0xFF
            val b2 = ipBytes[2].toInt() and 0xFF
            val b3 = ipBytes[3].toInt() and 0xFF
            val b4 = ipBytes[4].toInt() and 0xFF
            val b5 = ipBytes[5].toInt() and 0xFF
            return (b0 == 0x2A && b1 == 0x0A && b2 == 0xF2 && b3 == 0x80) ||
                (b0 == 0x20 && b1 == 0x01 && b2 == 0x06 && b3 == 0x7C && b4 == 0x04 && b5 == 0xE8) ||
                (b0 == 0x20 && b1 == 0x01 && b2 == 0x0B && b3 == 0x28 && b4 == 0xF2 && (b5 == 0x3C || b5 == 0x3D || b5 == 0x3F))
        }
        return false
    }
    fun isBlockedDomain(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.trimEnd('.')?.lowercase() ?: return false
        val len = host.length
        if (len == 0 || !host.contains('.')) return false

        val hashes = domainHashes
        if (hashes.isEmpty()) return false

        var idx = 0
        while (idx < len) {
            val h = fnv1a64(host, idx, len)
            if (Arrays.binarySearch(hashes, h) >= 0) return true
            val dot = host.indexOf('.', idx)
            if (dot < 0) break
            idx = dot + 1
        }
        return false
    }

    fun isDohBypassDomain(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.trimEnd('.')?.lowercase() ?: return false
        var idx = 0
        val len = host.length
        while (idx < len) {
            val sub = if (idx == 0) host else host.substring(idx)
            if (DOH_BYPASS_DOMAINS.contains(sub)) return true
            val dot = host.indexOf('.', idx)
            if (dot < 0) break
            idx = dot + 1
        }
        return false
    }

    fun isDohBypassIp(ip: String): Boolean = DOH_BYPASS_IPS.contains(ip)

    fun extractDnsQueryName(buf: ByteArray, offset: Int, length: Int): String? {
        if (length < 13 || offset + length > buf.size) return null
        val flags = ((buf[offset + 2].toInt() and 0xFF) shl 8) or (buf[offset + 3].toInt() and 0xFF)
        if ((flags and 0x8000) != 0) return null // Not a query
        val qdCount = ((buf[offset + 4].toInt() and 0xFF) shl 8) or (buf[offset + 5].toInt() and 0xFF)
        if (qdCount < 1) return null

        val sb = StringBuilder(48)
        var pos = offset + 12
        val end = offset + length
        while (pos < end) {
            val labelLen = buf[pos].toInt() and 0xFF
            if (labelLen == 0) {
                return if (sb.isNotEmpty()) sb.toString().lowercase() else null
            }
            if ((labelLen and 0xC0) != 0 || labelLen > 63) return null
            pos++
            if (pos + labelLen > end) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until labelLen) {
                sb.append((buf[pos + i].toInt() and 0xFF).toChar())
            }
            pos += labelLen
        }
        return null
    }

    fun buildNxdomainResponse(queryBuf: ByteArray, offset: Int, length: Int): ByteArray? {
        if (length < 12 || offset + length > queryBuf.size) return null
        val resp = queryBuf.copyOfRange(offset, offset + length)
        val rd = resp[2].toInt() and 0x01
        resp[2] = (0x81 or rd).toByte() // QR=1, Opcode=0, RD preserved
        resp[3] = 0x83.toByte()        // RA=1, RCODE=3 (NXDOMAIN)
        // Zero ANCOUNT, NSCOUNT, ARCOUNT
        for (i in 6 until 12) resp[i] = 0
        return resp
    }

    private fun isNetworkOnline(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val KEY_LAST_SYNC_MS = "adult_filter_last_sync_ms"
        private const val SYNC_INTERVAL_MS = 24L * 60L * 60L * 1000L
        private const val RETRY_COOLDOWN_MS = 30L * 60L * 1000L
        private const val MAX_DOMAINS = 400_000

        private val BLOCKLIST_URLS = listOf(
            "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/wildcard/nsfw-onlydomains.txt",
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/nsfw-onlydomains.txt",
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts"
        )

        private val DOH_BYPASS_IPS = hashSetOf(
            "8.8.8.8", "8.8.4.4",
            "1.1.1.1", "1.0.0.1",
            "9.9.9.9", "149.112.112.112",
            "2001:4860:4860::8888", "2001:4860:4860::8844",
            "2606:4700:4700::1111", "2606:4700:4700::1001"
        )

        private val DOH_BYPASS_DOMAINS = hashSetOf(
            "dns.google", "dns.google.com",
            "cloudflare-dns.com", "mozilla.cloudflare-dns.com", "chrome.cloudflare-dns.com", "one.one.one.one",
            "dns.quad9.net", "doh.opendns.com", "dns.nextdns.io",
            "dns.adguard-dns.com", "dns.adguard.com",
            "doh.cleanbrowsing.org", "freedns.controld.com"
        )

        private val TELEGRAM_DOMAINS = hashSetOf(
            "telegram.org", "t.me", "telegram.me", "telegram.dog", "telegram.space",
            "tx.me", "tg.dev", "tg.me", "telesco.pe", "telegra.ph",
            "cdn-telegram.org", "telegram-cdn.org", "tlgrm.eu", "tlgrm.app",
            "tgstat.com", "telemetr.io", "lyzem.com", "telega.io", "teleg.run",
            "tlg.name", "telegram-web.com", "tdesktop.com"
        )
        private val BUILTIN_ADULT_DOMAINS = listOf(
            // User-specified permanent blocks & companion CDNs
            "twitter.com", "x.com", "twimg.com", "fxtwitter.com", "vxtwitter.com", "fixupx.com",
            "sotwe.com", "twstalker.com", "nitter.poast.org", "nitter.privacydev.net",
            "twitter-viewer.com", "twitterwebviewer.com", "twexapi.io", "xquik.com", "postel.app",
            "bsky.app", "bsky.social", "bsky.network",
            "threads.net", "threads.com",
            "reddit.com", "old.reddit.com", "redd.it",
            "vk.com", "ok.ru", "okcdn.ru", "mycdn.me", "my.mail.ru",
            "mastodon.social", "mastodon.art", "mstdn.jp", "pawoo.net", "baraag.net",
            "misskey.io", "misskeyusercontent.jp", "misskey.art", "fedibird.com",
            "lemmynsfw.com", "lemmy.world", "sh.itjust.works", "fedia.io", "kbin.social",
            "minds.com", "mewe.com",
            "discord.com", "discord.gg", "discordapp.com", "discordapp.net", "discord.media",
            "pixiv.net", "pximg.net", "fanbox.cc", "fantia.jp", "unifans.io",
            "deviantart.com", "deviantart.net", "wixmp.com",
            "newgrounds.com", "ngfiles.com",
            "flickr.com", "staticflickr.com", "liveflickr.com",
            "furaffinity.net", "facdn.net", "inkbunny.net", "weasyl.com", "sofurry.com",
            "pillowfort.social", "picarto.tv",
            "itch.io", "itch.zone",
            "steampowered.com", "steamcommunity.com", "steamstatic.com", "steamusercontent.com",
            "patreon.com", "patreonusercontent.com",
            "subscribestar.com", "subscribestar.adult",
            "boosty.to",
            "vimeo.com", "vimeocdn.com",
            "dailymotion.com", "dailymotion.net", "dmcdn.net",
            "odysee.com", "odycdn.com", "lbry.com", "bitchute.com",
            "blogspot.com", "blogger.com", "wordpress.com", "wp.com",
            "medium.com", "substack.com", "soundgasm.net",
            "linktr.ee", "beacons.ai", "allmylinks.com", "carrd.co",
            "imgchest.com", "catbox.moe", "pixeldrain.com", "gofile.io", "mega.nz", "archive.org",
            "4plebs.org", "archived.moe", "desuarchive.org",
            "yandex.com", "yandex.ru", "search.brave.com", "qwant.com",

            // Major adult tube, cam & creator platforms
            "pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com",
            "youporn.com", "tube8.com", "spankbang.com", "eporner.com", "hqporner.com",
            "beeg.com", "chaturbate.com", "stripchat.com", "bongacams.com", "livejasmin.com",
            "cam4.com", "myfreecams.com", "onlyfans.com", "fansly.com", "brazzers.com",
            "bangbros.com", "realitykings.com", "naughtyamerica.com", "evilangel.com",
            "motherless.com", "txxx.com", "tnaflix.com", "sunporno.com", "drtuber.com",
            "porn.com", "sex.com", "4tube.com", "youjizz.com", "nuvid.com",
            "keezmovies.com", "extremetube.com", "xxxbunker.com", "porntrex.com", "sxyprn.com",
            "thisvid.com", "daftsex.com", "efukt.com", "heavy-r.com", "imagefap.com",
            "missav.com", "missav.ws", "jable.tv", "supjav.com", "netflav.com", "javhd.com",

            // NSFW boorus, hentai, leaks, imageboards, viewers & unfiltered AI
            "rule34.xxx", "rule34.paheal.net", "paheal.net", "rule34video.com",
            "nhentai.net", "hanime.tv", "hentaihaven.xxx", "hentai.tv", "hentai2read.com",
            "e-hentai.org", "exhentai.org", "hitomi.la", "tsumino.com", "fakku.net",
            "nutaku.net", "luscious.net", "hentaifoundry.com", "iwara.tv",
            "gelbooru.com", "danbooru.donmai.us", "e621.net", "e926.net",
            "yande.re", "konachan.com", "konachan.net", "sankakucomplex.com",
            "xbooru.com", "hypnohub.net", "derpibooru.org",
            "coomer.su", "coomer.party", "coomer.st", "kemono.su", "kemono.party", "kemono.cr",
            "simpcity.su", "f95zone.to", "erome.com", "scrolller.com", "redgifs.com",
            "bunkr.si", "bunkr.sk", "bunkr.cr", "cyberdrop.me", "saint2.su", "fapello.com",
            "thothub.to", "thothub.tv", "eroprofile.com",
            "literotica.com", "archiveofourown.org", "chyoa.com", "nifty.org", "asstr.org",
            "4chan.org", "4cdn.org", "8kun.top", "tumblr.com",
            "nitter.net", "xcancel.com", "twiiit.com", "picuki.com", "imginn.com",
            "civitai.com", "pixai.art", "tensor.art", "yodayo.com",
            "janitorai.com", "crushon.ai", "spicychat.ai", "candy.ai"
        )

        private fun fnv1a64(s: String, start: Int, end: Int): Long {
            var hash = -3750763034362895579L
            val prime = 1099511628211L
            for (i in start until end) {
                hash = hash xor s[i].code.toLong()
                hash *= prime
            }
            return hash
        }

        private fun buildBuiltinHashes(): LongArray {
            val arr = LongArray(BUILTIN_ADULT_DOMAINS.size)
            for (i in BUILTIN_ADULT_DOMAINS.indices) {
                val d = BUILTIN_ADULT_DOMAINS[i]
                arr[i] = fnv1a64(d, 0, d.length)
            }
            Arrays.sort(arr)
            return arr
        }
    }
}