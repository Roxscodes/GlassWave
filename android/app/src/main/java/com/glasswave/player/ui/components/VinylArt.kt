package com.glasswave.player.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.glasswave.player.ui.theme.TextMuted

@Composable
fun VinylAlbumArt(
    artworkUrl: String?,
    isPlaying: Boolean,
    sleeveSize: Dp,
    modifier: Modifier = Modifier,
    rotationSeconds: Int = 8,
    cornerRadius: Dp = 14.dp,
) {
    val rotation = remember { Animatable(0f) }

    LaunchedEffect(isPlaying, rotationSeconds) {
        if (isPlaying) {
            while (true) {
                val start = rotation.value % 360f
                rotation.snapTo(start)
                rotation.animateTo(
                    targetValue = start + 360f,
                    animationSpec = tween(
                        durationMillis = rotationSeconds * 1000,
                        easing = LinearEasing,
                    ),
                )
            }
        }
    }

    val peekOffset by animateDpAsState(
        targetValue = if (isPlaying) sleeveSize * 0.42f else sleeveSize * 0.08f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "vinylPeek",
    )

    val sleeveScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.94f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "sleeveScale",
    )

    val stageShift by animateDpAsState(
        targetValue = if (isPlaying) -(sleeveSize * 0.16f) else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "stageShift",
    )

    val discSize = sleeveSize * 0.93f

    Box(
        modifier = modifier
            .size(sleeveSize)
            .offset(x = stageShift),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .offset(x = peekOffset)
                .size(discSize)
                .graphicsLayer { rotationZ = rotation.value }
                .shadow(14.dp, CircleShape, clip = false)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFF6F8FC),
                            Color(0xFFE6EBF3),
                            Color(0xFFD2D8E4),
                            Color(0xFFEDF1F8),
                        ),
                        center = center,
                        radius = r,
                    ),
                    radius = r,
                    center = center,
                )
                val grooveStep = (r * 0.055f).coerceAtLeast(3f)
                var gr = r * 0.36f
                while (gr < r * 0.95f) {
                    drawCircle(
                        color = Color(0x220F172A),
                        radius = gr,
                        center = center,
                        style = Stroke(width = 1f),
                    )
                    gr += grooveStep
                }
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color(0x55FFFFFF),
                            Color(0x05FFFFFF),
                            Color(0x2064748B),
                            Color(0x48FFFFFF),
                            Color(0x05FFFFFF),
                            Color(0x2064748B),
                            Color(0x55FFFFFF),
                        ),
                        center = center,
                    ),
                    radius = r,
                    center = center,
                )
            }

            Box(
                modifier = Modifier
                    .size(discSize * 0.34f)
                    .clip(CircleShape)
                    .background(Color(0xFFF3EFE6))
                    .border(1.5.dp, Color(0xBBFFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .size((discSize * 0.07f).coerceAtLeast(6.dp))
                        .clip(CircleShape)
                        .background(Color(0xFF0D1119))
                        .border(1.dp, Color(0xCCFFFFFF), CircleShape)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = sleeveScale
                    scaleY = sleeveScale
                }
                .shadow(18.dp, RoundedCornerShape(cornerRadius), clip = false)
                .clip(RoundedCornerShape(cornerRadius))
                .background(Color(0xFF1A202E))
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(cornerRadius)),
            contentAlignment = Alignment.Center,
        ) {
            if (!artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = artworkUrl,
                    contentDescription = "Album Art",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(sleeveSize * 0.42f),
                )
            }
        }
    }
}
