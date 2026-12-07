package com.omni.plugin.vpn.engine

import java.net.InetAddress

data class ParsedPacket(
    val ipVersion: Int,
    val protocol: Int, // 6 = TCP, 17 = UDP
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcIpStr: String,
    val dstIpStr: String,
    val srcPort: Int,
    val dstPort: Int,
    val tcpFlags: Int,
    val seqNum: Long,
    val ackNum: Long,
    val windowSize: Int,
    val payloadOffset: Int,
    val payloadLength: Int,
    val raw: ByteArray
) {
    val isSyn: Boolean get() = (tcpFlags and 0x02) != 0
    val isAck: Boolean get() = (tcpFlags and 0x10) != 0
    val isFin: Boolean get() = (tcpFlags and 0x01) != 0
    val isRst: Boolean get() = (tcpFlags and 0x04) != 0
}

data class FlowKey(
    val ipVersion: Int,
    val protocol: Int,
    val srcIpStr: String,
    val srcPort: Int,
    val dstIpStr: String,
    val dstPort: Int
)

object PacketCodec {

    fun parse(buf: ByteArray, length: Int): ParsedPacket? {
        if (length < 20) return null
        val version = (buf[0].toInt() ushr 4) and 0x0F
        return when (version) {
            4 -> parseIpv4(buf, length)
            6 -> parseIpv6(buf, length)
            else -> null
        }
    }

    private fun parseIpv4(buf: ByteArray, length: Int): ParsedPacket? {
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl) return null
        val totalLen = u16(buf, 2).coerceAtMost(length)
        if (totalLen < ihl) return null
        val fragField = u16(buf, 6)
        if ((fragField and 0x1FFF) != 0 || (fragField and 0x2000) != 0) {
            // Fragmented IPv4 packet: ignore safely or handle unfragmented
            return null
        }
        val proto = u8(buf, 9)
        if (proto != 6 && proto != 17) return null

        val srcIp = buf.copyOfRange(12, 16)
        val dstIp = buf.copyOfRange(16, 20)
        val srcStr = "${u8(srcIp, 0)}.${u8(srcIp, 1)}.${u8(srcIp, 2)}.${u8(srcIp, 3)}"
        val dstStr = "${u8(dstIp, 0)}.${u8(dstIp, 1)}.${u8(dstIp, 2)}.${u8(dstIp, 3)}"

