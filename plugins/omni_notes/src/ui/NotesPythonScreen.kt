package com.omni.plugin.notes.ui

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.HostBridge
import com.omni.plugin.notes.model.NoteStatus
import com.omni.plugin.notes.model.NoteThemeMode
import com.omni.plugin.notes.model.formatBytesHuman
import com.omni.plugin.notes.storage.NoteRepository
import com.omni.plugin.notes.storage.PythonBatchPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private const val LAST_SCRIPT_FILE = "last_python_script.py"
private const val INLINE_BYTE_THRESHOLD = 220_000
private const val TX_BEGIN_MARKER = "___OMNI_NOTES_TX_BEGIN___"
private const val TX_END_MARKER = "___OMNI_NOTES_TX_END___"
private const val TX_FILE_MARKER = "___OMNI_NOTES_TX_FILE___:"

private enum class PythonScope(val label: String) {
    ACTIVE("Active Notes"),
    CURRENT_FOLDER("This Folder"),
    ALL("All (+Archive/Trash)")
}

private const val PYTHON_SDK_SPEC = """Omni Notes Python 3 SDK Reference
==================================

Runtime:
- Python 3 standard library only (no third-party packages).
- print() writes to the output console.
- input(prompt) prompts the user interactively.

Preloaded Globals:
- notes: list[dict]
  Unlocked notes in the selected scope. Locked notes are excluded and protected.
- folders: list[dict]
  All folders.
- deleted_note_ids: list[str]
  Append unlocked note IDs here to permanently delete them.
- deleted_folder_ids: list[str]
  Append folder IDs here to delete them (notes in deleted folders become unfiled).
- save_changes(): function
  Call once after mutating notes, folders, deleted_note_ids, or deleted_folder_ids
  to stage a diff preview for user approval. Without save_changes(), the run is read-only.

Note dict schema:
{
  "id": str,               # Unique ID. Omit or leave empty for a new note.
  "title": str,
  "content": str,          # Body text (used when type == "TEXT")
  "marginContent": str,    # Left paper-mode margin text
  "type": str,             # "TEXT" | "CHECKLIST"
  "checklist": [           # Used when type == "CHECKLIST"
    {"id": str, "text": str, "isChecked": bool}
  ],
  "colorId": str,          # "red"|"orange"|"yellow"|"green"|"blue"|"purple"|"pink"|"slate"|"pearl"
  "isPinned": bool,
  "isLocked": bool,        # Read-only; locked notes are never passed in or modified
  "sortIndex": int,
  "folderId": str | None,  # Matches a folder "id" or None for Unfiled
  "status": str,           # "ACTIVE" | "ARCHIVED" | "TRASH"
  "reminderAtMs": int | None,
  "reminderTriggered": bool,
  "createdAtMs": int,      # Epoch milliseconds
  "updatedAtMs": int       # Epoch milliseconds
}

Folder dict schema:
{
  "id": str,               # Unique ID. Omit or leave empty for a new folder.
  "name": str,
  "colorId": str,          # Same values as note colorId
  "icon": str,             # Emoji string, e.g. "📁"
  "lastUsedAtMs": int,     # Epoch milliseconds
  "createdAtMs": int       # Epoch milliseconds
}

Behavior:
- Removing a note from `notes` does NOT delete it; use deleted_note_ids.append(id).
- Prefer setting n["status"] = "TRASH" over permanent deletion.
- Update n["updatedAtMs"] = int(time.time() * 1000) when modifying a note.
- If the script raises an exception, no changes are staged.

Minimal mutation example:
import time
for n in notes:
    if "todo" in n["title"].lower():
        n["colorId"] = "blue"
        n["updatedAtMs"] = int(time.time() * 1000)
save_changes()
print("Staged color update")"""

