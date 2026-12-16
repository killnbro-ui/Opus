package com.opus.music.ui.screens

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.opus.music.model.LyricLine
import com.opus.music.ui.components.simpmusicLiquidGlass
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import kotlinx.coroutines.delay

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
    val glideEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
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

    // Smooth gliding scroll that eases the active line into the upper-third focal zone
    LaunchedEffect(activeIndex, selectMode, userScrolling) {
        if (!selectMode && !userScrolling && activeIndex in lines.indices) {
            try {
                val layoutInfo = listState.layoutInfo
                val viewportHeight = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
                val targetOffset = (viewportHeight * if (fullScreen) 0.28f else 0.24f).toInt()
                val visibleItem = layoutInfo.visibleItemsInfo.find { it.index == activeIndex }
                if (visibleItem != null && viewportHeight > 0) {
                    val delta = (visibleItem.offset - targetOffset).toFloat()
                    if (kotlin.math.abs(delta) > 2f) {
                        listState.animateScrollBy(
                            value = delta,
                            animationSpec = tween(durationMillis = 680, easing = glideEasing)
                        )
                    }
                } else {
                    listState.animateScrollToItem(
                        index = activeIndex,
                        scrollOffset = -targetOffset
                    )
                }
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

                // Constant typography metrics prevent layout reflow jumps when active lines change
                val baseFontSize = if (fullScreen) 26.sp else 19.sp
                val baseLineHeight = if (fullScreen) 35.sp else 26.sp
                val activeTextColor = if (fullScreen) Color.White else colors.text

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        top = if (fullScreen) 64.dp else 32.dp,
                        bottom = if (fullScreen) 180.dp else 96.dp,
                        start = 8.dp,
                        end = 8.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (fullScreen) 20.dp else 14.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(
                        items = lines,
                        key = { index, line -> "${index}_${line.timeMs}" }
                    ) { index, line ->
                        val isActive = index == activeIndex
                        val isSelected = selectedIndices.contains(index)
                        val isPast = activeIndex >= 0 && index < activeIndex
                        val distance = if (activeIndex >= 0) kotlin.math.abs(index - activeIndex) else 0

                        val targetColor = when {
                            selectMode && isSelected -> colors.text
                            selectMode -> colors.muted.copy(alpha = 0.58f)
                            isActive -> activeTextColor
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
                        val color by animateColorAsState(
                            targetValue = targetColor,
                            animationSpec = tween(durationMillis = 520, easing = glideEasing),
                            label = "lyricColor"
                        )
                        val blurRadius by animateDpAsState(
                            targetValue = targetBlur,
                            animationSpec = tween(durationMillis = 520, easing = glideEasing),
                            label = "lyricBlur"
                        )
                        val scale by animateFloatAsState(
                            targetValue = if (!selectMode && isActive) 1.05f else 0.93f,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 175f),
                            label = "lyricScale"
                        )
                        val liftDp by animateDpAsState(
                            targetValue = if (!selectMode && isActive) (-2).dp else 0.dp,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 175f),
                            label = "lyricLift"
                        )
                        val glowAlpha by animateFloatAsState(
                            targetValue = if (fullScreen && !selectMode && isActive) 0.42f else 0f,
                            animationSpec = tween(durationMillis = 560, easing = glideEasing),
                            label = "lyricGlow"
                        )
                        val shadowAlpha by animateFloatAsState(
                            targetValue = if (fullScreen && !selectMode && isActive) 0.34f else 0f,
                            animationSpec = tween(durationMillis = 560, easing = glideEasing),
                            label = "lyricShadow"
                        )
                        val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurRadius > 0.2.dp) {
                            Modifier.blur(blurRadius, BlurredEdgeTreatment.Unbounded)
                        } else {
                            Modifier
                        }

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
                                    start = if (fullScreen) 12.dp else 10.dp,
                                    end = if (fullScreen) 22.dp else 14.dp,
                                    top = 8.dp,
                                    bottom = 8.dp
                                )
                        ) {
                            // Unified GPU-scaled Box with smooth glow crossfade (no composable swap or reflow)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .graphicsLayer {
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        scaleX = scale
                                        scaleY = scale
                                        translationY = liftDp.toPx()
                                    }
                            ) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && glowAlpha > 0.01f) {
                                    Text(
                                        text = line.text,
                                        color = activeTextColor.copy(alpha = glowAlpha),
                                        fontSize = baseFontSize,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = baseLineHeight,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .blur(14.dp, BlurredEdgeTreatment.Unbounded)
                                    )
                                }
                                Text(
                                    text = line.text,
                                    color = color,
                                    fontSize = baseFontSize,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = baseLineHeight,
                                    style = if (shadowAlpha > 0.01f) {
                                        TextStyle(
                                            shadow = Shadow(
                                                color = activeTextColor.copy(alpha = shadowAlpha),
                                                offset = Offset(0f, 0f),
                                                blurRadius = 24f
                                            )
                                        )
                                    } else {
                                        TextStyle.Default
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(blurModifier)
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
