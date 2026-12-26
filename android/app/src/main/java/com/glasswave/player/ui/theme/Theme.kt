package com.glasswave.player.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0A0C12)
val SurfaceGlass = Color(0xCC121620)
val SurfaceCard = Color(0x14FFFFFF)
val BorderGlass = Color(0x1FFFFFFF)
val AccentGreen = Color(0xFF1DB954)
val AccentCyan = Color(0xFF38BDF8)
val AccentPurple = Color(0xFFA855F7)
val TextPrimary = Color(0xFFFFFFFF)
val TextMuted = Color(0xFFA7B0BE)

private val GlassWaveColorScheme = darkColorScheme(
    primary = AccentGreen,
    onPrimary = Color.Black,
    secondary = AccentCyan,
    tertiary = AccentPurple,
    background = BgDark,
    surface = Color(0xFF121620),
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextMuted,
)

@Composable
fun GlassWaveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GlassWaveColorScheme,
        content = content,
    )
}
