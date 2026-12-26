package com.glasswave.player.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

@Composable
fun WaveTimeline(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 52.dp,
) {
    var emeraldPalette by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val progress = if (dragging) {
        dragFraction
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val infiniteTransition = rememberInfiniteTransition(label = "waveAnim")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    val activePhase = if (isPlaying) phase else 0f

    val fillTop = if (emeraldPalette) Color(0x5522D3EE) else Color(0x5938BDF8)
    val fillMid = if (emeraldPalette) Color(0x441DB954) else Color(0x44A855F7)
    val strokeCol = if (emeraldPalette) Color(0xE067E8F9) else Color(0xE67DD3FC)
    val splineCol = if (emeraldPalette) Color(0xFFECFDF5) else Color(0xFFF5F3FF)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(durationMs) {
                detectTapGestures(
                    onDoubleTap = { emeraldPalette = !emeraldPalette },
                    onTap = { offset ->
                        if (durationMs > 0L && size.width > 0) {
                            val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onSeek((f * durationMs).toLong())
                        }
                    },
                )
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (durationMs > 0L && size.width > 0) {
                            dragging = true
                            dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        if (dragging && size.width > 0) {
                            change.consume()
                            dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        }
                    },
                    onDragEnd = {
                        if (dragging && durationMs > 0L) {
                            onSeek((dragFraction * durationMs).toLong())
                        }
                        dragging = false
                    },
                    onDragCancel = { dragging = false },
                )
            },
    ) {
        val w = size.width
        val h = size.height
        val cy = h * 0.5f
        val maxHalfH = h * 0.42f
        val playX = (progress * w).coerceIn(0f, w)
        val steps = 56

        val upper = ArrayList<Offset>(steps)
        val lower = ArrayList<Offset>(steps)
        val centerSpline = ArrayList<Offset>(steps)

        for (i in 0 until steps) {
            val norm = i.toFloat() / (steps - 1).toFloat()
            val x = norm * w
            val edge = sin(norm * PI).toFloat().coerceAtLeast(0f).pow(0.75f)
            val waveEnergy = if (isPlaying) {
                (0.32f +
                    0.24f * sin(norm * 10.5f - activePhase * 2f) +
                    0.16f * sin(norm * 18.0f + activePhase * 3f) +
                    0.12f * cos(norm * 6.0f - activePhase)).coerceIn(0.12f, 0.86f)
            } else {
                0.10f
            }
            val yOff = waveEnergy * edge * maxHalfH
            upper.add(Offset(x, cy - yOff))
            lower.add(Offset(x, cy + yOff * 0.88f))
            val innerY = cy + sin(norm * 14f + activePhase * 2f) * yOff * 0.35f
            centerSpline.add(Offset(x, innerY))
        }

        val ribbonPath = Path().apply {
            moveTo(upper.first().x, upper.first().y)
            for (i in 1 until upper.size) lineTo(upper[i].x, upper[i].y)
            for (i in lower.lastIndex downTo 0) lineTo(lower[i].x, lower[i].y)
            close()
        }
        val splinePath = Path().apply {
            moveTo(centerSpline.first().x, centerSpline.first().y)
            for (i in 1 until centerSpline.size) lineTo(centerSpline[i].x, centerSpline[i].y)
        }

        val ribbonBrush = Brush.verticalGradient(
            colors = listOf(fillTop, fillMid, fillTop),
            startY = cy - maxHalfH,
            endY = cy + maxHalfH,
        )

        clipRect(left = playX, top = 0f, right = w, bottom = h) {
            drawPath(ribbonPath, brush = ribbonBrush, alpha = 0.28f)
            drawPath(splinePath, color = splineCol.copy(alpha = 0.26f), style = Stroke(width = 2.2f, cap = StrokeCap.Round))
            drawLine(
                color = Color(0x33FFFFFF),
                start = Offset(0f, cy),
                end = Offset(w, cy),
                strokeWidth = 2f,
            )
        }

        clipRect(left = 0f, top = 0f, right = playX, bottom = h) {
            drawPath(ribbonPath, brush = ribbonBrush, alpha = 1f)
            drawPath(ribbonPath, color = strokeCol.copy(alpha = 0.65f), style = Stroke(width = 1.6f))
            drawPath(splinePath, color = splineCol, style = Stroke(width = 2.8f, cap = StrokeCap.Round))
        }

        drawCircle(
            color = strokeCol.copy(alpha = 0.45f),
            radius = 9f,
            center = Offset(playX, cy),
        )
        drawCircle(
            color = Color.White,
            radius = 5f,
            center = Offset(playX, cy),
        )
    }
}
