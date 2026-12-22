package com.omni.plugin.notes.storage

import android.os.Build
import android.os.Environment
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.omni.hub.api.HostBridge
import com.omni.plugin.notes.model.ChecklistEntry
import com.omni.plugin.notes.model.DefaultCreateAction
import com.omni.plugin.notes.model.NoteFolder
import com.omni.plugin.notes.model.NoteColor
import com.omni.plugin.notes.model.NoteItem
import com.omni.plugin.notes.model.NoteSecurity
import com.omni.plugin.notes.model.NoteSortOrder
import com.omni.plugin.notes.model.NoteStatus
import com.omni.plugin.notes.model.NoteThemeMode
import com.omni.plugin.notes.model.NoteType
import com.omni.plugin.notes.model.NoteViewMode
import com.omni.plugin.notes.model.NotesSettings
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class ColorNoteImportResult(
    val importedCount: Int,
    val skippedSystemCount: Int,
    val decryptedCount: Int,
    val lockedSkippedOrFailedCount: Int
)
data class PythonBatchPreview(
    val createdNotes: List<NoteItem>,
    val updatedNotes: List<NoteItem>,
    val trashedNoteIds: Set<String>,
    val deletedNoteIds: Set<String>,
    val createdFolders: List<NoteFolder>,
    val updatedFolders: List<NoteFolder>,
    val deletedFolderIds: Set<String>,
    val ignoredLockedIds: Set<String>
) {
    val hasChanges: Boolean
        get() = createdNotes.isNotEmpty() ||
            updatedNotes.isNotEmpty() ||
            deletedNoteIds.isNotEmpty() ||
            createdFolders.isNotEmpty() ||
            updatedFolders.isNotEmpty() ||
            deletedFolderIds.isNotEmpty()
}

object NoteRepository {
    private const val NOTES_FILE = "notes_db.json"
    private const val FOLDERS_FILE = "notes_folders.json"
    private const val SETTINGS_FILE = "notes_settings.json"
    private const val VAULT_BACKUP_NAME = "omni_notes_backup.json"
    private const val VAULT_PREV_BACKUP_NAME = "omni_notes_backup.prev.json"
    private const val VAULT_FOLDERS_BACKUP_NAME = "omni_notes_folders_backup.json"
    private const val VAULT_SETTINGS_BACKUP_NAME = "omni_notes_settings_backup.json"
    private const val PRE_PYTHON_NOTES_FILE = "pre_python_notes.json"
    private const val PRE_PYTHON_FOLDERS_FILE = "pre_python_folders.json"
    var pythonUndoRevision by mutableIntStateOf(0)
    @Volatile private var lastPythonUndoSnapshot: Pair<List<NoteItem>, List<NoteFolder>>? = null

    private val dbLock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    val notes = mutableStateListOf<NoteItem>()
    val folders = mutableStateListOf<NoteFolder>()
    var settings by mutableStateOf(NotesSettings())
    var dataRevision by mutableIntStateOf(0)
    var lastAutoVaultBackupMs by mutableLongStateOf(0L)
    @Volatile var isLoaded = false
    @Volatile private var lastKnownDbModifiedMs = 0L
    @Volatile private var lastKnownFoldersModifiedMs = 0L
    private val backupScheduler = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var pendingBackupFuture: java.util.concurrent.ScheduledFuture<*>? = null

    fun hasExternalVaultPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    fun snapshotNotes(): List<NoteItem> = synchronized(dbLock) { notes.toList() }
    fun snapshotFolders(): List<NoteFolder> = synchronized(dbLock) { folders.toList() }

    fun load(bridge: HostBridge, forceReload: Boolean = false) {
        if (isLoaded && !forceReload) return
        synchronized(dbLock) {
            if (isLoaded && !forceReload) return
            loadSettingsInternal(bridge)
            loadFoldersInternal(bridge)
            loadNotesInternal(bridge)
            isLoaded = true
        }
    }

