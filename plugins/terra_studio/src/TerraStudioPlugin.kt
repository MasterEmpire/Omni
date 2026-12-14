package com.omni.plugin.terrastudio

import android.content.Context
import android.content.Intent
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.plugin.terrastudio.model.CityBlueprint
import com.omni.plugin.terrastudio.model.StudioCatalog
import com.omni.plugin.terrastudio.model.StudioItem
import com.omni.plugin.terrastudio.model.StudioJsonCodec
import com.omni.plugin.terrastudio.ui.ArchitectCanvas
import com.omni.plugin.terrastudio.ui.ItemCustomDialog
import com.omni.plugin.terrastudio.ui.SavedDraftsDialog
import com.omni.plugin.terrastudio.ui.WorldSettingsDialog
import com.omni.plugin.terrastudio.ui.safeComposeColor

class TerraStudioPlugin : PluginEntry() {

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        bridge.setOnBackPressedHandler { false }
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF0A0F18),
                        surface = Color(0xFF131B29),
                        primary = Color(0xFF10B981)
                    )
                ) {
                    TerraStudioScreen(context = context, bridge = bridge)
                }
            }
        }
    }
}

@Composable
fun TerraStudioScreen(context: Context, bridge: HostBridge) {
    var blueprint by remember { mutableStateOf(loadLatestOrStarter(bridge)) }
    var selectedItemId by remember { mutableStateOf<String?>(null) }
    var activePrefabId by remember { mutableStateOf("cafe_walkin") }
    var is3DMode by remember { mutableStateOf(false) }
    var snapStep by remember { mutableStateOf(2f) }

    var showSettingsDialog by remember { mutableStateOf(false) }
    var showDraftsDialog by remember { mutableStateOf(false) }
    var showCustomPropDialog by remember { mutableStateOf(false) }

    val selectedItem = remember(blueprint.items, selectedItemId) {
        blueprint.items.find { it.id == selectedItemId }
    }

    fun updateItem(updated: StudioItem) {
        blueprint = blueprint.copy(
            items = blueprint.items.map { if (it.id == updated.id) updated else it }
        )
    }

    fun saveDraftToDisk(showFeedback: Boolean) {
        val safeFile = blueprint.name
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "district" } + ".json"
        val compiled = StudioJsonCodec.compileToTerraJson(blueprint, pretty = true)
        bridge.saveFile("drafts/$safeFile", compiled.toByteArray(Charsets.UTF_8))
        bridge.saveFile("drafts/_last_session.json", compiled.toByteArray(Charsets.UTF_8))
        if (showFeedback) bridge.showToast("Saved '$safeFile'")
    }

    fun launchInTerra() {
        saveDraftToDisk(showFeedback = false)
        val compactJson = StudioJsonCodec.compileToTerraJson(blueprint, pretty = false)
        try {
            val intent = Intent().apply {
                setClassName("com.terra.world", "com.terra.world.MainActivity")
                putExtra("terra_name", blueprint.name)
                putExtra("terra_json", compactJson)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            bridge.copyToClipboard(compactJson)
            bridge.showToast("Terra app not found — JSON copied to clipboard!")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0F18))
            .statusBarsPadding()
    ) {
        // Top Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF111827))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f).clickable { showSettingsDialog = true }) {
                Text("🏙️ ${blueprint.name}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                Text("${blueprint.items.size} blocks • Tap to edit sky/size", color = Color(0xFF94A3B8), fontSize = 10.sp)
            }

            OutlinedButton(
                onClick = { is3DMode = !is3DMode },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                border = BorderStroke(1.dp, if (is3DMode) Color(0xFF38BDF8) else Color(0xFF334155)),
                modifier = Modifier.height(34.dp)
            ) {
                Text(if (is3DMode) "2D Grid" else "3D View", fontSize = 11.sp, color = Color(0xFF38BDF8))
            }

            OutlinedButton(
                onClick = { showDraftsDialog = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text("Files", fontSize = 11.sp, color = Color.White)
            }

            Button(
                onClick = { launchInTerra() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text("Terra", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            IconButton(onClick = { bridge.close() }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF94A3B8))
            }
        }

        // Main Architect Canvas
        ArchitectCanvas(
            blueprint = blueprint,
            selectedItemId = selectedItemId,
            activePrefabId = activePrefabId,
            is3DMode = is3DMode,
            snapStep = snapStep,
            modifier = Modifier.fillMaxWidth().weight(1f),
            onPlaceAt = { wx, wz ->
                val spec = StudioCatalog.findPrefab(activePrefabId)
                val newItem = StudioItem(
                    id = "item_${System.currentTimeMillis()}_${blueprint.items.size}",
                    prefabId = spec.id,
                    x = wx,
                    y = 0f,
                    z = wz,
                    rotY = 0f,
                    scale = 1f,
                    primaryColor = spec.defaultPrimary,
                    accentColor = spec.defaultAccent,
                    customText = if (spec.id == "cafe_walkin") "BOLE CAFE" else "TERRA",
                    glbFile = if (spec.id == "glb_prop") "model.glb" else ""
                )
                blueprint = blueprint.copy(items = blueprint.items + newItem)
                selectedItemId = newItem.id
            },
            onSelectItem = { id -> selectedItemId = id }
        )

        // Selected Item Inspector OR Prefab Palette
        if (selectedItem != null) {
            SelectedItemBar(
                item = selectedItem,
                onUpdate = { updateItem(it) },
                onEditText = { showCustomPropDialog = true },
                onDuplicate = {
                    val copy = selectedItem.copy(
                        id = "item_${System.currentTimeMillis()}",
                        x = selectedItem.x + 4f,
                        z = selectedItem.z + 4f
                    )
                    blueprint = blueprint.copy(items = blueprint.items + copy)
                    selectedItemId = copy.id
                },
                onDelete = {
                    blueprint = blueprint.copy(items = blueprint.items.filter { it.id != selectedItem.id })
                    selectedItemId = null
                },
                onDone = { selectedItemId = null }
            )
        } else {
            PrefabPaletteBar(
                activePrefabId = activePrefabId,
                snapStep = snapStep,
                onSelectPrefab = { activePrefabId = it },
                onToggleSnap = { snapStep = if (snapStep == 2f) 4f else if (snapStep == 4f) 1f else 2f },
                onSave = { saveDraftToDisk(showFeedback = true) },
                onCopyJson = {
                    val json = StudioJsonCodec.compileToTerraJson(blueprint, pretty = true)
                    bridge.copyToClipboard(json)
                }
            )
        }
    }

    if (showSettingsDialog) {
        WorldSettingsDialog(
            blueprint = blueprint,
            onDismiss = { showSettingsDialog = false },
            onApply = { name, groundSize, atmo ->
                blueprint = blueprint.copy(name = name, groundSize = groundSize, atmosphere = atmo)
                showSettingsDialog = false
            }
        )
    }

    if (showDraftsDialog) {
        val draftFiles = remember(showDraftsDialog) {
            bridge.listFiles("drafts").filter { it.endsWith(".json") && it != "_last_session.json" }
        }
        SavedDraftsDialog(
            draftNames = draftFiles,
            onLoadDraft = { fname ->
                val bytes = bridge.readFile("drafts/$fname")
                val parsed = bytes?.let { StudioJsonCodec.tryDecodeStudioBlueprint(it.decodeToString()) }
                if (parsed != null) {
                    blueprint = parsed
                    selectedItemId = null
                    showDraftsDialog = false
                } else {
                    bridge.showToast("Could not open $fname")
                }
            },
            onDeleteDraft = { fname ->
                bridge.deleteFile("drafts/$fname")
                showDraftsDialog = false
            },
            onLoadStarter = {
                blueprint = StudioCatalog.starterBlueprint()
                selectedItemId = null
                showDraftsDialog = false
            },
            onImportJson = { raw ->
                val parsed = StudioJsonCodec.tryDecodeStudioBlueprint(raw)
                if (parsed != null) {
                    blueprint = parsed
                    selectedItemId = null
                    showDraftsDialog = false
                    bridge.showToast("Loaded '${parsed.name}'!")
                } else {
                    bridge.showToast("JSON missing terra_studio block.")
                }
            },
            onDismiss = { showDraftsDialog = false }
        )
    }

    if (showCustomPropDialog && selectedItem != null) {
        val isGlb = selectedItem.prefabId == "glb_prop"
        ItemCustomDialog(
            isGlbProp = isGlb,
            initialValue = if (isGlb) selectedItem.glbFile else selectedItem.customText,
            onDismiss = { showCustomPropDialog = false },
            onSave = { value ->
                updateItem(
                    if (isGlb) selectedItem.copy(glbFile = value)
                    else selectedItem.copy(customText = value)
                )
                showCustomPropDialog = false
            }
        )
    }
}

