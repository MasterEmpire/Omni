package com.omni.plugin.vpn.policy

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.LruCache
import com.omni.plugin.vpn.db.VpnDatabase
import com.omni.plugin.vpn.model.AppPolicyItem
import com.omni.plugin.vpn.model.FirewallRule
import com.omni.plugin.vpn.model.NetworkProfile
import com.omni.plugin.vpn.model.RuleAction
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

data class UidAppInfo(
    val uid: Int,
    val leaderAppName: String,
    val allAppNames: String,
    val packages: List<String>,
    val isNonPkg: Boolean
)

class AppAttribution(private val context: Context, private val db: VpnDatabase) {

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val pm = context.packageManager
    private val uidCache = ConcurrentHashMap<Int, UidAppInfo>()
    private val iconCache = LruCache<String, Bitmap>(80)

    fun clearCache() {
        uidCache.clear()
    }

    fun resolveCurrentProfile(): NetworkProfile {
        val net = cm.activeNetwork ?: return NetworkProfile.WIFI
        val caps = cm.getNetworkCapabilities(net) ?: return NetworkProfile.WIFI
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkProfile.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkProfile.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkProfile.MOBILE
            else -> NetworkProfile.WIFI
        }
    }

    fun registerNetworkCallback(onProfileChanged: (NetworkProfile) -> Unit): ConnectivityManager.NetworkCallback {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onProfileChanged(resolveCurrentProfile())
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val p = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkProfile.WIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkProfile.MOBILE
                    else -> resolveCurrentProfile()
                }
                onProfileChanged(p)
            }

            override fun onLost(network: Network) {
                onProfileChanged(resolveCurrentProfile())
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
        } catch (_: Exception) {}
        return cb
    }

    fun unregisterNetworkCallback(cb: ConnectivityManager.NetworkCallback) {
        try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {}
    }

    fun resolveConnectionOwnerUid(
        proto: Int,
        localIp: ByteArray,
        localPort: Int,
        remoteIp: ByteArray,
        remotePort: Int
    ): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return try {
                val local = InetSocketAddress(InetAddress.getByAddress(localIp), localPort)
                val remote = InetSocketAddress(InetAddress.getByAddress(remoteIp), remotePort)
                cm.getConnectionOwnerUid(proto, local, remote)
            } catch (_: Exception) {
                -1
            }
        }
        return findUidFromProc(proto, localIp, localPort, remoteIp, remotePort)
    }

    fun isConnectionAlive(
        proto: Int,
        localIp: ByteArray,
        localPort: Int,
        remoteIp: ByteArray,
        remotePort: Int
    ): Boolean {
        val uid = resolveConnectionOwnerUid(proto, localIp, localPort, remoteIp, remotePort)
        return uid >= 0
    }

    fun resolveAppInfo(uid: Int): UidAppInfo {
        if (uid <= 0) {
            return UidAppInfo(0, "System (root)", "System (root)", listOf("root.uid=0"), true)
        }
        uidCache[uid]?.let { return it }

        val pkgs = try { pm.getPackagesForUid(uid) } catch (_: Exception) { null }
        val info = if (!pkgs.isNullOrEmpty()) {
            val pairs = pkgs.mapNotNull { pkg ->
                try {
                    val ai = pm.getApplicationInfo(pkg, 0)
                    val label = pm.getApplicationLabel(ai).toString().ifBlank { pkg }
                    label to pkg
                } catch (_: Exception) {
                    pkg to pkg
                }
            }.sortedWith(compareBy<Pair<String, String>>({ it.first.lowercase() }, { it.second.lowercase() }))

            UidAppInfo(
                uid = uid,
                leaderAppName = pairs.firstOrNull()?.first ?: "UID $uid",
                allAppNames = pairs.joinToString(", ") { it.first },
                packages = pairs.map { it.second },
                isNonPkg = false
            )
        } else {
            val sysName = try { pm.getNameForUid(uid) } catch (_: Exception) { null }
            val cleanName = sysName?.substringBefore(':')?.takeIf { it.isNotBlank() } ?: "uid_$uid"
            val pkgKey = "nonpkg.$cleanName"
            db.recordNonPkgApp(pkgKey, cleanName, uid)
            UidAppInfo(
                uid = uid,
                leaderAppName = cleanName,
                allAppNames = cleanName,
                packages = listOf(pkgKey),
                isNonPkg = true
            )
        }
        uidCache[uid] = info
        return info
    }

    fun getAppIcon(pkgName: String): Bitmap? {
        if (pkgName.startsWith("nonpkg.") || pkgName.startsWith("root.") || pkgName == "*") return null
        iconCache.get(pkgName)?.let { return it }
        return try {
            val drawable = pm.getApplicationIcon(pkgName)
            val bmp = if (drawable is BitmapDrawable && drawable.bitmap != null) {
                Bitmap.createScaledBitmap(drawable.bitmap, 96, 96, true)
            } else {
                val out = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                drawable.setBounds(0, 0, 96, 96)
                drawable.draw(canvas)
                out
            }
            iconCache.put(pkgName, bmp)
            bmp
        } catch (_: Exception) {
            null
        }
    }

    fun loadAllAppItems(): List<AppPolicyItem> {
        val rules = db.getAllRules().filter { it.pkgKey != "*" }
        val vipSet = db.getVipPackages()
        val throttleMap = db.getThrottledApps()
        val installed = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            }
        } catch (_: Exception) {
            emptyList()
        }

        val byUid = LinkedHashMap<Int, MutableList<Pair<String, Triple<String, Boolean, Boolean>>>>()
        for (pi in installed) {
            val ai = pi.applicationInfo ?: continue
            if (pi.packageName == context.packageName) continue
            val uid = ai.uid
            val hasNet = pi.requestedPermissions?.any { it == Manifest.permission.INTERNET } == true
            val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = try { pm.getApplicationLabel(ai).toString().ifBlank { pi.packageName } } catch (_: Exception) { pi.packageName }
            byUid.getOrPut(uid) { mutableListOf() }.add(pi.packageName to Triple(label, hasNet, isSys))
        }

        val items = ArrayList<AppPolicyItem>()
        val mappedPkgs = HashSet<String>()

        for ((uid, pkgEntries) in byUid) {
            val sorted = pkgEntries.sortedBy { it.second.first.lowercase() }
            val pkgs = sorted.map { it.first }
            val hasNet = sorted.any { it.second.second }
            val isSys = sorted.all { it.second.third }
            val matchingRules = rules.filter { r -> pkgs.any { it == r.pkgKey || it == r.pkg2 || it == r.pkg3 } }
            if (!hasNet && matchingRules.isEmpty()) continue

            pkgs.forEach { mappedPkgs.add(it) }
            val policy = matchingRules.firstOrNull { it.isPolicy }
            val customs = matchingRules.filter { !it.isPolicy }
            val displayName = if (sorted.size == 1) {
                sorted[0].second.first
            } else {
                "${sorted[0].second.first} (+${sorted.size - 1})"
            }

            items.add(
                AppPolicyItem(
                    uid = uid,
                    appName = displayName,
                    leaderPkg = pkgs.first(),
                    packages = pkgs,
                    isSystem = isSys,
                    wifiAction = policy?.wifiAction ?: RuleAction.NONE,
                    mobileAction = policy?.mobileAction ?: RuleAction.NONE,
                    customRules = customs,
                    iconBitmap = getAppIcon(pkgs.first()),
                    isVip = pkgs.any { vipSet.contains(it) },
                    isThrottled = pkgs.any { throttleMap.containsKey(it) },
                    throttleKbps = pkgs.mapNotNull { throttleMap[it] }.firstOrNull() ?: 0
                )
            )
        }

        // Non-package daemons + root
        val nonPkgs = db.getNonPkgApps().toMutableList()
        if (nonPkgs.none { it.pkgKey == "root.uid=0" }) {
            nonPkgs.add(com.omni.plugin.vpn.db.NonPkgEntry("root.uid=0", "System (root)", 0))
        }
        for (np in nonPkgs) {
            if (mappedPkgs.contains(np.pkgKey)) continue
            mappedPkgs.add(np.pkgKey)
            val matchingRules = rules.filter { it.pkgKey == np.pkgKey }
            val policy = matchingRules.firstOrNull { it.isPolicy }
            val customs = matchingRules.filter { !it.isPolicy }
            items.add(
                AppPolicyItem(
                    uid = np.uid,
                    appName = np.appName,
                    leaderPkg = np.pkgKey,
                    packages = listOf(np.pkgKey),
                    isSystem = true,
                    wifiAction = policy?.wifiAction ?: RuleAction.NONE,
                    mobileAction = policy?.mobileAction ?: RuleAction.NONE,
                    customRules = customs,
                    iconBitmap = null,
                    isVip = vipSet.contains(np.pkgKey),
                    isThrottled = throttleMap.containsKey(np.pkgKey),
                    throttleKbps = throttleMap[np.pkgKey] ?: 0
                )
            )
        }

        return items.sortedBy { it.appName.lowercase() }
    }

    private fun findUidFromProc(
        proto: Int,
        localIp: ByteArray,
        localPort: Int,
        remoteIp: ByteArray,
        remotePort: Int
    ): Int {
        val paths = when (proto) {
            6 -> listOf("/proc/net/tcp", "/proc/net/tcp6")
            17 -> listOf("/proc/net/udp", "/proc/net/udp6")
            else -> return -1
        }
        val portHex = "%04X".format(localPort)
        for (p in paths) {
            try {
                val file = File(p)
                if (!file.canRead()) continue
                val lines = file.readLines()
                for (i in 1 until lines.size) {
                    val cols = lines[i].trim().split(Regex("\\s+"))
                    if (cols.size < 8) continue
                    val localParts = cols[1].split(":")
                    if (localParts.size != 2) continue
                    if (!localParts[1].equals(portHex, ignoreCase = true)) continue
                    val uid = cols[7].toIntOrNull() ?: continue
                    return uid
                }
            } catch (_: Exception) {}
        }
        return -1
    }
}