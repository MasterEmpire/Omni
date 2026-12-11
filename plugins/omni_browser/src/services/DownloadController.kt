package com.omni.plugin.browser.services

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import com.omni.hub.api.HostBridge
import com.omni.plugin.browser.models.ActiveDownloadItem
import com.omni.plugin.browser.utils.buildBlobExtractionScript
import java.io.File
import java.io.FileOutputStream

class DownloadController(
    private val context: Context,
    private val bridge: HostBridge
) {
    fun fetchCompletedDownloads(): List<File> {
        return try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val omniDir = File(downloadsDir, "OmniDownloads")
            val omniFiles = if (omniDir.exists() && omniDir.isDirectory) {
                omniDir.listFiles()?.filter { it.isFile } ?: emptyList()
            } else emptyList()
            val rootFiles = if (downloadsDir.exists() && downloadsDir.isDirectory) {
                downloadsDir.listFiles()?.filter { it.isFile } ?: emptyList()
            } else emptyList()

            (omniFiles + rootFiles).distinctBy { it.absolutePath }.sortedByDescending { it.lastModified() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun queryActiveDownloads(trackedIds: List<Long>): Triple<List<ActiveDownloadItem>, List<Long>, List<File>> {
        if (trackedIds.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return Triple(emptyList(), emptyList(), emptyList())

        val updated = mutableListOf<ActiveDownloadItem>()
        val finishedIds = mutableListOf<Long>()
        val finishedFiles = mutableListOf<File>()

        try {
            val query = DownloadManager.Query().setFilterById(*trackedIds.toLongArray())
            val cursor = dm.query(query)

            if (cursor != null && cursor.moveToFirst()) {
                val idCol = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val titleCol = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val bytesCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val localUriCol = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)

                do {
                    val dId = if (idCol >= 0) cursor.getLong(idCol) else -1L
                    val title = if (titleCol >= 0) cursor.getString(titleCol) ?: "Download" else "Download"
                    val bytes = if (bytesCol >= 0) cursor.getLong(bytesCol) else 0L
                    val total = if (totalCol >= 0) cursor.getLong(totalCol) else -1L
                    val status = if (statusCol >= 0) cursor.getInt(statusCol) else DownloadManager.STATUS_RUNNING
                    val prog = if (total > 0) (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

                                            if (status == DownloadManager.STATUS_SUCCESSFUL || status == DownloadManager.STATUS_FAILED) {
                            finishedIds.add(dId)
                            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                                var resolved: File? = null

                                var actualDisplayName: String? = null

                                // 1. Query DownloadManager content URI for exact name and path
                                try {
                                    val downloadUri = dm.getUriForDownloadedFile(dId)
                                    if (downloadUri != null) {
                                        context.contentResolver.query(downloadUri, null, null, null, null)?.use { c ->
                                            if (c.moveToFirst()) {
                                                val nameIdx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                                if (nameIdx >= 0) actualDisplayName = c.getString(nameIdx)
                                                val dataIdx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                                                if (dataIdx >= 0) {
                                                    val path = c.getString(dataIdx)
                                                    if (!path.isNullOrEmpty()) {
                                                        val f = File(path)
                                                        if (f.exists() && f.length() > 0) resolved = f
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } catch (_: Exception) {}

                                // 2. Query underlying cursor columns (_data, local_filename)
                                if (resolved == null) {
                                    for (colName in listOf("local_filename", "_data")) {
                                        val idx = cursor.getColumnIndex(colName)
                                        if (idx >= 0) {
                                            val path = cursor.getString(idx)
                                            if (!path.isNullOrEmpty()) {
                                                val f = File(path)
                                                if (f.exists() && f.length() > 0) {
                                                    resolved = f
                                                    break
                                                }
                                            }
                                        }
                                    }
                                }

                                // 3. Decode COLUMN_LOCAL_URI (file:// or content://)
                                if (resolved == null && localUriCol >= 0) {
                                    val uriStr = cursor.getString(localUriCol)
                                    if (!uriStr.isNullOrEmpty()) {
                                        val u = Uri.parse(uriStr)
                                        if (u.scheme == "file") {
                                            val f = File(u.path ?: "")
                                            if (f.exists() && f.length() > 0) resolved = f
                                        } else if (u.scheme == "content" && actualDisplayName == null) {
                                            try {
                                                context.contentResolver.query(u, null, null, null, null)?.use { c ->
                                                    if (c.moveToFirst()) {
                                                        val nameIdx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                                        if (nameIdx >= 0) actualDisplayName = c.getString(nameIdx)
                                                    }
                                                }
                                            } catch (_: Exception) {}
                                        }
                                    }
                                }

                                // 4. Search OmniDownloads and root Downloads with fuzzy suffix support (-1, (1), etc.)
                                if (resolved == null) {
                                    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                    val searchDirs = listOf(File(downloadsDir, "OmniDownloads"), downloadsDir)
                                    val effectiveTargetName = actualDisplayName ?: title
                                    val baseName = effectiveTargetName.substringBeforeLast(".")
                                    val ext = effectiveTargetName.substringAfterLast(".", "")

                                    val matchedCandidates = mutableListOf<File>()
                                    for (dir in searchDirs) {
                                        if (dir.exists() && dir.isDirectory) {
                                            dir.listFiles()?.filter { f ->
                                                f.isFile && f.length() > 0 &&
                                                (f.name.equals(effectiveTargetName, ignoreCase = true) ||
                                                 (ext.isNotEmpty() && f.name.startsWith(baseName, ignoreCase = true) && f.name.endsWith(".$ext", ignoreCase = true)) ||
                                                 (ext.isEmpty() && f.name.startsWith(baseName, ignoreCase = true)))
                                            }?.let { matchedCandidates.addAll(it) }
                                        }
                                    }
                                    // Always pick the newest downloaded file matching the pattern
                                    resolved = matchedCandidates.maxByOrNull { it.lastModified() }
                                }

                                val targetFile = resolved
                                if (targetFile != null && !finishedFiles.contains(targetFile)) {
                                    bridge.log("DOWNLOAD_FINISH", "Resolved download [$dId] -> ${targetFile.absolutePath} (${targetFile.length()} bytes)")
                                    finishedFiles.add(targetFile)
                                }
                            }
                        } else {
                        updated.add(ActiveDownloadItem(dId, title, bytes, total, prog, status))
                    }
                } while (cursor.moveToNext())
                cursor.close()
            }
        } catch (_: Exception) {}

        return Triple(updated, finishedIds, finishedFiles)
    }

    fun resolveUniqueFileName(dir: File, desiredName: String): String {
        val cleanName = desiredName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val baseName = if (cleanName.contains(".")) cleanName.substringBeforeLast(".") else cleanName
        val ext = if (cleanName.contains(".")) "." + cleanName.substringAfterLast(".") else ""

        var candidate = "$baseName$ext"
        var counter = 1
        val targetDir = if (dir.exists()) dir else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniDownloads")

        while (File(targetDir, candidate).exists()) {
            candidate = "$baseName ($counter)$ext"
            counter++
        }
        return candidate
    }

    fun saveBase64ToDownloads(
        base64Data: String,
        mimeType: String,
        rawFilename: String,
        subFolder: String? = null,
        showToastOnComplete: Boolean = true
    ): File? {
        bridge.log("DOWNLOAD", "Processing Base64 payload (mime: '$mimeType', rawFilename: '$rawFilename', subFolder: '${subFolder ?: ""}', len: ${base64Data.length})")
        try {
            val cleanBase64 = if (base64Data.contains(",")) base64Data.substringAfter(",") else base64Data
            val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
            bridge.log("DOWNLOAD", "Decoded ${bytes.size} bytes from payload.")

            val ext = when {
                mimeType.contains("pdf") -> "pdf"
                mimeType.contains("png") -> "png"
                mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
                mimeType.contains("webp") -> "webp"
                mimeType.contains("gif") -> "gif"
                mimeType.contains("svg") -> "svg"
                mimeType.contains("zip") -> "zip"
                mimeType.contains("json") -> "json"
                mimeType.contains("html") -> "html"
                mimeType.contains("javascript") || mimeType.contains("js") -> "js"
                mimeType.contains("css") -> "css"
                mimeType.contains("text") -> "txt"
                else -> "bin"
            }

            val cleanSub = subFolder?.trim()?.trim('/')?.replace(Regex("[\\\\:*?\"<>|]"), "_")?.takeIf { it.isNotEmpty() }
            val relativeOmniPath = if (cleanSub != null) "OmniDownloads/$cleanSub" else "OmniDownloads"
            val baseOmniDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniDownloads")
            val omniDir = (if (cleanSub != null) File(baseOmniDir, cleanSub) else baseOmniDir).apply { if (!exists()) mkdirs() }

            var rawName = rawFilename.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (rawName.isEmpty() || rawName == "null" || rawName == "blob" || rawName == "download") {
                rawName = "download_${System.currentTimeMillis()}.$ext"
            } else if (!rawName.contains(".")) {
                rawName = "$rawName.$ext"
            }
            val filename = resolveUniqueFileName(omniDir, rawName)

            var saved = false
            var savedLocation = ""
            var resolvedFile: File? = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val contentValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifEmpty { "application/octet-stream" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + relativeOmniPath)
                    }
                    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri)?.use { os ->
                            os.write(bytes)
                        }
                        saved = true
                        savedLocation = "Downloads/$relativeOmniPath/$filename (MediaStore)"
                        bridge.log("DOWNLOAD", "Saved via MediaStore -> $uri ($savedLocation)")

                        try {
                            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                                if (c.moveToFirst()) {
                                    val path = c.getString(0)
                                    if (!path.isNullOrEmpty()) {
                                        val f = File(path)
                                        if (f.exists()) resolvedFile = f
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    } else {
                        bridge.log("DOWNLOAD_WARN", "MediaStore returned null URI. Falling back to direct filesystem write.")
                    }
                } catch (e: Exception) {
                    bridge.log("DOWNLOAD_WARN", "MediaStore insert failed: ${e.message}. Falling back to direct File write.")
                }
            }

            if (!saved) {
                val publicDocs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetBase = File(publicDocs, "OmniDownloads")
                val targetDir = (if (cleanSub != null) File(targetBase, cleanSub) else targetBase).apply { if (!exists()) mkdirs() }
                val targetFile = File(targetDir, filename)
                FileOutputStream(targetFile).use { it.write(bytes) }
                saved = true
                resolvedFile = targetFile
                savedLocation = targetFile.absolutePath
                bridge.log("DOWNLOAD", "Saved directly to File -> $savedLocation (${targetFile.length()} bytes)")
            }

            if (resolvedFile == null || !resolvedFile!!.exists()) {
                val publicDocs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetBase = File(publicDocs, "OmniDownloads")
                val targetDir = if (cleanSub != null) File(targetBase, cleanSub) else targetBase
                resolvedFile = File(targetDir, filename)
            }

            if (showToastOnComplete) {
                bridge.showToast("Saved ${resolvedFile?.name ?: filename} to Downloads/$relativeOmniPath")
            }
            bridge.log("DOWNLOAD_SUCCESS", "✅ Download complete: ${resolvedFile?.name ?: filename} (${bytes.size} bytes)")
            return resolvedFile
        } catch (e: Exception) {
            if (showToastOnComplete) {
                bridge.showToast("Blob save failed: ${e.message}")
            }
            bridge.log("DOWNLOAD_ERR", "Failed saving base64 file: ${e.message}\n${e.stackTraceToString()}")
            return null
        }
    }

    fun triggerFileDownload(
        view: WebView?,
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        onTrackId: (Long) -> Unit
    ) {
        bridge.log("DOWNLOAD", "triggerFileDownload invoked for: ${if (url.length > 40) url.take(40) + "..." else url} (mime: '$mimeType')")

        if (url.startsWith("blob:") || url.startsWith("data:")) {
            val suggestedName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            if (url.startsWith("data:")) {
                saveBase64ToDownloads(url, mimeType, suggestedName)
            } else {
                val safeName = suggestedName.replace("'", "\\'").replace("\"", "\\\"")
                val safeMime = mimeType.replace("'", "\\'").replace("\"", "\\\"")
                val blobScript = buildBlobExtractionScript(url, safeName, safeMime)
                view?.evaluateJavascript(blobScript, null)
                bridge.showToast("Extracting Blob download...")
            }
            return
        }

        try {
            val omniDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniDownloads").apply { if (!exists()) mkdirs() }
            val rawName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val filename = resolveUniqueFileName(omniDir, rawName)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                if (mimeType.isNotEmpty() && mimeType != "application/octet-stream") {
                    setMimeType(mimeType)
                }
                addRequestHeader("User-Agent", userAgent)
                val cookie = CookieManager.getInstance().getCookie(url)
                if (!cookie.isNullOrEmpty()) {
                    addRequestHeader("Cookie", cookie)
                }
                setDescription("Downloading file...")
                setTitle(filename)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "OmniDownloads/$filename")
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }

            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            val dlId = dm?.enqueue(request)
            if (dlId != null) {
                onTrackId(dlId)
            }
            bridge.showToast("Downloading $filename...")
            bridge.log("DOWNLOAD", "Queued system download for $url ($filename) [ID: $dlId]")
        } catch (e: Exception) {
            bridge.showToast("Download error: ${e.message}")
            bridge.log("DOWNLOAD_ERR", "Download queue exception: ${e.message}")
        }
    }
}