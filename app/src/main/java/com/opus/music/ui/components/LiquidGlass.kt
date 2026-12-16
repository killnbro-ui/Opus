package com.opus.music.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.opus.music.ui.theme.LocalOpusColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeChild

/**
 * Shared root LayerBackdrop captured from the scrollable content sibling.
 * Glass elements MUST always be siblings of the layerBackdrop source (never nested inside it)
 * to prevent RuntimeShader render-feedback loops.
 */
val LocalLiquidBackdrop = compositionLocalOf<LayerBackdrop?> { null }

/**
 * Exact SimpMusic Liquid Glass surface modifier powered by Kyant Backdrop (AGSL RuntimeShader refraction lens
 * + vibrancy + blur + specular Highlight on Android 13+ / API 33+), with a graceful Haze frosted-glass fallback
 * on Android 5.0–12 (API 21–32) or when Liquid Glass is toggled off in Settings.
 *
 * Follows SimpMusic's dark-glass rule: darkens cleanly over bright artwork so glass never washes out to white,
 * using Highlight.Default (directional 45° rim) for wide pills and Highlight.Plain (uniform rim) for circles.
 */
@Composable
fun Modifier.simpmusicLiquidGlass(
    backdrop: Backdrop?,
    hazeState: HazeState? = null,
    hazeStyle: HazeStyle? = null,
    shape: Shape,
    enabled: Boolean = true,
    tintAmount: Float = 0.36f,
    isCircular: Boolean = false,
    blurDp: Float = 6f,
    refractionHeightDp: Float = 14f,
    refractionAmountDp: Float = 26f,
    chromaticAberration: Boolean = true
): Modifier {
    val colors = LocalOpusColors.current
    val clampedTint = tintAmount.coerceIn(0f, 1f)

    if (enabled && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Dark themes stay smoked dark ("đục đen") over bright covers; light theme uses soft frosted white
        val surfaceColor = if (colors.isDark) Color(0xFF0A0A0E) else Color(0xFFFFFFFF)
        val surfaceAlpha = if (colors.isDark) {
            0.18f + clampedTint * 0.50f
        } else {
            0.28f + clampedTint * 0.44f
        }
        return this.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(blurDp.dp.toPx())
                lens(
                    refractionHeight = refractionHeightDp.dp.toPx(),
                    refractionAmount = refractionAmountDp.dp.toPx(),
                    chromaticAberration = chromaticAberration
                )
            },
            highlight = {
                if (isCircular) Highlight.Plain.copy(alpha = if (colors.isDark) 0.45f else 0.70f)
                else Highlight.Default.copy(alpha = if (colors.isDark) 0.55f else 0.80f)
            },
            onDrawSurface = {
                drawRect(surfaceColor.copy(alpha = surfaceAlpha))
            }
        )
    }

    // Graceful fallback for Android 5.0–12 (API 21–32) or when Liquid Glass is disabled in Settings
    var m = this.clip(shape)
    if (hazeState != null && hazeStyle != null) {
        m = m.hazeChild(state = hazeState, shape = shape, style = hazeStyle)
    }
    return m
        .background(
            brush = Brush.verticalGradient(
                listOf(
                    colors.glassTop.copy(alpha = (colors.glassTop.alpha * (0.65f + clampedTint * 0.6f)).coerceIn(0f, 0.96f)),
                    colors.glassBottom.copy(alpha = (colors.glassBottom.alpha * (0.65f + clampedTint * 0.6f)).coerceIn(0f, 0.96f))
                )
            ),
            shape = shape
        )
        .border(0.9.dp, colors.glassRim, shape)
}
