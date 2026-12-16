package com.opus.music.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.opus.music.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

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
    accent = Color(0xFF7FD1C8),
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
    accent = Color(0xFF2B7A78),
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

val AmoledGlassColors = OpusGlassColors(
    isDark = true,
    bg = Color(0xFF000000),
    surface = Color(0xFF09090B),
    text = Color(0xFFF5F5F7),
    muted = Color(0xFF94949C),
    accent = Color(0xFF7FD1C8),
    glassTop = Color(0x1CFFFFFF),
    glassBottom = Color(0x08FFFFFF),
    glassBase = Color(0xD9050507),
    glassRim = Color(0x28FFFFFF)
)

fun parseHexColorOrNull(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}

fun colorToHex(color: Color): String {
    val r = (color.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (color.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (color.blue * 255f).roundToInt().coerceIn(0, 255)
    return String.format("#%02X%02X%02X", r, g, b)
}


val OpusIosFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold)
)

private val defaultTypo = Typography()

val OpusTypography = Typography(
    displayLarge = defaultTypo.displayLarge.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.5).sp),
    displayMedium = defaultTypo.displayMedium.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.4).sp),
    displaySmall = defaultTypo.displaySmall.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.3).sp),
    headlineLarge = defaultTypo.headlineLarge.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.4).sp),
    headlineMedium = defaultTypo.headlineMedium.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.3).sp),
    headlineSmall = defaultTypo.headlineSmall.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.25).sp),
    titleLarge = defaultTypo.titleLarge.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.25).sp),
    titleMedium = defaultTypo.titleMedium.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.15).sp),
    titleSmall = defaultTypo.titleSmall.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.1).sp),
    bodyLarge = defaultTypo.bodyLarge.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.15).sp),
    bodyMedium = defaultTypo.bodyMedium.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.1).sp),
    bodySmall = defaultTypo.bodySmall.copy(fontFamily = OpusIosFontFamily, letterSpacing = 0.sp),
    labelLarge = defaultTypo.labelLarge.copy(fontFamily = OpusIosFontFamily, letterSpacing = (-0.1).sp),
    labelMedium = defaultTypo.labelMedium.copy(fontFamily = OpusIosFontFamily, letterSpacing = 0.sp),
    labelSmall = defaultTypo.labelSmall.copy(fontFamily = OpusIosFontFamily, letterSpacing = 0.1.sp)
)

val LocalOpusColors = staticCompositionLocalOf { DarkGlassColors }

/**
 * Lightweight, 60fps Liquid Glass surface modifier (works across Android 6.0 API 23 -> Android 16 API 36).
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
    customAccentHex: String = "",
    content: @Composable () -> Unit
) {
    val baseGlass = when (themeMode) {
        1 -> LightGlassColors
        2 -> BabyPinkGlassColors
        3 -> AmoledGlassColors
        else -> DarkGlassColors
    }
    val customAccent = parseHexColorOrNull(customAccentHex)
    val resolvedAccent = if (customAccent != null) {
        ensureReadableAccent(
            accent = customAccent,
            isDark = baseGlass.isDark,
            isBabyPink = themeMode == 2
        )
    } else {
        baseGlass.accent
    }
    val glass = baseGlass.copy(accent = resolvedAccent)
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
        MaterialTheme(colorScheme = scheme, typography = OpusTypography, content = content)
    }
}

/**
 * Adapts a user-chosen accent color so selected tabs, chips, icons, and active track titles
 * stay crisp and legible on Light and Baby Pink themes (e.g. when the user picked White in Dark/AMOLED mode).
 */
fun ensureReadableAccent(accent: Color, isDark: Boolean, isBabyPink: Boolean = false): Color {
    val lum = accent.luminance()
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV(
        (accent.red * 255f).roundToInt().coerceIn(0, 255),
        (accent.green * 255f).roundToInt().coerceIn(0, 255),
        (accent.blue * 255f).roundToInt().coerceIn(0, 255),
        hsv
    )
    if (!isDark) {
        // Near-white or low-saturation light accents vanish on Light / Baby Pink surfaces
        if (hsv[1] < 0.16f && lum > 0.55f) {
            return if (isBabyPink) Color(0xFFD81B60) else Color(0xFF18181F)
        }
        // Bright saturated accents (e.g. pastel mint, yellow, frost): preserve hue, deepen value for WCAG contrast
        if (lum > 0.42f) {
            val deepenedV = (hsv[2] * 0.62f).coerceIn(0.32f, 0.62f)
            val boostedS = hsv[1].coerceAtLeast(0.55f).coerceAtMost(0.92f)
            return Color.hsv(hsv[0], boostedS, deepenedV)
        }
        return accent
    } else {
        // Guard against near-black custom accents on Dark / AMOLED backgrounds
        if (lum < 0.14f) {
            val liftedV = hsv[2].coerceAtLeast(0.72f)
            return Color.hsv(hsv[0], hsv[1], liftedV)
        }
        return accent
    }
}
