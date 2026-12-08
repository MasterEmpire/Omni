package com.omni.plugin.vpn.engine

import android.util.LruCache
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class DnsSniffer(private val onResolved: (ip: String, hostname: String?) -> Unit) {

    enum class State { VALID, NXDOMAIN, ERROR }

    data class CacheEntry(
        val state: State,
        val hostname: String?,
        val expiresAtMs: Long
    )

    private val lock = Any()
    private val cache = LruCache<String, CacheEntry>(1024)
    private val inFlight = HashSet<String>()
    private val resolverExecutor = ThreadPoolExecutor(
        3,
        3,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue()
    ).apply { allowCoreThreadTimeOut(true) }

    fun peek(ip: String): CacheEntry? {
        synchronized(lock) {
            val e = cache.get(ip) ?: return null
            if (System.currentTimeMillis() > e.expiresAtMs) {
                cache.remove(ip)
                return null
            }
            return e
        }
    }

    fun putForwardMapping(ip: String, hostname: String) {
        val cleanHost = hostname.trim().trimEnd('.').lowercase()
        if (cleanHost.isEmpty()) return
        synchronized(lock) {
            cache.put(ip, CacheEntry(State.VALID, cleanHost, System.currentTimeMillis() + 30 * 60_000L))
        }
        onResolved(ip, cleanHost)
    }

    fun startReverseLookup(ipBytes: ByteArray, ipStr: String) {
        synchronized(lock) {
            if (inFlight.contains(ipStr)) return
            inFlight.add(ipStr)
        }
        resolverExecutor.execute {
            var resolvedHost: String? = null
            try {
                val addr = InetAddress.getByAddress(ipBytes)
                val host = addr.canonicalHostName
                if (!host.isNullOrBlank() && host != ipStr) {
                    resolvedHost = host.trim().trimEnd('.').lowercase()
                    synchronized(lock) {
                        cache.put(ipStr, CacheEntry(State.VALID, resolvedHost, System.currentTimeMillis() + 30 * 60_000L))
                    }
                } else {
                    synchronized(lock) {
                        cache.put(ipStr, CacheEntry(State.NXDOMAIN, null, System.currentTimeMillis() + 30_000L))
                    }
                }
            } catch (_: Exception) {
                synchronized(lock) {
                    cache.put(ipStr, CacheEntry(State.ERROR, null, System.currentTimeMillis() + 30_000L))
                }
            } finally {
                synchronized(lock) { inFlight.remove(ipStr) }
            }
            onResolved(ipStr, resolvedHost)
        }
    }

    /**
     * Parses a raw DNS UDP response payload and records A (IPv4) / AAAA (IPv6) answers -> QNAME.
     */
    fun sniffDnsResponse(payload: ByteArray, offset: Int = 0, length: Int = payload.size) {
        if (length < 12 || offset + length > payload.size) return
        val end = offset + length
        val flags = ((payload[offset + 2].toInt() and 0xFF) shl 8) or (payload[offset + 3].toInt() and 0xFF)
        val isResponse = (flags and 0x8000) != 0
        val rcode = flags and 0x0F
        if (!isResponse || rcode != 0) return

        val qdCount = ((payload[offset + 4].toInt() and 0xFF) shl 8) or (payload[offset + 5].toInt() and 0xFF)
        val anCount = ((payload[offset + 6].toInt() and 0xFF) shl 8) or (payload[offset + 7].toInt() and 0xFF)
        if (qdCount == 0 || anCount == 0) return

        var pos = offset + 12
        var firstQname: String? = null
        for (q in 0 until qdCount) {
            val (name, nextPos) = readDnsName(payload, offset, end, pos) ?: return
            if (q == 0) firstQname = name
            pos = nextPos + 4 // QTYPE + QCLASS
            if (pos > end) return
        }

        val queryHost = firstQname?.takeIf { it.isNotBlank() } ?: return

        for (a in 0 until anCount) {
            if (pos >= end) break
            val (rrName, afterName) = readDnsName(payload, offset, end, pos) ?: break
            if (afterName + 10 > end) break
            val rrType = ((payload[afterName].toInt() and 0xFF) shl 8) or (payload[afterName + 1].toInt() and 0xFF)
            val rdLen = ((payload[afterName + 8].toInt() and 0xFF) shl 8) or (payload[afterName + 9].toInt() and 0xFF)
            val rdataStart = afterName + 10
            if (rdataStart + rdLen > end) break

            if (rrType == 1 && rdLen == 4) {
                val ip = "${payload[rdataStart].toInt() and 0xFF}.${payload[rdataStart + 1].toInt() and 0xFF}.${payload[rdataStart + 2].toInt() and 0xFF}.${payload[rdataStart + 3].toInt() and 0xFF}"
                putForwardMapping(ip, queryHost)
                if (rrName.isNotBlank() && rrName != queryHost) {
                    putForwardMapping(ip, rrName)
                }
            } else if (rrType == 28 && rdLen == 16) {
                try {
                    val ip6 = InetAddress.getByAddress(payload.copyOfRange(rdataStart, rdataStart + 16)).hostAddress
                    if (!ip6.isNullOrBlank()) {
                        putForwardMapping(ip6, queryHost)
                    }
                } catch (_: Exception) {}
            }
            pos = rdataStart + rdLen
        }
    }

    private fun readDnsName(buf: ByteArray, msgStart: Int, msgEnd: Int, startPos: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = startPos
        var jumped = false
        var resumePos = -1
        var hops = 0
        while (pos < msgEnd && hops < 32) {
            val len = buf[pos].toInt() and 0xFF
            if (len == 0) {
                if (!jumped) resumePos = pos + 1
                return sb.toString() to resumePos
            }
            if ((len and 0xC0) == 0xC0) {
                if (pos + 1 >= msgEnd) return null
                val ptr = ((len and 0x3F) shl 8) or (buf[pos + 1].toInt() and 0xFF)
                if (!jumped) resumePos = pos + 2
                pos = msgStart + ptr
                jumped = true
                hops++
            } else {
                pos++
                if (pos + len > msgEnd) return null
                if (sb.isNotEmpty()) sb.append('.')
                for (i in 0 until len) {
                    sb.append((buf[pos + i].toInt() and 0xFF).toChar())
                }
                pos += len
            }
        }
        return null
    }
}