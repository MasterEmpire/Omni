package com.omni.plugin.vpn.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.omni.plugin.vpn.engine.DnsSniffer
import com.omni.plugin.vpn.model.AppUsageStats
import com.omni.plugin.vpn.model.BundleCycleMode
import com.omni.plugin.vpn.model.DenyMode
import com.omni.plugin.vpn.model.FilterDecision
import com.omni.plugin.vpn.model.FirewallRule
import com.omni.plugin.vpn.model.NetworkProfile
import com.omni.plugin.vpn.model.PendingConnection
import com.omni.plugin.vpn.model.RuleAction
import com.omni.plugin.vpn.model.UsageHistoryCycle
import com.omni.plugin.vpn.model.UsageTimeframe
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class NonPkgEntry(val pkgKey: String, val appName: String, val uid: Int)

object ServerPatternUtil {
    fun isIpPattern(raw: String): Boolean {
        val s = raw.trim()
        if (s == "*") return true
        val parts = s.split(".")
        if (parts.size != 4) return false
        var seenWild = false
        for (i in parts.indices) {
            if (parts[i] == "*") {
                if (i == 0) return false
                seenWild = true
            } else {
                if (seenWild) return false
                val n = parts[i].toIntOrNull() ?: return false
                if (n !in 0..255) return false
            }
        }
        return true
    }

    fun isHostnamePattern(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.startsWith(".") || s.endsWith(".")) return false
        if (s.contains("*") && (!s.startsWith("*.") || s.substring(1).contains("*"))) return false
        val parts = s.split(".")
        if (parts.any { it.isEmpty() }) return false
        return !parts.all { p -> p.all { it.isDigit() } }
    }

    fun expandIpWildcards(ip: String): List<String> {
        val out = ArrayList<String>(6)
        if (ip.contains(".")) {
            out.add(ip)
            var cur = ip
            var stars = ""
            while (true) {
                val idx = cur.lastIndexOf('.')
                if (idx < 1) break
                cur = cur.substring(0, idx)
                stars += ".*"
                out.add(cur + stars)
            }
        } else if (ip.isNotEmpty()) {
            out.add(ip)
        }
        out.add("*")
        return out
    }

    fun expandHostnameWildcards(hostname: String?): List<String> {
        if (hostname.isNullOrBlank()) return emptyList()
        val out = ArrayList<String>(4)
        var cur = hostname.trim().lowercase()
        out.add(cur)
        while (true) {
            val dot = cur.indexOf('.')
            if (dot < 1) break
            cur = cur.substring(dot + 1)
            if (cur.isEmpty()) break
            out.add("*.$cur")
        }
        return out
    }
}

class VpnDatabase(private val context: Context, dataDirPath: String) {

    private val prefs = context.applicationContext.getSharedPreferences("omni_vpn_prefs", Context.MODE_PRIVATE)
    private val dbFile = resolvePersistentDbFile(context.applicationContext, dataDirPath)
    private val helper = DbHelper(context.applicationContext, dbFile.absolutePath)
    @Volatile private var hostnameRulePresentCache: Boolean? = null
    @Volatile private var vipCache: Set<String>? = null

    private fun resolvePersistentDbFile(appCtx: Context, legacyDirPath: String): File {
        val protectedDb = appCtx.getDatabasePath("vpn_firewall.db").apply { parentFile?.mkdirs() }
        val legacyDb = File(legacyDirPath, "vpn_firewall.db")
        if (!protectedDb.exists() && legacyDb.exists()) {
            try {
                legacyDb.copyTo(protectedDb, overwrite = false)
                for (suffix in listOf("-wal", "-shm", "-journal")) {
                    val side = File(legacyDirPath, "vpn_firewall.db$suffix")
                    if (side.exists()) {
                        side.copyTo(File(protectedDb.absolutePath + suffix), overwrite = true)
                    }
                }
            } catch (_: Exception) {}
        }
        return protectedDb
    }

