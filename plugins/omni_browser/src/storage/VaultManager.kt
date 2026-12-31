package com.omni.plugin.browser.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.models.BrowserProfile
import com.omni.plugin.browser.models.BrowserTab
import com.omni.plugin.browser.models.ShortcutItem
import com.omni.plugin.browser.utils.normalizeLocalFilePath
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BrowserConfig(
    val apiKey: String = "",
    val autoSolve: Boolean = true,
    val forceDark: Boolean = false,
    val localPort: Int = 8080,
    val erudaEnabled: Boolean = false,
    val desktopMode: Boolean = false,
    val backgroundAudio: Boolean = true,
    val dataSaverMode: String = "MEDIUM",
    val filePickerProvider: String = "NEXUS",
    val blockAiStudioBack: Boolean = true,
    val geminiApiKey: String = "",
    val autoReadAloud: Boolean = false,
    val geminiVoiceName: String = "Default",
    val readAloudEnabled: Boolean = true,
    val showReadAloudPill: Boolean = true,
    val groqApiKey: String = "",
    val showAiNavArrows: Boolean = true,
    val aiNavArrowOffsetX: Float = 0f,
    val aiNavArrowOffsetY: Float = 0f,
    val activeMenuItems: List<String> = emptyList(),
    val hiddenMenuItems: List<String> = emptyList()
)
data class LocalAppBackupEntry(
    val id: String,
    val fileName: String,
    val timestamp: Long,
    val sizeBytes: Long,
    val reason: String
)

data class VaultRestoreData(
    val profiles: List<BrowserProfile>? = null,
    val shortcuts: List<ShortcutItem>? = null,
    val tabs: List<BrowserTab>? = null,
    val activeTabId: String? = null,
    val selectedProfileId: String? = null,
    val solverApiKey: String? = null,
    val autoSolveEnabled: Boolean? = null,
    val systemPresets: List<com.omni.plugin.browser.models.SystemInstructionPreset>? = null,
    val smartNotes: List<com.omni.plugin.browser.models.SmartNote>? = null,
    val forceDark: Boolean? = null,
    val localPort: Int? = null,
    val activeMenuItems: List<String>? = null,
    val hiddenMenuItems: List<String>? = null,
    val bottomBarItems: List<String>? = null,
    val topBarItems: List<String>? = null,
    val topLeftItems: List<String>? = null,
    val playbooks: List<com.omni.plugin.browser.models.StudioPlaybook>? = null
)

data class MenuLayoutConfig(
    val activeMenuItems: List<String> = emptyList(),
    val hiddenMenuItems: List<String> = emptyList(),
    val bottomBarItems: List<String> = emptyList(),
    val topBarItems: List<String> = emptyList(),
    val topLeftItems: List<String> = emptyList(),
    val hasTopBar: Boolean = false,
    val hasTopLeft: Boolean = false
)
val DEFAULT_VOCAB_TOPICS = listOf(
    "Everyday Idioms",
    "Phrasal Verbs",
    "Sharp & Persuasive",
    "Tech & Coding",
    "Natural Slang"
)

data class VocabDeckSnapshot(
    val cards: List<com.omni.plugin.browser.models.VocabCard>,
    val seenPhrases: Set<String>,
    val selectedTopic: String,
    val topics: List<String> = DEFAULT_VOCAB_TOPICS,
    val rotateIndex: Int = 0,
    val reviewDateKey: String = "",
    val reviewsToday: Int = 0
)

fun partitionVocabCardsForStorage(
    cards: List<com.omni.plugin.browser.models.VocabCard>,
    maxTotal: Int = 1500
): Pair<List<com.omni.plugin.browser.models.VocabCard>, List<com.omni.plugin.browser.models.VocabCard>> {
    val ordered = (
        cards.filter { it.isFavorite } +
        cards.filter { !it.isFavorite && it.status != "MASTERED" } +
        cards.filter { !it.isFavorite && it.status == "MASTERED" }.sortedByDescending { it.createdAt }
    ).distinctBy { it.id }

    return if (ordered.size <= maxTotal) {
        Pair(ordered, emptyList())
    } else {
        Pair(ordered.take(maxTotal), ordered.drop(maxTotal))
    }
}

