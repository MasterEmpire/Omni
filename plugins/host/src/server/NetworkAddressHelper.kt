package com.omni.plugin.host.server

import com.omni.plugin.host.model.NetworkEndpoint
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

object NetworkAddressHelper {

    private val IGNORED_IFACE_PREFIXES = listOf(
        "lo", "tun", "tap", "ppp", "rmnet", "ccmni", "v4-rmnet", "pdp", "dummy", "ifb"
    )

    fun discoverEndpoints(): List<NetworkEndpoint> {
        val result = ArrayList<NetworkEndpoint>()
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (ni in interfaces) {
                val name = ni.name.lowercase()
                if (!ni.isUp || ni.isLoopback || ni.isPointToPoint) continue
                if (IGNORED_IFACE_PREFIXES.any { name.startsWith(it) }) continue

                val addrs = Collections.list(ni.inetAddresses)
                for (addr in addrs) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip == "10.0.8.1" || ip.startsWith("169.254.")) continue
                        if (!isPrivateLanIp(ip)) continue

                        val (label, isHotspot) = classifyInterface(name, ip)
                        result.add(
                            NetworkEndpoint(
                                label = label,
                                ip = ip,
                                interfaceName = ni.name,
                                isHotspotLikely = isHotspot
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {}

        return result.sortedWith(
            compareByDescending<NetworkEndpoint> { it.isHotspotLikely }
                .thenBy { it.label }
        )
    }

    private fun classifyInterface(ifName: String, ip: String): Pair<String, Boolean> {
        return when {
            ifName.startsWith("rndis") || ifName.startsWith("usb") || ifName.startsWith("ncm") ->
                "USB Tethering" to false
            ifName.startsWith("ap") || ifName.startsWith("swlan") || ifName.startsWith("softap") ->
                "Hotspot" to true
            ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.") ->
                "Hotspot" to true
            ifName.startsWith("wlan") || ifName.startsWith("eth") ->
                "Wi-Fi / LAN" to false
            else ->
                "Local Network ($ifName)" to false
        }
    }

    private fun isPrivateLanIp(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }
}