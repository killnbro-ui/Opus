package com.opus.music.ui.screens

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opus.music.model.LyricLine
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass
import com.kyant.backdrop.Backdrop
import com.opus.music.ui.components.simpmusicLiquidGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle

@Composable
fun LyricsView(
    lines: List<LyricLine>,
    positionMs: Long,
    loading: Boolean,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    onShareLines: ((List<String>) -> Unit)? = null,
    fullScreen: Boolean = false,
    glassBackdrop: Backdrop? = null,
    glassHazeState: HazeState? = null,
    glassHazeStyle: HazeStyle? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalOpusColors.current
    val listState = rememberLazyListState()
    var selectMode by remember(lines) { mutableStateOf(false) }
    var selectedIndices by remember(lines) { mutableStateOf(setOf<Int>()) }
    // Per-track live sync offset (ms): lets users nudge intro differences (-0.5s / +0.5s)
    var syncOffsetMs by remember(lines) { mutableLongStateOf(0L) }

    val adjustedPos = (positionMs + syncOffsetMs).coerceAtLeast(0L)

    val activeIndex = remember(lines, adjustedPos) {
        if (lines.isEmpty()) -1
        else {
            var idx = -1
            for (i in lines.indices) {
                if (lines[i].timeMs <= adjustedPos + 80L) idx = i else break
            }
            idx
        }
    }

    // Only unblur when the USER actually drags with their finger — never during programmatic auto-scroll
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    var userScrolling by remember { mutableStateOf(false) }
    LaunchedEffect(isUserDragging) {
        if (isUserDragging) {
            userScrolling = true
        } else if (userScrolling) {
            delay(1200L)
            userScrolling = false
        }
    }

    LaunchedEffect(activeIndex, selectMode) {
        if (!selectMode && !userScrolling && activeIndex >= 0 && activeIndex < lines.size) {
            try {
                listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
            } catch (_: Exception) {}
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            !enabled -> Text("Lyrics disabled in Settings", color = colors.muted, fontSize = 14.sp)
            loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(10.dp))
                Text("Fetching lyrics…", color = colors.muted, fontSize = 13.sp)
            }
            lines.isEmpty() -> Text(
                "No lyrics found for this track",
                color = colors.muted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            else -> Column(modifier = Modifier.fillMaxSize()) {
                // Top Toolbar: Sync Offset (-0.5s / 0.0s / +0.5s) + Share Lyrics
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    if (selectMode) {
                        Text(
                            text = "Select up to 4 lines (${selectedIndices.size}/4)",
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .liquidGlass(RoundedCornerShape(999.dp))
                                    .clickable {
                                        selectMode = false
                                        selectedIndices = emptySet()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = colors.text, modifier = Modifier.size(16.dp))
                            }
                            if (selectedIndices.isNotEmpty() && onShareLines != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(colors.accent)
                                        .clickable {
                                            val chosen = selectedIndices.sorted().mapNotNull { lines.getOrNull(it)?.text }
                                            selectMode = false
                                            selectedIndices = emptySet()
                                            if (chosen.isNotEmpty()) onShareLines(chosen)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Text("Share", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        // Sync Delay Adjuster Pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .liquidGlass(RoundedCornerShape(999.dp))
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "-0.5s",
                                color = colors.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { syncOffsetMs -= 500L }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                            val secLabel = if (syncOffsetMs == 0L) "Sync" else {
                                val sign = if (syncOffsetMs > 0) "+" else ""
                                "$sign%.1fs".format(syncOffsetMs / 1000.0)
                            }
                            Text(
                                text = secLabel,
                                color = if (syncOffsetMs != 0L) colors.accent else colors.muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { syncOffsetMs = 0L }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                            Text(
                                text = "+0.5s",
                                color = colors.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { syncOffsetMs += 500L }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        if (onShareLines != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .liquidGlass(RoundedCornerShape(999.dp))
                                    .clickable {
                                        selectMode = true
                                        val seed = if (activeIndex in lines.indices) activeIndex else 0
                                        selectedIndices = setOf(seed)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = colors.text, modifier = Modifier.size(14.dp))
                                Text("Share lyrics", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(vertical = if (fullScreen) 36.dp else 24.dp, horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (fullScreen) 20.dp else 14.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(lines) { index, line ->
                        val isActive = index == activeIndex
                        val isSelected = selectedIndices.contains(index)
                        val isPast = activeIndex >= 0 && index < activeIndex
                        val distance = if (activeIndex >= 0) kotlin.math.abs(index - activeIndex) else 0

                        val targetColor = when {
                            selectMode && isSelected -> colors.text
                            selectMode -> colors.muted.copy(alpha = 0.58f)
                            isActive -> colors.text
                            userScrolling -> colors.text.copy(alpha = 0.78f)
                            isPast -> colors.muted.copy(alpha = 0.42f)
                            distance == 1 -> colors.muted.copy(alpha = 0.70f)
                            else -> colors.muted.copy(alpha = 0.50f)
                        }
                        val targetBlur = when {
                            selectMode || userScrolling || activeIndex < 0 -> 0.dp
                            distance == 0 -> 0.dp
                            distance == 1 -> 1.8.dp
                            distance == 2 -> 3.0.dp
                            else -> 4.2.dp
                        }
                        val color by animateColorAsState(targetColor, tween(340), label = "lyricColor")
                        val blurRadius by animateDpAsState(targetBlur, tween(360), label = "lyricBlur")
                        val scale by animateFloatAsState(
                            targetValue = if (!selectMode && isActive) 1.05f else 0.98f,
                            animationSpec = tween(340),
                            label = "lyricScale"
                        )
                        val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurRadius > 0.2.dp) {
                            Modifier.blur(blurRadius, BlurredEdgeTreatment.Unbounded)
                        } else {
                            Modifier
                        }
                        val showGlassLens = fullScreen && !selectMode && isActive
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (selectMode && isSelected) {
                                        Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colors.accent.copy(alpha = 0.22f))
                                            .border(1.5.dp, colors.accent, RoundedCornerShape(14.dp))
                                    } else Modifier
                                )
                                .clickable {
                                    if (selectMode) {
                                        selectedIndices = if (isSelected) {
                                            selectedIndices - index
                                        } else if (selectedIndices.size < 4) {
                                            selectedIndices + index
                                        } else {
                                            selectedIndices
                                        }
                                    } else if (line.timeMs > 0L) {
                                        onSeek((line.timeMs - syncOffsetMs).coerceAtLeast(0L))
                                    }
                                }
                                .padding(
                                    horizontal = if (fullScreen) 12.dp else 10.dp,
                                    vertical = if (showGlassLens) 10.dp else 6.dp
                                )
                        ) {
                            val activeSize = if (fullScreen) 30.sp else 22.sp
                            val inactiveSize = if (fullScreen) 23.sp else 18.sp
                            val activeLH = if (fullScreen) 39.sp else 29.sp
                            val inactiveLH = if (fullScreen) 31.sp else 25.sp
                            val curFontSize = if (!selectMode && isActive) activeSize else inactiveSize
                            val curLineHeight = if (!selectMode && isActive) activeLH else inactiveLH
                            val curWeight = if (isActive || isSelected) FontWeight.Bold else FontWeight.Medium

                            if (showGlassLens) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer {
                                            transformOrigin = TransformOrigin(0f, 0.5f)
                                            scaleX = 1.02f
                                            scaleY = 1.02f
                                        }
                                ) {
                                    // Unbounded Gaussian haze bloom following the exact word silhouette (zero rectangular edges)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        Text(
                                            text = line.text,
                                            color = Color.White.copy(alpha = 0.42f),
                                            fontSize = curFontSize,
                                            fontWeight = curWeight,
                                            lineHeight = curLineHeight,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .blur(14.dp, BlurredEdgeTreatment.Unbounded)
                                        )
                                    }
                                    Text(
                                        text = line.text,
                                        color = Color.White,
                                        fontSize = curFontSize,
                                        fontWeight = curWeight,
                                        lineHeight = curLineHeight,
                                        style = TextStyle(
                                            shadow = Shadow(
                                                color = Color.White.copy(alpha = 0.32f),
                                                offset = Offset(0f, 0f),
                                                blurRadius = 24f
                                            )
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else {
                                Text(
                                    text = line.text,
                                    color = color,
                                    fontSize = curFontSize,
                                    fontWeight = curWeight,
                                    lineHeight = curLineHeight,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(blurModifier)
                                        .graphicsLayer {
                                            transformOrigin = TransformOrigin(0f, 0.5f)
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                )
                            }
                            if (selectMode && isSelected) {
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
