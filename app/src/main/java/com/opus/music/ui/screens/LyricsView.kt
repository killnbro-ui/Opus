package com.opus.music.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opus.music.model.LyricLine
import com.opus.music.ui.theme.LocalOpusColors

@Composable
fun LyricsView(
    lines: List<LyricLine>,
    positionMs: Long,
    loading: Boolean,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalOpusColors.current
    if (!enabled) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Lyrics are turned off", color = colors.muted, fontSize = 15.sp)
        }
        return
    }
    if (loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                Text("Finding synced lyrics…", color = colors.muted, fontSize = 14.sp)
            }
        }
        return
    }
    if (lines.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No lyrics found for this track.", color = colors.muted, fontSize = 15.sp)
        }
        return
    }

    val activeIdx = lines.indexOfLast { it.timeMs <= positionMs + 150L }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) {
            val target = (activeIdx - 2).coerceAtLeast(0)
            listState.animateScrollToItem(target)
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 24.dp, bottom = 120.dp, start = 8.dp, end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxSize()
    ) {
        itemsIndexed(lines) { idx, line ->
            val isActive = idx == activeIdx
            val isPast = idx < activeIdx
            val textColor by animateColorAsState(
                targetValue = when {
                    isActive -> colors.text
                    isPast -> colors.muted.copy(alpha = 0.58f)
                    else -> colors.muted.copy(alpha = 0.40f)
                },
                animationSpec = tween(420),
                label = "lyrColor"
            )
            val scale by animateFloatAsState(
                targetValue = if (isActive) 1.04f else 1.0f,
                animationSpec = tween(420),
                label = "lyrScale"
            )
            Text(
                text = line.text,
                color = textColor,
                fontSize = 21.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                lineHeight = 30.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSeek(line.timeMs) }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    }
            )
        }
    }
}
