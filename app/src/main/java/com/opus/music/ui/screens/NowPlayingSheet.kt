package com.opus.music.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.os.Build
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.opus.music.data.InnerTubeClient
import com.opus.music.model.AppSettings
import com.opus.music.model.LibraryData
import com.opus.music.player.PlayerController
import com.opus.music.player.PlayerUiState
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass

@Composable
fun NowPlayingSheet(
    ui: PlayerUiState,
    lib: LibraryData,
    player: PlayerController,
    onClose: () -> Unit,
    onOpenSavePlaylist: () -> Unit
) {
    val rawTrack = ui.currentTrack ?: return
    val track = remember(rawTrack) { rawTrack.copy(thumbnail = InnerTubeClient.upgradeThumbUrl(rawTrack.thumbnail, rawTrack.id)) }
    val colors = LocalOpusColors.current
    val settings: AppSettings = lib.settings
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Player, 1 = Lyrics, 2 = Up next

    // Silky-smooth 1.2s color morphing between songs
    val glow1 by animateColorAsState(ui.glowColor1, tween(1200), label = "g1")
    val glow2 by animateColorAsState(ui.glowColor2, tween(1200), label = "g2")

    // Gentle liquid breathing pulse while playing (ultra-lightweight GPU animation)
    val inf = rememberInfiniteTransition(label = "beat")
    val pulse by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "beatPulse"
    )
    val beatAmt = if (ui.isPlaying && settings.glowEnabled) pulse else 0f

    val liked = lib.liked.any { it.id == track.id }
    val downloaded = lib.downloads.any { it.id == track.id }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
    ) {
        // Ultra-smooth, subtle full-screen color wash emitted directly from the album art (zero sharp edges)
        if (settings.glowEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AsyncImage(
                    model = track.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val sc = 1.28f + beatAmt * 0.05f
                            scaleX = sc
                            scaleY = sc
                            alpha = if (colors.isDark) 0.30f + beatAmt * 0.08f else 0.16f + beatAmt * 0.05f
                        }
                        .blur(120.dp, BlurredEdgeTreatment.Unbounded)
                )
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val a1 = if (colors.isDark) 0.22f + beatAmt * 0.07f else 0.12f + beatAmt * 0.04f
                    val a2 = if (colors.isDark) 0.16f + beatAmt * 0.05f else 0.08f + beatAmt * 0.03f
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(glow1.copy(alpha = a1), Color.Transparent),
                            center = Offset(size.width * 0.35f, size.height * 0.32f),
                            radius = size.maxDimension * 0.85f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(glow2.copy(alpha = a2), Color.Transparent),
                            center = Offset(size.width * 0.72f, size.height * 0.65f),
                            radius = size.maxDimension * 0.80f
                        )
                    )
                }
            }
            // Soft vignette scrim so the glow melts seamlessly into the dark/light edges
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to colors.bg.copy(alpha = 0.55f),
                            0.35f to Color.Transparent,
                            0.72f to colors.bg.copy(alpha = 0.35f),
                            1.0f to colors.bg.copy(alpha = 0.82f)
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            // Top bar: close chevron, title, Glow & Lyrics quick switches
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = colors.text, modifier = Modifier.size(28.dp))
                }
                Text(
                    text = when (activeTab) {
                        1 -> "LYRICS"
                        2 -> "UP NEXT"
                        else -> "NOW PLAYING"
                    },
                    color = colors.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.4.sp,
                    modifier = Modifier.weight(1f)
                )
                GlassTinyChip(
                    label = if (settings.glowEnabled) "Glow On" else "Glow Off",
                    active = settings.glowEnabled,
                    onClick = { player.store.updateSettings { it.copy(glowEnabled = !it.glowEnabled) } }
                )
                Spacer(Modifier.width(6.dp))
                GlassTinyChip(
                    label = if (settings.lyricsEnabled) "Lyrics On" else "Lyrics Off",
                    active = settings.lyricsEnabled,
                    onClick = {
                        val next = !settings.lyricsEnabled
                        player.store.updateSettings { it.copy(lyricsEnabled = next) }
                        if (next) player.fetchLyricsFor(track)
                        else if (activeTab == 1) activeTab = 0
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            // Main content area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    0 -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            // Crisp album cover floating over the full-screen ambient artwork glow
                            AsyncImage(
                                model = track.thumbnail,
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth(0.84f)
                                    .aspectRatio(1f)
                                    .shadow(
                                        elevation = 20.dp,
                                        shape = RoundedCornerShape(20.dp),
                                        ambientColor = Color.Black,
                                        spotColor = Color.Black
                                    )
                                    .clip(RoundedCornerShape(20.dp))
                            )

                            Spacer(Modifier.height(22.dp))

                            Text(
                                text = track.title,
                                color = colors.text,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            val sub = listOfNotNull(
                                track.channel.ifBlank { null },
                                if (ui.offlinePlaying) "Offline" else null,
                                ui.qualityLabel.ifBlank { null }
                            ).joinToString(" · ")
                            Text(
                                text = if (ui.isLoading) "Loading audio…" else sub,
                                color = colors.muted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(Modifier.height(18.dp))

                            // Liquid Glass action pills: Like, Download, Save
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                GlassPillButton(
                                    icon = if (liked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                                    label = if (liked) "Liked" else "Like",
                                    highlighted = liked,
                                    onClick = { player.store.toggleLike(track) }
                                )
                                GlassPillButton(
                                    icon = if (downloaded) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                                    label = if (downloaded) "Offline" else "Download",
                                    highlighted = downloaded,
                                    onClick = { player.downloadTrack(track) }
                                )
                                GlassPillButton(
                                    icon = Icons.Rounded.PlaylistAdd,
                                    label = "Save",
                                    highlighted = false,
                                    onClick = onOpenSavePlaylist
                                )
                            }
                        }
                    }

                    1 -> {
                        // Synced Lyrics view with compact Liquid Glass track header
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(16.dp))
                                    .padding(10.dp)
                            ) {
                                AsyncImage(
                                    model = track.thumbnail,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            LyricsView(
                                lines = ui.lyricsLines,
                                positionMs = ui.positionMs,
                                loading = ui.lyricsLoading,
                                enabled = settings.lyricsEnabled,
                                onSeek = { player.seekTo(it) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    2 -> {
                        // Up Next Queue
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(vertical = 6.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(ui.queue) { idx, qTrack ->
                                val isCur = idx == ui.queueIndex
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isCur) colors.glassTop else Color.Transparent)
                                        .clickable { player.playQueueIndex(idx) }
                                        .padding(8.dp)
                                ) {
                                    AsyncImage(
                                        model = qTrack.thumbnail,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            qTrack.title,
                                            color = if (isCur) colors.accent else colors.text,
                                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(qTrack.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (qTrack.durationStr.isNotBlank()) {
                                        Text(qTrack.durationStr, color = colors.muted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Scrubber + Playback controls
            val dur = ui.durationMs.coerceAtLeast(1L)
            val progress = (ui.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            Slider(
                value = progress,
                onValueChange = { player.seekTo((it * dur).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = colors.accent,
                    activeTrackColor = colors.accent,
                    inactiveTrackColor = colors.glassRim
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(InnerTubeClient.formatDuration(ui.positionMs / 1000L).ifEmpty { "0:00" }, color = colors.muted, fontSize = 11.sp)
                Text(InnerTubeClient.formatDuration(ui.durationMs / 1000L).ifEmpty { "0:00" }, color = colors.muted, fontSize = 11.sp)
            }

            Spacer(Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = { player.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = if (ui.shuffle) colors.accent else colors.muted)
                }
                IconButton(onClick = { player.playPrev() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = colors.text, modifier = Modifier.size(34.dp))
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .liquidGlass(CircleShape, alphaBoost = 1.15f)
                        .clickable { player.togglePlayPause() }
                ) {
                    if (ui.isLoading) {
                        CircularProgressIndicator(color = colors.text, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                    } else {
                        Icon(
                            imageVector = if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = colors.text,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
                IconButton(onClick = { player.playNext() }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = colors.text, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { player.cycleRepeat() }) {
                    val icon = if (ui.repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat
                    Icon(icon, contentDescription = "Repeat", tint = if (ui.repeatMode > 0) colors.accent else colors.muted)
                }
            }

            Spacer(Modifier.height(12.dp))

            // Bottom Liquid Glass Pill Switcher: Player | Up next | Lyrics
            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .liquidGlass(RoundedCornerShape(999.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(0 to "Player", 2 to "Up next", 1 to "Lyrics").forEach { (idx, label) ->
                        val sel = activeTab == idx
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (sel) colors.glassTop else Color.Transparent)
                                .clickable { activeTab = idx }
                                .padding(horizontal = 16.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (sel) colors.text else colors.muted,
                                fontSize = 13.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassPillButton(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .liquidGlass(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = label, tint = if (highlighted) colors.accent else colors.text, modifier = Modifier.size(17.dp))
        Text(label, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun GlassTinyChip(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = LocalOpusColors.current
    Box(
        modifier = Modifier
            .liquidGlass(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = if (active) colors.text else colors.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