private val SCRIPT_PRESETS = listOf(
    "Stats" to """from collections import Counter
print(f"Unlocked notes in scope: {len(notes)}")
print(f"Folders: {len(folders)}")
print("By type:", dict(Counter(n["type"] for n in notes)))
print("By color:", dict(Counter(n["colorId"] for n in notes)))
words = sum(len((n.get("content") or "").split()) for n in notes)
print(f"Total words (text notes): {words}")""",
    "Duplicates" to """from collections import defaultdict
by_title = defaultdict(list)
for n in notes:
    key = (n.get("title") or "").strip().lower()
    if key:
        by_title[key].append(n["id"])
dups = {k: v for k, v in by_title.items() if len(v) > 1}
if not dups:
    print("No duplicate titles found.")
else:
    print(f"Found {len(dups)} duplicate title(s):")
    for title, ids in sorted(dups.items()):
        print(f"  '{title}' x{len(ids)} -> {ids}")""",
    "Extract URLs" to """import re
pattern = re.compile(r"https?://[^\s<>()\[\]\"']+")
found = []
seen = set()
for n in notes:
    text = (n.get("content") or "") + "\n" + "\n".join(c.get("text", "") for c in n.get("checklist", []))
    for u in pattern.findall(text):
        u = u.rstrip(".,;)")
        if u not in seen:
            seen.add(u)
            found.append(u)
print(f"Found {len(found)} unique URL(s):")
for u in found:
    print(u)""",
    "Word Count" to """ranked = []
for n in notes:
    body = n.get("content") or ""
    ranked.append((len(body.split()), n.get("title") or "(Untitled)"))
ranked.sort(reverse=True)
print("Top 10 longest notes:")
for wc, title in ranked[:10]:
    print(f"  {wc:>5} words  |  {title}")""",
    "Blank" to """# Globals: notes, folders, deleted_note_ids, deleted_folder_ids, save_changes()
print(f"Loaded {len(notes)} notes and {len(folders)} folders.")"""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesPythonScreen(
    context: Context,
    bridge: HostBridge,
    initialFolderId: String?,
    registerBackInterceptor: ((() -> Boolean)?) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val settings = NoteRepository.settings
    val isDark = settings.themeMode == NoteThemeMode.DARK
    val bgColor = if (isDark) Color(0xFF0D1117) else Color(0xFFF6F5F0)
    val surfaceColor = if (isDark) Color(0xFF161B22) else Color.White
    val terminalBg = if (isDark) Color(0xFF0A0E14) else Color(0xFF161B22)
    val primaryText = if (isDark) Color(0xFFF0F6FC) else Color(0xFF1F2328)
    val mutedText = if (isDark) Color(0xFF8B949E) else Color(0xFF57606A)
    val accent = Color(0xFFE5A93C)
    val greenAccent = Color(0xFF3FB950)
    val redAccent = Color(0xFFF85149)

    val initialScope = if (!initialFolderId.isNullOrBlank()) PythonScope.CURRENT_FOLDER else PythonScope.ACTIVE
    var selectedScope by remember { mutableStateOf(initialScope) }
    var isEngineReady by remember { mutableStateOf<Boolean?>(null) }

    var codeText by remember {
        val saved = runCatching {
            val f = File(bridge.getPluginDir(), LAST_SCRIPT_FILE)
            if (f.exists()) f.readText(Charsets.UTF_8) else null
        }.getOrNull()
        mutableStateOf(saved?.takeIf { it.isNotBlank() } ?: SCRIPT_PRESETS.first().second)
    }

    var isRunning by remember { mutableStateOf(false) }
    var consoleOutput by remember { mutableStateOf("Ready. Tap Run Script or copy the SDK Spec for any AI.") }
    var lastRunSucceeded by remember { mutableStateOf<Boolean?>(null) }
    var pendingPreview by remember { mutableStateOf<PythonBatchPreview?>(null) }
    var inputPrompt by remember { mutableStateOf<String?>(null) }
    var inputCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var inputValue by remember { mutableStateOf("") }

    val hasUndo = remember(NoteRepository.pythonUndoRevision) {
        NoteRepository.hasPythonUndoAvailable(bridge)
    }

    val allNotesSnap = remember(NoteRepository.dataRevision) { NoteRepository.snapshotNotes() }
    val scopedNotes = remember(allNotesSnap, selectedScope, initialFolderId) {
        allNotesSnap.filter { n ->
            if (n.isLocked) return@filter false
            when (selectedScope) {
                PythonScope.ACTIVE -> n.status == NoteStatus.ACTIVE
                PythonScope.CURRENT_FOLDER -> n.status == NoteStatus.ACTIVE && n.folderId == initialFolderId
                PythonScope.ALL -> true
            }
        }
    }
    val lockedExcludedCount = remember(allNotesSnap, selectedScope, initialFolderId) {
        allNotesSnap.count { n ->
            n.isLocked && when (selectedScope) {
                PythonScope.ACTIVE -> n.status == NoteStatus.ACTIVE
                PythonScope.CURRENT_FOLDER -> n.status == NoteStatus.ACTIVE && n.folderId == initialFolderId
                PythonScope.ALL -> true
            }
        }
    }
    val estimatedBytes = remember(scopedNotes) {
        scopedNotes.sumOf {
            it.title.toByteArray(Charsets.UTF_8).size +
                it.content.toByteArray(Charsets.UTF_8).size +
                it.marginContent.toByteArray(Charsets.UTF_8).size + 180
        }
    }
    val usesSandboxFile = estimatedBytes > INLINE_BYTE_THRESHOLD
    val activeFolderName = remember(initialFolderId, NoteRepository.dataRevision) {
        initialFolderId?.let { id -> NoteRepository.folders.find { it.id == id }?.name }
    }

    LaunchedEffect(Unit) {
        isEngineReady = withContext(Dispatchers.IO) { bridge.isPythonEngineAvailable() }
    }

    DisposableEffect(Unit) {
        registerBackInterceptor {
            onBack()
            true
        }
        onDispose { }
    }

    fun persistLastScript(src: String) {
        scope.launch(Dispatchers.IO) {
            runCatching { File(bridge.getPluginDir(), LAST_SCRIPT_FILE).writeText(src, Charsets.UTF_8) }
        }
    }

    fun runScript() {
        if (isRunning) return
        val trimmed = codeText.trim()
        if (trimmed.isEmpty()) {
            bridge.showToast("Script is empty")
            return
        }
        persistLastScript(codeText)
        pendingPreview = null
        lastRunSucceeded = null
        isRunning = true
        consoleOutput = "Running on ${scopedNotes.size} unlocked note(s)...\n"

        scope.launch {
            val scopeSnapshot = scopedNotes
            val scopeIds = scopeSnapshot.map { it.id }.toSet()
            val foldersSnapshot = NoteRepository.snapshotFolders()
            val hasVaultPerm = NoteRepository.hasExternalVaultPermission()

            val (wrappedCode, sandboxOutFile) = withContext(Dispatchers.IO) {
                val notesJson = NoteRepository.serializeNotesForPython(scopeSnapshot)
                val foldersJson = NoteRepository.serializeFoldersForPython(foldersSnapshot)
                val notesBytes = notesJson.toByteArray(Charsets.UTF_8).size
                val needFile = notesBytes > INLINE_BYTE_THRESHOLD

                if (needFile && !hasVaultPerm) {
                    return@withContext Pair<String?, File?>(null, null)
                }

                val sandboxDir = if (hasVaultPerm) NoteRepository.getPythonSandboxDir() else null
                val outFile = sandboxDir?.let { File(it, "result_out.json").apply { if (exists()) delete() } }
                if (needFile && sandboxDir != null) {
                    File(sandboxDir, "notes_in.json").writeText(notesJson, Charsets.UTF_8)
                    File(sandboxDir, "folders_in.json").writeText(foldersJson, Charsets.UTF_8)
                }

                val code = buildWrappedPythonScript(
                    userCode = codeText,
                    notesJson = notesJson,
                    foldersJson = foldersJson,
                    useFileSandbox = needFile,
                    sandboxDir = sandboxDir,
                    outFilePath = outFile?.absolutePath
                )
                Pair(code, outFile)
            }

            if (wrappedCode == null) {
                isRunning = false
                lastRunSucceeded = false
                consoleOutput = "Dataset exceeds inline transfer limit (${formatBytesHuman(estimatedBytes)}).\nGrant 'All Files Access' in Notes Settings (Vault section) or switch scope to 'This Folder'."
                return@launch
            }

            val rawBuffer = StringBuilder()

            bridge.executePython(
                code = wrappedCode,
                onOutput = { chunk ->
                    rawBuffer.append(chunk)
                    val visible = stripTxMarkers(rawBuffer.toString())
                    consoleOutput = visible.ifEmpty { "Running..." }
                },
                onInputRequested = { prompt, provide ->
                    inputValue = ""
                    inputPrompt = prompt.ifBlank { "Script requested input:" }
                    inputCallback = provide
                },
                onComplete = { success, finalOut ->
                    isRunning = false
                    lastRunSucceeded = success
                    inputPrompt = null
                    inputCallback = null

                    if (finalOut.isNotBlank()) {
                        val existing = rawBuffer.toString()
                        if (!existing.contains(finalOut)) {
                            if (existing.isNotEmpty() && !existing.endsWith('\n')) rawBuffer.append('\n')
                            rawBuffer.append(finalOut)
                        }
                    }

                    val fullRaw = rawBuffer.toString()
                    val visible = stripTxMarkers(fullRaw).trim()
                    consoleOutput = visible.ifEmpty {
                        if (success) "(Completed with no printed output)" else "(Execution failed)"
                    }

                    if (success) {
                        scope.launch {
                            val txJson = withContext(Dispatchers.IO) {
                                extractTxJson(fullRaw, sandboxOutFile)
                            }
                            if (!txJson.isNullOrBlank()) {
                                val preview = withContext(Dispatchers.Default) {
                                    runCatching { NoteRepository.computePythonPreview(txJson, scopeIds) }.getOrNull()
                                }
                                if (preview != null && (preview.hasChanges || preview.ignoredLockedIds.isNotEmpty())) {
                                    pendingPreview = preview
                                } else {
                                    consoleOutput += "\n\n(save_changes() ran, no differences detected.)"
                                }
                            }
                            withContext(Dispatchers.IO) {
                                runCatching { sandboxOutFile?.delete() }
                            }
                        }
                    } else {
                        scope.launch(Dispatchers.IO) { runCatching { sandboxOutFile?.delete() } }
                    }
                }
            )
        }
    }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = surfaceColor),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = primaryText)
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("🐍 Python Lab", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = primaryText)
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when (isEngineReady) {
                                        true -> greenAccent
                                        false -> redAccent
                                        null -> accent
                                    }
                                )
                                .clickable { bridge.showDiagnostics() }
                        )
                    }
                },
                actions = {
                    if (hasUndo) {
                        TextButton(
                            onClick = {
                                if (NoteRepository.undoLastPythonRun(bridge)) {
                                    pendingPreview = null
                                    bridge.showToast("Undid last Python run")
                                }
                            }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Undo", tint = accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Undo", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Engine Unavailable Banner
            if (isEngineReady == false) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = redAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, redAccent.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { bridge.showDiagnostics() }
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Nexus Python Engine unavailable", color = redAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Text(
                            "Install Nexus signed with the same key, then tap here to inspect diagnostics.",
                            color = mutedText,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // SDK Copy + Starter Presets
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = surfaceColor,
                border = BorderStroke(1.dp, mutedText.copy(alpha = 0.2f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("SDK Reference for AI", color = primaryText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Schema, globals & helpers only", color = mutedText, fontSize = 10.sp)
                        }
                        Button(
                            onClick = {
                                bridge.copyToClipboard(PYTHON_SDK_SPEC)
                                bridge.showToast("SDK spec copied")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("📋 Copy SDK Spec", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SCRIPT_PRESETS.forEach { (label, presetCode) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = bgColor,
                                border = BorderStroke(1.dp, mutedText.copy(alpha = 0.25f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        codeText = presetCode
                                        pendingPreview = null
                                    }
                            ) {
                                Text(
                                    label,
                                    color = primaryText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Scope Picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PythonScope.entries.forEach { option ->
                        if (option == PythonScope.CURRENT_FOLDER && initialFolderId.isNullOrBlank()) return@forEach
                        val isSel = selectedScope == option
                        val chipText = if (option == PythonScope.CURRENT_FOLDER && !activeFolderName.isNullOrBlank()) {
                            "Folder: $activeFolderName"
                        } else option.label
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) accent.copy(alpha = 0.2f) else surfaceColor,
                            border = BorderStroke(1.dp, if (isSel) accent else mutedText.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedScope = option
                                    pendingPreview = null
                                }
                        ) {
                            Text(
                                chipText,
                                color = if (isSel) accent else primaryText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                val modeStr = if (usesSandboxFile) "Sandbox File" else "Inline"
                val lockStr = if (lockedExcludedCount > 0) " • 🔒 $lockedExcludedCount locked excluded" else ""
                Text(
                    "${scopedNotes.size} notes • ~${formatBytesHuman(estimatedBytes)} • $modeStr$lockStr",
                    color = mutedText,
                    fontSize = 11.sp
                )
            }

            // Code Editor Box
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = terminalBg,
                border = BorderStroke(1.dp, mutedText.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("script.py", color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Paste",
                                color = Color(0xFF58A6FF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    val clip = bridge.getClipboardText()
                                    if (!clip.isNullOrBlank()) {
                                        codeText = clip
                                        pendingPreview = null
                                    } else {
                                        bridge.showToast("Clipboard empty")
                                    }
                                }
                            )
                            Text(
                                "Clear",
                                color = redAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    codeText = ""
                                    pendingPreview = null
                                }
                            )
                        }
                    }
                    BasicTextField(
                        value = codeText,
                        onValueChange = { codeText = it },
                        textStyle = TextStyle(
                            color = Color(0xFFF0F6FC),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        cursorBrush = SolidColor(accent),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 180.dp, max = 300.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                if (codeText.isEmpty()) {
                                    Text(
                                        "Paste or write Python 3 code here...",
                                        color = Color(0xFF6E7681),
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                inner()
                            }
                        }
                    )
                }
            }

            // Run Button
            Button(
                onClick = { runScript() },
                enabled = !isRunning,
                colors = ButtonDefaults.buttonColors(containerColor = greenAccent),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp)
            ) {
                if (isRunning) {
                    CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Running...", color = Color.Black, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.Black)
                    Spacer(Modifier.width(6.dp))
                    Text("Run Script", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }

            // Preview Changes Card (Dry-Run Safety Gate)
            pendingPreview?.let { preview ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.12f),
                    border = BorderStroke(1.5.dp, accent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Staged Changes Preview", color = accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        val noteSummary = buildList {
                            if (preview.createdNotes.isNotEmpty()) add("+${preview.createdNotes.size} created")
                            if (preview.updatedNotes.isNotEmpty()) add("${preview.updatedNotes.size} updated")
                            if (preview.trashedNoteIds.isNotEmpty()) add("${preview.trashedNoteIds.size} trashed")
                            if (preview.deletedNoteIds.isNotEmpty()) add("${preview.deletedNoteIds.size} deleted")
                        }.joinToString(" • ").ifEmpty { "No note changes" }
                        Text("Notes: $noteSummary", color = primaryText, fontSize = 12.sp)

                        if (preview.createdFolders.isNotEmpty() || preview.updatedFolders.isNotEmpty() || preview.deletedFolderIds.isNotEmpty()) {
                            val fldSummary = buildList {
                                if (preview.createdFolders.isNotEmpty()) add("+${preview.createdFolders.size} created")
                                if (preview.updatedFolders.isNotEmpty()) add("${preview.updatedFolders.size} updated")
                                if (preview.deletedFolderIds.isNotEmpty()) add("${preview.deletedFolderIds.size} deleted")
                            }.joinToString(" • ")
                            Text("Folders: $fldSummary", color = primaryText, fontSize = 12.sp)
                        }

                        if (preview.ignoredLockedIds.isNotEmpty()) {
                            Text(
                                "🔒 Ignored ${preview.ignoredLockedIds.size} change(s) targeting locked note(s).",
                                color = redAccent,
                                fontSize = 11.sp
                            )
                        }

                        val samples = (preview.createdNotes.map { "+ ${it.title.ifBlank { "Untitled" }}" } +
                            preview.updatedNotes.map { "~ ${it.title.ifBlank { "Untitled" }}" }).take(6)
                        if (samples.isNotEmpty()) {
                            Text(samples.joinToString("\n"), color = mutedText, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }

                        if (preview.hasChanges) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { pendingPreview = null },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Discard", fontSize = 12.sp)
                                }
                                Button(
                                    onClick = {
                                        NoteRepository.applyPythonPreview(bridge, preview)
                                        pendingPreview = null
                                        bridge.showToast("Applied changes (Undo available)")
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Apply Changes", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        } else {
                            TextButton(onClick = { pendingPreview = null }) {
                                Text("Dismiss", color = mutedText)
                            }
                        }
                    }
                }
            }

            // Output Console
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = terminalBg,
                border = BorderStroke(
                    1.dp,
                    when (lastRunSucceeded) {
                        true -> greenAccent.copy(alpha = 0.5f)
                        false -> redAccent.copy(alpha = 0.6f)
                        null -> mutedText.copy(alpha = 0.25f)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Output", color = Color(0xFF8B949E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Text(
                            "Copy",
                            color = Color(0xFF58A6FF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                if (consoleOutput.isNotBlank()) bridge.copyToClipboard(consoleOutput)
                            }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 320.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = consoleOutput,
                            color = if (lastRunSucceeded == false) Color(0xFFFFA198) else Color(0xFFD2F4DC),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }

    inputPrompt?.let { promptText ->
        AlertDialog(
            onDismissRequest = {
                inputCallback?.invoke("")
                inputPrompt = null
                inputCallback = null
            },
            containerColor = surfaceColor,
            title = { Text("Python input()", color = primaryText, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(promptText, color = mutedText, fontSize = 12.sp)
                    OutlinedTextField(
                        value = inputValue,
                        onValueChange = { inputValue = it },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = primaryText, unfocusedTextColor = primaryText)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cb = inputCallback
                        val send = inputValue
                        inputPrompt = null
                        inputCallback = null
                        cb?.invoke(send)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accent)
                ) {
                    Text("Send", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        inputCallback?.invoke("")
                        inputPrompt = null
                        inputCallback = null
                    }
                ) {
                    Text("Cancel", color = mutedText)
                }
            }
        )
    }
}

private fun stripTxMarkers(raw: String): String {
    var out = raw
    val beginIdx = out.indexOf(TX_BEGIN_MARKER)
    if (beginIdx >= 0) {
        val endIdx = out.indexOf(TX_END_MARKER, beginIdx)
        out = if (endIdx >= 0) {
            out.removeRange(beginIdx, endIdx + TX_END_MARKER.length)
        } else {
            out.substring(0, beginIdx)
        }
    }
    val fileIdx = out.indexOf(TX_FILE_MARKER)
    if (fileIdx >= 0) {
        val nl = out.indexOf('\n', fileIdx)
        out = if (nl >= 0) out.removeRange(fileIdx, nl) else out.substring(0, fileIdx)
    }
    return out
}

private fun extractTxJson(raw: String, fallbackOutFile: File?): String? {
    val fileIdx = raw.indexOf(TX_FILE_MARKER)
    if (fileIdx >= 0) {
        val pathStart = fileIdx + TX_FILE_MARKER.length
        val pathEnd = raw.indexOf('\n', pathStart).let { if (it >= 0) it else raw.length }
        val filePath = raw.substring(pathStart, pathEnd).trim()
        val f = if (filePath.isNotEmpty()) File(filePath) else fallbackOutFile
        if (f != null && f.exists() && f.length() > 0L) {
            return runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
        }
    }
    val beginIdx = raw.indexOf(TX_BEGIN_MARKER)
    if (beginIdx >= 0) {
        val endIdx = raw.indexOf(TX_END_MARKER, beginIdx)
        if (endIdx > beginIdx) {
            return raw.substring(beginIdx + TX_BEGIN_MARKER.length, endIdx).trim()
        }
    }
    return null
}

private fun pyQuote(value: String): String {
    return "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r") + "\""
}

private fun buildWrappedPythonScript(
    userCode: String,
    notesJson: String,
    foldersJson: String,
    useFileSandbox: Boolean,
    sandboxDir: File?,
    outFilePath: String?
): String {
    val userCodeB64 = Base64.encodeToString(userCode.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    val sb = StringBuilder()
    sb.appendLine("import json, base64, time, os")
    if (useFileSandbox && sandboxDir != null) {
        val notesPath = pyQuote(File(sandboxDir, "notes_in.json").absolutePath)
        val foldersPath = pyQuote(File(sandboxDir, "folders_in.json").absolutePath)
        sb.appendLine("with open($notesPath, 'r', encoding='utf-8') as _f:")
        sb.appendLine("    notes = json.load(_f)")
        sb.appendLine("with open($foldersPath, 'r', encoding='utf-8') as _f:")
        sb.appendLine("    folders = json.load(_f)")
    } else {
        val notesB64 = Base64.encodeToString(notesJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val foldersB64 = Base64.encodeToString(foldersJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        sb.appendLine("notes = json.loads(base64.b64decode('$notesB64').decode('utf-8'))")
        sb.appendLine("folders = json.loads(base64.b64decode('$foldersB64').decode('utf-8'))")
    }
    sb.appendLine("deleted_note_ids = []")
    sb.appendLine("deleted_folder_ids = []")
    sb.appendLine("_omni_out_path = ${if (outFilePath != null) pyQuote(outFilePath) else "None"}")
    sb.appendLine("_omni_commit = False")
    sb.appendLine("_orig_notes = {str(n['id']): json.dumps(n, sort_keys=True, ensure_ascii=False) for n in notes if isinstance(n, dict) and n.get('id')}")
    sb.appendLine("_orig_folders = {str(f['id']): json.dumps(f, sort_keys=True, ensure_ascii=False) for f in folders if isinstance(f, dict) and f.get('id')}")
    sb.appendLine("def save_changes():")
    sb.appendLine("    global _omni_commit")
    sb.appendLine("    _omni_commit = True")
    sb.appendLine("def _omni_emit_changes():")
    sb.appendLine("    if not _omni_commit:")
    sb.appendLine("        return")
    sb.appendLine("    _now_ms = int(time.time() * 1000)")
    sb.appendLine("    _c_notes = []")
    sb.appendLine("    for _i, _n in enumerate(notes):")
    sb.appendLine("        if not isinstance(_n, dict):")
    sb.appendLine("            continue")
    sb.appendLine("        _nid = str(_n.get('id') or '').strip()")
    sb.appendLine("        if not _nid:")
    sb.appendLine("            _nid = f'py_{_now_ms}_{_i}'")
    sb.appendLine("            _n['id'] = _nid")
    sb.appendLine("        if _orig_notes.get(_nid) != json.dumps(_n, sort_keys=True, ensure_ascii=False):")
    sb.appendLine("            _c_notes.append(_n)")
    sb.appendLine("    _c_folders = []")
    sb.appendLine("    for _i, _fl in enumerate(folders):")
    sb.appendLine("        if not isinstance(_fl, dict):")
    sb.appendLine("            continue")
    sb.appendLine("        _fid = str(_fl.get('id') or '').strip()")
    sb.appendLine("        if not _fid:")
    sb.appendLine("            _fid = f'fld_py_{_now_ms}_{_i}'")
    sb.appendLine("            _fl['id'] = _fid")
    sb.appendLine("        if _orig_folders.get(_fid) != json.dumps(_fl, sort_keys=True, ensure_ascii=False):")
    sb.appendLine("            _c_folders.append(_fl)")
    sb.appendLine("    _payload = json.dumps({")
    sb.appendLine("        'notes': _c_notes,")
    sb.appendLine("        'deleted_note_ids': [str(x) for x in deleted_note_ids if x],")
    sb.appendLine("        'folders': _c_folders,")
    sb.appendLine("        'deleted_folder_ids': [str(x) for x in deleted_folder_ids if x]")
    sb.appendLine("    }, ensure_ascii=False)")
    sb.appendLine("    if _omni_out_path and len(_payload.encode('utf-8')) > 200000:")
    sb.appendLine("        try:")
    sb.appendLine("            os.makedirs(os.path.dirname(_omni_out_path), exist_ok=True)")
    sb.appendLine("            with open(_omni_out_path, 'w', encoding='utf-8') as _of:")
    sb.appendLine("                _of.write(_payload)")
    sb.appendLine("            print('\\n$TX_FILE_MARKER' + _omni_out_path)")
    sb.appendLine("            return")
    sb.appendLine("        except Exception:")
    sb.appendLine("            pass")
    sb.appendLine("    print('\\n$TX_BEGIN_MARKER\\n' + _payload + '\\n$TX_END_MARKER')")
    sb.appendLine("_omni_user_src = base64.b64decode('$userCodeB64').decode('utf-8')")
    sb.appendLine("try:")
    sb.appendLine("    exec(compile(_omni_user_src, '<omni_notes_script>', 'exec'), globals())")
    sb.appendLine("    _omni_emit_changes()")
    sb.appendLine("except SystemExit:")
    sb.appendLine("    _omni_emit_changes()")
    return sb.toString()
}