    fun syncIfModifiedOnDisk(bridge: HostBridge) {
        val dbFile = File(bridge.getPluginDir(), NOTES_FILE)
        val fldFile = File(bridge.getPluginDir(), FOLDERS_FILE)
        val dbNewer = dbFile.exists() && dbFile.lastModified() > lastKnownDbModifiedMs
        val fldNewer = fldFile.exists() && fldFile.lastModified() > lastKnownFoldersModifiedMs
        if (!dbNewer && !fldNewer) return

        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
        }
    }

    private fun syncFromDiskIfNewerLocked(bridge: HostBridge) {
        val fldFile = File(bridge.getPluginDir(), FOLDERS_FILE)
        if (fldFile.exists() && fldFile.lastModified() > lastKnownFoldersModifiedMs) {
            loadFoldersInternal(bridge)
        }
        val dbFile = File(bridge.getPluginDir(), NOTES_FILE)
        if (dbFile.exists() && dbFile.lastModified() > lastKnownDbModifiedMs) {
            loadNotesInternal(bridge)
        }
    }

    private fun loadSettingsInternal(bridge: HostBridge) {
        try {
            var bytes = bridge.readFile(SETTINGS_FILE)
            if (bytes == null && hasExternalVaultPermission()) {
                val vaultSettings = getVaultSettingsBackupFile()
                if (vaultSettings.exists() && vaultSettings.length() > 0L) {
                    bytes = vaultSettings.readBytes()
                    bridge.saveFile(SETTINGS_FILE, bytes)
                }
            }
            if (bytes == null) return
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            val viewMode = runCatching { NoteViewMode.valueOf(obj.optString("viewMode", "GRID")) }
                .getOrDefault(NoteViewMode.GRID)
            val sortOrder = runCatching { NoteSortOrder.valueOf(obj.optString("sortOrder", "MODIFIED_DESC")) }
                .getOrDefault(NoteSortOrder.MODIFIED_DESC)
            val rawTheme = obj.optString("themeMode", "DARK")
            val themeMode = if (rawTheme == "PAPER") {
                NoteThemeMode.LIGHT
            } else {
                runCatching { NoteThemeMode.valueOf(rawTheme) }.getOrDefault(NoteThemeMode.DARK)
            }
            val isPaperMode = obj.optBoolean("isPaperMode", rawTheme == "PAPER")
            val defaultCreateAction = runCatching {
                DefaultCreateAction.valueOf(obj.optString("defaultCreateAction", "ASK"))
            }.getOrDefault(DefaultCreateAction.ASK)
            val isMarkdownEnabled = obj.optBoolean("isMarkdownEnabled", true)
            val masterPinHash = obj.optString("masterPinHash", "").takeIf { it.isNotBlank() && !it.equals("null", true) }
            settings = NotesSettings(
                viewMode = viewMode,
                sortOrder = sortOrder,
                themeMode = themeMode,
                isPaperMode = isPaperMode,
                defaultCreateAction = defaultCreateAction,
                isMarkdownEnabled = isMarkdownEnabled,
                masterPinHash = masterPinHash
            )
        } catch (_: Exception) {}
    }

    private fun loadNotesInternal(bridge: HostBridge) {
        try {
            val file = File(bridge.getPluginDir(), NOTES_FILE)
            if (!file.exists() || file.length() == 0L) {
                if (hasExternalVaultPermission()) {
                    val vaultFile = getVaultBackupFile()
                    if (vaultFile.exists() && vaultFile.length() > 0L) {
                        val resurrected = readNotesStreaming(vaultFile)
                        if (resurrected.isNotEmpty()) {
                            notes.clear()
                            notes.addAll(resurrected)
                            writeNotesStreaming(file, resurrected)
                            lastKnownDbModifiedMs = file.lastModified()
                            dataRevision++
                            bridge.log("OMNI_NOTES", "🛡️ Auto-resurrected ${resurrected.size} notes from Vault!")
                        }
                    }
                }
                return
            }
            val parsed = readNotesStreaming(file)
            lastKnownDbModifiedMs = file.lastModified()
            notes.clear()
            notes.addAll(parsed)
            dataRevision++
        } catch (e: Exception) {
            bridge.log("OMNI_NOTES_ERR", "Streaming load failed: ${e.message}")
        }
    }

    fun updateSettings(bridge: HostBridge, newSettings: NotesSettings) {
        synchronized(dbLock) {
            settings = newSettings
            saveSettingsInternal(bridge, newSettings)
        }
    }

    private fun buildSettingsJsonBytes(s: NotesSettings): ByteArray {
        val obj = JSONObject().apply {
            put("viewMode", s.viewMode.name)
            put("sortOrder", s.sortOrder.name)
            put("themeMode", s.themeMode.name)
            put("isPaperMode", s.isPaperMode)
            put("defaultCreateAction", s.defaultCreateAction.name)
            put("isMarkdownEnabled", s.isMarkdownEnabled)
            if (!s.masterPinHash.isNullOrBlank()) put("masterPinHash", s.masterPinHash)
        }
        return obj.toString(2).toByteArray(Charsets.UTF_8)
    }

    private fun saveSettingsInternal(bridge: HostBridge, s: NotesSettings) {
        try {
            bridge.saveFile(SETTINGS_FILE, buildSettingsJsonBytes(s))
            scheduleAutoVaultBackup(bridge)
        } catch (_: Exception) {}
    }

    fun upsertNote(bridge: HostBridge, note: NoteItem) {
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            val idx = notes.indexOfFirst { it.id == note.id }
            if (idx >= 0) {
                notes[idx] = note
            } else {
                notes.add(0, note)
            }
            saveNotesInternal(bridge)
        }
    }

    fun markReminderTriggered(bridge: HostBridge, noteId: String) {
        synchronized(dbLock) {
            val idx = notes.indexOfFirst { it.id == noteId }
            if (idx >= 0) {
                notes[idx] = notes[idx].copy(reminderTriggered = true)
                saveNotesInternal(bridge)
            }
        }
    }

    fun setStatus(bridge: HostBridge, noteId: String, status: NoteStatus) {
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            val idx = notes.indexOfFirst { it.id == noteId }
            if (idx >= 0) {
                val existing = notes[idx]
                notes[idx] = existing.copy(
                    status = status,
                    isPinned = if (status == NoteStatus.TRASH) false else existing.isPinned,
                    updatedAtMs = System.currentTimeMillis()
                )
                saveNotesInternal(bridge)
            }
        }
    }

    fun togglePin(bridge: HostBridge, noteId: String) {
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            val idx = notes.indexOfFirst { it.id == noteId }
            if (idx >= 0) {
                val existing = notes[idx]
                notes[idx] = existing.copy(
                    isPinned = !existing.isPinned,
                    updatedAtMs = System.currentTimeMillis()
                )
                saveNotesInternal(bridge)
            }
        }
    }

    fun deleteForever(bridge: HostBridge, noteId: String) {
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            notes.removeAll { it.id == noteId }
            saveNotesInternal(bridge)
        }
    }

    fun emptyTrash(bridge: HostBridge) {
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            notes.removeAll { it.status == NoteStatus.TRASH }
            saveNotesInternal(bridge)
        }
    }

    fun applyCustomOrder(bridge: HostBridge, orderedIds: List<String>) {
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            val indexMap = orderedIds.withIndex().associate { it.value to it.index }
            var fallbackIdx = orderedIds.size
            for (i in notes.indices) {
                val n = notes[i]
                val newIdx = indexMap[n.id] ?: fallbackIdx++
                notes[i] = n.copy(sortIndex = newIdx)
            }
            val updatedSettings = settings.copy(sortOrder = NoteSortOrder.CUSTOM)
            settings = updatedSettings
            saveSettingsInternal(bridge, updatedSettings)
            saveNotesInternal(bridge)
        }
    }

    fun batchSetStatus(bridge: HostBridge, ids: Set<String>, status: NoteStatus) {
        synchronized(dbLock) {
            val now = System.currentTimeMillis()
            for (i in notes.indices) {
                val n = notes[i]
                if (ids.contains(n.id)) {
                    notes[i] = n.copy(
                        status = status,
                        isPinned = if (status == NoteStatus.TRASH) false else n.isPinned,
                        updatedAtMs = now
                    )
                }
            }
            saveNotesInternal(bridge)
        }
    }

    fun batchSetPinned(bridge: HostBridge, ids: Set<String>, pinned: Boolean) {
        synchronized(dbLock) {
            val now = System.currentTimeMillis()
            for (i in notes.indices) {
                val n = notes[i]
                if (ids.contains(n.id)) {
                    notes[i] = n.copy(isPinned = pinned, updatedAtMs = now)
                }
            }
            saveNotesInternal(bridge)
        }
    }

    fun batchSetColor(bridge: HostBridge, ids: Set<String>, colorId: String) {
        synchronized(dbLock) {
            val now = System.currentTimeMillis()
            for (i in notes.indices) {
                val n = notes[i]
                if (ids.contains(n.id)) {
                    notes[i] = n.copy(colorId = colorId, updatedAtMs = now)
                }
            }
            saveNotesInternal(bridge)
        }
    }

    fun batchSetLocked(bridge: HostBridge, ids: Set<String>, locked: Boolean) {
        synchronized(dbLock) {
            val now = System.currentTimeMillis()
            for (i in notes.indices) {
                val n = notes[i]
                if (ids.contains(n.id)) {
                    notes[i] = n.copy(
                        isLocked = locked,
                        pinHash = if (!locked) null else n.pinHash,
                        updatedAtMs = now
                    )
                }
            }
            saveNotesInternal(bridge)
        }
    }

    fun batchDeleteForever(bridge: HostBridge, ids: Set<String>) {
        synchronized(dbLock) {
            notes.removeAll { ids.contains(it.id) }
            saveNotesInternal(bridge)
        }
    }

    fun upsertFolder(bridge: HostBridge, folder: NoteFolder) {
        synchronized(dbLock) {
            val idx = folders.indexOfFirst { it.id == folder.id }
            if (idx >= 0) {
                folders[idx] = folder
            } else {
                folders.add(0, folder)
            }
            saveFoldersInternal(bridge)
        }
    }

    fun touchFolderUsed(bridge: HostBridge, folderId: String?) {
        if (folderId.isNullOrBlank()) return
        synchronized(dbLock) {
            val idx = folders.indexOfFirst { it.id == folderId }
            if (idx >= 0) {
                folders[idx] = folders[idx].copy(lastUsedAtMs = System.currentTimeMillis())
                saveFoldersInternal(bridge)
            }
        }
    }

    fun deleteFolder(bridge: HostBridge, folderId: String) {
        synchronized(dbLock) {
            folders.removeAll { it.id == folderId }
            var notesTouched = false
            for (i in notes.indices) {
                if (notes[i].folderId == folderId) {
                    notes[i] = notes[i].copy(folderId = null)
                    notesTouched = true
                }
            }
            saveFoldersInternal(bridge)
            if (notesTouched) saveNotesInternal(bridge)
        }
    }

    fun batchMoveToFolder(bridge: HostBridge, ids: Set<String>, folderId: String?) {
        synchronized(dbLock) {
            val now = System.currentTimeMillis()
            for (i in notes.indices) {
                val n = notes[i]
                if (ids.contains(n.id)) {
                    notes[i] = n.copy(folderId = folderId, updatedAtMs = now)
                }
            }
            if (!folderId.isNullOrBlank()) {
                val fIdx = folders.indexOfFirst { it.id == folderId }
                if (fIdx >= 0) {
                    folders[fIdx] = folders[fIdx].copy(lastUsedAtMs = now)
                    saveFoldersInternal(bridge)
                }
            }
            saveNotesInternal(bridge)
        }
    }

    fun serializeNotesJson(): String {
        val arr = JSONArray()
        notes.forEach { n ->
            val checkArr = JSONArray()
            n.checklist.forEach { item ->
                checkArr.put(JSONObject().apply {
                    put("id", item.id)
                    put("text", item.text)
                    put("isChecked", item.isChecked)
                })
            }
            val obj = JSONObject().apply {
                put("id", n.id)
                put("title", n.title)
                put("content", n.content)
                put("type", n.type.name)
                put("checklist", checkArr)
                put("colorId", n.colorId)
                put("isPinned", n.isPinned)
                put("isLocked", n.isLocked)
                put("sortIndex", n.sortIndex)
                put("status", n.status.name)
                if (!n.pinHash.isNullOrBlank()) put("pinHash", n.pinHash)
                if (n.reminderAtMs != null) put("reminderAtMs", n.reminderAtMs)
                put("reminderTriggered", n.reminderTriggered)
                put("createdAtMs", n.createdAtMs)
                put("updatedAtMs", n.updatedAtMs)
            }
            arr.put(obj)
        }
        return arr.toString(2)
    }

    private fun parseNotesJson(rawJson: String): List<NoteItem> {
        val result = mutableListOf<NoteItem>()
        val arr = JSONArray(rawJson)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val checkArr = obj.optJSONArray("checklist") ?: JSONArray()
            val checklist = mutableListOf<ChecklistEntry>()
            for (j in 0 until checkArr.length()) {
                val c = checkArr.getJSONObject(j)
                checklist.add(
                    ChecklistEntry(
                        id = c.optString("id", "chk_${i}_$j"),
                        text = c.optString("text", ""),
                        isChecked = c.optBoolean("isChecked", false)
                    )
                )
            }
            val type = runCatching { NoteType.valueOf(obj.optString("type", "TEXT")) }.getOrDefault(NoteType.TEXT)
            val status = runCatching { NoteStatus.valueOf(obj.optString("status", "ACTIVE")) }.getOrDefault(NoteStatus.ACTIVE)
            val pinHash = obj.optString("pinHash", "").takeIf { it.isNotBlank() && !it.equals("null", true) }
            val isLocked = obj.optBoolean("isLocked", false) || !pinHash.isNullOrBlank()
            val reminderAt = if (obj.has("reminderAtMs") && !obj.isNull("reminderAtMs")) obj.getLong("reminderAtMs") else null

            result.add(
                NoteItem(
                    id = obj.getString("id"),
                    title = obj.optString("title", ""),
                    content = obj.optString("content", ""),
                    type = type,
                    checklist = checklist,
                    colorId = obj.optString("colorId", "yellow"),
                    isPinned = obj.optBoolean("isPinned", false),
                    isLocked = isLocked,
                    sortIndex = obj.optInt("sortIndex", i),
                    status = status,
                    pinHash = pinHash,
                    reminderAtMs = reminderAt,
                    reminderTriggered = obj.optBoolean("reminderTriggered", false),
                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                    updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                )
            )
        }
        return result
    }

    private fun saveNotesInternal(bridge: HostBridge) {
        isLoaded = true
        dataRevision++
        val snapshot = notes.toList()
        val targetFile = File(bridge.getPluginDir(), NOTES_FILE)
        ioExecutor.execute {
            writeNotesStreaming(targetFile, snapshot)
        }
        scheduleAutoVaultBackup(bridge)
    }

    private fun scheduleAutoVaultBackup(bridge: HostBridge) {
        if (!hasExternalVaultPermission()) return
        pendingBackupFuture?.cancel(false)
        pendingBackupFuture = backupScheduler.schedule({
            ioExecutor.execute {
                try {
                    val notesSnap = snapshotNotes()
                    val foldersSnap = snapshotFolders()
                    val settingsBytes = synchronized(dbLock) { buildSettingsJsonBytes(settings) }
                    val mainFile = getVaultBackupFile()
                    if (mainFile.exists() && mainFile.length() > 0L) {
                        mainFile.copyTo(getVaultPrevBackupFile(), overwrite = true)
                    }
                    writeNotesStreaming(mainFile, notesSnap)
                    writeFoldersStreaming(getVaultFoldersBackupFile(), foldersSnap)
                    getVaultSettingsBackupFile().writeBytes(settingsBytes)
                    lastAutoVaultBackupMs = System.currentTimeMillis()
                } catch (_: Exception) {}
            }
        }, 1800L, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun writeNotesStreaming(targetFile: File, items: List<NoteItem>) {
        try {
            targetFile.parentFile?.mkdirs()
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
            JsonWriter(BufferedWriter(OutputStreamWriter(BufferedOutputStream(FileOutputStream(tmpFile)), Charsets.UTF_8), 16384)).use { writer ->
                writer.beginArray()
                for (n in items) {
                    writer.beginObject()
                    writer.name("id").value(n.id)
                    writer.name("title").value(n.title)
                    writer.name("content").value(n.content)
                    if (n.marginContent.isNotEmpty()) writer.name("marginContent").value(n.marginContent)
                    writer.name("type").value(n.type.name)
                    writer.name("checklist")
                    writer.beginArray()
                    for (c in n.checklist) {
                        writer.beginObject()
                        writer.name("id").value(c.id)
                        writer.name("text").value(c.text)
                        writer.name("isChecked").value(c.isChecked)
                        writer.endObject()
                    }
                    writer.endArray()
                    writer.name("colorId").value(n.colorId)
                    writer.name("isPinned").value(n.isPinned)
                    writer.name("isLocked").value(n.isLocked)
                    writer.name("sortIndex").value(n.sortIndex.toLong())
                    if (!n.folderId.isNullOrBlank()) writer.name("folderId").value(n.folderId)
                    writer.name("status").value(n.status.name)
                    if (!n.pinHash.isNullOrBlank()) writer.name("pinHash").value(n.pinHash)
                    if (n.reminderAtMs != null) writer.name("reminderAtMs").value(n.reminderAtMs)
                    writer.name("reminderTriggered").value(n.reminderTriggered)
                    writer.name("createdAtMs").value(n.createdAtMs)
                    writer.name("updatedAtMs").value(n.updatedAtMs)
                    writer.endObject()
                }
                writer.endArray()
                writer.flush()
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            if (targetFile.name == NOTES_FILE) {
                lastKnownDbModifiedMs = targetFile.lastModified()
            }
        } catch (_: Exception) {}
    }

    private fun readNotesStreaming(sourceFile: File): List<NoteItem> {
        val result = mutableListOf<NoteItem>()
        JsonReader(InputStreamReader(BufferedInputStream(FileInputStream(sourceFile), 16384), Charsets.UTF_8)).use { reader ->
            reader.beginArray()
            var idx = 0
            while (reader.hasNext()) {
                var id = ""
                var title = ""
                var content = ""
                var marginContent = ""
                var type = NoteType.TEXT
                val checklist = mutableListOf<ChecklistEntry>()
                var colorId = "yellow"
                var isPinned = false
                var isLockedFlag = false
                var sortIndex = idx
                var folderId: String? = null
                var status = NoteStatus.ACTIVE
                var pinHash: String? = null
                var reminderAtMs: Long? = null
                var reminderTriggered = false
                var createdAtMs = System.currentTimeMillis()
                var updatedAtMs = createdAtMs

                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    if (reader.peek() == JsonToken.NULL) {
                        reader.skipValue()
                        continue
                    }
                    when (name) {
                        "id" -> id = reader.nextString()
                        "title" -> title = reader.nextString()
                        "content" -> content = reader.nextString()
                        "marginContent" -> marginContent = reader.nextString()
                        "type" -> type = runCatching { NoteType.valueOf(reader.nextString()) }.getOrDefault(NoteType.TEXT)
                        "checklist" -> {
                            reader.beginArray()
                            var cIdx = 0
                            while (reader.hasNext()) {
                                var cId = "chk_${idx}_$cIdx"
                                var cText = ""
                                var cChecked = false
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    val cName = reader.nextName()
                                    if (reader.peek() == JsonToken.NULL) {
                                        reader.skipValue()
                                        continue
                                    }
                                    when (cName) {
                                        "id" -> cId = reader.nextString()
                                        "text" -> cText = reader.nextString()
                                        "isChecked" -> cChecked = reader.nextBoolean()
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                                checklist.add(ChecklistEntry(cId, cText, cChecked))
                                cIdx++
                            }
                            reader.endArray()
                        }
                        "colorId" -> colorId = reader.nextString()
                        "isPinned" -> isPinned = reader.nextBoolean()
                        "isLocked" -> isLockedFlag = reader.nextBoolean()
                        "sortIndex" -> sortIndex = reader.nextInt()
                        "folderId" -> folderId = reader.nextString().takeIf { it.isNotBlank() && !it.equals("null", true) }
                        "status" -> status = runCatching { NoteStatus.valueOf(reader.nextString()) }.getOrDefault(NoteStatus.ACTIVE)
                        "pinHash" -> pinHash = reader.nextString().takeIf { it.isNotBlank() && !it.equals("null", true) }
                        "reminderAtMs" -> reminderAtMs = reader.nextLong()
                        "reminderTriggered" -> reminderTriggered = reader.nextBoolean()
                        "createdAtMs" -> createdAtMs = reader.nextLong()
                        "updatedAtMs" -> updatedAtMs = reader.nextLong()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()

                if (id.isNotBlank()) {
                    result.add(
                        NoteItem(
                            id = id,
                            title = title,
                            content = content,
                            marginContent = marginContent,
                            type = type,
                            checklist = checklist,
                            colorId = colorId,
                            isPinned = isPinned,
                            isLocked = isLockedFlag || !pinHash.isNullOrBlank(),
                            sortIndex = sortIndex,
                            folderId = folderId,
                            status = status,
                            pinHash = pinHash,
                            reminderAtMs = reminderAtMs,
                            reminderTriggered = reminderTriggered,
                            createdAtMs = createdAtMs,
                            updatedAtMs = updatedAtMs
                        )
                    )
                }
                idx++
            }
            reader.endArray()
        }
        return result
    }

    private fun loadFoldersInternal(bridge: HostBridge) {
        try {
            val file = File(bridge.getPluginDir(), FOLDERS_FILE)
            if (!file.exists() || file.length() == 0L) return
            val parsed = readFoldersStreaming(file)
            lastKnownFoldersModifiedMs = file.lastModified()
            folders.clear()
            folders.addAll(parsed)
            dataRevision++
        } catch (_: Exception) {}
    }

    private fun saveFoldersInternal(bridge: HostBridge) {
        dataRevision++
        val snapshot = folders.toList()
        val targetFile = File(bridge.getPluginDir(), FOLDERS_FILE)
        ioExecutor.execute {
            writeFoldersStreaming(targetFile, snapshot)
        }
    }

    private fun writeFoldersStreaming(targetFile: File, items: List<NoteFolder>) {
        try {
            targetFile.parentFile?.mkdirs()
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
            JsonWriter(BufferedWriter(OutputStreamWriter(BufferedOutputStream(FileOutputStream(tmpFile)), Charsets.UTF_8), 4096)).use { writer ->
                writer.beginArray()
                for (f in items) {
                    writer.beginObject()
                    writer.name("id").value(f.id)
                    writer.name("name").value(f.name)
                    writer.name("colorId").value(f.colorId)
                    writer.name("icon").value(f.icon)
                    writer.name("lastUsedAtMs").value(f.lastUsedAtMs)
                    writer.name("createdAtMs").value(f.createdAtMs)
                    writer.endObject()
                }
                writer.endArray()
                writer.flush()
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            if (targetFile.name == FOLDERS_FILE) {
                lastKnownFoldersModifiedMs = targetFile.lastModified()
            }
        } catch (_: Exception) {}
    }

    private fun readFoldersStreaming(sourceFile: File): List<NoteFolder> {
        val result = mutableListOf<NoteFolder>()
        JsonReader(InputStreamReader(BufferedInputStream(FileInputStream(sourceFile), 4096), Charsets.UTF_8)).use { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                var id = ""
                var name = ""
                var colorId = "blue"
                var icon = "📁"
                var lastUsedAtMs = System.currentTimeMillis()
                var createdAtMs = lastUsedAtMs
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    if (reader.peek() == JsonToken.NULL) {
                        reader.skipValue()
                        continue
                    }
                    when (key) {
                        "id" -> id = reader.nextString()
                        "name" -> name = reader.nextString()
                        "colorId" -> colorId = reader.nextString()
                        "icon" -> icon = reader.nextString()
                        "lastUsedAtMs" -> lastUsedAtMs = reader.nextLong()
                        "createdAtMs" -> createdAtMs = reader.nextLong()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                if (id.isNotBlank() && name.isNotBlank()) {
                    result.add(NoteFolder(id, name, colorId, icon, lastUsedAtMs, createdAtMs))
                }
            }
            reader.endArray()
        }
        return result
    }

    private fun getVaultBackupFile(): File {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(File(docsDir, ".omni_runtime"), "notes_backup")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, VAULT_BACKUP_NAME)
    }

    private fun getVaultPrevBackupFile(): File {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(File(docsDir, ".omni_runtime"), "notes_backup")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, VAULT_PREV_BACKUP_NAME)
    }

    private fun getVaultFoldersBackupFile(): File {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(File(docsDir, ".omni_runtime"), "notes_backup")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, VAULT_FOLDERS_BACKUP_NAME)
    }

    private fun getVaultSettingsBackupFile(): File {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(File(docsDir, ".omni_runtime"), "notes_backup")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, VAULT_SETTINGS_BACKUP_NAME)
    }

    fun exportVaultBackup(bridge: HostBridge): String? {
        return try {
            val snapshot = snapshotNotes()
            val folderSnap = snapshotFolders()
            val settingsBytes = synchronized(dbLock) { buildSettingsJsonBytes(settings) }
            val file = getVaultBackupFile()
            if (file.exists() && file.length() > 0L) {
                file.copyTo(getVaultPrevBackupFile(), overwrite = true)
            }
            writeNotesStreaming(file, snapshot)
            writeFoldersStreaming(getVaultFoldersBackupFile(), folderSnap)
            getVaultSettingsBackupFile().writeBytes(settingsBytes)
            lastAutoVaultBackupMs = System.currentTimeMillis()
            bridge.log("OMNI_NOTES", "Exported ${snapshot.size} notes & ${folderSnap.size} folders to vault: ${file.absolutePath}")
            file.absolutePath
        } catch (e: Exception) {
            bridge.log("OMNI_NOTES_ERR", "Vault export failed: ${e.message}")
            null
        }
    }

    fun importVaultBackup(bridge: HostBridge): Int {
        return try {
            val file = getVaultBackupFile()
            if (!file.exists() || file.length() == 0L) return -1
            val imported = readNotesStreaming(file)
            val foldersFile = getVaultFoldersBackupFile()
            val importedFolders = if (foldersFile.exists() && foldersFile.length() > 0L) readFoldersStreaming(foldersFile) else emptyList()
            synchronized(dbLock) {
                if (importedFolders.isNotEmpty()) {
                    val existingFolders = folders.associateBy { it.id }.toMutableMap()
                    importedFolders.forEach { f ->
                        val cur = existingFolders[f.id]
                        if (cur == null || f.lastUsedAtMs > cur.lastUsedAtMs) existingFolders[f.id] = f
                    }
                    folders.clear()
                    folders.addAll(existingFolders.values)
                    saveFoldersInternal(bridge)
                }
                val existingById = notes.associateBy { it.id }.toMutableMap()
                var addedOrUpdated = 0
                imported.forEach { item ->
                    val current = existingById[item.id]
                    if (current == null || item.updatedAtMs > current.updatedAtMs) {
                        existingById[item.id] = item
                        addedOrUpdated++
                    }
                }
                notes.clear()
                notes.addAll(existingById.values.sortedByDescending { it.updatedAtMs })
                saveNotesInternal(bridge)
                addedOrUpdated
            }
        } catch (e: Exception) {
            bridge.log("OMNI_NOTES_ERR", "Vault import failed: ${e.message}")
            -2
        }
    }

    fun countEncryptedInColorNoteJson(rawJson: String): Int {
        return try {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("notes") ?: return 0
            var count = 0
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val state = obj.optInt("active_state", 0)
                if (state != 256 && state != 32 && obj.optInt("encrypted", 0) != 0) {
                    count++
                }
            }
            count
        } catch (_: Exception) {
            0
        }
    }

    private fun derivePkcs12Sha256Key(
        password: String,
        salt: ByteArray,
        iterations: Int = 20,
        keyLen: Int = 32
    ): ByteArray {
        val u = 32
        val v = 64
        val d = ByteArray(v) { 1 }
        val sLen = if (salt.isEmpty()) 0 else ((salt.size + v - 1) / v) * v
        val s = ByteArray(sLen) { i -> salt[i % salt.size] }

        val pwBytes = if (password.isEmpty()) {
            ByteArray(0)
        } else {
            ByteArray(password.length * 2 + 2).also { out ->
                for (i in password.indices) {
                    val code = password[i].code
                    out[i * 2] = (code ushr 8).toByte()
                    out[i * 2 + 1] = (code and 0xFF).toByte()
                }
            }
        }
        val pLen = if (pwBytes.isEmpty()) 0 else ((pwBytes.size + v - 1) / v) * v
        val p = ByteArray(pLen) { i -> pwBytes[i % pwBytes.size] }

        val combined = ByteArray(s.size + p.size)
        System.arraycopy(s, 0, combined, 0, s.size)
        System.arraycopy(p, 0, combined, s.size, p.size)

        val digest = MessageDigest.getInstance("SHA-256")
        val c = (keyLen + u - 1) / u
        val dKey = ByteArray(c * u)

        for (i in 0 until c) {
            digest.reset()
            digest.update(d)
            digest.update(combined)
            var a = digest.digest()
            for (iter in 1 until iterations) {
                digest.reset()
                a = digest.digest(a)
            }
            System.arraycopy(a, 0, dKey, i * u, u)
            if (i + 1 < c) {
                val b = ByteArray(v) { idx -> a[idx % a.size] }
                var offset = 0
                while (offset < combined.size) {
                    var carry = 1
                    for (j in v - 1 downTo 0) {
                        val sum = (combined[offset + j].toInt() and 0xFF) + (b[j].toInt() and 0xFF) + carry
                        combined[offset + j] = (sum and 0xFF).toByte()
                        carry = sum ushr 8
                    }
                    offset += v
                }
            }
        }
        return dKey.copyOf(keyLen)
    }

    private fun tryDecryptAes256Pbe(cipherBytes: ByteArray, password: String): String? {
        val salt = "ColorNote Fixed Salt".toByteArray(Charsets.UTF_8)
        val zeroIv = ByteArray(16)

        // 1. Try native BC PBE provider if available
        try {
            val factory = javax.crypto.SecretKeyFactory.getInstance("PBEWITHSHA256AND256BITAES-CBC-BC", "BC")
            val secret = factory.generateSecret(javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 20))
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(secret.encoded, "AES"), IvParameterSpec(zeroIv))
            val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            if (!plain.contains('\uFFFD')) return plain
        } catch (_: Exception) {}

        // 2. Pure-Kotlin RFC 7292 PKCS#12 SHA-256 fallback (works on all Android versions)
        try {
            val key = derivePkcs12Sha256Key(password, salt, iterations = 20, keyLen = 32)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(zeroIv))
            val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            if (!plain.contains('\uFFFD')) return plain
        } catch (_: Exception) {}

        return null
    }

    private fun tryDecryptMd5Openssl(cipherBytes: ByteArray, password: String): String? {
        if (password.isEmpty()) return null
        val pwBytes = password.toByteArray(Charsets.UTF_8)
        val salt = "ColorNote Fixed Salt".toByteArray(Charsets.UTF_8)
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(pwBytes)
        md5.update(salt)
        val d0 = md5.digest()

        md5.reset()
        md5.update(d0)
        md5.update(pwBytes)
        md5.update(salt)
        val d1 = md5.digest()

        for ((keyBytes, ivBytes) in listOf(Pair(d0, d1), Pair(d0, ByteArray(16)))) {
            try {
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
                val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
                if (!plain.contains('\uFFFD')) return plain
            } catch (_: Exception) {}
        }
        return null
    }

    private fun decryptColorNoteText(base64Cipher: String, password: String, encryptionMode: Int): String? {
        if (base64Cipher.isBlank()) return null
        val cipherBytes = try {
            Base64.decode(base64Cipher.trim(), Base64.DEFAULT)
        } catch (_: Exception) {
            return null
        }
        if (cipherBytes.isEmpty() || cipherBytes.size % 16 != 0) return null

        val candidates = if (encryptionMode == 1) {
            listOf("ColorNote Password", password).distinct().filter { it.isNotEmpty() }
        } else {
            listOf(password, "ColorNote Password").distinct().filter { it.isNotEmpty() }
        }

        for (pw in candidates) {
            tryDecryptAes256Pbe(cipherBytes, pw)?.let { return it }
        }
        for (pw in candidates) {
            tryDecryptMd5Openssl(cipherBytes, pw)?.let { return it }
        }
        return null
    }

    private fun mapColorNoteColor(colorIndex: Int): String {
        return when (colorIndex) {
            1 -> "red"
            2 -> "orange"
            3 -> "yellow"
            4 -> "green"
            5 -> "blue"
            6 -> "purple"
            7, 8 -> "slate"
            9 -> "pearl"
            else -> "yellow"
        }
    }

    private fun parseColorNoteChecklist(noteId: String, rawBody: String): List<ChecklistEntry> {
        return rawBody.lines()
            .filter { it.isNotBlank() }
            .mapIndexed { idx, line ->
                val trimmed = line.trimStart()
                val checked = trimmed.startsWith("[V] ", ignoreCase = true) ||
                    trimmed.startsWith("[x] ", ignoreCase = true) ||
                    trimmed == "[V]" || trimmed.equals("[x]", ignoreCase = true)
                val cleanText = when {
                    trimmed.startsWith("[ ] ") -> trimmed.drop(4)
                    trimmed.startsWith("[V] ", ignoreCase = true) -> trimmed.drop(4)
                    trimmed.startsWith("[x] ", ignoreCase = true) -> trimmed.drop(4)
                    trimmed.startsWith("[] ") -> trimmed.drop(3)
                    else -> trimmed
                }
                ChecklistEntry(
                    id = "chk_${noteId}_$idx",
                    text = cleanText,
                    isChecked = checked
                )
            }
    }

    fun importColorNoteJson(
        bridge: HostBridge,
        rawJson: String,
        decryptPassword: String?
    ): ColorNoteImportResult {
        val root = JSONObject(rawJson)
        val arr = root.getJSONArray("notes")

        var skippedSystem = 0
        var decryptedOk = 0
        var lockedFailed = 0
        val deduped = LinkedHashMap<String, JSONObject>()

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val activeState = obj.optInt("active_state", 0)
            if (activeState == 256 || activeState == 32) {
                skippedSystem++
                continue
            }
            val uuid = obj.optString("uuid", "").ifBlank { "row_${obj.optLong("_id", i.toLong())}" }
            val existing = deduped[uuid]
            if (existing == null || obj.optLong("modified_date", 0L) >= existing.optLong("modified_date", 0L)) {
                deduped[uuid] = obj
            }
        }

        val parsedItems = mutableListOf<NoteItem>()
        for ((uuid, obj) in deduped) {
            val id = "cn_$uuid"
            val activeState = obj.optInt("active_state", 0)
            val space = obj.optInt("space", 0)
            val status = when {
                activeState == 16 -> NoteStatus.TRASH
                activeState == 0 && space == 16 -> NoteStatus.ARCHIVED
                else -> NoteStatus.ACTIVE
            }

            val encryptionMode = obj.optInt("encrypted", 0)
            val isEncrypted = encryptionMode != 0
            val rawNoteBody = obj.optString("note", "")
            val resolvedBody = if (isEncrypted) {
                val decoded = if (decryptPassword != null) {
                    decryptColorNoteText(rawNoteBody, decryptPassword, encryptionMode)
                } else null
                if (decoded != null) {
                    decryptedOk++
                    decoded
                } else {
                    lockedFailed++
                    continue
                }
            } else {
                rawNoteBody
            }

            val isChecklist = obj.optInt("type", 0) == 16
            val checklist = if (isChecklist) parseColorNoteChecklist(id, resolvedBody) else emptyList()
            val textContent = if (isChecklist) "" else resolvedBody
            val createdMs = obj.optLong("created_date", System.currentTimeMillis()).takeIf { it > 0L } ?: System.currentTimeMillis()
            val modifiedMs = obj.optLong("modified_date", createdMs).takeIf { it > 0L } ?: createdMs

            parsedItems.add(
                NoteItem(
                    id = id,
                    title = obj.optString("title", ""),
                    content = textContent,
                    type = if (isChecklist) NoteType.CHECKLIST else NoteType.TEXT,
                    checklist = checklist,
                    colorId = mapColorNoteColor(obj.optInt("color_index", 3)),
                    isPinned = obj.optInt("importance", 0) > 0,
                    isLocked = isEncrypted,
                    status = status,
                    createdAtMs = createdMs,
                    updatedAtMs = modifiedMs
                )
            )
        }

        synchronized(dbLock) {
            val existingById = notes.associateBy { it.id }.toMutableMap()
            var importedCount = 0
            parsedItems.forEach { item ->
                val current = existingById[item.id]
                if (current == null || item.updatedAtMs > current.updatedAtMs) {
                    existingById[item.id] = if (current != null) {
                        item.copy(sortIndex = current.sortIndex, folderId = current.folderId)
                    } else item
                    importedCount++
                }
            }
            if (decryptedOk > 0 && settings.masterPinHash.isNullOrBlank() && !decryptPassword.isNullOrEmpty()) {
                val updatedSettings = settings.copy(masterPinHash = NoteSecurity.hashPin(decryptPassword))
                settings = updatedSettings
                saveSettingsInternal(bridge, updatedSettings)
            }
            notes.clear()
            notes.addAll(existingById.values.sortedByDescending { it.updatedAtMs })
            saveNotesInternal(bridge)
            return ColorNoteImportResult(
                importedCount = importedCount,
                skippedSystemCount = skippedSystem,
                decryptedCount = decryptedOk,
                lockedSkippedOrFailedCount = lockedFailed
            )
        }
    }

    fun getPythonSandboxDir(): File {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        return File(File(docsDir, ".omni_runtime"), "notes_python").apply {
            if (!exists()) mkdirs()
        }
    }

    fun serializeNotesForPython(items: List<NoteItem>): String {
        val arr = JSONArray()
        items.forEach { n ->
            if (n.isLocked) return@forEach
            val checkArr = JSONArray()
            n.checklist.forEach { c ->
                checkArr.put(
                    JSONObject().apply {
                        put("id", c.id)
                        put("text", c.text)
                        put("isChecked", c.isChecked)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("title", n.title)
                    put("content", n.content)
                    put("marginContent", n.marginContent)
                    put("type", n.type.name)
                    put("checklist", checkArr)
                    put("colorId", n.colorId)
                    put("isPinned", n.isPinned)
                    put("isLocked", false)
                    put("sortIndex", n.sortIndex)
                    if (n.folderId != null) put("folderId", n.folderId) else put("folderId", JSONObject.NULL)
                    put("status", n.status.name)
                    if (n.reminderAtMs != null) put("reminderAtMs", n.reminderAtMs) else put("reminderAtMs", JSONObject.NULL)
                    put("reminderTriggered", n.reminderTriggered)
                    put("createdAtMs", n.createdAtMs)
                    put("updatedAtMs", n.updatedAtMs)
                }
            )
        }
        return arr.toString()
    }

    fun serializeFoldersForPython(items: List<NoteFolder>): String {
        val arr = JSONArray()
        items.forEach { f ->
            arr.put(
                JSONObject().apply {
                    put("id", f.id)
                    put("name", f.name)
                    put("colorId", f.colorId)
                    put("icon", f.icon)
                    put("lastUsedAtMs", f.lastUsedAtMs)
                    put("createdAtMs", f.createdAtMs)
                }
            )
        }
        return arr.toString()
    }

    private fun parsePythonNoteObject(obj: JSONObject, fallbackIdx: Int): NoteItem? {
        val now = System.currentTimeMillis()
        val rawId = obj.optString("id", "").trim()
        val id = if (rawId.isNotEmpty() && !rawId.equals("null", true)) rawId else "py_${now}_$fallbackIdx"
        val title = if (obj.isNull("title")) "" else obj.optString("title", "")
        val content = if (obj.isNull("content")) "" else obj.optString("content", "")
        val marginContent = if (obj.isNull("marginContent")) "" else obj.optString("marginContent", "")
        val type = runCatching { NoteType.valueOf(obj.optString("type", "TEXT").uppercase()) }.getOrDefault(NoteType.TEXT)
        val status = runCatching { NoteStatus.valueOf(obj.optString("status", "ACTIVE").uppercase()) }.getOrDefault(NoteStatus.ACTIVE)
        val colorId = NoteColor.fromId(obj.optString("colorId", NoteColor.YELLOW.id)).id
        val folderId = if (obj.has("folderId") && !obj.isNull("folderId")) {
            obj.optString("folderId", "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
        } else null
        val reminderAtMs = if (obj.has("reminderAtMs") && !obj.isNull("reminderAtMs")) {
            obj.optLong("reminderAtMs", 0L).takeIf { it > 0L }
        } else null
        val createdAtMs = obj.optLong("createdAtMs", now).takeIf { it > 0L } ?: now
        val updatedAtMs = obj.optLong("updatedAtMs", now).takeIf { it > 0L } ?: now

        val checklist = mutableListOf<ChecklistEntry>()
        val chkArr = obj.optJSONArray("checklist")
        if (chkArr != null) {
            for (i in 0 until chkArr.length()) {
                val item = chkArr.opt(i)
                when (item) {
                    is JSONObject -> {
                        val cId = item.optString("id", "").trim().ifEmpty { "chk_${id}_$i" }
                        val cText = if (item.isNull("text")) "" else item.optString("text", "")
                        checklist.add(ChecklistEntry(cId, cText, item.optBoolean("isChecked", false)))
                    }
                    is String -> checklist.add(ChecklistEntry("chk_${id}_$i", item, false))
                }
            }
        }

        return NoteItem(
            id = id,
            title = title,
            content = content,
            marginContent = marginContent,
            type = type,
            checklist = checklist,
            colorId = colorId,
            isPinned = if (status == NoteStatus.TRASH) false else obj.optBoolean("isPinned", false),
            isLocked = false,
            sortIndex = obj.optInt("sortIndex", 0),
            folderId = folderId,
            status = status,
            pinHash = null,
            reminderAtMs = reminderAtMs,
            reminderTriggered = obj.optBoolean("reminderTriggered", false),
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs
        )
    }

    private fun parsePythonFolderObject(obj: JSONObject, fallbackIdx: Int): NoteFolder? {
        val now = System.currentTimeMillis()
        val rawId = obj.optString("id", "").trim()
        val id = if (rawId.isNotEmpty() && !rawId.equals("null", true)) rawId else "fld_py_${now}_$fallbackIdx"
        val name = if (obj.isNull("name")) "" else obj.optString("name", "").trim()
        if (name.isEmpty()) return null
        val colorId = NoteColor.fromId(obj.optString("colorId", NoteColor.BLUE.id)).id
        val icon = obj.optString("icon", "📁").ifBlank { "📁" }
        val lastUsedAtMs = obj.optLong("lastUsedAtMs", now).takeIf { it > 0L } ?: now
        val createdAtMs = obj.optLong("createdAtMs", now).takeIf { it > 0L } ?: now
        return NoteFolder(id, name, colorId, icon, lastUsedAtMs, createdAtMs)
    }

    fun computePythonPreview(txJson: String, scopeIds: Set<String>): PythonBatchPreview {
        val root = JSONObject(txJson)
        val currentNotes = snapshotNotes()
        val currentFolders = snapshotFolders()
        val notesById = currentNotes.associateBy { it.id }
        val foldersById = currentFolders.associateBy { it.id }

        val createdNotes = mutableListOf<NoteItem>()
        val updatedNotes = mutableListOf<NoteItem>()
        val trashedNoteIds = linkedSetOf<String>()
        val deletedNoteIds = linkedSetOf<String>()
        val ignoredLockedIds = linkedSetOf<String>()

        val notesArr = root.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until notesArr.length()) {
            val obj = notesArr.optJSONObject(i) ?: continue
            val parsed = parsePythonNoteObject(obj, i) ?: continue
            val existing = notesById[parsed.id]
            when {
                existing == null -> createdNotes.add(parsed)
                existing.isLocked -> ignoredLockedIds.add(existing.id)
                !scopeIds.contains(existing.id) -> continue
                existing != parsed -> {
                    updatedNotes.add(parsed)
                    if (existing.status != NoteStatus.TRASH && parsed.status == NoteStatus.TRASH) {
                        trashedNoteIds.add(parsed.id)
                    }
                }
            }
        }

        val delNotesArr = root.optJSONArray("deleted_note_ids") ?: JSONArray()
        for (i in 0 until delNotesArr.length()) {
            val id = delNotesArr.optString(i, "").trim()
            if (id.isEmpty()) continue
            val existing = notesById[id] ?: continue
            if (existing.isLocked) {
                ignoredLockedIds.add(id)
            } else if (scopeIds.contains(id)) {
                deletedNoteIds.add(id)
            }
        }

        val createdFolders = mutableListOf<NoteFolder>()
        val updatedFolders = mutableListOf<NoteFolder>()
        val deletedFolderIds = linkedSetOf<String>()

        val foldersArr = root.optJSONArray("folders") ?: JSONArray()
        for (i in 0 until foldersArr.length()) {
            val obj = foldersArr.optJSONObject(i) ?: continue
            val parsed = parsePythonFolderObject(obj, i) ?: continue
            val existing = foldersById[parsed.id]
            when {
                existing == null -> createdFolders.add(parsed)
                existing != parsed -> updatedFolders.add(parsed)
            }
        }

        val delFoldersArr = root.optJSONArray("deleted_folder_ids") ?: JSONArray()
        for (i in 0 until delFoldersArr.length()) {
            val id = delFoldersArr.optString(i, "").trim()
            if (id.isNotEmpty() && foldersById.containsKey(id)) {
                deletedFolderIds.add(id)
            }
        }

        return PythonBatchPreview(
            createdNotes = createdNotes,
            updatedNotes = updatedNotes,
            trashedNoteIds = trashedNoteIds,
            deletedNoteIds = deletedNoteIds,
            createdFolders = createdFolders,
            updatedFolders = updatedFolders,
            deletedFolderIds = deletedFolderIds,
            ignoredLockedIds = ignoredLockedIds
        )
    }

    fun applyPythonPreview(bridge: HostBridge, preview: PythonBatchPreview) {
        if (!preview.hasChanges) return
        synchronized(dbLock) {
            syncFromDiskIfNewerLocked(bridge)
            val preNotes = notes.toList()
            val preFolders = folders.toList()
            lastPythonUndoSnapshot = Pair(preNotes, preFolders)
            val pluginDir = File(bridge.getPluginDir())
            writeNotesStreaming(File(pluginDir, PRE_PYTHON_NOTES_FILE), preNotes)
            writeFoldersStreaming(File(pluginDir, PRE_PYTHON_FOLDERS_FILE), preFolders)

            val folderMap = folders.associateBy { it.id }.toMutableMap()
            preview.deletedFolderIds.forEach { folderMap.remove(it) }
            preview.updatedFolders.forEach { folderMap[it.id] = it }
            preview.createdFolders.forEach { folderMap[it.id] = it }
            folders.clear()
            folders.addAll(folderMap.values)

            val lockedIds = notes.filter { it.isLocked }.map { it.id }.toSet()
            val updatesById = preview.updatedNotes
                .filterNot { lockedIds.contains(it.id) }
                .associateBy { it.id }
            val safeDeletes = preview.deletedNoteIds.filterNot { lockedIds.contains(it) }.toSet()

            val nextNotes = mutableListOf<NoteItem>()
            preview.createdNotes
                .filterNot { lockedIds.contains(it.id) }
                .forEach { created ->
                    val cleanedFolder = if (created.folderId in preview.deletedFolderIds) null else created.folderId
                    nextNotes.add(created.copy(folderId = cleanedFolder))
                }
            notes.forEach { existing ->
                if (existing.isLocked) {
                    nextNotes.add(existing)
                } else if (safeDeletes.contains(existing.id)) {
                    // explicitly deleted unlocked note
                } else {
                    val updated = updatesById[existing.id] ?: existing
                    val cleanedFolder = if (updated.folderId in preview.deletedFolderIds) null else updated.folderId
                    nextNotes.add(updated.copy(folderId = cleanedFolder, isLocked = false, pinHash = null))
                }
            }

            notes.clear()
            notes.addAll(nextNotes)
            saveFoldersInternal(bridge)
            saveNotesInternal(bridge)
            pythonUndoRevision++
        }
    }

    fun hasPythonUndoAvailable(bridge: HostBridge): Boolean {
        if (lastPythonUndoSnapshot != null) return true
        val pluginDir = File(bridge.getPluginDir())
        return File(pluginDir, PRE_PYTHON_NOTES_FILE).exists()
    }

    fun undoLastPythonRun(bridge: HostBridge): Boolean {
        return synchronized(dbLock) {
            val pluginDir = File(bridge.getPluginDir())
            val notesBackupFile = File(pluginDir, PRE_PYTHON_NOTES_FILE)
            val foldersBackupFile = File(pluginDir, PRE_PYTHON_FOLDERS_FILE)
            val restored = lastPythonUndoSnapshot ?: if (notesBackupFile.exists()) {
                val n = runCatching { readNotesStreaming(notesBackupFile) }.getOrNull() ?: return@synchronized false
                val f = if (foldersBackupFile.exists()) runCatching { readFoldersStreaming(foldersBackupFile) }.getOrDefault(folders.toList()) else folders.toList()
                Pair(n, f)
            } else null ?: return@synchronized false

            notes.clear()
            notes.addAll(restored.first)
            folders.clear()
            folders.addAll(restored.second)
            lastPythonUndoSnapshot = null
            runCatching { notesBackupFile.delete() }
            runCatching { foldersBackupFile.delete() }
            saveFoldersInternal(bridge)
            saveNotesInternal(bridge)
            pythonUndoRevision++
            true
        }
    }
}