    private class DbHelper(ctx: Context, path: String) : SQLiteOpenHelper(ctx, path, null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE rules (
                    _id INTEGER PRIMARY KEY AUTOINCREMENT,
                    pkg_key TEXT NOT NULL,
                    pkg2 TEXT,
                    pkg3 TEXT,
                    app_name TEXT NOT NULL,
                    host_pattern TEXT NOT NULL,
                    host_type INTEGER NOT NULL DEFAULT 0,
                    port INTEGER NOT NULL DEFAULT -1,
                    protocol INTEGER NOT NULL DEFAULT 0,
                    wifi_action INTEGER NOT NULL DEFAULT 0,
                    mobile_action INTEGER NOT NULL DEFAULT 0,
                    is_policy INTEGER NOT NULL DEFAULT 0,
                    priority INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE pending (
                    _id INTEGER PRIMARY KEY AUTOINCREMENT,
                    pkg_key TEXT NOT NULL,
                    pkg2 TEXT,
                    pkg3 TEXT,
                    app_name TEXT NOT NULL,
                    all_app_names TEXT NOT NULL,
                    uid INTEGER NOT NULL,
                    server_ip TEXT NOT NULL,
                    server_host TEXT,
                    server_port INTEGER NOT NULL,
                    local_ip TEXT NOT NULL,
                    local_port INTEGER NOT NULL,
                    protocol INTEGER NOT NULL,
                    created_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE non_pkg_apps (
                    _id INTEGER PRIMARY KEY AUTOINCREMENT,
                    pkg_key TEXT UNIQUE NOT NULL,
                    app_name TEXT NOT NULL,
                    uid INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS app_usage (
                    pkg_key TEXT PRIMARY KEY,
                    app_name TEXT NOT NULL,
                    wifi_bytes INTEGER NOT NULL DEFAULT 0,
                    mobile_bytes INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            createV2Tables(db)
            db.execSQL("CREATE INDEX idx_rules_pkg1 ON rules(pkg_key)")
            db.execSQL("CREATE INDEX idx_rules_pkg2 ON rules(pkg2)")
            db.execSQL("CREATE INDEX idx_rules_pkg3 ON rules(pkg3)")
            db.execSQL("CREATE INDEX idx_pend_pkg1 ON pending(pkg_key)")
        }

        private fun createV2Tables(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS app_usage (
                    pkg_key TEXT PRIMARY KEY,
                    app_name TEXT NOT NULL,
                    wifi_bytes INTEGER NOT NULL DEFAULT 0,
                    mobile_bytes INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS vip_apps (
                    pkg_key TEXT PRIMARY KEY,
                    app_name TEXT NOT NULL,
                    added_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS daily_usage (
                    date_key TEXT NOT NULL,
                    pkg_key TEXT NOT NULL,
                    app_name TEXT NOT NULL,
                    wifi_bytes INTEGER NOT NULL DEFAULT 0,
                    mobile_bytes INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY (date_key, pkg_key)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS usage_cycles (
                    _id INTEGER PRIMARY KEY AUTOINCREMENT,
                    label TEXT NOT NULL,
                    cycle_type TEXT NOT NULL,
                    started_at INTEGER NOT NULL,
                    ended_at INTEGER NOT NULL,
                    wifi_bytes INTEGER NOT NULL,
                    mobile_bytes INTEGER NOT NULL,
                    top_apps_summary TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS throttled_apps (
                    pkg_key TEXT PRIMARY KEY,
                    app_name TEXT NOT NULL,
                    kbps INTEGER NOT NULL DEFAULT 0,
                    added_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_daily_date ON daily_usage(date_key)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                createV2Tables(db)
                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val now = System.currentTimeMillis()
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO daily_usage (date_key, pkg_key, app_name, wifi_bytes, mobile_bytes, updated_at)
                    SELECT ?, pkg_key, app_name, wifi_bytes, mobile_bytes, ? FROM app_usage
                    """.trimIndent(),
                    arrayOf(today, now)
                )
            }
        }
    }

    // --- Settings ---
    fun getDenyMode(): DenyMode =
        if (prefs.getString("deny_mode", "RST") == "SILENT_DROP") DenyMode.SILENT_DROP else DenyMode.RST

    fun setDenyMode(mode: DenyMode) {
        prefs.edit().putString("deny_mode", mode.name).apply()
    }

    fun isFilterUdp(): Boolean = prefs.getBoolean("filter_udp", true)
    fun setFilterUdp(enabled: Boolean) { prefs.edit().putBoolean("filter_udp", enabled).apply() }

    fun isBlockIpv6(): Boolean = prefs.getBoolean("block_ipv6", true)
    fun setBlockIpv6(enabled: Boolean) { prefs.edit().putBoolean("block_ipv6", enabled).apply() }

    fun isDnsSniffing(): Boolean = prefs.getBoolean("dns_sniff", true)
    fun setDnsSniffing(enabled: Boolean) { prefs.edit().putBoolean("dns_sniff", enabled).apply() }

    fun isAutoStart(): Boolean = prefs.getBoolean("auto_start", false)
    fun setAutoStart(enabled: Boolean) { prefs.edit().putBoolean("auto_start", enabled).apply() }

    fun isWifiAllowByDefault(): Boolean = prefs.getBoolean("wifi_allow_default", true)
    fun setWifiAllowByDefault(enabled: Boolean) { prefs.edit().putBoolean("wifi_allow_default", enabled).apply() }

    fun wasVpnWanted(): Boolean = prefs.getBoolean("vpn_wanted", false)
    fun setVpnWanted(wanted: Boolean) { prefs.edit().putBoolean("vpn_wanted", wanted).apply() }
    fun isCellularLockdown(): Boolean = prefs.getBoolean("cellular_lockdown", false)
    fun setCellularLockdown(enabled: Boolean) { prefs.edit().putBoolean("cellular_lockdown", enabled).apply() }

    fun getMobileCapMb(): Int = prefs.getInt("mobile_cap_mb", 0)
    fun setMobileCapMb(mb: Int) { prefs.edit().putInt("mobile_cap_mb", mb.coerceAtLeast(0)).apply() }

    fun getMobileCycleBytes(): Long = prefs.getLong("mobile_cycle_bytes", 0L)
    fun setMobileCycleBytes(bytes: Long) { prefs.edit().putLong("mobile_cycle_bytes", bytes.coerceAtLeast(0L)).apply() }

    fun isAutoLockdownOnCap(): Boolean = prefs.getBoolean("auto_lockdown_cap", false)
    fun setAutoLockdownOnCap(enabled: Boolean) { prefs.edit().putBoolean("auto_lockdown_cap", enabled).apply() }
    fun isAutoLockdownTriggered(): Boolean = prefs.getBoolean("auto_lockdown_triggered", false)
    fun setAutoLockdownTriggered(triggered: Boolean) { prefs.edit().putBoolean("auto_lockdown_triggered", triggered).apply() }
    fun isGlobalThrottleEnabled(): Boolean = prefs.getBoolean("global_throttle_enabled", false)
    fun setGlobalThrottleEnabled(enabled: Boolean) { prefs.edit().putBoolean("global_throttle_enabled", enabled).apply() }

    fun getGlobalThrottleKbps(): Int = prefs.getInt("global_throttle_kbps", 35).coerceAtLeast(5)
    fun setGlobalThrottleKbps(kbps: Int) { prefs.edit().putInt("global_throttle_kbps", kbps.coerceIn(5, 5000)).apply() }

    @Synchronized
    fun getThrottledApps(): Map<String, Int> {
        val map = HashMap<String, Int>()
        try {
            helper.readableDatabase.rawQuery("SELECT pkg_key, kbps FROM throttled_apps", null).use { c ->
                while (c.moveToNext()) {
                    map[c.getString(0)] = c.getInt(1)
                }
            }
        } catch (_: Exception) {}
        return map
    }

    @Synchronized
    fun setAppThrottle(packages: List<String>, appName: String, isThrottled: Boolean, kbps: Int = 0) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            if (isThrottled) {
                for (pkg in packages) {
                    val cv = ContentValues().apply {
                        put("pkg_key", pkg)
                        put("app_name", appName)
                        put("kbps", kbps.coerceAtLeast(0))
                        put("added_at", now)
                    }
                    db.insertWithOnConflict("throttled_apps", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            } else {
                for (pkg in packages) {
                    db.delete("throttled_apps", "pkg_key=?", arrayOf(pkg))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getWifiCycleBytes(): Long = prefs.getLong("wifi_cycle_bytes", 0L)
    fun setWifiCycleBytes(bytes: Long) { prefs.edit().putLong("wifi_cycle_bytes", bytes.coerceAtLeast(0L)).apply() }

    fun getBundleCycleMode(): BundleCycleMode {
        val raw = prefs.getString("bundle_cycle_mode", BundleCycleMode.DAILY.name)
        return BundleCycleMode.values().firstOrNull { it.name == raw } ?: BundleCycleMode.DAILY
    }

    fun setBundleCycleMode(mode: BundleCycleMode) {
        val prev = getBundleCycleMode()
        prefs.edit().putString("bundle_cycle_mode", mode.name).apply()
        if (prev != mode) {
            prefs.edit()
                .putString("active_cycle_key", currentCycleKey(mode))
                .putLong("active_cycle_started_at", System.currentTimeMillis())
                .apply()
        }
    }

    private fun todayDateKey(timeMs: Long = System.currentTimeMillis()): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timeMs))
    }

    private fun daysAgoDateKey(daysAgo: Int): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun currentCycleKey(mode: BundleCycleMode, timeMs: Long = System.currentTimeMillis()): String {
        return when (mode) {
            BundleCycleMode.DAILY -> todayDateKey(timeMs)
            BundleCycleMode.WEEKLY -> {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = timeMs
                    firstDayOfWeek = Calendar.MONDAY
                    set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                }
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
            }
            BundleCycleMode.MANUAL -> "manual"
        }
    }

    private fun formatCycleLabel(mode: BundleCycleMode, startedAt: Long, endedAt: Long): String {
        val fmt = SimpleDateFormat("MMM d", Locale.US)
        return when (mode) {
            BundleCycleMode.DAILY -> SimpleDateFormat("EEE, MMM d", Locale.US).format(Date(startedAt))
            BundleCycleMode.WEEKLY -> "Week of ${fmt.format(Date(startedAt))}"
            BundleCycleMode.MANUAL -> "${fmt.format(Date(startedAt))} – ${fmt.format(Date(endedAt))}"
        }
    }

    // --- VIP Emergency List ---
    @Synchronized
    fun getVipPackages(): Set<String> {
        vipCache?.let { return it }
        val set = HashSet<String>()
        helper.readableDatabase.rawQuery("SELECT pkg_key FROM vip_apps", null).use { c ->
            while (c.moveToNext()) {
                set.add(c.getString(0))
            }
        }
        vipCache = set
        return set
    }

    @Synchronized
    fun getVipCount(): Int = getVipPackages().size

    fun isAnyPackageVip(packages: List<String>): Boolean {
        if (packages.isEmpty()) return false
        val set = getVipPackages()
        return packages.any { set.contains(it) }
    }

    @Synchronized
    fun setAppVip(packages: List<String>, appName: String, isVip: Boolean) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            if (isVip) {
                for (pkg in packages) {
                    val cv = ContentValues().apply {
                        put("pkg_key", pkg)
                        put("app_name", appName)
                        put("added_at", now)
                    }
                    db.insertWithOnConflict("vip_apps", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            } else {
                for (pkg in packages) {
                    db.delete("vip_apps", "pkg_key=?", arrayOf(pkg))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        vipCache = null
    }

    @Synchronized
    fun hasHostnameRules(): Boolean {
        hostnameRulePresentCache?.let { return it }
        val exists = helper.readableDatabase.rawQuery(
            "SELECT 1 FROM rules WHERE host_type=1 LIMIT 1",
            null
        ).use { it.moveToFirst() }
        hostnameRulePresentCache = exists
        return exists
    }

    // --- Non-Package Daemon Registry ---
    @Synchronized
    fun recordNonPkgApp(pkgKey: String, appName: String, uid: Int) {
        val db = helper.writableDatabase
        val cv = ContentValues().apply {
            put("pkg_key", pkgKey)
            put("app_name", appName)
            put("uid", uid)
        }
        db.insertWithOnConflict("non_pkg_apps", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun getNonPkgApps(): List<NonPkgEntry> {
        val out = ArrayList<NonPkgEntry>()
        helper.readableDatabase.rawQuery(
            "SELECT pkg_key, app_name, uid FROM non_pkg_apps ORDER BY app_name COLLATE NOCASE ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(NonPkgEntry(c.getString(0), c.getString(1), c.getInt(2)))
            }
        }
        return out
    }

    // --- Rule Mutations ---
    @Synchronized
    fun setAppPolicy(
        packages: List<String>,
        appName: String,
        profile: NetworkProfile?, // null = both
        action: RuleAction
    ) {
        val db = helper.writableDatabase
        val p1 = packages.getOrElse(0) { return }
        val p2 = packages.getOrNull(1)
        val p3 = packages.getOrNull(2)

        val (whereClause, whereArgs) = buildPkgInClause(packages)
        val existingId = db.rawQuery(
            "SELECT _id, wifi_action, mobile_action FROM rules WHERE is_policy=1 AND ($whereClause) LIMIT 1",
            whereArgs
        ).use { c ->
            if (c.moveToFirst()) Triple(c.getLong(0), c.getInt(1), c.getInt(2)) else null
        }

        val cv = ContentValues().apply {
            when (profile) {
                NetworkProfile.WIFI -> put("wifi_action", action.code)
                NetworkProfile.MOBILE -> put("mobile_action", action.code)
                null -> {
                    put("wifi_action", action.code)
                    put("mobile_action", action.code)
                }
            }
        }

        if (existingId != null) {
            val nextWifi = if (profile == NetworkProfile.WIFI || profile == null) action.code else existingId.second
            val nextMob = if (profile == NetworkProfile.MOBILE || profile == null) action.code else existingId.third
            if (nextWifi == 0 && nextMob == 0) {
                db.delete("rules", "_id=?", arrayOf(existingId.first.toString()))
            } else {
                db.update("rules", cv, "_id=?", arrayOf(existingId.first.toString()))
            }
        } else if (action != RuleAction.NONE) {
            cv.apply {
                put("pkg_key", p1)
                put("pkg2", p2)
                put("pkg3", p3)
                put("app_name", appName)
                put("host_pattern", "*")
                put("host_type", 0)
                put("port", -1)
                put("protocol", 0)
                put("is_policy", 1)
                put("priority", 0)
                put("created_at", System.currentTimeMillis())
                if (profile == NetworkProfile.WIFI) put("mobile_action", 0)
                if (profile == NetworkProfile.MOBILE) put("wifi_action", 0)
            }
            db.insert("rules", null, cv)
        }
    }

    @Synchronized
    fun addRule(
        packages: List<String>,
        appName: String,
        hostPattern: String,
        port: Int,
        protocol: Int,
        wifiAction: RuleAction,
        mobileAction: RuleAction,
        priority: Int = 0
    ): Long {
        val cleanHost = hostPattern.trim().ifEmpty { "*" }.lowercase()
        val hostType = if (ServerPatternUtil.isIpPattern(cleanHost)) 0 else 1
        val cv = ContentValues().apply {
            put("pkg_key", packages.getOrElse(0) { "*" })
            put("pkg2", packages.getOrNull(1))
            put("pkg3", packages.getOrNull(2))
            put("app_name", appName)
            put("host_pattern", cleanHost)
            put("host_type", hostType)
            put("port", port)
            put("protocol", protocol)
            put("wifi_action", wifiAction.code)
            put("mobile_action", mobileAction.code)
            put("is_policy", 0)
            put("priority", priority)
            put("created_at", System.currentTimeMillis())
        }
        hostnameRulePresentCache = null
        return helper.writableDatabase.insert("rules", null, cv)
    }

    @Synchronized
    fun updateRuleActions(ruleId: Long, wifiAction: RuleAction, mobileAction: RuleAction) {
        val cv = ContentValues().apply {
            put("wifi_action", wifiAction.code)
            put("mobile_action", mobileAction.code)
        }
        helper.writableDatabase.update("rules", cv, "_id=?", arrayOf(ruleId.toString()))
    }

    @Synchronized
    fun deleteRule(ruleId: Long) {
        hostnameRulePresentCache = null
        helper.writableDatabase.delete("rules", "_id=?", arrayOf(ruleId.toString()))
    }

    @Synchronized
    fun getAllRules(): List<FirewallRule> {
        val list = ArrayList<FirewallRule>()
        helper.readableDatabase.rawQuery(
            "SELECT _id, pkg_key, pkg2, pkg3, app_name, host_pattern, host_type, port, protocol, wifi_action, mobile_action, is_policy, priority, created_at FROM rules ORDER BY priority ASC, is_policy ASC, _id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    FirewallRule(
                        id = c.getLong(0),
                        pkgKey = c.getString(1),
                        pkg2 = c.getString(2),
                        pkg3 = c.getString(3),
                        appName = c.getString(4),
                        hostPattern = c.getString(5),
                        hostType = c.getInt(6),
                        port = c.getInt(7),
                        protocol = c.getInt(8),
                        wifiAction = RuleAction.fromCode(c.getInt(9)),
                        mobileAction = RuleAction.fromCode(c.getInt(10)),
                        isPolicy = c.getInt(11) == 1,
                        priority = c.getInt(12),
                        createdAt = c.getLong(13)
                    )
                )
            }
        }
        return list
    }

    // --- Pending Table ---
    @Synchronized
    fun addPending(
        packages: List<String>,
        appName: String,
        allAppNames: String,
        uid: Int,
        serverIp: String,
        serverHost: String?,
        serverPort: Int,
        localIp: String,
        localPort: Int,
        protocol: Int
    ): Long {
        val p1 = packages.getOrElse(0) { "unknown" }
        val cv = ContentValues().apply {
            put("pkg_key", p1)
            put("pkg2", packages.getOrNull(1))
            put("pkg3", packages.getOrNull(2))
            put("app_name", appName)
            put("all_app_names", allAppNames)
            put("uid", uid)
            put("server_ip", serverIp)
            put("server_host", serverHost)
            put("server_port", serverPort)
            put("local_ip", localIp)
            put("local_port", localPort)
            put("protocol", protocol)
            put("created_at", System.currentTimeMillis())
        }
        return helper.writableDatabase.insert("pending", null, cv)
    }

    @Synchronized
    fun updatePendingHostname(serverIp: String, hostname: String) {
        val cv = ContentValues().apply { put("server_host", hostname) }
        helper.writableDatabase.update(
            "pending",
            cv,
            "server_ip=? AND (server_host IS NULL OR server_host='')",
            arrayOf(serverIp)
        )
    }

    @Synchronized
    fun removePending(id: Long) {
        helper.writableDatabase.delete("pending", "_id=?", arrayOf(id.toString()))
    }

    @Synchronized
    fun removePendingForPackages(packages: List<String>) {
        if (packages.isEmpty()) return
        val (whereClause, args) = buildPkgInClause(packages)
        helper.writableDatabase.delete("pending", whereClause, args)
    }

    @Synchronized
    fun clearAllPending() {
        helper.writableDatabase.delete("pending", null, null)
    }

    @Synchronized
    fun getPendingConnections(): List<PendingConnection> {
        val list = ArrayList<PendingConnection>()
        helper.readableDatabase.rawQuery(
            "SELECT _id, pkg_key, pkg2, pkg3, app_name, all_app_names, uid, server_ip, server_host, server_port, local_ip, local_port, protocol, created_at FROM pending ORDER BY _id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    PendingConnection(
                        id = c.getLong(0),
                        pkgKey = c.getString(1),
                        pkg2 = c.getString(2),
                        pkg3 = c.getString(3),
                        appName = c.getString(4),
                        allAppNames = c.getString(5),
                        uid = c.getInt(6),
                        serverIp = c.getString(7),
                        serverHost = c.getString(8),
                        serverPort = c.getInt(9),
                        localIp = c.getString(10),
                        localPort = c.getInt(11),
                        protocol = c.getInt(12),
                        createdAt = c.getLong(13)
                    )
                )
            }
        }
        return list
    }

    // --- Core Rule Evaluation ---
    @Synchronized
    fun evaluateRule(
        profile: NetworkProfile,
        packages: List<String>,
        serverIp: String,
        serverPort: Int,
        protocol: Int,
        dnsSniffer: DnsSniffer
    ): FilterDecision {
        val lockdownActive = (profile == NetworkProfile.MOBILE && isCellularLockdown())
        if (lockdownActive && !isAnyPackageVip(packages)) {
            return FilterDecision.DENY
        }

        val dnsEntry = dnsSniffer.peek(serverIp)
        val ipWildcards = ServerPatternUtil.expandIpWildcards(serverIp)
        val hostWildcards = if (dnsEntry?.state == DnsSniffer.State.VALID && !dnsEntry.hostname.isNullOrBlank()) {
            ServerPatternUtil.expandHostnameWildcards(dnsEntry.hostname)
        } else {
            emptyList()
        }

        val allHostCandidates = ArrayList<String>(ipWildcards.size + hostWildcards.size)
        allHostCandidates.addAll(ipWildcards)
        allHostCandidates.addAll(hostWildcards)

        val hostSql = when (dnsEntry?.state) {
            DnsSniffer.State.VALID -> {
                val q = allHostCandidates.joinToString(",") { "?" }
                "host_pattern IN ($q)"
            }
            DnsSniffer.State.NXDOMAIN -> {
                val q = ipWildcards.joinToString(",") { "?" }
                "(host_type=0 AND host_pattern IN ($q))"
            }
            else -> {
                val q = ipWildcards.joinToString(",") { "?" }
                "(host_type=1 OR (host_type=0 AND host_pattern IN ($q)))"
            }
        }

        val (pkgSql, pkgArgs) = if (packages.isEmpty()) {
            "(pkg_key='*')" to emptyArray()
        } else {
            val (inSql, inArgs) = buildPkgInClause(packages)
            "(pkg_key='*' OR ($inSql))" to inArgs
        }

        val col = if (profile == NetworkProfile.WIFI) "wifi_action" else "mobile_action"
        val args = ArrayList<String>(pkgArgs.size + 4 + allHostCandidates.size)
        args.addAll(pkgArgs)
        args.add(serverPort.toString())
        args.add(protocol.toString())
        if (dnsEntry?.state == DnsSniffer.State.VALID) {
            args.addAll(allHostCandidates)
        } else {
            args.addAll(ipWildcards)
        }

        // Note precedence: priority ASC (pre=-10, app=0, post=10), then is_policy ASC (custom=0 beats policy=1)
        val sql = """
            SELECT $col, host_type
            FROM rules
            WHERE $pkgSql
              AND $col IN (1, 2)
              AND (port = -1 OR port = ?)
              AND (protocol = 0 OR protocol = ?)
              AND $hostSql
            ORDER BY priority ASC, is_policy ASC, _id ASC
            LIMIT 1
        """.trimIndent()

        helper.readableDatabase.rawQuery(sql, args.toTypedArray()).use { c ->
            if (c.moveToFirst()) {
                val actionCode = c.getInt(0)
                val hostType = c.getInt(1)
                if (hostType == 1) {
                    when (dnsEntry?.state) {
                        null -> return FilterDecision.WAIT_DNS
                        DnsSniffer.State.ERROR -> return FilterDecision.DENY
                        else -> {}
                    }
                }
                return if (actionCode == 1) FilterDecision.ALLOW else FilterDecision.DENY
            }
        }

        if (profile == NetworkProfile.WIFI && isWifiAllowByDefault()) {
            return FilterDecision.ALLOW
        }

        if (lockdownActive) {
            return if (isAnyPackageVip(packages)) FilterDecision.ALLOW else FilterDecision.DENY
        }

        // No rule matched -> check pending table
        if (packages.isNotEmpty()) {
            val (inSql, inArgs) = buildPkgInClause(packages)
            val pArgs = inArgs + arrayOf(serverIp, serverPort.toString(), protocol.toString())
            helper.readableDatabase.rawQuery(
                "SELECT _id FROM pending WHERE ($inSql) AND server_ip=? AND server_port=? AND protocol=? LIMIT 1",
                pArgs
            ).use { c ->
                return if (c.moveToFirst()) FilterDecision.PENDING_DUP else FilterDecision.PENDING_NEW
            }
        }
        return FilterDecision.PENDING_NEW
    }

    // --- Bandwidth Usage Totals ---
    @Synchronized
    fun loadAppUsageTotals(): Map<String, Pair<Long, Long>> {
        val out = HashMap<String, Pair<Long, Long>>()
        helper.readableDatabase.rawQuery(
            "SELECT pkg_key, wifi_bytes, mobile_bytes FROM app_usage",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out[c.getString(0)] = c.getLong(1) to c.getLong(2)
            }
        }
        return out
    }
    @Synchronized
    fun loadAppUsageNames(): Map<String, String> {
        val out = HashMap<String, String>()
        helper.readableDatabase.rawQuery(
            "SELECT pkg_key, app_name FROM app_usage",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out[c.getString(0)] = c.getString(1)
            }
        }
        return out
    }

    @Synchronized
    fun saveAppUsageTotals(usageDeltas: Map<String, Triple<String, Long, Long>>) {
        if (usageDeltas.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val today = todayDateKey(now)
            for ((pkg, triple) in usageDeltas) {
                val appName = triple.first
                val wifiDelta = triple.second
                val mobDelta = triple.third
                if (wifiDelta == 0L && mobDelta == 0L) continue

                db.execSQL(
                    """
                    INSERT INTO app_usage (pkg_key, app_name, wifi_bytes, mobile_bytes, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(pkg_key) DO UPDATE SET
                        app_name = excluded.app_name,
                        wifi_bytes = wifi_bytes + excluded.wifi_bytes,
                        mobile_bytes = mobile_bytes + excluded.mobile_bytes,
                        updated_at = excluded.updated_at
                    """.trimIndent(),
                    arrayOf(pkg, appName, wifiDelta, mobDelta, now)
                )

                db.execSQL(
                    """
                    INSERT INTO daily_usage (date_key, pkg_key, app_name, wifi_bytes, mobile_bytes, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(date_key, pkg_key) DO UPDATE SET
                        app_name = excluded.app_name,
                        wifi_bytes = wifi_bytes + excluded.wifi_bytes,
                        mobile_bytes = mobile_bytes + excluded.mobile_bytes,
                        updated_at = excluded.updated_at
                    """.trimIndent(),
                    arrayOf(today, pkg, appName, wifiDelta, mobDelta, now)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun getTodayTotalBytes(): Long {
        val today = todayDateKey()
        helper.readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(wifi_bytes + mobile_bytes), 0) FROM daily_usage WHERE date_key=?",
            arrayOf(today)
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    @Synchronized
    fun getUsageByTimeframe(timeframe: UsageTimeframe): List<AppUsageStats> {
        val list = ArrayList<AppUsageStats>()
        val sql: String
        val args: Array<String>?
        when (timeframe) {
            UsageTimeframe.TODAY -> {
                sql = "SELECT pkg_key, MAX(app_name), SUM(wifi_bytes), SUM(mobile_bytes) FROM daily_usage WHERE date_key=? GROUP BY pkg_key"
                args = arrayOf(todayDateKey())
            }
            UsageTimeframe.WEEK -> {
                sql = "SELECT pkg_key, MAX(app_name), SUM(wifi_bytes), SUM(mobile_bytes) FROM daily_usage WHERE date_key>=? GROUP BY pkg_key"
                args = arrayOf(daysAgoDateKey(6))
            }
            UsageTimeframe.MONTH -> {
                sql = "SELECT pkg_key, MAX(app_name), SUM(wifi_bytes), SUM(mobile_bytes) FROM daily_usage WHERE date_key>=? GROUP BY pkg_key"
                args = arrayOf(daysAgoDateKey(29))
            }
            else -> {
                sql = "SELECT pkg_key, MAX(app_name), SUM(wifi_bytes), SUM(mobile_bytes) FROM daily_usage GROUP BY pkg_key"
                args = null
            }
        }
        helper.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val wifi = c.getLong(2)
                val mob = c.getLong(3)
                if (wifi + mob <= 0L) continue
                list.add(
                    AppUsageStats(
                        pkgKey = c.getString(0),
                        appName = c.getString(1),
                        totalWifiBytes = wifi,
                        totalMobileBytes = mob
                    )
                )
            }
        }
        return list.sortedWith(
            compareByDescending<AppUsageStats> { it.totalBytes }
                .thenBy { it.appName.lowercase() }
        )
    }

    @Synchronized
    fun getHistoryCycles(): List<UsageHistoryCycle> {
        val out = ArrayList<UsageHistoryCycle>()
        helper.readableDatabase.rawQuery(
            "SELECT _id, label, cycle_type, started_at, ended_at, wifi_bytes, mobile_bytes, top_apps_summary FROM usage_cycles ORDER BY ended_at DESC LIMIT 60",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    UsageHistoryCycle(
                        id = c.getLong(0),
                        label = c.getString(1),
                        cycleType = c.getString(2),
                        startedAt = c.getLong(3),
                        endedAt = c.getLong(4),
                        wifiBytes = c.getLong(5),
                        mobileBytes = c.getLong(6),
                        topAppsSummary = c.getString(7)
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun deleteHistoryCycle(id: Long) {
        helper.writableDatabase.delete("usage_cycles", "_id=?", arrayOf(id.toString()))
    }

    /**
     * Checks if the phone's local clock has crossed into a new Daily or Weekly cycle.
     * Returns true if a rollover occurred (and auto-unlocks cap-triggered lockdown if needed).
     */
    @Synchronized
    fun checkAndRolloverCycle(): Pair<Boolean, Boolean> {
        val mode = getBundleCycleMode()
        val now = System.currentTimeMillis()
        val curKey = currentCycleKey(mode, now)
        val savedKey = prefs.getString("active_cycle_key", null)
        val savedStart = prefs.getLong("active_cycle_started_at", now)

        if (savedKey == null) {
            prefs.edit()
                .putString("active_cycle_key", curKey)
                .putLong("active_cycle_started_at", now)
                .apply()
            return false to false
        }

        if (mode == BundleCycleMode.MANUAL || savedKey == curKey) {
            return false to false
        }

        archiveCycleInternal(mode, savedStart, now, curKey)
        val unlockedLockdown = if (isAutoLockdownTriggered() && isCellularLockdown()) {
            setCellularLockdown(false)
            setAutoLockdownTriggered(false)
            true
        } else {
            setAutoLockdownTriggered(false)
            false
        }
        return true to unlockedLockdown
    }

    @Synchronized
    fun archiveAndResetCycle(manual: Boolean = true) {
        val mode = if (manual) BundleCycleMode.MANUAL else getBundleCycleMode()
        val now = System.currentTimeMillis()
        val savedStart = prefs.getLong("active_cycle_started_at", now)
        val curKey = currentCycleKey(getBundleCycleMode(), now)
        archiveCycleInternal(mode, savedStart, now, curKey)
        if (isAutoLockdownTriggered() && isCellularLockdown()) {
            setCellularLockdown(false)
        }
        setAutoLockdownTriggered(false)
    }

    private fun archiveCycleInternal(mode: BundleCycleMode, startedAt: Long, endedAt: Long, nextKey: String) {
        val wifiTotal = getWifiCycleBytes()
        val mobTotal = getMobileCycleBytes()
        if (wifiTotal > 0L || mobTotal > 0L) {
            val startDate = todayDateKey(startedAt)
            val endDate = todayDateKey(endedAt)
            val topList = ArrayList<String>(4)
            helper.readableDatabase.rawQuery(
                "SELECT app_name, SUM(wifi_bytes + mobile_bytes) AS tot FROM daily_usage WHERE date_key>=? AND date_key<=? GROUP BY pkg_key ORDER BY tot DESC LIMIT 3",
                arrayOf(startDate, endDate)
            ).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0)
                    val b = c.getLong(1)
                    if (b > 0L) {
                        val bStr = when {
                            b < 1024L * 1024L -> "${b / 1024L}KB"
                            b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1fMB", b / (1024.0 * 1024.0))
                            else -> String.format(Locale.US, "%.2fGB", b / (1024.0 * 1024.0 * 1024.0))
                        }
                        topList.add("$name ($bStr)")
                    }
                }
            }
            val cv = ContentValues().apply {
                put("label", formatCycleLabel(mode, startedAt, endedAt))
                put("cycle_type", mode.name)
                put("started_at", startedAt)
                put("ended_at", endedAt)
                put("wifi_bytes", wifiTotal)
                put("mobile_bytes", mobTotal)
                put("top_apps_summary", topList.joinToString(" • ").ifEmpty { "No top apps" })
            }
            helper.writableDatabase.insert("usage_cycles", null, cv)
        }

        prefs.edit()
            .putLong("mobile_cycle_bytes", 0L)
            .putLong("wifi_cycle_bytes", 0L)
            .putString("active_cycle_key", nextKey)
            .putLong("active_cycle_started_at", endedAt)
            .apply()
    }

    @Synchronized
    fun clearAppUsageHistory() {
        helper.writableDatabase.delete("app_usage", null, null)
        helper.writableDatabase.delete("daily_usage", null, null)
        helper.writableDatabase.delete("usage_cycles", null, null)
        prefs.edit()
            .putLong("mobile_cycle_bytes", 0L)
            .putLong("wifi_cycle_bytes", 0L)
            .putLong("active_cycle_started_at", System.currentTimeMillis())
            .apply()
    }
    // --- Export / Import ---
    @Synchronized
    fun exportRulesJson(): String {
        val arr = JSONArray()
        for (r in getAllRules()) {
            arr.put(JSONObject().apply {
                put("pkgKey", r.pkgKey)
                if (r.pkg2 != null) put("pkg2", r.pkg2)
                if (r.pkg3 != null) put("pkg3", r.pkg3)
                put("appName", r.appName)
                put("hostPattern", r.hostPattern)
                put("hostType", r.hostType)
                put("port", r.port)
                put("protocol", r.protocol)
                put("wifiAction", r.wifiAction.code)
                put("mobileAction", r.mobileAction.code)
                put("isPolicy", r.isPolicy)
                put("priority", r.priority)
            })
        }
        val settingsObj = JSONObject().apply {
            put("denyMode", getDenyMode().name)
            put("filterUdp", isFilterUdp())
            put("blockIpv6", isBlockIpv6())
            put("dnsSniffing", isDnsSniffing())
            put("autoStart", isAutoStart())
            put("wifiAllowByDefault", isWifiAllowByDefault())
        }
        return JSONObject()
            .put("version", 2)
            .put("settings", settingsObj)
            .put("rules", arr)
            .toString(2)
    }

    @Synchronized
    fun importRulesJson(rawJson: String): Int {
        val root = JSONObject(rawJson)
        root.optJSONObject("settings")?.let { s ->
            val dm = if (s.optString("denyMode") == "SILENT_DROP") DenyMode.SILENT_DROP else DenyMode.RST
            setDenyMode(dm)
            if (s.has("filterUdp")) setFilterUdp(s.optBoolean("filterUdp", true))
            if (s.has("blockIpv6")) setBlockIpv6(s.optBoolean("blockIpv6", true))
            if (s.has("dnsSniffing")) setDnsSniffing(s.optBoolean("dnsSniffing", true))
            if (s.has("autoStart")) setAutoStart(s.optBoolean("autoStart", false))
            if (s.has("wifiAllowByDefault")) setWifiAllowByDefault(s.optBoolean("wifiAllowByDefault", true))
        }
        val arr = root.getJSONArray("rules")
        val db = helper.writableDatabase
        var count = 0
        db.beginTransaction()
        try {
            db.delete("rules", null, null)
            val now = System.currentTimeMillis()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cv = ContentValues().apply {
                    put("pkg_key", o.getString("pkgKey"))
                    put("pkg2", if (o.isNull("pkg2")) null else o.optString("pkg2"))
                    put("pkg3", if (o.isNull("pkg3")) null else o.optString("pkg3"))
                    put("app_name", o.optString("appName", o.getString("pkgKey")))
                    put("host_pattern", o.optString("hostPattern", "*"))
                    put("host_type", o.optInt("hostType", 0))
                    put("port", o.optInt("port", -1))
                    put("protocol", o.optInt("protocol", 0))
                    put("wifi_action", o.optInt("wifiAction", 0))
                    put("mobile_action", o.optInt("mobileAction", 0))
                    put("is_policy", if (o.optBoolean("isPolicy", false)) 1 else 0)
                    put("priority", o.optInt("priority", 0))
                    put("created_at", now)
                }
                db.insert("rules", null, cv)
                count++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        hostnameRulePresentCache = null
        return count
    }

    private fun buildPkgInClause(packages: List<String>): Pair<String, Array<String>> {
        val capped = packages.take(3)
        val placeholders = capped.joinToString(",") { "?" }
        val sql = "(pkg_key IN ($placeholders) OR pkg2 IN ($placeholders) OR pkg3 IN ($placeholders))"
        val args = ArrayList<String>(capped.size * 3)
        repeat(3) { args.addAll(capped) }
        return sql to args.toTypedArray()
    }
}