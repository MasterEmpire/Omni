package com.omni.plugin.terrastudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omni.plugin.terrastudio.model.CityBlueprint
import com.omni.plugin.terrastudio.model.StudioCatalog
import com.omni.plugin.terrastudio.model.StudioItem
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun ArchitectCanvas(
    blueprint: CityBlueprint,
    selectedItemId: String?,
    activePrefabId: String,
    is3DMode: Boolean,
    snapStep: Float,
    modifier: Modifier = Modifier,
    onPlaceAt: (worldX: Float, worldZ: Float) -> Unit,
    onSelectItem: (String?) -> Unit
) {
    // 2D Pan & Zoom
    var panX by remember { mutableStateOf(0f) }
    var panZ by remember { mutableStateOf(0f) }
    var pxPerMeter by remember { mutableStateOf(11f) }

    // 3D Orbit Camera
    var yawDeg by remember { mutableStateOf(-36f) }
    var pitchDeg by remember { mutableStateOf(30f) }
    var zoom3D by remember { mutableStateOf(12f) }

    val activePrefab = StudioCatalog.findPrefab(activePrefabId)

    Box(
        modifier = modifier
            .background(
                if (is3DMode) {
                    Brush.verticalGradient(
                        listOf(
                            safeComposeColor(blueprint.atmosphere.skyTop, Color(0xFF1E3A8A)),
                            safeComposeColor(blueprint.atmosphere.skyHorizon, Color(0xFF475569))
                        )
                    )
                } else {
                    Brush.verticalGradient(listOf(Color(0xFF0A0F18), Color(0xFF0E1522)))
                }
            )
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(is3DMode, blueprint.items, selectedItemId, activePrefabId, snapStep, panX, panZ, pxPerMeter) {
                    if (!is3DMode) {
                        detectTapGestures { tap ->
                            val cx = size.width / 2f
                            val cz = size.height / 2f
                            val wx = (tap.x - cx) / pxPerMeter + panX
                            val wz = (tap.y - cz) / pxPerMeter + panZ

                            val hit = blueprint.items.lastOrNull { item ->
                                val spec = StudioCatalog.findPrefab(item.prefabId)
                                val rad = maxOf(spec.footprintW, spec.footprintD) * item.scale * 0.55f
                                hypot(wx - item.x, wz - item.z) <= maxOf(rad, 2.5f)
                            }
                            if (hit != null) {
                                onSelectItem(hit.id)
                            } else {
                                val snappedX = ((wx / snapStep).roundToInt() * snapStep)
                                val snappedZ = ((wz / snapStep).roundToInt() * snapStep)
                                onPlaceAt(snappedX, snappedZ)
                            }
                        }
                    } else {
                        detectTapGestures { onSelectItem(null) }
                    }
                }
                .pointerInput(is3DMode) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        if (is3DMode) {
                            yawDeg += dragAmount.x * 0.45f
                            pitchDeg = (pitchDeg + dragAmount.y * 0.35f).coerceIn(8f, 75f)
                        } else {
                            panX -= dragAmount.x / pxPerMeter
                            panZ -= dragAmount.y / pxPerMeter
                        }
                    }
                }
        ) {
            if (!is3DMode) {
                draw2DArchitectGrid(
                    blueprint = blueprint,
                    selectedItemId = selectedItemId,
                    panX = panX,
                    panZ = panZ,
                    pxPerMeter = pxPerMeter
                )
            } else {
                draw3DOrbitPreview(
                    blueprint = blueprint,
                    selectedItemId = selectedItemId,
                    yawDeg = yawDeg,
                    pitchDeg = pitchDeg,
                    zoom = zoom3D
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0F172A).copy(alpha = 0.82f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
        ) {
            Text(
                text = if (is3DMode) {
                    "3D Orbit Preview • Drag to spin city"
                } else {
                    "Grid Tap: Place ${activePrefab.emoji} ${activePrefab.name} • Drag: Pan"
                },
                color = Color(0xFFE2E8F0),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        // Quick +/- Zoom pills
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0F172A).copy(alpha = 0.82f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        ) {
            androidx.compose.foundation.layout.Row {
                Text(
                    text = " − ",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .pointerInput(is3DMode) {
                            detectTapGestures {
                                if (is3DMode) zoom3D = (zoom3D * 0.85f).coerceIn(4f, 32f)
                                else pxPerMeter = (pxPerMeter * 0.82f).coerceIn(4f, 30f)
                            }
                        }
                )
                Text(
                    text = " + ",
                    color = Color(0xFF10B981),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .pointerInput(is3DMode) {
                            detectTapGestures {
                                if (is3DMode) zoom3D = (zoom3D * 1.18f).coerceIn(4f, 32f)
                                else pxPerMeter = (pxPerMeter * 1.22f).coerceIn(4f, 30f)
                            }
                        }
                )
            }
        }
    }
}

private fun DrawScope.draw2DArchitectGrid(
    blueprint: CityBlueprint,
    selectedItemId: String?,
    panX: Float,
    panZ: Float,
    pxPerMeter: Float
) {
    val cx = size.width / 2f
    val cz = size.height / 2f
    fun toScreen(wx: Float, wz: Float) = Offset(cx + (wx - panX) * pxPerMeter, cz + (wz - panZ) * pxPerMeter)

    val halfG = blueprint.groundSize / 2f
    val gTopLeft = toScreen(-halfG, -halfG)
    val gSizePx = blueprint.groundSize * pxPerMeter
    drawRect(
        color = safeComposeColor(blueprint.groundColor, Color(0xFF2A303B)).copy(alpha = 0.65f),
        topLeft = gTopLeft,
        size = Size(gSizePx, gSizePx)
    )

    // Grid lines every 4 meters
    val step = 4f
    var coord = -halfG
    while (coord <= halfG) {
        val a = toScreen(coord, -halfG)
        val b = toScreen(coord, halfG)
        drawLine(Color.White.copy(alpha = 0.08f), a, b, strokeWidth = 1f)

        val c = toScreen(-halfG, coord)
        val d = toScreen(halfG, coord)
        drawLine(Color.White.copy(alpha = 0.08f), c, d, strokeWidth = 1f)
        coord += step
    }

    // World center cross
    val origin = toScreen(0f, 0f)
    drawCircle(Color.White.copy(alpha = 0.25f), radius = 4f, center = origin)

    // Spawn marker
    val sp = toScreen(blueprint.spawnX, blueprint.spawnZ)
    drawCircle(Color(0xFF38BDF8), radius = 8f, center = sp)
    drawCircle(Color.White, radius = 8f, center = sp, style = Stroke(2f))

    // Items
    blueprint.items.forEach { item ->
        val spec = StudioCatalog.findPrefab(item.prefabId)
        val wPx = spec.footprintW * item.scale * pxPerMeter
        val dPx = spec.footprintD * item.scale * pxPerMeter
        val center = toScreen(item.x, item.z)
        val isSel = item.id == selectedItemId
        val fill = safeComposeColor(item.primaryColor, Color(0xFF10B981))
        val accent = safeComposeColor(item.accentColor, Color(0xFF38BDF8))

        rotate(degrees = -item.rotY, pivot = center) {
            val tl = Offset(center.x - wPx / 2f, center.y - dPx / 2f)
            drawRect(color = fill.copy(alpha = 0.78f), topLeft = tl, size = Size(wPx, dPx))
            drawRect(
                color = if (isSel) Color.White else accent.copy(alpha = 0.9f),
                topLeft = tl,
                size = Size(wPx, dPx),
                style = Stroke(width = if (isSel) 4f else 1.8f)
            )
            // Front direction tick
            drawLine(
                color = accent,
                start = center,
                end = Offset(center.x, center.y + dPx * 0.45f),
                strokeWidth = 2.5f
            )
        }
    }
}

private fun DrawScope.draw3DOrbitPreview(
    blueprint: CityBlueprint,
    selectedItemId: String?,
    yawDeg: Float,
    pitchDeg: Float,
    zoom: Float
) {
    val yaw = Math.toRadians(yawDeg.toDouble()).toFloat()
    val pitch = Math.toRadians(pitchDeg.toDouble()).toFloat()
    val cosY = cos(yaw)
    val sinY = sin(yaw)
    val cosP = cos(pitch)
    val sinP = sin(pitch)

    val cx = size.width / 2f
    val cy = size.height * 0.56f

    fun project(wx: Float, wy: Float, wz: Float): Pair<Offset, Float> {
        val rx = wx * cosY - wz * sinY
        val rz = wx * sinY + wz * cosY
        val ry = wy * cosP - rz * sinP
        val depth = wy * sinP + rz * cosP
        val persp = (95f / (95f + depth * 0.65f)).coerceIn(0.25f, 2.5f)
        return Offset(cx + rx * zoom * persp, cy - ry * zoom * persp) to depth
    }

    // Ground quad
    val hg = blueprint.groundSize / 2f
    val g0 = project(-hg, 0f, -hg).first
    val g1 = project(hg, 0f, -hg).first
    val g2 = project(hg, 0f, hg).first
    val g3 = project(-hg, 0f, hg).first
    val groundPath = Path().apply {
        moveTo(g0.x, g0.y)
        lineTo(g1.x, g1.y)
        lineTo(g2.x, g2.y)
        lineTo(g3.x, g3.y)
        close()
    }
    drawPath(groundPath, safeComposeColor(blueprint.groundColor, Color(0xFF2A303B)))

    // Depth-sort items back-to-front
    val sorted = blueprint.items.sortedByDescending { item ->
        val (_, d) = project(item.x, item.y, item.z)
        d
    }

    sorted.forEach { item ->
        val spec = StudioCatalog.findPrefab(item.prefabId)
        val hw = (spec.footprintW * item.scale) / 2f
        val hd = (spec.footprintD * item.scale) / 2f
        val h = spec.previewHeight * item.scale
        val y0 = item.y
        val y1 = item.y + h

        val rRad = Math.toRadians(item.rotY.toDouble()).toFloat()
        val cr = cos(rRad)
        val sr = sin(rRad)

        fun corner(lx: Float, ly: Float, lz: Float): Offset {
            val wx = item.x + (lx * cr - lz * sr)
            val wz = item.z + (lx * sr + lz * cr)
            return project(wx, ly, wz).first
        }

        val b0 = corner(-hw, y0, -hd)
        val b1 = corner(hw, y0, -hd)
        val b2 = corner(hw, y0, hd)
        val b3 = corner(-hw, y0, hd)

        val t0 = corner(-hw, y1, -hd)
        val t1 = corner(hw, y1, -hd)
        val t2 = corner(hw, y1, hd)
        val t3 = corner(-hw, y1, hd)

        val baseCol = safeComposeColor(item.primaryColor, Color(0xFF10B981))
        val accentCol = safeComposeColor(item.accentColor, Color(0xFF38BDF8))
        val sideDark = baseCol.copy(
            red = (baseCol.red * 0.72f).coerceIn(0f, 1f),
            green = (baseCol.green * 0.72f).coerceIn(0f, 1f),
            blue = (baseCol.blue * 0.72f).coerceIn(0f, 1f)
        )

        fun quad(p0: Offset, p1: Offset, p2: Offset, p3: Offset, col: Color) {
            val path = Path().apply {
                moveTo(p0.x, p0.y)
                lineTo(p1.x, p1.y)
                lineTo(p2.x, p2.y)
                lineTo(p3.x, p3.y)
                close()
            }
            drawPath(path, col)
            drawPath(
                path,
                if (item.id == selectedItemId) Color.White else accentCol.copy(alpha = 0.45f),
                style = Stroke(if (item.id == selectedItemId) 2.5f else 1f)
            )
        }

        quad(b0, b1, t1, t0, sideDark)
        quad(b1, b2, t2, t1, baseCol)
        quad(b2, b3, t3, t2, sideDark)
        quad(b3, b0, t0, t3, baseCol)
        quad(t0, t1, t2, t3, accentCol.copy(alpha = 0.92f))
    }
}

fun safeComposeColor(hex: String, fallback: Color): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        fallback
    }
}