package com.omni.plugin.terrastudio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.plugin.terrastudio.model.AtmosphereConfig
import com.omni.plugin.terrastudio.model.CityBlueprint
import com.omni.plugin.terrastudio.model.StudioCatalog

@Composable
fun WorldSettingsDialog(
    blueprint: CityBlueprint,
    onDismiss: () -> Unit,
    onApply: (name: String, groundSize: Float, atmosphere: AtmosphereConfig) -> Unit
) {
    var name by remember { mutableStateOf(blueprint.name) }
    var groundSize by remember { mutableStateOf(blueprint.groundSize.toInt().toString()) }
    var atmo by remember { mutableStateOf(blueprint.atmosphere) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131B29),
        title = { Text("District Settings", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("City / District Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                )

                OutlinedTextField(
                    value = groundSize,
                    onValueChange = { groundSize = it.filter { c -> c.isDigit() } },
                    label = { Text("Ground Width (meters, e.g. 90)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                )

                Text("Atmosphere Preset", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("day" to "☀️ Day", "sunset" to "🌇 Sunset", "night" to "🌙 Night").forEach { (pid, label) ->
                        val active = atmo.presetId == pid
                        Button(
                            onClick = { atmo = StudioCatalog.atmospherePresets[pid] ?: atmo },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (active) Color(0xFF10B981) else Color(0xFF1E293B)
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(label, fontSize = 11.sp, color = Color.White)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val sz = (groundSize.toFloatOrNull() ?: 90f).coerceIn(30f, 300f)
                    onApply(name.trim().ifEmpty { "Terra City" }, sz, atmo)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
fun SavedDraftsDialog(
    draftNames: List<String>,
    onLoadDraft: (String) -> Unit,
    onDeleteDraft: (String) -> Unit,
    onLoadStarter: () -> Unit,
    onImportJson: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var pasteMode by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131B29),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("City Blueprints", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                TextButton(onClick = { pasteMode = !pasteMode }) {
                    Text(if (pasteMode) "Saved List" else "Paste JSON", color = Color(0xFF38BDF8), fontSize = 12.sp)
                }
            }
        },
        text = {
            if (pasteMode) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        label = { Text("Paste Terra Studio JSON") },
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
                        modifier = Modifier.fillMaxWidth().height(210.dp)
                    )
                    Button(
                        onClick = { onImportJson(pasteText) },
                        enabled = pasteText.trim().startsWith("{"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Load into Studio")
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onLoadStarter, modifier = Modifier.fillMaxWidth()) {
                        Text("Load Bole Starter District", color = Color(0xFF34D399), fontSize = 12.sp)
                    }
                    if (draftNames.isEmpty()) {
                        Text("No saved drafts yet. Tap Save in Studio!", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 240.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(draftNames) { fileName ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFF1E293B),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                    modifier = Modifier.fillMaxWidth().clickable { onLoadDraft(fileName) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            fileName.removeSuffix(".json"),
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { onDeleteDraft(fileName) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFF87171))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
fun ItemCustomDialog(
    isGlbProp: Boolean,
    initialValue: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131B29),
        title = {
            Text(
                if (isGlbProp) "Custom .GLB Prop Filename" else "Sign Text",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = {
                    Text(if (isGlbProp) "File inside Terra (e.g. car.glb)" else "3D Neon Text")
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
            )
        },
        confirmButton = {
            Button(
                onClick = { onSave(value.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
            ) {
                Text("Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF94A3B8)) }
        }
    )
}