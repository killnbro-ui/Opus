package com.opus.music.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class OpusGlassColors(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val glassTop: Color,
    val glassBottom: Color,
    val glassBase: Color,
    val glassRim: Color
)

val DarkGlassColors = OpusGlassColors(
    isDark = true,
    bg = Color(0xFF0B0B0E),
    surface = Color(0xFF16161A),
    text = Color(0xFFF5F5F7),
    muted = Color(0xFFA0A0A8),
    accent = Color(0xFFFF4E45),
    glassTop = Color(0x22FFFFFF),
    glassBottom = Color(0x0BFFFFFF),
    glassBase = Color(0xB8141418),
    glassRim = Color(0x2EFFFFFF)
)

val LightGlassColors = OpusGlassColors(
    isDark = false,
    bg = Color(0xFFF4F4F7),
    surface = Color(0xFFFFFFFF),
    text = Color(0xFF111114),
    muted = Color(0xFF62626C),
    accent = Color(0xFFE53935),
    glassTop = Color(0xE8FFFFFF),
    glassBottom = Color(0xB8FFFFFF),
    glassBase = Color(0xCCFFFFFF),
    glassRim = Color(0x24000000)
)

val BabyPinkGlassColors = OpusGlassColors(
    isDark = false,
    bg = Color(0xFFFFF0F5),
    surface = Color(0xFFFFF8FA),
    text = Color(0xFF3A1626),
    muted = Color(0xFF8C5A6E),
    accent = Color(0xFFFF4D8D),
    glassTop = Color(0xE8FFE4EE),
    glassBottom = Color(0xB8FFD6E6),
    glassBase = Color(0xCCFFEAF2),
    glassRim = Color(0x45FF6FA5)
)

val ChristmasGlassColors = OpusGlassColors(
    isDark = true,
    bg = Color(0xFF071611),
    surface = Color(0xFF0E241C),
    text = Color(0xFFFAF6F0),
    muted = Color(0xFFA7BDB3),
    accent = Color(0xFFE63946),
    glassTop = Color(0x28FFD166),
    glassBottom = Color(0x141B4332),
    glassBase = Color(0xC20D221A),
    glassRim = Color(0x55FFD166)
)

val LocalOpusColors = staticCompositionLocalOf { DarkGlassColors }

/**
 * Lightweight, 60fps Liquid Glass surface modifier (works across Android 5.0 API 21 -> Android 15 API 35).
 */
@Composable
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(22.dp),
    borderWidth: Dp = 1.dp,
    alphaBoost: Float = 1f
): Modifier {
    val c = LocalOpusColors.current
    return this
        .clip(shape)
        .background(c.glassBase.copy(alpha = (c.glassBase.alpha * alphaBoost).coerceIn(0f, 1f)))
        .background(
            Brush.verticalGradient(
                listOf(c.glassTop, c.glassBottom)
            )
        )
        .border(borderWidth, c.glassRim, shape)
}

@Composable
fun OpusTheme(
    themeMode: Int,
    content: @Composable () -> Unit
) {
    val glass = when (themeMode) {
        1 -> LightGlassColors
        2 -> BabyPinkGlassColors
        3 -> ChristmasGlassColors
        else -> DarkGlassColors
    }
    val scheme = if (glass.isDark) {
        darkColorScheme(
            primary = glass.accent,
            background = glass.bg,
            surface = glass.surface,
            onBackground = glass.text,
            onSurface = glass.text
        )
    } else {
        lightColorScheme(
            primary = glass.accent,
            background = glass.bg,
            surface = glass.surface,
            onBackground = glass.text,
            onSurface = glass.text
        )
    }
    CompositionLocalProvider(LocalOpusColors provides glass) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