        return parseTransport(4, proto, srcIp, dstIp, srcStr, dstStr, buf, ihl, totalLen)
    }

    private fun parseIpv6(buf: ByteArray, length: Int): ParsedPacket? {
        if (length < 40) return null
        val payloadLen = u16(buf, 4)
        val totalLen = (40 + payloadLen).coerceAtMost(length)
        val proto = u8(buf, 6)
        if (proto != 6 && proto != 17) return null

        val srcIp = buf.copyOfRange(8, 24)
        val dstIp = buf.copyOfRange(24, 40)
        val srcStr = try { InetAddress.getByAddress(srcIp).hostAddress ?: "" } catch (_: Exception) { "" }
        val dstStr = try { InetAddress.getByAddress(dstIp).hostAddress ?: "" } catch (_: Exception) { "" }

        return parseTransport(6, proto, srcIp, dstIp, srcStr, dstStr, buf, 40, totalLen)
    }

    private fun parseTransport(
        ipVer: Int,
        proto: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcStr: String,
        dstStr: String,
        buf: ByteArray,
        l4Offset: Int,
        totalLen: Int
    ): ParsedPacket? {
        if (proto == 17) {
            if (totalLen < l4Offset + 8) return null
            val srcPort = u16(buf, l4Offset)
            val dstPort = u16(buf, l4Offset + 2)
            val udpLen = u16(buf, l4Offset + 4)
            val dataLen = (udpLen - 8).coerceIn(0, totalLen - (l4Offset + 8))
            return ParsedPacket(
                ipVersion = ipVer,
                protocol = 17,
                srcIp = srcIp,
                dstIp = dstIp,
                srcIpStr = srcStr,
                dstIpStr = dstStr,
                srcPort = srcPort,
                dstPort = dstPort,
                tcpFlags = 0,
                seqNum = 0L,
                ackNum = 0L,
                windowSize = 0,
                payloadOffset = l4Offset + 8,
                payloadLength = dataLen,
                raw = buf
            )
        } else {
            if (totalLen < l4Offset + 20) return null
            val srcPort = u16(buf, l4Offset)
            val dstPort = u16(buf, l4Offset + 2)
            val seq = u32(buf, l4Offset + 4)
            val ack = u32(buf, l4Offset + 8)
            val dataOffset = ((u8(buf, l4Offset + 12) ushr 4) and 0x0F) * 4
            if (dataOffset < 20 || totalLen < l4Offset + dataOffset) return null
            val flags = u8(buf, l4Offset + 13)
            val win = u16(buf, l4Offset + 14)
            val pLen = (totalLen - (l4Offset + dataOffset)).coerceAtLeast(0)
            return ParsedPacket(
                ipVersion = ipVer,
                protocol = 6,
                srcIp = srcIp,
                dstIp = dstIp,
                srcIpStr = srcStr,
                dstIpStr = dstStr,
                srcPort = srcPort,
                dstPort = dstPort,
                tcpFlags = flags,
                seqNum = seq,
                ackNum = ack,
                windowSize = win,
                payloadOffset = l4Offset + dataOffset,
                payloadLength = pLen,
                raw = buf
            )
        }
    }

    /**
     * Builds a TCP/IP packet directed back to the local app (src = remote server, dst = local app).
     */
    fun buildTcpPacket(
        ipVersion: Int,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        windowSize: Int,
        payload: ByteArray? = null,
        payloadOff: Int = 0,
        payloadLen: Int = 0,
        includeSynMssOption: Boolean = false
    ): ByteArray {
        val tcpOptLen = if (includeSynMssOption) 4 else 0
        val tcpHdrLen = 20 + tcpOptLen
        val ipHdrLen = if (ipVersion == 6) 40 else 20
        val totalLen = ipHdrLen + tcpHdrLen + payloadLen
        val pkt = ByteArray(totalLen)

        if (ipVersion == 4) {
            pkt[0] = 0x45.toByte()
            pkt[1] = 0
            put16(pkt, 2, totalLen)
            put16(pkt, 4, 0)
            put16(pkt, 6, 0x4000) // DF
            pkt[8] = 64
            pkt[9] = 6
            System.arraycopy(srcIp, 0, pkt, 12, 4)
            System.arraycopy(dstIp, 0, pkt, 16, 4)
            put16(pkt, 10, ipv4Checksum(pkt, 0, 20))
        } else {
            pkt[0] = 0x60.toByte()
            put16(pkt, 4, tcpHdrLen + payloadLen)
            pkt[6] = 6
            pkt[7] = 64
            System.arraycopy(srcIp, 0, pkt, 8, 16)
            System.arraycopy(dstIp, 0, pkt, 24, 16)
        }

        val t = ipHdrLen
        put16(pkt, t, srcPort)
        put16(pkt, t + 2, dstPort)
        put32(pkt, t + 4, seqNum)
        put32(pkt, t + 8, ackNum)
        pkt[t + 12] = ((tcpHdrLen / 4) shl 4).toByte()
        pkt[t + 13] = (flags and 0xFF).toByte()
        put16(pkt, t + 14, windowSize.coerceIn(0, 65535))
        put16(pkt, t + 16, 0) // checksum placeholder
        put16(pkt, t + 18, 0)

        if (includeSynMssOption) {
            // MSS = 1400 (0x0578)
            pkt[t + 20] = 0x02
            pkt[t + 21] = 0x04
            pkt[t + 22] = 0x05
            pkt[t + 23] = 0x78
        }

        if (payload != null && payloadLen > 0) {
            System.arraycopy(payload, payloadOff, pkt, t + tcpHdrLen, payloadLen)
        }

        val csum = transportChecksum(ipVersion, 6, srcIp, dstIp, pkt, t, tcpHdrLen + payloadLen)
        put16(pkt, t + 16, csum)
        return pkt
    }

    /**
     * Builds a UDP/IP packet directed back to the local app (src = remote server, dst = local app).
     */
    fun buildUdpPacket(
        ipVersion: Int,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
        payload: ByteArray,
        payloadOff: Int = 0,
        payloadLen: Int = payload.size
    ): ByteArray {
        val udpLen = 8 + payloadLen
        val ipHdrLen = if (ipVersion == 6) 40 else 20
        val totalLen = ipHdrLen + udpLen
        val pkt = ByteArray(totalLen)

        if (ipVersion == 4) {
            pkt[0] = 0x45.toByte()
            put16(pkt, 2, totalLen)
            put16(pkt, 6, 0x4000)
            pkt[8] = 64
            pkt[9] = 17
            System.arraycopy(srcIp, 0, pkt, 12, 4)
            System.arraycopy(dstIp, 0, pkt, 16, 4)
            put16(pkt, 10, ipv4Checksum(pkt, 0, 20))
        } else {
            pkt[0] = 0x60.toByte()
            put16(pkt, 4, udpLen)
            pkt[6] = 17
            pkt[7] = 64
            System.arraycopy(srcIp, 0, pkt, 8, 16)
            System.arraycopy(dstIp, 0, pkt, 24, 16)
        }

        val u = ipHdrLen
        put16(pkt, u, srcPort)
        put16(pkt, u + 2, dstPort)
        put16(pkt, u + 4, udpLen)
        put16(pkt, u + 6, 0)
        if (payloadLen > 0) {
            System.arraycopy(payload, payloadOff, pkt, u + 8, payloadLen)
        }
        val csum = transportChecksum(ipVersion, 17, srcIp, dstIp, pkt, u, udpLen)
        put16(pkt, u + 6, if (csum == 0 && ipVersion == 6) 0xFFFF else csum)
        return pkt
    }

    private fun ipv4Checksum(buf: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i + 1 < off + len) {
            sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            i += 2
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun transportChecksum(
        ipVersion: Int,
        proto: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        pkt: ByteArray,
        l4Offset: Int,
        l4Len: Int
    ): Int {
        var sum = 0L
        if (ipVersion == 4) {
            for (i in 0 until 4 step 2) {
                sum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
                sum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
            }
            sum += proto.toLong()
            sum += l4Len.toLong()
        } else {
            for (i in 0 until 16 step 2) {
                sum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
                sum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
            }
            sum += (l4Len ushr 16).toLong()
            sum += (l4Len and 0xFFFF).toLong()
            sum += proto.toLong()
        }

        var i = l4Offset
        val end = l4Offset + l4Len
        while (i + 1 < end) {
            sum += ((pkt[i].toInt() and 0xFF) shl 8) or (pkt[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) {
            sum += ((pkt[i].toInt() and 0xFF) shl 8).toLong()
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    /**
     * Extracts the Server Name Indication (SNI) hostname from a TLS ClientHello payload.
     */
    fun extractTlsSni(buf: ByteArray, offset: Int, length: Int): String? {
        val end = minOf(buf.size, offset + length)
        if (offset < 0 || end - offset < 43) return null
        // TLS Record: ContentType=0x16 (Handshake), MajorVersion=0x03
        if (u8(buf, offset) != 0x16 || u8(buf, offset + 1) != 0x03) return null
        val recordLen = u16(buf, offset + 3)
        val recordEnd = minOf(end, offset + 5 + recordLen)
        val hsPos = offset + 5
        if (hsPos + 4 > recordEnd || u8(buf, hsPos) != 0x01) return null // ClientHello

        var p = hsPos + 4 + 2 + 32 // HandshakeHdr(4) + ClientVer(2) + Random(32)
        if (p + 1 > recordEnd) return null
        val sidLen = u8(buf, p)
        p += 1 + sidLen

        if (p + 2 > recordEnd) return null
        val csLen = u16(buf, p)
        p += 2 + csLen

        if (p + 1 > recordEnd) return null
        val compLen = u8(buf, p)
        p += 1 + compLen

        if (p + 2 > recordEnd) return null
        val extTotalLen = u16(buf, p)
        p += 2
        val extEnd = minOf(recordEnd, p + extTotalLen)

        while (p + 4 <= extEnd) {
            val extType = u16(buf, p)
            val extLen = u16(buf, p + 2)
            p += 4
            if (p + extLen > extEnd) break
            if (extType == 0x0000 && extLen >= 5) {
                val listLen = u16(buf, p)
                var sp = p + 2
                val sEnd = minOf(p + extLen, sp + listLen)
                while (sp + 3 <= sEnd) {
                    val nameType = u8(buf, sp)
                    val nameLen = u16(buf, sp + 1)
                    sp += 3
                    if (sp + nameLen > sEnd) break
                    if (nameType == 0 && nameLen in 1..253) {
                        val host = String(buf, sp, nameLen, Charsets.US_ASCII).trim().lowercase()
                        if (host.contains('.') && !host.any { it.isWhitespace() }) {
                            return host
                        }
                    }
                    sp += nameLen
                }
            }
            p += extLen
        }
        return null
    }
    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int): Int = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or
        ((b[i + 1].toLong() and 0xFF) shl 16) or
        ((b[i + 2].toLong() and 0xFF) shl 8) or
        (b[i + 3].toLong() and 0xFF)

    private fun put16(b: ByteArray, i: Int, v: Int) {
        b[i] = ((v ushr 8) and 0xFF).toByte()
        b[i + 1] = (v and 0xFF).toByte()
    }

    private fun put32(b: ByteArray, i: Int, v: Long) {
        b[i] = ((v ushr 24) and 0xFF).toByte()
        b[i + 1] = ((v ushr 16) and 0xFF).toByte()
        b[i + 2] = ((v ushr 8) and 0xFF).toByte()
        b[i + 3] = (v and 0xFF).toByte()
    }
}