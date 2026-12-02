package com.omni.plugin.miron.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omni.plugin.miron.model.MironSessionState

@Composable
fun MironOrbCanvas(
    state: MironSessionState,
    micAmplitude: Float,
    speakerAmplitude: Float,
    isMuted: Boolean,
    size: Dp = 210.dp,
    onTap: () -> Unit
) {
    val targetColor = when (state) {
        MironSessionState.IDLE -> Color(0xFF38BDF8)
        MironSessionState.LEASING_KEY, MironSessionState.CONNECTING -> Color(0xFFF59E0B)
        MironSessionState.LISTENING -> if (isMuted) Color(0xFF64748B) else Color(0xFF22D3EE)
        MironSessionState.THINKING -> Color(0xFFA855F7)
        MironSessionState.SPEAKING -> Color(0xFF34D399)
        MironSessionState.ERROR -> Color(0xFFEF4444)
    }

    val coreColor by animateColorAsState(targetValue = targetColor, animationSpec = tween(420), label = "orbColor")
    val activeAmp = maxOf(micAmplitude, speakerAmplitude)
    val smoothAmp by animateFloatAsState(targetValue = activeAmp, animationSpec = spring(stiffness = Spring.StiffnessMediumLow), label = "amp")

    val infiniteTransition = rememberInfiniteTransition(label = "orbSpin")
    val outerAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = if (state == MironSessionState.THINKING) 2800 else 9000, easing = LinearEasing)
        ),
        label = "outerAngle"
    )
    val innerAngle by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = if (state == MironSessionState.SPEAKING) 3200 else 12000, easing = LinearEasing)
        ),
        label = "innerAngle"
    )
    val breathe by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap
            )
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val maxR = this.size.minDimension / 2f
            val pulseScale = breathe + smoothAmp * 0.22f

            // Ambient radial halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor.copy(alpha = 0.34f + smoothAmp * 0.22f),
                        coreColor.copy(alpha = 0.09f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR * (0.98f + smoothAmp * 0.12f).coerceAtMost(1.0f)
                ),
                radius = maxR,
                center = center
            )

            // Outer segmented Jarvis HUD ring
            val outerR = maxR * 0.78f
            val outerStroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            for (i in 0 until 3) {
                drawArc(
                    color = coreColor.copy(alpha = 0.65f),
                    startAngle = outerAngle + i * 120f,
                    sweepAngle = 72f,
                    useCenter = false,
                    topLeft = Offset(center.x - outerR, center.y - outerR),
                    size = Size(outerR * 2f, outerR * 2f),
                    style = outerStroke
                )
            }

            // Middle counter-rotating dashed arc
            val midR = maxR * (0.62f + smoothAmp * 0.05f)
            val midStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            for (i in 0 until 4) {
                drawArc(
                    color = Color.White.copy(alpha = 0.35f),
                    startAngle = innerAngle + i * 90f,
                    sweepAngle = 45f,
                    useCenter = false,
                    topLeft = Offset(center.x - midR, center.y - midR),
                    size = Size(midR * 2f, midR * 2f),
                    style = midStroke
                )
            }

            // Inner glowing core orb
            val coreR = (maxR * 0.38f * pulseScale).coerceAtMost(maxR * 0.54f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.92f),
                        coreColor.copy(alpha = 0.90f),
                        coreColor.copy(alpha = 0.25f)
                    ),
                    center = center,
                    radius = coreR
                ),
                radius = coreR,
                center = center
            )
        }
    }
}