class VaultManager(
    private val context: Context,
    private val bridge: HostBridge
) {
    companion object {
        private val mirrorExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
        private val analyticsLock = Any()

        @Volatile
        var onAnalyticsUpdatedListener: ((Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics>) -> Unit)? = null

        fun recordTabOpened(
            context: Context,
            bridge: HostBridge,
            profileId: String
        ): Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics> {
            val today = com.omni.plugin.browser.utils.getAnalyticsTodayKey()
            synchronized(analyticsLock) {
                val vault = VaultManager(context, bridge)
                val map = vault.loadAiAnalytics().toMutableMap()
                val cur = map[profileId] ?: com.omni.plugin.browser.models.ProfileAiAnalytics(profileId = profileId)
                val existingToday = cur.dailyHistory[today] ?: com.omni.plugin.browser.models.DailyAiStats(date = today)
                val updatedToday = existingToday.copy(tabsOpened = existingToday.tabsOpened + 1)
                val updated = cur.copy(
                    tabsOpenedToday = updatedToday.tabsOpened,
                    promptsSentToday = updatedToday.prompts,
                    totalTabsLifetime = cur.totalTabsLifetime + 1,
                    lastActiveDay = today,
                    dailyHistory = cur.dailyHistory + (today to updatedToday)
                )
                map[profileId] = updated
                vault.saveAiAnalytics(map)
                onAnalyticsUpdatedListener?.invoke(map)
                return map
            }
        }

        fun recordPrompt(
            context: Context,
            bridge: HostBridge,
            profileId: String,
            isHeadless: Boolean = false
        ): Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics> {
            val today = com.omni.plugin.browser.utils.getAnalyticsTodayKey()
            val now = System.currentTimeMillis()
            synchronized(analyticsLock) {
                val vault = VaultManager(context, bridge)
                val map = vault.loadAiAnalytics().toMutableMap()
                val cur = map[profileId] ?: com.omni.plugin.browser.models.ProfileAiAnalytics(profileId = profileId)
                val existingToday = cur.dailyHistory[today] ?: com.omni.plugin.browser.models.DailyAiStats(date = today)
                val updatedToday = existingToday.copy(
                    prompts = existingToday.prompts + 1,
                    headlessPrompts = existingToday.headlessPrompts + if (isHeadless) 1 else 0
                )
                val updated = cur.copy(
                    tabsOpenedToday = updatedToday.tabsOpened,
                    promptsSentToday = updatedToday.prompts,
                    totalPromptsLifetime = cur.totalPromptsLifetime + 1,
                    lastPromptTimestamp = now,
                    lastActiveDay = today,
                    dailyHistory = cur.dailyHistory + (today to updatedToday)
                )
                map[profileId] = updated
                vault.saveAiAnalytics(map)
                onAnalyticsUpdatedListener?.invoke(map)
                return map
            }
        }

        fun recordQuotaHit(
            context: Context,
            bridge: HostBridge,
            profileId: String,
            reason: String,
            quotaType: String = "TEXT"
        ): Pair<Boolean, Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics>> {
            val today = com.omni.plugin.browser.utils.getAnalyticsTodayKey()
            val now = System.currentTimeMillis()
            val cleanReason = reason.trim().take(160)
            val normType = if (quotaType.equals("IMAGE", ignoreCase = true)) "IMAGE" else "TEXT"
            synchronized(analyticsLock) {
                val vault = VaultManager(context, bridge)
                val map = vault.loadAiAnalytics().toMutableMap()
                val cur = map[profileId] ?: com.omni.plugin.browser.models.ProfileAiAnalytics(profileId = profileId)
                val lastTypeTs = if (normType == "IMAGE") cur.lastImageQuotaHitTimestamp else cur.lastTextQuotaHitTimestamp
                val lastTypeReason = if (normType == "IMAGE") cur.lastImageQuotaReason else cur.lastTextQuotaReason
                if (now - lastTypeTs < 5000L && lastTypeReason == cleanReason) {
                    return Pair(false, map)
                }
                val existingToday = cur.dailyHistory[today] ?: com.omni.plugin.browser.models.DailyAiStats(date = today)
                val updatedToday = existingToday.copy(
                    quotaHits = existingToday.quotaHits + 1,
                    textQuotaHits = existingToday.textQuotaHits + if (normType == "TEXT") 1 else 0,
                    imageQuotaHits = existingToday.imageQuotaHits + if (normType == "IMAGE") 1 else 0
                )
                val updated = cur.copy(
                    tabsOpenedToday = updatedToday.tabsOpened,
                    promptsSentToday = updatedToday.prompts,
                    totalQuotaHitsLifetime = cur.totalQuotaHitsLifetime + 1,
                    lastQuotaHitTimestamp = now,
                    lastQuotaReason = cleanReason,
                    lastTextQuotaHitTimestamp = if (normType == "TEXT") now else cur.lastTextQuotaHitTimestamp,
                    lastTextQuotaReason = if (normType == "TEXT") cleanReason else cur.lastTextQuotaReason,
                    lastImageQuotaHitTimestamp = if (normType == "IMAGE") now else cur.lastImageQuotaHitTimestamp,
                    lastImageQuotaReason = if (normType == "IMAGE") cleanReason else cur.lastImageQuotaReason,
                    lastActiveDay = today,
                    dailyHistory = cur.dailyHistory + (today to updatedToday),
                    quotaHistory = cur.quotaHistory + com.omni.plugin.browser.models.QuotaEventRecord(
                        timestamp = now,
                        reason = cleanReason,
                        quotaType = normType
                    )
                )
                map[profileId] = updated
                vault.saveAiAnalytics(map)
                onAnalyticsUpdatedListener?.invoke(map)
                return Pair(true, map)
            }
        }

        fun clearActiveQuotaFlag(
            context: Context,
            bridge: HostBridge,
            profileId: String,
            quotaType: String? = null
        ): Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics> {
            synchronized(analyticsLock) {
                val vault = VaultManager(context, bridge)
                val map = vault.loadAiAnalytics().toMutableMap()
                val cur = map[profileId] ?: return map
                val updated = when (quotaType?.uppercase(Locale.US)) {
                    "TEXT" -> cur.copy(
                        lastTextQuotaHitTimestamp = 0L,
                        lastTextQuotaReason = "",
                        lastQuotaHitTimestamp = cur.lastImageQuotaHitTimestamp,
                        lastQuotaReason = cur.lastImageQuotaReason
                    )
                    "IMAGE" -> cur.copy(
                        lastImageQuotaHitTimestamp = 0L,
                        lastImageQuotaReason = "",
                        lastQuotaHitTimestamp = cur.lastTextQuotaHitTimestamp,
                        lastQuotaReason = cur.lastTextQuotaReason
                    )
                    else -> cur.copy(
                        lastQuotaHitTimestamp = 0L,
                        lastQuotaReason = "",
                        lastTextQuotaHitTimestamp = 0L,
                        lastTextQuotaReason = "",
                        lastImageQuotaHitTimestamp = 0L,
                        lastImageQuotaReason = ""
                    )
                }
                map[profileId] = updated
                vault.saveAiAnalytics(map)
                onAnalyticsUpdatedListener?.invoke(map)
                return map
            }
        }
        fun recordVerificationLock(
            context: Context,
            bridge: HostBridge,
            profileId: String,
            reason: String
        ): Pair<Boolean, Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics>> {
            val today = com.omni.plugin.browser.utils.getAnalyticsTodayKey()
            val now = System.currentTimeMillis()
            val cleanReason = reason.trim().take(200).ifEmpty { "Google account verification required" }
            synchronized(analyticsLock) {
                val vault = VaultManager(context, bridge)
                val map = vault.loadAiAnalytics().toMutableMap()
                val cur = map[profileId] ?: com.omni.plugin.browser.models.ProfileAiAnalytics(profileId = profileId)
                if (cur.needsVerification) {
                    return Pair(false, map)
                }

                val newRecord = com.omni.plugin.browser.models.VerificationEventRecord(
                    timestamp = now,
                    reason = cleanReason,
                    unlockedAt = 0L
                )

                val updated = cur.copy(
                    needsVerification = true,
                    verificationRequiredAt = now,
                    verificationReason = cleanReason,
                    lastActiveDay = today,
                    verificationHistory = cur.verificationHistory + newRecord
                )
                map[profileId] = updated
                vault.saveAiAnalytics(map)
                onAnalyticsUpdatedListener?.invoke(map)
                return Pair(true, map)
            }
        }

        fun clearVerificationLock(
            context: Context,
            bridge: HostBridge,
            profileId: String
        ): Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics> {
            val now = System.currentTimeMillis()
            synchronized(analyticsLock) {
                val vault = VaultManager(context, bridge)
                val map = vault.loadAiAnalytics().toMutableMap()
                val cur = map[profileId] ?: return map

                val updatedHistory = if (cur.verificationHistory.isNotEmpty()) {
                    cur.verificationHistory.mapIndexed { idx, ev ->
                        if (idx == cur.verificationHistory.lastIndex && ev.unlockedAt == 0L) {
                            ev.copy(unlockedAt = now)
                        } else ev
                    }
                } else {
                    listOf(
                        com.omni.plugin.browser.models.VerificationEventRecord(
                            timestamp = if (cur.verificationRequiredAt > 0L) cur.verificationRequiredAt else now,
                            reason = cur.verificationReason,
                            unlockedAt = now
                        )
                    )
                }

                map[profileId] = cur.copy(
                    needsVerification = false,
                    verificationRequiredAt = 0L,
                    verificationReason = "",
                    verificationHistory = updatedHistory
                )
                vault.saveAiAnalytics(map)
                onAnalyticsUpdatedListener?.invoke(map)
                return map
            }
        }
    }
    fun syncLocalFileToVault(sourcePath: String, targetSubPath: String = "ide/index.html"): Pair<Boolean, String> {
        val cleanInput = sourcePath.trim()
        bridge.log("IDE_SYNC", "Attempting sync for source: $cleanInput")

        // Prompt for All Files Access on Android 11+ if not yet granted
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && !android.os.Environment.isExternalStorageManager()) {
            try {
                val intent = Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                bridge.showToast("🛡️ Please grant 'All files access' to sync local files")
            } catch (_: Exception) {}
        }

        try {
            var bytes: ByteArray? = null
            val cleanPath = normalizeLocalFilePath(cleanInput)

            if (cleanInput.startsWith("content://")) {
                val uri = Uri.parse(cleanInput)
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        bytes = input.readBytes()
                    }
                } catch (secEx: Exception) {
                    bridge.log("IDE_SYNC_WARN", "Content URI direct stream failed: ${secEx.message}")
                    // Fallback: Resolve document ID to direct storage path
                    try {
                        if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                            val docId = android.provider.DocumentsContract.getDocumentId(uri)
                            val rawPath = when {
                                docId.startsWith("raw:") -> docId.removePrefix("raw:")
                                docId.contains(":") -> {
                                    val parts = docId.split(":")
                                    if (parts[0].equals("primary", true)) "/storage/emulated/0/${parts[1]}" else null
                                }
                                else -> null
                            }
                            if (rawPath != null) {
                                val f = File(rawPath)
                                if (f.exists() && f.isFile) bytes = f.readBytes()
                            }
                        }
                    } catch (_: Exception) {}
                }
            }

            if (bytes == null) {
                val srcFile = File(cleanPath)
                if (srcFile.exists() && srcFile.isFile) {
                    try {
                        bytes = srcFile.readBytes()
                    } catch (ioEx: Exception) {
                        bridge.log("IDE_SYNC_WARN", "File read failed ($cleanPath): ${ioEx.message}")
                    }
                }

                if (bytes == null) {
                    try {
                        val uri = Uri.parse(if (cleanInput.startsWith("file://")) cleanInput else "file://$cleanPath")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            bytes = input.readBytes()
                        }
                    } catch (_: Exception) {}
                }

                if (bytes == null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    try {
                        val queryUri = android.provider.MediaStore.Files.getContentUri("external")
                        val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
                        val selection = "${android.provider.MediaStore.MediaColumns.DATA} = ?"
                        val args = arrayOf(cleanPath)
                        context.contentResolver.query(queryUri, projection, selection, args, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val id = cursor.getLong(0)
                                val cUri = android.content.ContentUris.withAppendedId(queryUri, id)
                                context.contentResolver.openInputStream(cUri)?.use { input ->
                                    bytes = input.readBytes()
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }

                if (bytes == null && !srcFile.exists()) {
                    val errMsg = "File not found at: $cleanPath"
                    bridge.log("IDE_SYNC_ERR", errMsg)
                    return Pair(false, errMsg)
                }
            }

            if (bytes != null && bytes!!.isNotEmpty()) {
                saveLocalAppBackup(targetSubPath, bytes!!, reason = "File Sync")
                val savedAbsPath = bridge.saveFile(targetSubPath, bytes!!)
                val kb = String.format(Locale.US, "%.1f", bytes!!.size / 1024.0)
                bridge.log("IDE_SYNC", "✅ Vaulted $cleanInput -> $savedAbsPath ($kb KB)")
                return Pair(true, "file://$savedAbsPath")
            } else {
                val errMsg = "File is empty or unreadable"
                bridge.log("IDE_SYNC_ERR", "$errMsg: $cleanInput")
                return Pair(false, errMsg)
            }
        } catch (e: Exception) {
            val errMsg = "Sync error: ${e.message}"
            bridge.log("IDE_SYNC_ERR", "$errMsg on $cleanInput")
            return Pair(false, errMsg)
        }
    }

    fun readLocalAppCode(sourcePath: String, shortcutId: String? = null): Result<String> {
        return try {
            val cleanInput = sourcePath.trim()
            val pluginDir = File(bridge.getPluginDir())

            if (shortcutId != null) {
                val vaultFile = File(pluginDir, "ide/vault_$shortcutId/index.html")
                if (vaultFile.exists() && vaultFile.isFile && vaultFile.length() > 0L) {
                    return Result.success(vaultFile.readText(Charsets.UTF_8))
                }
            }

            if (cleanInput.contains("localhost") || cleanInput.contains("127.0.0.1")) {
                val rootIde = File(pluginDir, "ide/index.html")
                if (rootIde.exists() && rootIde.isFile) {
                    return Result.success(rootIde.readText(Charsets.UTF_8))
                }
            }

            if (cleanInput.startsWith("content://")) {
                val uri = Uri.parse(cleanInput)
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        return Result.success(input.readBytes().toString(Charsets.UTF_8))
                    }
                } catch (_: Exception) {
                    if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                        val docId = android.provider.DocumentsContract.getDocumentId(uri)
                        val rawPath = when {
                            docId.startsWith("raw:") -> docId.removePrefix("raw:")
                            docId.contains(":") -> {
                                val parts = docId.split(":")
                                if (parts[0].equals("primary", true)) "/storage/emulated/0/${parts[1]}" else null
                            }
                            else -> null
                        }
                        if (rawPath != null) {
                            val f = File(rawPath)
                            if (f.exists() && f.isFile) return Result.success(f.readText(Charsets.UTF_8))
                        }
                    }
                }
            }

            val cleanPath = normalizeLocalFilePath(cleanInput)
            val srcFile = File(cleanPath)
            if (srcFile.exists() && srcFile.isFile) {
                return Result.success(srcFile.readText(Charsets.UTF_8))
            }

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val queryUri = android.provider.MediaStore.Files.getContentUri("external")
                val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
                val selection = "${android.provider.MediaStore.MediaColumns.DATA} = ?"
                context.contentResolver.query(queryUri, projection, selection, arrayOf(cleanPath), null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        val cUri = android.content.ContentUris.withAppendedId(queryUri, id)
                        context.contentResolver.openInputStream(cUri)?.use { input ->
                            return Result.success(input.readBytes().toString(Charsets.UTF_8))
                        }
                    }
                }
            }

            Result.failure(IllegalStateException("File not found at $cleanPath"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun saveLocalAppCode(
        code: String,
        targetSubPath: String,
        mirrorSourcePath: String? = null
    ): Pair<Boolean, String> {
        return try {
            val bytes = code.toByteArray(Charsets.UTF_8)
            saveLocalAppBackup(targetSubPath, bytes, reason = "Code Edit")
            val savedAbsPath = bridge.saveFile(targetSubPath, bytes)
            if (!mirrorSourcePath.isNullOrBlank() && !mirrorSourcePath.contains("localhost")) {
                try {
                    val f = File(normalizeLocalFilePath(mirrorSourcePath))
                    if (f.exists() && f.canWrite()) {
                        f.writeBytes(bytes)
                    }
                } catch (_: Exception) {}
            }
            autoMirrorVaultToDocuments()
            bridge.log("IDE_CODE_EDIT", "✅ Saved edited app code (${bytes.size} bytes) -> $targetSubPath")
            Pair(true, "file://$savedAbsPath")
        } catch (e: Exception) {
            bridge.log("IDE_CODE_EDIT_ERR", "Failed saving edited code: ${e.message}")
            Pair(false, e.message ?: "Save failed")
        }
    }
    private fun getBackupDirForTarget(targetSubPath: String): File {
        val targetFile = File(bridge.getPluginDir(), targetSubPath)
        val parent = targetFile.parentFile ?: File(bridge.getPluginDir(), "ide")
        return File(parent, "backups")
    }

    private fun resolveTargetSubPath(shortcutId: String?): String {
        return if (!shortcutId.isNullOrBlank()) "ide/vault_$shortcutId/index.html" else "ide/index.html"
    }

    fun saveLocalAppBackup(
        targetSubPath: String,
        incomingBytes: ByteArray,
        reason: String = "Code Edit",
        maxBackups: Int = 5
    ) {
        try {
            val currentFile = File(bridge.getPluginDir(), targetSubPath)
            if (!currentFile.exists() || !currentFile.isFile || currentFile.length() == 0L) return
            val currentBytes = currentFile.readBytes()
            if (currentBytes.contentEquals(incomingBytes)) return

            val backupDir = getBackupDirForTarget(targetSubPath).apply { mkdirs() }
            val now = System.currentTimeMillis()
            val id = "bk_${now}"
            val fileName = "$id.html"
            File(backupDir, fileName).writeBytes(currentBytes)

            val existing = loadBackupEntriesFromDir(backupDir).toMutableList()
            existing.add(
                0,
                LocalAppBackupEntry(
                    id = id,
                    fileName = fileName,
                    timestamp = now,
                    sizeBytes = currentBytes.size.toLong(),
                    reason = reason
                )
            )

            val kept = existing.take(maxBackups.coerceAtLeast(3))
            val dropped = existing.drop(kept.size)
            dropped.forEach { old ->
                try { File(backupDir, old.fileName).delete() } catch (_: Exception) {}
            }
            saveBackupEntriesToDir(backupDir, kept)
            bridge.log("IDE_BACKUP", "💾 Snapshot saved ($reason, ${currentBytes.size} bytes) -> ${backupDir.name}/$fileName (${kept.size}/$maxBackups)")
        } catch (e: Exception) {
            bridge.log("IDE_BACKUP_WARN", "Could not save backup for $targetSubPath: ${e.message}")
        }
    }

    private fun loadBackupEntriesFromDir(backupDir: File): List<LocalAppBackupEntry> {
        return try {
            val metaFile = File(backupDir, "meta.json")
            if (!metaFile.exists() || !metaFile.isFile) return emptyList()
            val arr = JSONArray(metaFile.readText(Charsets.UTF_8))
            val out = mutableListOf<LocalAppBackupEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val fName = obj.optString("fileName", "")
                if (fName.isBlank()) continue
                val f = File(backupDir, fName)
                if (!f.exists() || !f.isFile || f.length() == 0L) continue
                out.add(
                    LocalAppBackupEntry(
                        id = obj.optString("id", fName),
                        fileName = fName,
                        timestamp = obj.optLong("timestamp", f.lastModified()),
                        sizeBytes = f.length(),
                        reason = obj.optString("reason", "Saved")
                    )
                )
            }
            out.sortedByDescending { it.timestamp }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveBackupEntriesToDir(backupDir: File, list: List<LocalAppBackupEntry>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                    put("timestamp", item.timestamp)
                    put("sizeBytes", item.sizeBytes)
                    put("reason", item.reason)
                }
            )
        }
        File(backupDir, "meta.json").writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun listLocalAppBackups(shortcutId: String?): List<LocalAppBackupEntry> {
        val backupDir = getBackupDirForTarget(resolveTargetSubPath(shortcutId))
        return loadBackupEntriesFromDir(backupDir)
    }

    fun readLocalAppBackup(shortcutId: String?, backupId: String): Result<String> {
        return try {
            val backupDir = getBackupDirForTarget(resolveTargetSubPath(shortcutId))
            val entry = loadBackupEntriesFromDir(backupDir).find { it.id == backupId }
                ?: return Result.failure(IllegalStateException("Backup not found"))
            val f = File(backupDir, entry.fileName)
            if (!f.exists()) return Result.failure(IllegalStateException("Backup file missing"))
            Result.success(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun restoreLocalAppBackup(
        shortcutId: String?,
        backupId: String,
        mirrorSourcePath: String? = null
    ): Pair<Boolean, String> {
        return try {
            val targetSubPath = resolveTargetSubPath(shortcutId)
            val backupDir = getBackupDirForTarget(targetSubPath)
            val entry = loadBackupEntriesFromDir(backupDir).find { it.id == backupId }
                ?: return Pair(false, "Backup not found")
            val f = File(backupDir, entry.fileName)
            if (!f.exists()) return Pair(false, "Backup file missing")
            val backupBytes = f.readBytes()

            saveLocalAppBackup(targetSubPath, backupBytes, reason = "Pre-Restore")
            bridge.saveFile(targetSubPath, backupBytes)
            if (!mirrorSourcePath.isNullOrBlank() && !mirrorSourcePath.contains("localhost")) {
                try {
                    val srcFile = File(normalizeLocalFilePath(mirrorSourcePath))
                    if (srcFile.exists() && srcFile.canWrite()) {
                        srcFile.writeBytes(backupBytes)
                    }
                } catch (_: Exception) {}
            }
            autoMirrorVaultToDocuments()
            bridge.log("IDE_BACKUP", "↩ Restored backup ${entry.fileName} (${entry.reason}) -> $targetSubPath")
            Pair(true, "Restored ${entry.reason} backup!")
        } catch (e: Exception) {
            bridge.log("IDE_BACKUP_ERR", "Restore failed: ${e.message}")
            Pair(false, e.message ?: "Restore failed")
        }
    }
    fun autoMirrorVaultToDocuments() {
        mirrorExecutor.execute {
            try {
                val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val vaultDir = File(docsDir, ".omni_vault").apply { mkdirs() }

                fun mirrorFile(relPath: String, outName: String) {
                    val src = File(bridge.getPluginDir(), relPath)
                    if (src.exists() && src.isFile) {
                        src.copyTo(File(vaultDir, outName), overwrite = true)
                    }
                }
                mirrorFile("config/profiles.json", "profiles.json")
                mirrorFile("config/shortcuts.json", "shortcuts.json")
                mirrorFile("config/session.json", "session.json")
                mirrorFile("config/solver.json", "solver.json")
                mirrorFile("config/menu_layout.json", "menu_layout.json")
                mirrorFile("config/system_presets.json", "system_presets.json")
                mirrorFile("config/smart_notes.json", "smart_notes.json")
                mirrorFile("config/playbooks.json", "playbooks.json")
                mirrorFile("config/vocab_deck.json", "vocab_deck.json")
                mirrorFile("config/tab_groups.json", "tab_groups.json")
                mirrorFile("config/history.json", "history.json")
                mirrorFile("config/ai_studio_analytics.json", "ai_studio_analytics.json")
                mirrorFile("config/domain_upload_paths.json", "domain_upload_paths.json")
                mirrorFile("config/domain_zoom_levels.json", "domain_zoom_levels.json")

                val ideDir = File(bridge.getPluginDir(), "ide")
                if (ideDir.exists() && ideDir.isDirectory) {
                    val destIdeDir = File(vaultDir, "ide").apply { mkdirs() }
                    ideDir.copyRecursively(destIdeDir, overwrite = true)
                }
            } catch (_: Exception) {}
        }
    }

    fun resurrectFromVault() {
        try {
            val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val vaultDir = File(docsDir, ".omni_vault")
            if (vaultDir.exists()) {
                fun restoreIfMissing(relPath: String, vaultName: String) {
                    if (bridge.readFile(relPath) == null) {
                        val vFile = File(vaultDir, vaultName)
                        if (vFile.exists() && vFile.isFile) {
                            bridge.saveFile(relPath, vFile.readBytes())
                        }
                    }
                }
                restoreIfMissing("config/profiles.json", "profiles.json")
                restoreIfMissing("config/shortcuts.json", "shortcuts.json")
                restoreIfMissing("config/session.json", "session.json")
                restoreIfMissing("config/solver.json", "solver.json")
                restoreIfMissing("config/menu_layout.json", "menu_layout.json")
                restoreIfMissing("config/system_presets.json", "system_presets.json")
                restoreIfMissing("config/smart_notes.json", "smart_notes.json")
                restoreIfMissing("config/playbooks.json", "playbooks.json")
                restoreIfMissing("config/vocab_deck.json", "vocab_deck.json")
                restoreIfMissing("config/tab_groups.json", "tab_groups.json")
                restoreIfMissing("config/history.json", "history.json")
                restoreIfMissing("config/ai_studio_analytics.json", "ai_studio_analytics.json")
                restoreIfMissing("config/domain_upload_paths.json", "domain_upload_paths.json")
                restoreIfMissing("config/domain_zoom_levels.json", "domain_zoom_levels.json")

                                    val vaultIdeDir = File(vaultDir, "ide")
                    if (vaultIdeDir.exists() && vaultIdeDir.isDirectory) {
                        vaultIdeDir.walkTopDown().filter { it.isFile }.forEach { f ->
                            val relPath = "ide/" + f.relativeTo(vaultIdeDir).path.replace("\\", "/")
                            if (bridge.readFile(relPath) == null) {
                                bridge.saveFile(relPath, f.readBytes())
                            }
                        }
                    }
            }
        } catch (_: Exception) {}
    }

    fun saveShortcuts(list: List<ShortcutItem>) {
        try {
            val arr = JSONArray()
            list.forEach { s ->
                                    val obj = JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("url", s.url)
                        put("iconText", s.iconText)
                        put("colorValue", s.colorValue)
                        put("isDefault", s.isDefault)
                        put("isGlobalProfile", s.isGlobalProfile)
                        if (!s.localSourcePath.isNullOrEmpty()) {
                            put("localSourcePath", s.localSourcePath)
                        }
                }
                arr.put(obj)
            }
            bridge.saveFile("config/shortcuts.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadShortcuts(): List<ShortcutItem>? {
        return try {
            val bytes = bridge.readFile("config/shortcuts.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<ShortcutItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                                    list.add(
                        ShortcutItem(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            title = obj.getString("title"),
                            url = obj.getString("url"),
                            iconText = obj.optString("iconText", ""),
                            colorValue = obj.optLong("colorValue", 0xFF4285F4),
                            localSourcePath = obj.optString("localSourcePath", null).takeIf { !it.isNullOrEmpty() },
                            isDefault = obj.optBoolean("isDefault", false),
                            isGlobalProfile = obj.optBoolean("isGlobalProfile", false)
                        )
                    )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun saveProfiles(list: List<BrowserProfile>) {
        try {
            val arr = JSONArray()
            list.forEach { p ->
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("colorValue", p.colorValue)
                }
                arr.put(obj)
            }
            bridge.saveFile("config/profiles.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadProfiles(): List<BrowserProfile>? {
        return try {
            val bytes = bridge.readFile("config/profiles.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<BrowserProfile>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(BrowserProfile(obj.getString("id"), obj.getString("name"), obj.getLong("colorValue")))
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun saveSession(tabList: List<BrowserTab>, currentActiveId: String, selectedProfileId: String? = null) {
        try {
            val persistentTabs = tabList.filter { !it.id.startsWith("tab_landing_") }
            if (persistentTabs.isEmpty()) return

            val finalActiveId = if (persistentTabs.any { it.id == currentActiveId }) currentActiveId else persistentTabs.last().id
            val activeTab = persistentTabs.find { it.id == finalActiveId }
            val profileToSave = selectedProfileId ?: activeTab?.profileId

            val json = JSONObject()
            json.put("activeTabId", finalActiveId)
            if (!profileToSave.isNullOrEmpty()) {
                json.put("selectedProfileId", profileToSave)
            }
            val arr = JSONArray()
            persistentTabs.forEach { tab ->
                val tObj = JSONObject().apply {
                    put("id", tab.id)
                    put("title", tab.title)
                    put("url", com.omni.plugin.browser.utils.sanitizeSafeUrl(tab.url))
                    put("profileId", tab.profileId)
                    put("lastAccessedTime", tab.lastAccessedTime)
                    put("isDesktop", tab.isDesktop)
                    put("isFavorite", tab.isFavorite)
                }
                arr.put(tObj)
            }
            json.put("tabs", arr)
            bridge.saveFile("config/session.json", json.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadSession(): Triple<List<BrowserTab>, String?, String?>? {
        return try {
            val bytes = bridge.readFile("config/session.json") ?: return null
            val sObj = JSONObject(String(bytes, Charsets.UTF_8))
            val savedActiveId = sObj.optString("activeTabId", "").takeIf { it.isNotEmpty() }
            val savedProfileId = sObj.optString("selectedProfileId", "").takeIf { it.isNotEmpty() }
            val arr = sObj.optJSONArray("tabs") ?: return null
            val loadedTabs = mutableListOf<BrowserTab>()
            for (i in 0 until arr.length()) {
                val tObj = arr.getJSONObject(i)
                                    val safeUrl = com.omni.plugin.browser.utils.sanitizeSafeUrl(tObj.optString("url", "about:blank"))
                    loadedTabs.add(
                        BrowserTab(
                            id = tObj.getString("id"),
                            title = tObj.optString("title", "New Tab"),
                            url = safeUrl,
                        lastAccessedTime = tObj.optLong("lastAccessedTime", System.currentTimeMillis()),
                        profileId = tObj.optString("profileId", "default"),
                        isDesktop = tObj.optBoolean("isDesktop", false),
                        isFavorite = tObj.optBoolean("isFavorite", false)
                    )
                )
            }
            if (loadedTabs.isEmpty()) null else Triple(loadedTabs, savedActiveId, savedProfileId)
        } catch (_: Exception) {
            null
        }
    }

    fun saveSolverConfig(
        apiKey: String,
        autoSolve: Boolean,
        forceDark: Boolean = false,
        localPort: Int = 8080,
        erudaEnabled: Boolean = false,
        desktopMode: Boolean = false,
        backgroundAudio: Boolean = true,
        dataSaverMode: String = "MEDIUM",
        filePickerProvider: String = "NEXUS",
        blockAiStudioBack: Boolean = true,
        activeMenuItems: List<String> = emptyList(),
        hiddenMenuItems: List<String> = emptyList(),
        geminiApiKey: String = "",
        autoReadAloud: Boolean = false,
        geminiVoiceName: String = "Default",
        readAloudEnabled: Boolean = true,
        showReadAloudPill: Boolean = true,
        groqApiKey: String = "",
        showAiNavArrows: Boolean = true,
        aiNavArrowOffsetX: Float = 0f,
        aiNavArrowOffsetY: Float = 0f
    ) {
        try {
            val cfg = JSONObject().apply {
                put("apiKey", apiKey)
                put("autoSolve", autoSolve)
                put("forceDark", forceDark)
                put("localPort", localPort)
                put("erudaEnabled", erudaEnabled)
                put("desktopMode", desktopMode)
                put("backgroundAudio", backgroundAudio)
                put("dataSaverMode", dataSaverMode)
                put("dataSaver", dataSaverMode != "OFF")
                put("filePickerProvider", filePickerProvider)
                put("blockAiStudioBack", blockAiStudioBack)
                put("geminiApiKey", geminiApiKey)
                put("autoReadAloud", autoReadAloud)
                put("geminiVoiceName", geminiVoiceName)
                put("readAloudEnabled", readAloudEnabled)
                put("showReadAloudPill", showReadAloudPill)
                put("groqApiKey", groqApiKey)
                put("showAiNavArrows", showAiNavArrows)
                put("aiNavArrowOffsetX", aiNavArrowOffsetX.toDouble())
                put("aiNavArrowOffsetY", aiNavArrowOffsetY.toDouble())
                put("activeMenuItems", JSONArray(activeMenuItems))
                put("hiddenMenuItems", JSONArray(hiddenMenuItems))
            }
            bridge.saveFile("config/solver.json", cfg.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadSolverConfig(): BrowserConfig? {
        return try {
            val bytes = bridge.readFile("config/solver.json") ?: return null
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            val mode = when {
                json.has("dataSaverMode") -> json.optString("dataSaverMode", "MEDIUM")
                json.has("dataSaver") -> if (json.optBoolean("dataSaver", false)) "EXTREME" else "OFF"
                else -> "MEDIUM"
            }
            val aMenu = mutableListOf<String>()
            json.optJSONArray("activeMenuItems")?.let { arr ->
                for (i in 0 until arr.length()) aMenu.add(arr.getString(i))
            }
            val hMenu = mutableListOf<String>()
            json.optJSONArray("hiddenMenuItems")?.let { arr ->
                for (i in 0 until arr.length()) hMenu.add(arr.getString(i))
            }
            BrowserConfig(
                apiKey = json.optString("apiKey", ""),
                autoSolve = json.optBoolean("autoSolve", true),
                forceDark = json.optBoolean("forceDark", false),
                localPort = json.optInt("localPort", 8080),
                erudaEnabled = json.optBoolean("erudaEnabled", false),
                desktopMode = json.optBoolean("desktopMode", false),
                backgroundAudio = json.optBoolean("backgroundAudio", true),
                dataSaverMode = mode,
                filePickerProvider = json.optString("filePickerProvider", "NEXUS"),
                blockAiStudioBack = json.optBoolean("blockAiStudioBack", true),
                geminiApiKey = json.optString("geminiApiKey", ""),
                autoReadAloud = json.optBoolean("autoReadAloud", false),
                geminiVoiceName = json.optString("geminiVoiceName", "Default"),
                readAloudEnabled = json.optBoolean("readAloudEnabled", true),
                showReadAloudPill = json.optBoolean("showReadAloudPill", true),
                groqApiKey = json.optString("groqApiKey", ""),
                showAiNavArrows = json.optBoolean("showAiNavArrows", true),
                aiNavArrowOffsetX = json.optDouble("aiNavArrowOffsetX", 0.0).toFloat(),
                aiNavArrowOffsetY = json.optDouble("aiNavArrowOffsetY", 0.0).toFloat(),
                activeMenuItems = aMenu,
                hiddenMenuItems = hMenu
            )
        } catch (_: Exception) {
            null
        }
    }
    fun saveMenuLayout(
        activeMenuItems: List<String>,
        hiddenMenuItems: List<String>,
        bottomBarItems: List<String> = emptyList(),
        topBarItems: List<String> = emptyList(),
        topLeftItems: List<String> = emptyList()
    ) {
        try {
            val json = JSONObject().apply {
                put("activeMenuItems", JSONArray(activeMenuItems))
                put("hiddenMenuItems", JSONArray(hiddenMenuItems))
                put("bottomBarItems", JSONArray(bottomBarItems))
                put("topBarItems", JSONArray(topBarItems))
                put("topLeftItems", JSONArray(topLeftItems))
            }
            bridge.saveFile("config/menu_layout.json", json.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadMenuLayout(): MenuLayoutConfig? {
        return try {
            val bytes = bridge.readFile("config/menu_layout.json") ?: return null
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            fun readArr(key: String): List<String> {
                val list = mutableListOf<String>()
                json.optJSONArray(key)?.let { arr ->
                    for (i in 0 until arr.length()) list.add(arr.getString(i))
                }
                return list
            }
            val active = readArr("activeMenuItems")
            val hidden = readArr("hiddenMenuItems")
            val bottom = readArr("bottomBarItems")
            val top = readArr("topBarItems")
            val topLeft = readArr("topLeftItems")
            val hasTop = json.has("topBarItems")
            val hasLeft = json.has("topLeftItems")
            if (active.isEmpty() && hidden.isEmpty() && bottom.isEmpty() && !hasTop && !hasLeft) null
            else MenuLayoutConfig(active, hidden, bottom, top, topLeft, hasTop, hasLeft)
        } catch (_: Exception) {
            null
        }
    }

    fun saveDomainUploadPaths(paths: Map<String, String>) {
        try {
            val json = JSONObject()
            paths.forEach { (domain, path) -> json.put(domain, path) }
            bridge.saveFile("config/domain_upload_paths.json", json.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadDomainUploadPaths(): Map<String, String>? {
        return try {
            val bytes = bridge.readFile("config/domain_upload_paths.json") ?: return null
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            val map = mutableMapOf<String, String>()
            json.keys().forEach { k -> map[k] = json.getString(k) }
            map
        } catch (_: Exception) {
            null
        }
    }

    fun saveDomainZoomLevels(levels: Map<String, Float>) {
        try {
            val json = JSONObject()
            levels.forEach { (domain, zoom) -> json.put(domain, zoom.toDouble()) }
            bridge.saveFile("config/domain_zoom_levels.json", json.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadDomainZoomLevels(): Map<String, Float>? {
        return try {
            val bytes = bridge.readFile("config/domain_zoom_levels.json") ?: return null
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            val map = mutableMapOf<String, Float>()
            json.keys().forEach { k -> map[k] = json.getDouble(k).toFloat() }
            map
        } catch (_: Exception) {
            null
        }
    }
    fun saveAiAnalytics(analyticsMap: Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics>) {
        try {
            val arr = JSONArray()
            analyticsMap.values.forEach { a ->
                val dhObj = JSONObject()
                a.dailyHistory.toSortedMap().forEach { (dateKey, stats) ->
                    dhObj.put(dateKey, JSONObject().apply {
                        put("prompts", stats.prompts)
                        put("tabsOpened", stats.tabsOpened)
                        put("quotaHits", stats.quotaHits)
                        put("textQuotaHits", stats.textQuotaHits)
                        put("imageQuotaHits", stats.imageQuotaHits)
                        put("headlessPrompts", stats.headlessPrompts)
                    })
                }
                val qArr = JSONArray()
                a.quotaHistory.forEach { q ->
                    qArr.put(JSONObject().apply {
                        put("timestamp", q.timestamp)
                        put("reason", q.reason)
                        put("quotaType", q.quotaType)
                    })
                }
                val vArr = JSONArray()
                a.verificationHistory.forEach { v ->
                    vArr.put(JSONObject().apply {
                        put("timestamp", v.timestamp)
                        put("reason", v.reason)
                        put("unlockedAt", v.unlockedAt)
                    })
                }
                val obj = JSONObject().apply {
                    put("profileId", a.profileId)
                    put("tabsOpenedToday", a.tabsOpenedToday)
                    put("promptsSentToday", a.promptsSentToday)
                    put("totalPromptsLifetime", a.totalPromptsLifetime)
                    put("totalTabsLifetime", a.totalTabsLifetime)
                    put("totalQuotaHitsLifetime", a.totalQuotaHitsLifetime)
                    put("lastPromptTimestamp", a.lastPromptTimestamp)
                    put("lastQuotaHitTimestamp", a.lastQuotaHitTimestamp)
                    put("lastQuotaReason", a.lastQuotaReason)
                    put("lastTextQuotaHitTimestamp", a.lastTextQuotaHitTimestamp)
                    put("lastTextQuotaReason", a.lastTextQuotaReason)
                    put("lastImageQuotaHitTimestamp", a.lastImageQuotaHitTimestamp)
                    put("lastImageQuotaReason", a.lastImageQuotaReason)
                    put("lastActiveDay", a.lastActiveDay)
                    put("needsVerification", a.needsVerification)
                    put("verificationRequiredAt", a.verificationRequiredAt)
                    put("verificationReason", a.verificationReason)
                    put("dailyHistory", dhObj)
                    put("quotaHistory", qArr)
                    put("verificationHistory", vArr)
                }
                arr.put(obj)
            }
            bridge.saveFile("config/ai_studio_analytics.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadAiAnalytics(): Map<String, com.omni.plugin.browser.models.ProfileAiAnalytics> {
        return try {
            val bytes = bridge.readFile("config/ai_studio_analytics.json") ?: return emptyMap()
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val map = mutableMapOf<String, com.omni.plugin.browser.models.ProfileAiAnalytics>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.getString("profileId")
                val historyMap = mutableMapOf<String, com.omni.plugin.browser.models.DailyAiStats>()
                obj.optJSONObject("dailyHistory")?.let { dhObj ->
                    dhObj.keys().forEach { dateKey ->
                        val dObj = dhObj.optJSONObject(dateKey)
                        if (dObj != null) {
                            val qHits = dObj.optInt("quotaHits", 0)
                            val tHits = if (dObj.has("textQuotaHits")) dObj.optInt("textQuotaHits", 0) else if (!dObj.has("imageQuotaHits")) qHits else 0
                            val iHits = dObj.optInt("imageQuotaHits", 0)
                            historyMap[dateKey] = com.omni.plugin.browser.models.DailyAiStats(
                                date = dateKey,
                                prompts = dObj.optInt("prompts", 0),
                                tabsOpened = dObj.optInt("tabsOpened", 0),
                                quotaHits = qHits,
                                textQuotaHits = tHits,
                                imageQuotaHits = iHits,
                                headlessPrompts = dObj.optInt("headlessPrompts", 0)
                            )
                        }
                    }
                }
                val legacyDay = obj.optString("lastActiveDay", "")
                val legacyPrompts = obj.optInt("promptsSentToday", 0)
                val legacyTabs = obj.optInt("tabsOpenedToday", 0)
                if (legacyDay.isNotEmpty() && !historyMap.containsKey(legacyDay) && (legacyPrompts > 0 || legacyTabs > 0)) {
                    historyMap[legacyDay] = com.omni.plugin.browser.models.DailyAiStats(
                        date = legacyDay,
                        prompts = legacyPrompts,
                        tabsOpened = legacyTabs
                    )
                }
                val qList = mutableListOf<com.omni.plugin.browser.models.QuotaEventRecord>()
                obj.optJSONArray("quotaHistory")?.let { qArr ->
                    for (qIdx in 0 until qArr.length()) {
                        val qObj = qArr.optJSONObject(qIdx)
                        if (qObj != null) {
                            val rStr = qObj.optString("reason", "")
                            val rawType = qObj.optString("quotaType", "")
                            val qType = when {
                                rawType.equals("IMAGE", ignoreCase = true) -> "IMAGE"
                                rawType.equals("TEXT", ignoreCase = true) -> "TEXT"
                                rStr.contains("imagen", ignoreCase = true) || rStr.contains("image generation", ignoreCase = true) -> "IMAGE"
                                else -> "TEXT"
                            }
                            qList.add(
                                com.omni.plugin.browser.models.QuotaEventRecord(
                                    timestamp = qObj.optLong("timestamp", 0L),
                                    reason = rStr,
                                    quotaType = qType
                                )
                            )
                        }
                    }
                }
                val lastQTime = obj.optLong("lastQuotaHitTimestamp", 0L)
                val lastQReason = obj.optString("lastQuotaReason", "")
                val hasTypedFields = obj.has("lastTextQuotaHitTimestamp") || obj.has("lastImageQuotaHitTimestamp")
                val legacyIsImage = lastQReason.contains("imagen", ignoreCase = true) || lastQReason.contains("image generation", ignoreCase = true)
                val lastTextQTime = if (hasTypedFields) obj.optLong("lastTextQuotaHitTimestamp", 0L) else if (!legacyIsImage) lastQTime else 0L
                val lastTextQReason = if (hasTypedFields) obj.optString("lastTextQuotaReason", "") else if (!legacyIsImage) lastQReason else ""
                val lastImageQTime = if (hasTypedFields) obj.optLong("lastImageQuotaHitTimestamp", 0L) else if (legacyIsImage) lastQTime else 0L
                val lastImageQReason = if (hasTypedFields) obj.optString("lastImageQuotaReason", "") else if (legacyIsImage) lastQReason else ""
                if (lastQTime > 0L && qList.none { it.timestamp == lastQTime }) {
                    qList.add(com.omni.plugin.browser.models.QuotaEventRecord(lastQTime, lastQReason, if (legacyIsImage) "IMAGE" else "TEXT"))
                }
                val vList = mutableListOf<com.omni.plugin.browser.models.VerificationEventRecord>()
                obj.optJSONArray("verificationHistory")?.let { vArr ->
                    for (vIdx in 0 until vArr.length()) {
                        val vObj = vArr.optJSONObject(vIdx)
                        if (vObj != null) {
                            vList.add(
                                com.omni.plugin.browser.models.VerificationEventRecord(
                                    timestamp = vObj.optLong("timestamp", 0L),
                                    reason = vObj.optString("reason", ""),
                                    unlockedAt = vObj.optLong("unlockedAt", 0L)
                                )
                            )
                        }
                    }
                }
                val currentReqAt = obj.optLong("verificationRequiredAt", 0L)
                val currentReqReason = obj.optString("verificationReason", "")
                if (currentReqAt > 0L && vList.none { it.timestamp == currentReqAt }) {
                    vList.add(com.omni.plugin.browser.models.VerificationEventRecord(currentReqAt, currentReqReason, 0L))
                }
                val totalTabs = maxOf(obj.optInt("totalTabsLifetime", 0), historyMap.values.sumOf { it.tabsOpened })
                val totalQuotaHits = maxOf(obj.optInt("totalQuotaHitsLifetime", 0), qList.size)
                val totalPrompts = maxOf(obj.optInt("totalPromptsLifetime", 0), historyMap.values.sumOf { it.prompts })

                map[id] = com.omni.plugin.browser.models.ProfileAiAnalytics(
                    profileId = id,
                    tabsOpenedToday = legacyTabs,
                    promptsSentToday = legacyPrompts,
                    totalPromptsLifetime = totalPrompts,
                    totalTabsLifetime = totalTabs,
                    totalQuotaHitsLifetime = totalQuotaHits,
                    lastPromptTimestamp = obj.optLong("lastPromptTimestamp", 0L),
                    lastQuotaHitTimestamp = lastQTime,
                    lastQuotaReason = lastQReason,
                    lastTextQuotaHitTimestamp = lastTextQTime,
                    lastTextQuotaReason = lastTextQReason,
                    lastImageQuotaHitTimestamp = lastImageQTime,
                    lastImageQuotaReason = lastImageQReason,
                    lastActiveDay = legacyDay,
                    needsVerification = obj.optBoolean("needsVerification", false),
                    verificationRequiredAt = currentReqAt,
                    verificationReason = currentReqReason,
                    dailyHistory = historyMap,
                    quotaHistory = qList,
                    verificationHistory = vList
                )
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveHistory(list: List<com.omni.plugin.browser.models.HistoryItem>) {
        try {
            val arr = JSONArray()
            list.take(800).forEach { h ->
                val obj = JSONObject().apply {
                    put("id", h.id)
                    put("title", h.title)
                    put("url", h.url)
                    put("timestamp", h.timestamp)
                    put("visitCount", h.visitCount)
                }
                arr.put(obj)
            }
            bridge.saveFile("config/history.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadHistory(): List<com.omni.plugin.browser.models.HistoryItem>? {
        return try {
            val bytes = bridge.readFile("config/history.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<com.omni.plugin.browser.models.HistoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    com.omni.plugin.browser.models.HistoryItem(
                        id = obj.optString("id", java.util.UUID.randomUUID().toString()),
                        title = obj.optString("title", "Web Page"),
                        url = obj.getString("url"),
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        visitCount = obj.optInt("visitCount", 1)
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun saveTabGroups(list: List<com.omni.plugin.browser.models.TabGroup>) {
        try {
            val arr = JSONArray()
            list.forEach { g ->
                val gObj = JSONObject().apply {
                    put("id", g.id)
                    put("title", g.title)
                    put("colorValue", g.colorValue)
                    put("createdAt", g.createdAt)
                    val tArr = JSONArray()
                    g.tabs.forEach { t ->
                        tArr.put(JSONObject().apply {
                            put("id", t.id)
                            put("title", t.title)
                            put("url", t.url)
                            put("profileId", t.profileId)
                            put("isDesktop", t.isDesktop)
                        })
                    }
                    put("tabs", tArr)
                }
                arr.put(gObj)
            }
            bridge.saveFile("config/tab_groups.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadTabGroups(): List<com.omni.plugin.browser.models.TabGroup>? {
        return try {
            val bytes = bridge.readFile("config/tab_groups.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<com.omni.plugin.browser.models.TabGroup>()
            for (i in 0 until arr.length()) {
                val gObj = arr.getJSONObject(i)
                val tArr = gObj.optJSONArray("tabs") ?: JSONArray()
                val tList = mutableListOf<com.omni.plugin.browser.models.GroupedTabItem>()
                for (j in 0 until tArr.length()) {
                    val tObj = tArr.getJSONObject(j)
                    tList.add(
                        com.omni.plugin.browser.models.GroupedTabItem(
                            id = tObj.getString("id"),
                            title = tObj.optString("title", "Web Page"),
                            url = tObj.optString("url", "about:blank"),
                            profileId = tObj.optString("profileId", "default"),
                            isDesktop = tObj.optBoolean("isDesktop", false)
                        )
                    )
                }
                list.add(
                    com.omni.plugin.browser.models.TabGroup(
                        id = gObj.getString("id"),
                        title = gObj.getString("title"),
                        colorValue = gObj.optLong("colorValue", 0xFF2979FF),
                        createdAt = gObj.optLong("createdAt", System.currentTimeMillis()),
                        tabs = tList
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun saveSmartNotes(list: List<com.omni.plugin.browser.models.SmartNote>) {
        try {
            val arr = JSONArray()
            list.forEach { n ->
                val obj = JSONObject().apply {
                    put("id", n.id)
                    put("title", n.title)
                    put("content", n.content)
                    put("createdAt", n.createdAt)
                    put("updatedAt", n.updatedAt)
                }
                arr.put(obj)
            }
            bridge.saveFile("config/smart_notes.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadSmartNotes(): List<com.omni.plugin.browser.models.SmartNote>? {
        return try {
            val bytes = bridge.readFile("config/smart_notes.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<com.omni.plugin.browser.models.SmartNote>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    com.omni.plugin.browser.models.SmartNote(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        title = obj.getString("title"),
                        content = obj.getString("content"),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun saveVocabDeck(
        cards: List<com.omni.plugin.browser.models.VocabCard>,
        seenPhrases: Set<String>,
        selectedTopic: String,
        topics: List<String> = DEFAULT_VOCAB_TOPICS,
        rotateIndex: Int = 0,
        reviewDateKey: String = "",
        reviewsToday: Int = 0
    ) {
        try {
            val (keptCards, _) = partitionVocabCardsForStorage(cards)
            val cardsArr = JSONArray()
            keptCards.forEach { c ->
                cardsArr.put(JSONObject().apply {
                    put("id", c.id)
                    put("phrase", c.phrase)
                    put("meaning", c.meaning)
                    put("tone", c.tone)
                    put("example1", c.example1)
                    put("example2", c.example2)
                    put("topic", c.topic)
                    put("distractors", JSONArray(c.distractors))
                    put("status", c.status)
                    put("isFavorite", c.isFavorite)
                    put("createdAt", c.createdAt)
                })
            }

            val cleanTopics = topics.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                .ifEmpty { DEFAULT_VOCAB_TOPICS }

            val root = JSONObject().apply {
                put("selectedTopic", selectedTopic)
                put("topics", JSONArray(cleanTopics))
                put("rotateIndex", rotateIndex)
                put("reviewDateKey", reviewDateKey)
                put("reviewsToday", reviewsToday)
                put("seenPhrases", JSONArray(seenPhrases.toList().takeLast(2500)))
                put("cards", cardsArr)
            }
            bridge.saveFile("config/vocab_deck.json", root.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadVocabDeck(): VocabDeckSnapshot? {
        return try {
            val bytes = bridge.readFile("config/vocab_deck.json") ?: return null
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            val topic = root.optString("selectedTopic", "Everyday Idioms").ifBlank { "Everyday Idioms" }
            val loadedTopics = mutableListOf<String>()
            root.optJSONArray("topics")?.let { tArr ->
                for (i in 0 until tArr.length()) {
                    val t = tArr.optString(i, "").trim()
                    if (t.isNotEmpty() && loadedTopics.none { it.equals(t, ignoreCase = true) }) {
                        loadedTopics.add(t)
                    }
                }
            }
            if (loadedTopics.isEmpty()) loadedTopics.addAll(DEFAULT_VOCAB_TOPICS)
            if (!topic.equals("All", ignoreCase = true) && loadedTopics.none { it.equals(topic, ignoreCase = true) }) {
                loadedTopics.add(topic)
            }

            val seenSet = mutableSetOf<String>()
            root.optJSONArray("seenPhrases")?.let { sArr ->
                for (i in 0 until sArr.length()) {
                    val s = sArr.optString(i, "").trim()
                    if (s.isNotEmpty()) seenSet.add(s)
                }
            }
            val cards = mutableListOf<com.omni.plugin.browser.models.VocabCard>()
            root.optJSONArray("cards")?.let { cArr ->
                for (i in 0 until cArr.length()) {
                    val obj = cArr.optJSONObject(i) ?: continue
                    val dist = mutableListOf<String>()
                    obj.optJSONArray("distractors")?.let { dArr ->
                        for (j in 0 until dArr.length()) {
                            dArr.optString(j, "").trim().takeIf { it.isNotEmpty() }?.let { dist.add(it) }
                        }
                    }
                    cards.add(
                        com.omni.plugin.browser.models.VocabCard(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            phrase = obj.optString("phrase", ""),
                            meaning = obj.optString("meaning", ""),
                            tone = obj.optString("tone", "Conversational"),
                            example1 = obj.optString("example1", ""),
                            example2 = obj.optString("example2", ""),
                            topic = obj.optString("topic", topic),
                            distractors = dist,
                            status = obj.optString("status", "NEW"),
                            isFavorite = obj.optBoolean("isFavorite", false),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                        )
                    )
                }
            }

            val todayKey = com.omni.plugin.browser.utils.getAnalyticsTodayKey()
            val savedDate = root.optString("reviewDateKey", "")
            val reviewsToday = if (savedDate == todayKey) root.optInt("reviewsToday", 0) else 0
            val rotateIdx = root.optInt("rotateIndex", 0).coerceAtLeast(0) % loadedTopics.size

            VocabDeckSnapshot(
                cards = cards.filter { it.phrase.isNotEmpty() && it.meaning.isNotEmpty() },
                seenPhrases = seenSet,
                selectedTopic = topic,
                topics = loadedTopics,
                rotateIndex = rotateIdx,
                reviewDateKey = todayKey,
                reviewsToday = reviewsToday
            )
        } catch (_: Exception) {
            null
        }
    }
    fun savePlaybooks(list: List<com.omni.plugin.browser.models.StudioPlaybook>) {
        try {
            val arr = JSONArray()
            list.forEach { p ->
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("title", p.title)
                    put("description", p.description)
                    put("content", p.content)
                    put("createdAt", p.createdAt)
                    put("updatedAt", p.updatedAt)
                }
                arr.put(obj)
            }
            bridge.saveFile("config/playbooks.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadPlaybooks(): List<com.omni.plugin.browser.models.StudioPlaybook>? {
        return try {
            val bytes = bridge.readFile("config/playbooks.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<com.omni.plugin.browser.models.StudioPlaybook>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    com.omni.plugin.browser.models.StudioPlaybook(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        title = obj.getString("title"),
                        description = obj.optString("description", ""),
                        content = obj.getString("content"),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun saveSystemPresets(list: List<com.omni.plugin.browser.models.SystemInstructionPreset>) {
        try {
            val arr = JSONArray()
            list.forEach { p ->
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("title", p.title)
                    put("body", p.body)
                    put("updatedAt", p.updatedAt)
                }
                arr.put(obj)
            }
            bridge.saveFile("config/system_presets.json", arr.toString().toByteArray(Charsets.UTF_8))
            autoMirrorVaultToDocuments()
        } catch (_: Exception) {}
    }

    fun loadSystemPresets(): List<com.omni.plugin.browser.models.SystemInstructionPreset>? {
        return try {
            val bytes = bridge.readFile("config/system_presets.json") ?: return null
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            val list = mutableListOf<com.omni.plugin.browser.models.SystemInstructionPreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    com.omni.plugin.browser.models.SystemInstructionPreset(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        title = obj.getString("title"),
                        body = obj.getString("body"),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    fun exportFullBackup(): File {
        CookieManager.getInstance().flush()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val backupFilename = "OmniBrowser_Backup_$timestamp.zip"
        val tempZipFile = File(context.cacheDir, backupFilename)

        ZipOutputStream(FileOutputStream(tempZipFile)).use { zos ->
            fun addFileToZip(relativePath: String, entryName: String) {
                val file = File(bridge.getPluginDir(), relativePath)
                if (file.exists() && file.isFile) {
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }

            addFileToZip("config/profiles.json", "profiles.json")
            addFileToZip("config/shortcuts.json", "shortcuts.json")
            addFileToZip("config/session.json", "session.json")
            addFileToZip("config/solver.json", "solver.json")
            addFileToZip("config/menu_layout.json", "menu_layout.json")
            addFileToZip("config/system_presets.json", "system_presets.json")
            addFileToZip("config/smart_notes.json", "smart_notes.json")
            addFileToZip("config/playbooks.json", "playbooks.json")
            addFileToZip("config/vocab_deck.json", "vocab_deck.json")
            addFileToZip("config/tab_groups.json", "tab_groups.json")
            addFileToZip("config/history.json", "history.json")
            addFileToZip("config/domain_upload_paths.json", "domain_upload_paths.json")
            addFileToZip("config/ai_studio_analytics.json", "ai_studio_analytics.json")

            val ideDir = File(bridge.getPluginDir(), "ide")
            if (ideDir.exists() && ideDir.isDirectory) {
                ideDir.walkTopDown().filter { it.isFile }.forEach { f ->
                    val relPath = "ide/" + f.relativeTo(ideDir).path.replace("\\", "/")
                    zos.putNextEntry(ZipEntry(relPath))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }

        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val targetDir = File(docsDir, "OmniBackups").apply { mkdirs() }
        val targetFile = File(targetDir, backupFilename)
        tempZipFile.copyTo(targetFile, overwrite = true)
        tempZipFile.delete()

        bridge.log("BACKUP", "Created backup: ${targetFile.absolutePath} (${targetFile.length()} bytes)")
        return targetFile
    }

    fun restoreFromBackup(uri: Uri): VaultRestoreData {
        val tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}.zip")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { output -> input.copyTo(output) }
        } ?: throw IllegalArgumentException("Cannot read backup file.")

        var loadedProfiles: List<BrowserProfile>? = null
        var loadedShortcuts: List<ShortcutItem>? = null
        var loadedTabs: List<BrowserTab>? = null
        var loadedActiveTabId: String? = null
        var loadedSelectedProfileId: String? = null
        var loadedApiKey: String? = null
        var loadedAutoSolve: Boolean? = null
        var loadedForceDark: Boolean? = null
        var loadedLocalPort: Int? = null
        var loadedActiveMenu: List<String>? = null
        var loadedHiddenMenu: List<String>? = null
        var loadedBottomMenu: List<String>? = null
        var loadedTopMenu: List<String>? = null
        var loadedTopLeftMenu: List<String>? = null
        var loadedSystemPresets: List<com.omni.plugin.browser.models.SystemInstructionPreset>? = null
        var loadedSmartNotes: List<com.omni.plugin.browser.models.SmartNote>? = null
        var loadedPlaybooks: List<com.omni.plugin.browser.models.StudioPlaybook>? = null

        ZipInputStream(tempFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val bytes = zis.readBytes()
                if (entry.name.startsWith("ide/")) {
                    bridge.saveFile(entry.name, bytes)
                } else {
                    when (entry.name) {
                        "profiles.json" -> {
                            bridge.saveFile("config/profiles.json", bytes)
                            val arr = JSONArray(String(bytes, Charsets.UTF_8))
                            val profs = mutableListOf<BrowserProfile>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                profs.add(BrowserProfile(obj.getString("id"), obj.getString("name"), obj.getLong("colorValue")))
                            }
                            if (profs.isNotEmpty()) loadedProfiles = profs
                        }
                        "shortcuts.json" -> {
                            bridge.saveFile("config/shortcuts.json", bytes)
                            val arr = JSONArray(String(bytes, Charsets.UTF_8))
                            val scs = mutableListOf<ShortcutItem>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                                                    scs.add(
                                        ShortcutItem(
                                            id = obj.optString("id", UUID.randomUUID().toString()),
                                            title = obj.getString("title"),
                                            url = obj.getString("url"),
                                            iconText = obj.optString("iconText", ""),
                                            colorValue = obj.optLong("colorValue", 0xFF4285F4),
                                            localSourcePath = obj.optString("localSourcePath", null).takeIf { !it.isNullOrEmpty() },
                                            isDefault = obj.optBoolean("isDefault", false),
                                            isGlobalProfile = obj.optBoolean("isGlobalProfile", false)
                                        )
                                    )
                            }
                            if (scs.isNotEmpty()) loadedShortcuts = scs
                        }
                        "session.json" -> {
                            bridge.saveFile("config/session.json", bytes)
                            val sObj = JSONObject(String(bytes, Charsets.UTF_8))
                            loadedActiveTabId = sObj.optString("activeTabId", "").takeIf { it.isNotEmpty() }
                            loadedSelectedProfileId = sObj.optString("selectedProfileId", "").takeIf { it.isNotEmpty() }
                            val arr = sObj.optJSONArray("tabs")
                            if (arr != null && arr.length() > 0) {
                                val tList = mutableListOf<BrowserTab>()
                                for (i in 0 until arr.length()) {
                                    val tObj = arr.getJSONObject(i)
                                    tList.add(
                                        BrowserTab(
                                            id = tObj.getString("id"),
                                            title = tObj.optString("title", "New Tab"),
                                            url = tObj.optString("url", "about:blank"),
                                            lastAccessedTime = tObj.optLong("lastAccessedTime", System.currentTimeMillis()),
                                            profileId = tObj.optString("profileId", "default"),
                                            isDesktop = tObj.optBoolean("isDesktop", false),
                                            isFavorite = tObj.optBoolean("isFavorite", false)
                                        )
                                    )
                                }
                                if (tList.isNotEmpty()) loadedTabs = tList
                            }
                        }
                        "solver.json" -> {
                            bridge.saveFile("config/solver.json", bytes)
                            val json = JSONObject(String(bytes, Charsets.UTF_8))
                            loadedApiKey = json.optString("apiKey", "")
                            loadedAutoSolve = json.optBoolean("autoSolve", true)
                            loadedForceDark = json.optBoolean("forceDark", false)
                            loadedLocalPort = json.optInt("localPort", 8080)
                        }
                        "menu_layout.json" -> {
                            bridge.saveFile("config/menu_layout.json", bytes)
                            val json = JSONObject(String(bytes, Charsets.UTF_8))
                            fun readArr(key: String): List<String> {
                                val list = mutableListOf<String>()
                                json.optJSONArray(key)?.let { arr ->
                                    for (i in 0 until arr.length()) list.add(arr.getString(i))
                                }
                                return list
                            }
                            val aMenu = readArr("activeMenuItems")
                            val hMenu = readArr("hiddenMenuItems")
                            val bMenu = readArr("bottomBarItems")
                            val tMenu = readArr("topBarItems")
                            val tlMenu = readArr("topLeftItems")
                            if (aMenu.isNotEmpty() || hMenu.isNotEmpty()) {
                                loadedActiveMenu = aMenu
                                loadedHiddenMenu = hMenu
                            }
                            if (bMenu.isNotEmpty()) loadedBottomMenu = bMenu
                            if (json.has("topBarItems")) loadedTopMenu = tMenu
                            if (json.has("topLeftItems")) loadedTopLeftMenu = tlMenu
                        }
                        "system_presets.json" -> {
                            bridge.saveFile("config/system_presets.json", bytes)
                            val arr = JSONArray(String(bytes, Charsets.UTF_8))
                            val presets = mutableListOf<com.omni.plugin.browser.models.SystemInstructionPreset>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                presets.add(
                                    com.omni.plugin.browser.models.SystemInstructionPreset(
                                        id = obj.optString("id", UUID.randomUUID().toString()),
                                        title = obj.getString("title"),
                                        body = obj.getString("body"),
                                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                                    )
                                )
                            }
                            if (presets.isNotEmpty()) loadedSystemPresets = presets
                        }
                        "smart_notes.json" -> {
                            bridge.saveFile("config/smart_notes.json", bytes)
                            val arr = JSONArray(String(bytes, Charsets.UTF_8))
                            val notes = mutableListOf<com.omni.plugin.browser.models.SmartNote>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                notes.add(
                                    com.omni.plugin.browser.models.SmartNote(
                                        id = obj.optString("id", UUID.randomUUID().toString()),
                                        title = obj.getString("title"),
                                        content = obj.getString("content"),
                                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                                    )
                                )
                            }
                            if (notes.isNotEmpty()) loadedSmartNotes = notes
                        }
                                                "ai_studio_analytics.json" -> {
                            bridge.saveFile("config/ai_studio_analytics.json", bytes)
                        }
                        "vocab_deck.json" -> {
                            bridge.saveFile("config/vocab_deck.json", bytes)
                        }
                        "playbooks.json" -> {
                            bridge.saveFile("config/playbooks.json", bytes)
                            val arr = JSONArray(String(bytes, Charsets.UTF_8))
                            val pbs = mutableListOf<com.omni.plugin.browser.models.StudioPlaybook>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                pbs.add(
                                    com.omni.plugin.browser.models.StudioPlaybook(
                                        id = obj.optString("id", UUID.randomUUID().toString()),
                                        title = obj.getString("title"),
                                        description = obj.optString("description", ""),
                                        content = obj.getString("content"),
                                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                                    )
                                )
                            }
                            if (pbs.isNotEmpty()) loadedPlaybooks = pbs
                        }
"ide_index.html" -> {
                            bridge.saveFile("ide/index.html", bytes)
                        }
                    }
                }
                entry = zis.nextEntry
            }
        }
        tempFile.delete()
        autoMirrorVaultToDocuments()

        return VaultRestoreData(
            profiles = loadedProfiles,
            shortcuts = loadedShortcuts,
            tabs = loadedTabs,
            activeTabId = loadedActiveTabId,
            selectedProfileId = loadedSelectedProfileId,
            solverApiKey = loadedApiKey,
            autoSolveEnabled = loadedAutoSolve,
            systemPresets = loadedSystemPresets,
            smartNotes = loadedSmartNotes,
            forceDark = loadedForceDark,
            localPort = loadedLocalPort,
            activeMenuItems = loadedActiveMenu,
            hiddenMenuItems = loadedHiddenMenu,
            bottomBarItems = loadedBottomMenu,
            topBarItems = loadedTopMenu,
            topLeftItems = loadedTopLeftMenu,
            playbooks = loadedPlaybooks
        )
    }
}