@Composable
fun PrefabPaletteBar(
    activePrefabId: String,
    snapStep: Float,
    onSelectPrefab: (String) -> Unit,
    onToggleSnap: () -> Unit,
    onSave: () -> Unit,
    onCopyJson: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111827))
            .padding(vertical = 8.dp, horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StudioCatalog.prefabs.forEach { spec ->
                val active = spec.id == activePrefabId
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) Color(0xFF065F46) else Color(0xFF1E293B),
                    border = BorderStroke(1.dp, if (active) Color(0xFF10B981) else Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.clickable { onSelectPrefab(spec.id) }
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(spec.emoji, fontSize = 17.sp)
                        Text(spec.name, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onToggleSnap, modifier = Modifier.weight(1f).height(36.dp)) {
                Text("Snap ${snapStep.toInt()}m", fontSize = 11.sp, color = Color(0xFF94A3B8))
            }
            OutlinedButton(onClick = onCopyJson, modifier = Modifier.weight(1f).height(36.dp)) {
                Text("Copy JSON", fontSize = 11.sp, color = Color(0xFF38BDF8))
            }
            Button(
                onClick = onSave,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6FEB)),
                modifier = Modifier.weight(1f).height(36.dp)
            ) {
                Text("Save Draft", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun SelectedItemBar(
    item: StudioItem,
    onUpdate: (StudioItem) -> Unit,
    onEditText: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit
) {
    val spec = StudioCatalog.findPrefab(item.prefabId)
    var pickAccent by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111827))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "${spec.emoji} ${spec.name} • (${item.x.toInt()}, ${item.z.toInt()}) • ${item.rotY.toInt()}°",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.prefabId == "cafe_walkin" || item.prefabId == "neon_sign" || item.prefabId == "glb_prop") {
                    IconButton(onClick = onEditText, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit Label", tint = Color(0xFF38BDF8))
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFF87171))
                }
                IconButton(onClick = onDone, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Check, contentDescription = "Done", tint = Color(0xFF10B981))
                }
            }
        }

        // Nudge, Rotate, Scale controls
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MiniToolBtn("← X") { onUpdate(item.copy(x = item.x - 1f)) }
            MiniToolBtn("X →") { onUpdate(item.copy(x = item.x + 1f)) }
            MiniToolBtn("↑ Z") { onUpdate(item.copy(z = item.z - 1f)) }
            MiniToolBtn("Z ↓") { onUpdate(item.copy(z = item.z + 1f)) }
            MiniToolBtn("↻ 45°") { onUpdate(item.copy(rotY = (item.rotY + 45f) % 360f)) }
            MiniToolBtn("Size -") { onUpdate(item.copy(scale = (item.scale - 0.15f).coerceAtLeast(0.4f))) }
            MiniToolBtn("Size +") { onUpdate(item.copy(scale = (item.scale + 0.15f).coerceAtMost(3.0f))) }
            MiniToolBtn("Clone") { onDuplicate() }
        }

        // Color swatches (Primary vs Accent toggle)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF1E293B),
                modifier = Modifier.clickable { pickAccent = !pickAccent }
            ) {
                Text(
                    if (pickAccent) "Accent" else "Main",
                    color = Color(0xFF38BDF8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }

            StudioCatalog.colorSwatches.forEach { hex ->
                val activeHex = if (pickAccent) item.accentColor else item.primaryColor
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(safeComposeColor(hex, Color.Gray))
                        .border(
                            width = if (activeHex.equals(hex, ignoreCase = true)) 2.5.dp else 1.dp,
                            color = if (activeHex.equals(hex, ignoreCase = true)) Color.White else Color.White.copy(alpha = 0.2f),
                            shape = CircleShape
                        )
                        .clickable {
                            onUpdate(
                                if (pickAccent) item.copy(accentColor = hex)
                                else item.copy(primaryColor = hex)
                            )
                        }
                )
            }
        }
    }
}

@Composable
fun MiniToolBtn(label: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF1E293B),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun loadLatestOrStarter(bridge: HostBridge): CityBlueprint {
    val bytes = bridge.readFile("drafts/_last_session.json")
    if (bytes != null) {
        StudioJsonCodec.tryDecodeStudioBlueprint(bytes.decodeToString())?.let { return it }
    }
    return StudioCatalog.starterBlueprint()
}