package com.opus.music.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

import android.content.Context
import androidx.activity.compose.BackHandler
import android.media.AudioManager
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.opus.music.data.InnerTubeClient
import com.opus.music.model.LibraryData
import com.opus.music.model.Track
import com.opus.music.player.PlayerController
import com.opus.music.player.PlayerUiState
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.opus.music.ui.components.simpmusicLiquidGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun NowPlayingSheet(
    ui: PlayerUiState,
    lib: LibraryData,
    player: PlayerController,
    onClose: () -> Unit,
    onOpenSavePlaylist: () -> Unit,
    onOpenListenTogether: () -> Unit = {},
    listenTogetherConnected: Boolean = false,
    onCyclePlayerStyle: () -> Unit = {},
    onShareTrack: (Track) -> Unit = {}
) {
    val track = ui.currentTrack ?: return
    val colors = LocalOpusColors.current
    val settings = lib.settings
    var activeTab by remember { mutableIntStateOf(0) } // 0=Player, 1=Lyrics, 2=Up Next
    var shareLyricsLines by remember { mutableStateOf<List<String>?>(null) }
    var fullScreenLyrics by remember { mutableStateOf(false) }
    BackHandler(enabled = fullScreenLyrics || activeTab != 0) {
        if (fullScreenLyrics) fullScreenLyrics = false
        else activeTab = 0
    }
    val npHaptic = LocalHapticFeedback.current
    val npSwipeThresholdPx = with(LocalDensity.current) { 76.dp.toPx() }

    val liked = lib.liked.any { it.id == track.id }
    val downloaded = lib.downloads.any { it.id == track.id }

    val glow1 by animateColorAsState(ui.glowColor1, tween(900), label = "glow1")
    val glow2 by animateColorAsState(ui.glowColor2, tween(900), label = "glow2")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(activeTab, fullScreenLyrics) {
                if (fullScreenLyrics || activeTab == 0) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                    var totalDx = 0f
                    var totalDy = 0f
                    var triggered = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        if (change.isConsumed) {
                            totalDx = 0f
                            totalDy = 0f
                            continue
                        }
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y
                        if (!triggered && totalDx > npSwipeThresholdPx && totalDx > kotlin.math.abs(totalDy) * 1.3f) {
                            triggered = true
                            change.consume()
                            activeTab = 0
                            npHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            break
                        }
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        if (activeTab == 0 && settings.playerStyle == 1) {
            Material3ExpressivePlayer(
                track = track,
                ui = ui,
                liked = liked,
                downloaded = downloaded,
                glow1 = glow1,
                player = player,
                onClose = onClose,
                onOpenSavePlaylist = onOpenSavePlaylist,
                onOpenListenTogether = onOpenListenTogether,
                listenTogetherConnected = listenTogetherConnected,
                onCyclePlayerStyle = onCyclePlayerStyle,
                onShareTrack = onShareTrack,
                onOpenTab = { activeTab = it }
            )
        } else if (activeTab == 0 && settings.playerStyle == 2) {
            BlurLiquidGlassPlayer(
                track = track,
                ui = ui,
                liked = liked,
                downloaded = downloaded,
                glow1 = glow1,
                glow2 = glow2,
                player = player,
                onClose = onClose,
                onOpenSavePlaylist = onOpenSavePlaylist,
                onOpenListenTogether = onOpenListenTogether,
                listenTogetherConnected = listenTogetherConnected,
                onCyclePlayerStyle = onCyclePlayerStyle,
                onShareTrack = onShareTrack,
                onOpenTab = { activeTab = it }
            )
        } else {
            // Classic Liquid Glass (Style 0) OR Lyrics/Queue overlay for all styles
            ClassicNowPlayingView(
                track = track,
                ui = ui,
                lib = lib,
                liked = liked,
                downloaded = downloaded,
                glow1 = glow1,
                glow2 = glow2,
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
                player = player,
                onClose = onClose,
                onOpenSavePlaylist = onOpenSavePlaylist,
                onOpenListenTogether = onOpenListenTogether,
                listenTogetherConnected = listenTogetherConnected,
                onCyclePlayerStyle = onCyclePlayerStyle,
                onShareTrack = onShareTrack,
                onShareLyrics = { lines -> shareLyricsLines = lines },
                onEnterFullScreenLyrics = { fullScreenLyrics = true }
            )
        }

        // Full-Screen Lyrics Mode Overlay
        if (fullScreenLyrics) {
            FullScreenLyricsOverlay(
                track = track,
                ui = ui,
                lyricsEnabled = settings.lyricsEnabled,
                glow1 = glow1,
                glow2 = glow2,
                player = player,
                onExit = { fullScreenLyrics = false },
                onShareLyrics = { lines -> shareLyricsLines = lines }
            )
        }

        // Share Lyrics Bottom Sheet Overlay
        shareLyricsLines?.let { lines ->
            ShareLyricsSheet(
                track = track,
                selectedLines = lines,
                onDismiss = { shareLyricsLines = null },
                onToast = { player.showToast(it) }
            )
        }
    }
}

/**
 * Style 1: SimpMusic Material 3 Expressive Player
 * Deep artwork-tinted dark backdrop, rounded cover art, animated wavy/squiggly seekbar,
 * huge pastel pill Play/Pause button, circular Prev/Next, and bottom expressive pill toolbar.
 */
@Composable
private fun Material3ExpressivePlayer(
    track: Track,
    ui: PlayerUiState,
    liked: Boolean,
    downloaded: Boolean,
    glow1: Color,
    player: PlayerController,
    onClose: () -> Unit,
    onOpenSavePlaylist: () -> Unit,
    onOpenListenTogether: () -> Unit,
    listenTogetherConnected: Boolean,
    onCyclePlayerStyle: () -> Unit,
    onShareTrack: (Track) -> Unit,
    onOpenTab: (Int) -> Unit
) {
    val bgTop = lerp(Color(0xFF1A1014), glow1, 0.16f)
    val bgBottom = lerp(Color(0xFF110B0E), glow1, 0.08f)
    val pillAccent = lerp(Color(0xFFFFB2C1), glow1, 0.35f)
    val pillOnAccent = Color(0xFF3E0817)
    val surfaceBtn = lerp(Color(0xFF2B1D22), glow1, 0.14f)
    val navBtn = lerp(Color(0xFF47252B), glow1, 0.22f)
    val mutedText = Color.White.copy(alpha = 0.65f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 10.dp)
        ) {
            // Top bar (swipe down to go back)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().swipeDownToDismiss(onClose)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(surfaceBtn)
                        .clickable(onClick = onClose)
                ) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                ) {
                    Text("NOW PLAYING", color = mutedText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp)
                    Text(
                        text = ui.qualityLabel.ifBlank { track.channel },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (listenTogetherConnected) pillAccent.copy(alpha = 0.28f) else surfaceBtn)
                        .clickable(onClick = onOpenListenTogether)
                ) {
                    Icon(
                        Icons.Rounded.Groups,
                        contentDescription = "Listen Together",
                        tint = if (listenTogetherConnected) pillAccent else Color.White,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            Spacer(Modifier.weight(0.7f))

            // Large Rounded Square Album Art (swipe up/down = track, left/right = seek)
            ArtworkSwipeContainer(
                trackId = track.id,
                positionMs = ui.positionMs,
                durationMs = ui.durationMs,
                isPlaying = ui.isPlaying,
                onNext = { player.playNext() },
                onPrev = { player.playPrev() },
                onSeek = { player.seekTo(it) },
                onDoubleTap = { player.togglePlayPause() },
                modifier = Modifier.fillMaxWidth()
            ) {
                AsyncImage(
                    model = InnerTubeClient.upgradeThumbUrl(track.thumbnail),
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .shadow(24.dp, RoundedCornerShape(28.dp))
                        .clip(RoundedCornerShape(28.dp))
                        .background(surfaceBtn)
                )
            }

            Spacer(Modifier.weight(0.7f))

            // Title aligned with circular (♡) and (···) buttons, Artist cleanly below
            Column(modifier = Modifier.fillMaxWidth()) {
                var moreMenuOpen by remember { mutableStateOf(false) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = track.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(
                                iterations = Int.MAX_VALUE,
                                repeatDelayMillis = 1800,
                                initialDelayMillis = 1200
                            )
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(surfaceBtn)
                            .clickable { player.store.toggleLike(track) }
                    ) {
                        Icon(
                            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (liked) pillAccent else Color.White.copy(alpha = 0.70f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(surfaceBtn)
                                .clickable { moreMenuOpen = true }
                        ) {
                            Icon(Icons.Rounded.MoreHoriz, contentDescription = "More options", tint = Color.White.copy(alpha = 0.70f), modifier = Modifier.size(19.dp))
                        }
                        DropdownMenu(
                        expanded = moreMenuOpen,
                        onDismissRequest = { moreMenuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add to playlist") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
                            onClick = { moreMenuOpen = false; onOpenSavePlaylist() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (downloaded) "Downloaded" else "Download offline") },
                            leadingIcon = { Icon(if (downloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download, contentDescription = null) },
                            onClick = { moreMenuOpen = false; player.downloadTrack(track) }
                        )
                        DropdownMenuItem(
                            text = { Text("Share link") },
                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                            onClick = { moreMenuOpen = false; onShareTrack(track) }
                        )
                        DropdownMenuItem(
                            text = { Text("Switch player UI") },
                            leadingIcon = { Icon(Icons.Rounded.Style, contentDescription = null) },
                            onClick = { moreMenuOpen = false; onCyclePlayerStyle() }
                        )
                        DropdownMenuItem(
                            text = { Text("Start radio") },
                            leadingIcon = { Icon(Icons.Rounded.Radio, contentDescription = null) },
                            onClick = { moreMenuOpen = false; player.playRadio(track) }
                        )
                    }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track.channel,
                    color = mutedText,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(18.dp))

            // Animated Wavy Seekbar
            val dur = ui.durationMs.coerceAtLeast(1L)
            val progress = (ui.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            WavySeekBar(
                progress = progress,
                isPlaying = ui.isPlaying,
                activeColor = pillAccent,
                inactiveColor = Color.White.copy(alpha = 0.22f),
                onSeek = { player.seekTo((it * dur).toLong()) },
                modifier = Modifier.fillMaxWidth().height(38.dp)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(InnerTubeClient.formatDuration(ui.positionMs / 1000L).ifEmpty { "0:00" }, color = mutedText, fontSize = 12.sp)
                Text(InnerTubeClient.formatDuration(ui.durationMs / 1000L).ifEmpty { "0:00" }, color = mutedText, fontSize = 12.sp)
            }

            Spacer(Modifier.height(20.dp))

            // Expressive Transport Controls: Circular Prev + Huge Pill Play/Pause + Circular Next
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(navBtn)
                        .clickable { player.playPrev() }
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = pillAccent, modifier = Modifier.size(30.dp))
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(66.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(pillAccent)
                        .clickable { player.togglePlayPause() }
                ) {
                    if (ui.isLoading) {
                        CircularProgressIndicator(color = pillOnAccent, strokeWidth = 2.8.dp, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = pillOnAccent,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(navBtn)
                        .clickable { player.playNext() }
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = pillAccent, modifier = Modifier.size(30.dp))
                }
            }

            Spacer(Modifier.height(20.dp))

            // Bottom Expressive Pill Toolbar
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                ExpressiveToolbarButton(
                    icon = if (downloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                    active = downloaded,
                    bg = surfaceBtn,
                    activeTint = pillAccent,
                    onClick = { player.downloadTrack(track) },
                    modifier = Modifier.weight(1f)
                )
                ExpressiveToolbarButton(
                    icon = Icons.Rounded.Shuffle,
                    active = ui.shuffle,
                    bg = surfaceBtn,
                    activeTint = pillAccent,
                    onClick = { player.toggleShuffle() },
                    modifier = Modifier.weight(1f)
                )
                ExpressiveToolbarButton(
                    icon = if (ui.repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    active = ui.repeatMode > 0,
                    bg = surfaceBtn,
                    activeTint = pillAccent,
                    onClick = { player.cycleRepeat() },
                    modifier = Modifier.weight(1f)
                )
                ExpressiveToolbarButton(
                    icon = Icons.Rounded.Lyrics,
                    active = false,
                    bg = surfaceBtn,
                    activeTint = pillAccent,
                    onClick = { onOpenTab(1) },
                    modifier = Modifier.weight(1f)
                )
                ExpressiveToolbarButton(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    active = false,
                    bg = surfaceBtn,
                    activeTint = pillAccent,
                    onClick = { onOpenTab(2) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ExpressiveToolbarButton(
    icon: ImageVector,
    active: Boolean,
    bg: Color,
    activeTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) activeTint.copy(alpha = 0.22f) else bg)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) activeTint else Color.White.copy(alpha = 0.62f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun WavySeekBar(
    progress: Float,
    isPlaying: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "wavySeek")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "wavePhase"
    )
    val effectivePhase = if (isPlaying) phase else 0f

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(frac)
                }
            }
    ) {
        val midY = size.height / 2f
        val thumbX = (size.width * progress).coerceIn(8.dp.toPx(), (size.width - 8.dp.toPx()).coerceAtLeast(8.dp.toPx()))

        // Inactive straight line
        drawLine(
            color = inactiveColor,
            start = Offset(thumbX, midY),
            end = Offset(size.width, midY),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Active wavy sine path
        val amp = if (isPlaying) 4.dp.toPx() else 1.5.dp.toPx()
        val wavelength = 24.dp.toPx()
        val path = Path()
        val step = 3f
        var x = 0f
        var first = true
        while (x <= thumbX) {
            val y = midY + sin((x / wavelength) * 2f * PI.toFloat() - effectivePhase) * amp
            if (first) {
                path.moveTo(x, y)
                first = false
            } else {
                path.lineTo(x, y)
            }
            x += step
        }
        drawPath(
            path = path,
            color = activeColor,
            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Circular thumb
        drawCircle(
            color = activeColor,
            radius = 7.5.dp.toPx(),
            center = Offset(thumbX, midY)
        )
    }
}

/**
 * Style 2: SimpMusic Blur Style - Apple Liquid Glass Player
 * Full-bleed edge-to-edge top artwork fading smoothly into deep tinted blur lower half,
 * inline live synced lyric line, thick progress bar + quality badge + remaining time,
 * minimal transport controls, real AudioManager volume slider, and bottom frosted glass dock.
 */
@Composable
private fun BlurLiquidGlassPlayer(
    track: Track,
    ui: PlayerUiState,
    liked: Boolean,
    downloaded: Boolean,
    glow1: Color,
    glow2: Color,
    player: PlayerController,
    onClose: () -> Unit,
    onOpenSavePlaylist: () -> Unit,
    onOpenListenTogether: () -> Unit,
    listenTogetherConnected: Boolean,
    onCyclePlayerStyle: () -> Unit,
    onShareTrack: (Track) -> Unit,
    onOpenTab: (Int) -> Unit
) {
    val context = LocalContext.current
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val maxVol = remember(audioManager) { (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1) }
    var volumeFrac by remember {
        val cur = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: (maxVol / 2)
        mutableFloatStateOf((cur.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f))
    }

    val activeLyric = remember(ui.lyricsLines, ui.positionMs) {
        if (ui.lyricsLines.isEmpty()) ""
        else {
            var line = ""
            for (item in ui.lyricsLines) {
                if (item.timeMs <= ui.positionMs + 150L) {
                    if (item.text.any { it.isLetterOrDigit() }) line = item.text
                } else break
            }
            line
        }
    }

    val deepBase = lerp(Color(0xFF0A141E), glow1, 0.28f)
    val deepBottom = lerp(Color(0xFF070F18), glow2, 0.22f)
    val artUrl = remember(track.thumbnail) { InnerTubeClient.upgradeThumbUrl(track.thumbnail) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(deepBase, deepBottom)))
    ) {
        // Layer 1: Full-screen luminous blurred artwork backdrop (visible behind lower controls!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AsyncImage(
                model = artUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.25f
                        scaleY = 1.25f
                        alpha = 0.92f
                    }
                    .blur(62.dp, BlurredEdgeTreatment.Unbounded)
            )
        }

        // Soft atmospheric scrim over the blurred backdrop so white controls pop while keeping the blur luminous
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.14f),
                        0.48f to deepBase.copy(alpha = 0.28f),
                        0.72f to deepBase.copy(alpha = 0.56f),
                        1.0f to deepBottom.copy(alpha = 0.72f)
                    )
                )
        )

        var blurSwipeDir by remember { mutableIntStateOf(1) } // 1=up/next, -1=down/prev
        var blurDragY by remember { mutableFloatStateOf(0f) }
        val smoothBlurDragY by animateFloatAsState(
            targetValue = blurDragY,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
            label = "blur_art_drag_y"
        )

        // Layer 2: Seamless alpha-masked sharp full-bleed album art with buttery-smooth directional slide
        AnimatedContent(
            targetState = artUrl,
            transitionSpec = {
                val dir = if (blurSwipeDir >= 0) 1 else -1
                (slideInVertically(tween(380, easing = FastOutSlowInEasing)) { (it * 0.72f * dir).toInt() } +
                    fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                    scaleIn(tween(380, easing = FastOutSlowInEasing), initialScale = 0.94f))
                    .togetherWith(
                        slideOutVertically(tween(320, easing = FastOutSlowInEasing)) { (-it * 0.65f * dir).toInt() } +
                            fadeOut(tween(240)) +
                            scaleOut(tween(320, easing = FastOutSlowInEasing), targetScale = 0.94f)
                    )
            },
            label = "blur_glass_art_transition",
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.75f)
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    translationY = smoothBlurDragY
                    val p = (kotlin.math.abs(smoothBlurDragY) / 220f).coerceIn(0f, 1f)
                    val s = 1f - p * 0.04f
                    scaleX = s
                    scaleY = s
                    alpha = 1f - p * 0.18f
                }
        ) { targetUrl ->
            AsyncImage(
                model = targetUrl,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.68f),
                                0.09f to Color.Black,
                                0.56f to Color.Black,
                                0.78f to Color.Black.copy(alpha = 0.48f),
                                0.92f to Color.Black.copy(alpha = 0.12f),
                                1.0f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            )
        }

        // Subtle legibility gradient right behind the title/lyrics band
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.48f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.32f to Color.Black.copy(alpha = 0.32f),
                        1.0f to Color.Black.copy(alpha = 0.44f)
                    )
                )
        )

        // Artwork Swipe Zone (sits below top dismiss handle and above bottom controls)
        ArtworkSwipeContainer(
            trackId = track.id,
            positionMs = ui.positionMs,
            durationMs = ui.durationMs,
            isPlaying = ui.isPlaying,
            onNext = { blurSwipeDir = 1; player.playNext() },
            onPrev = { blurSwipeDir = -1; player.playPrev() },
            onSeek = { player.seekTo(it) },
            onDoubleTap = { player.togglePlayPause() },
            onVerticalDragProgress = { dy -> blurDragY = dy },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.56f)
                .statusBarsPadding()
                .padding(top = 64.dp)
        )

        // Top Dismiss Region (swipe down or tap anywhere in the top handle band to go back)
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .height(68.dp)
                .clickable(onClick = onClose)
                .swipeDownToDismiss(onClose)
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .width(42.dp)
                    .height(4.5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.58f))
            )
        }

        // Bottom Controls Column
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 16.dp)
        ) {
            // Title aligned with inline (☆), (↓), (···) buttons, Artist cleanly below
            Column(modifier = Modifier.fillMaxWidth()) {
                var blurMoreOpen by remember { mutableStateOf(false) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = track.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(
                                iterations = Int.MAX_VALUE,
                                repeatDelayMillis = 1800,
                                initialDelayMillis = 1200
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { player.store.toggleLike(track) }
                    ) {
                        Icon(
                            if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = "Favorite",
                            tint = if (liked) Color(0xFFFFD166) else Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { player.downloadTrack(track) }
                    ) {
                        Icon(
                            if (downloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            contentDescription = "Download",
                            tint = if (downloaded) Color(0xFF34D399) else Color.White.copy(alpha = 0.68f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Box {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { blurMoreOpen = true }
                        ) {
                            Icon(
                                Icons.Rounded.MoreHoriz,
                                contentDescription = "More options",
                                tint = Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                        expanded = blurMoreOpen,
                        onDismissRequest = { blurMoreOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add to playlist") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
                            onClick = { blurMoreOpen = false; onOpenSavePlaylist() }
                        )
                        DropdownMenuItem(
                            text = { Text("Share link") },
                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                            onClick = { blurMoreOpen = false; onShareTrack(track) }
                        )
                        DropdownMenuItem(
                            text = { Text("Switch player UI") },
                            leadingIcon = { Icon(Icons.Rounded.Style, contentDescription = null) },
                            onClick = { blurMoreOpen = false; onCyclePlayerStyle() }
                        )
                        DropdownMenuItem(
                            text = { Text("Start radio") },
                            leadingIcon = { Icon(Icons.Rounded.Radio, contentDescription = null) },
                            onClick = { blurMoreOpen = false; player.playRadio(track) }
                        )
                    }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track.channel,
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(10.dp))

            // Inline Live Synced Lyric Line (tap to open full Lyrics)
            Text(
                text = activeLyric.ifBlank { if (ui.lyricsLoading) "Loading synced lyrics…" else "Tap for lyrics" },
                color = if (activeLyric.isNotBlank()) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.45f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenTab(1) }
                    .padding(vertical = 4.dp)
            )

            Spacer(Modifier.height(6.dp))

            // Thick Apple-style Progress Bar
            val dur = ui.durationMs.coerceAtLeast(1L)
            val progress = (ui.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .pointerInput(dur) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            player.seekTo((frac * dur).toLong())
                        }
                    }
                    .pointerInput(dur) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            player.seekTo((frac * dur).toLong())
                        }
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.24f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.95f))
                    )
                }
            }

            // Elapsed | 🎧 Quality | -Remaining
            val remainingSec = ((ui.durationMs - ui.positionMs).coerceAtLeast(0L)) / 1000L
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = InnerTubeClient.formatDuration(ui.positionMs / 1000L).ifEmpty { "0:00" },
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 11.sp
                )
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Headphones, contentDescription = null, tint = Color.White.copy(alpha = 0.62f), modifier = Modifier.size(13.dp))
                    Text(
                        text = ui.qualityLabel.ifBlank { if (ui.offlinePlaying) "Offline Audio" else "Hi-Res Stream" },
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "-${InnerTubeClient.formatDuration(remainingSec).ifEmpty { "0:00" }}",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(20.dp))

            // Minimal Apple-style Transport Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = { blurSwipeDir = -1; player.playPrev() }, modifier = Modifier.size(54.dp)) {
                    Icon(Icons.Rounded.FastRewind, contentDescription = "Previous", tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(38.dp))
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .clickable { player.togglePlayPause() }
                ) {
                    if (ui.isLoading) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
                    } else {
                        Icon(
                            if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.White,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                }
                IconButton(onClick = { blurSwipeDir = 1; player.playNext() }, modifier = Modifier.size(54.dp)) {
                    Icon(Icons.Rounded.FastForward, contentDescription = "Next", tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(38.dp))
                }
            }

            Spacer(Modifier.height(16.dp))

            // Real System Volume Slider
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(18.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(22.dp)
                        .pointerInput(maxVol) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                volumeFrac = frac
                                val target = (frac * maxVol).toInt().coerceIn(0, maxVol)
                                try {
                                    audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                } catch (_: Exception) {}
                            }
                        }
                        .pointerInput(maxVol) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                volumeFrac = frac
                                val target = (frac * maxVol).toInt().coerceIn(0, maxVol)
                                try {
                                    audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                } catch (_: Exception) {}
                            }
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(volumeFrac)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.92f))
                        )
                    }
                }
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(18.dp))
            }

            Spacer(Modifier.height(20.dp))

            // Bottom Frosted Glass Pill Dock
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = { onOpenTab(1) }) {
                    Icon(Icons.Rounded.Lyrics, contentDescription = "Lyrics", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(21.dp))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.18f),
                                    Color.White.copy(alpha = 0.09f)
                                )
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(23.dp))
                        .padding(horizontal = 6.dp)
                ) {
                    IconButton(onClick = { player.toggleShuffle() }, modifier = Modifier.size(46.dp, 42.dp)) {
                        Icon(
                            Icons.Rounded.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (ui.shuffle) Color(0xFF72C6E0) else Color.White.copy(alpha = 0.62f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box(Modifier.width(1.dp).height(20.dp).background(Color.White.copy(alpha = 0.16f)))
                    IconButton(onClick = onOpenListenTogether, modifier = Modifier.size(50.dp, 42.dp)) {
                        Icon(
                            Icons.Rounded.Groups,
                            contentDescription = "Listen Together",
                            tint = if (listenTogetherConnected) Color(0xFF72C6E0) else Color.White.copy(alpha = 0.68f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Box(Modifier.width(1.dp).height(20.dp).background(Color.White.copy(alpha = 0.16f)))
                    IconButton(onClick = { player.cycleRepeat() }, modifier = Modifier.size(46.dp, 42.dp)) {
                        Icon(
                            if (ui.repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            contentDescription = "Repeat",
                            tint = if (ui.repeatMode > 0) Color(0xFF72C6E0) else Color.White.copy(alpha = 0.62f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(onClick = { onOpenTab(2) }) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(23.dp))
                }
            }
        }
    }
}

/**
 * Style 0: Classic Opus Liquid Glass Player (also hosts Lyrics & Up Next Queue tabs for all styles).
 */
@Composable
private fun ClassicNowPlayingView(
    track: Track,
    ui: PlayerUiState,
    lib: LibraryData,
    liked: Boolean,
    downloaded: Boolean,
    glow1: Color,
    glow2: Color,
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    player: PlayerController,
    onClose: () -> Unit,
    onOpenSavePlaylist: () -> Unit,
    onOpenListenTogether: () -> Unit,
    listenTogetherConnected: Boolean,
    onCyclePlayerStyle: () -> Unit,
    onShareTrack: (Track) -> Unit,
    onShareLyrics: (List<String>) -> Unit,
    onEnterFullScreenLyrics: () -> Unit = {}
) {
    val colors = LocalOpusColors.current
    val settings = lib.settings
    var showSleepTimerDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
    ) {
        if (settings.glowEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AsyncImage(
                    model = track.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.3f
                            scaleY = 1.3f
                            alpha = if (colors.isDark) 0.55f else 0.35f
                        }
                        .blur(90.dp, BlurredEdgeTreatment.Unbounded)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                glow1.copy(alpha = if (colors.isDark) 0.32f else 0.22f),
                                glow2.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                                colors.bg.copy(alpha = 0.92f)
                            )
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().swipeDownToDismiss(onClose)
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = colors.text, modifier = Modifier.size(30.dp))
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (ui.offlinePlaying) "PLAYING OFFLINE" else "NOW PLAYING",
                        color = colors.muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp
                    )
                    val subLabel = listOfNotNull(
                        ui.qualityLabel.takeIf { it.isNotBlank() },
                        ui.sleepTimerLabel.takeIf { it.isNotBlank() }?.let { "Sleep: $it" }
                    ).joinToString(" • ")
                    if (subLabel.isNotBlank()) {
                        Text(subLabel, color = if (ui.sleepTimerLabel.isNotBlank()) colors.accent else colors.text, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showSleepTimerDialog = true }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Bedtime,
                            contentDescription = "Sleep Timer",
                            tint = if (ui.sleepTimerLabel.isNotBlank()) colors.accent else colors.muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onCyclePlayerStyle, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Style,
                            contentDescription = "Switch player UI",
                            tint = colors.muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onOpenListenTogether, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Groups,
                            contentDescription = "Listen Together",
                            tint = if (listenTogetherConnected) colors.accent else colors.muted,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    GlassTinyChip(
                        label = "Radio",
                        active = false,
                        onClick = { player.playRadio(track) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    0 -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            ArtworkSwipeContainer(
                                trackId = track.id,
                                positionMs = ui.positionMs,
                                durationMs = ui.durationMs,
                                isPlaying = ui.isPlaying,
                                onNext = { player.playNext() },
                                onPrev = { player.playPrev() },
                                onSeek = { player.seekTo(it) },
                                onDoubleTap = { player.togglePlayPause() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .aspectRatio(1f)
                                    .shadow(28.dp, RoundedCornerShape(24.dp), ambientColor = glow1, spotColor = glow1)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(colors.surface)
                            ) {
                                AsyncImage(
                                    model = InnerTubeClient.upgradeThumbUrl(track.thumbnail),
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Text(
                                    text = track.title,
                                    color = colors.text,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(
                                        iterations = Int.MAX_VALUE,
                                        repeatDelayMillis = 1800,
                                        initialDelayMillis = 1200
                                    )
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = track.channel,
                                    color = colors.muted,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                GlassPillButton(
                                    icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    label = if (liked) "Liked" else "Like",
                                    highlighted = liked,
                                    onClick = { player.store.toggleLike(track) }
                                )
                                GlassPillButton(
                                    icon = if (downloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                    label = if (downloaded) "Saved" else "Offline",
                                    highlighted = downloaded,
                                    onClick = { player.downloadTrack(track) }
                                )
                                GlassPillButton(
                                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                    label = "Save",
                                    highlighted = false,
                                    onClick = onOpenSavePlaylist
                                )
                                GlassPillButton(
                                    icon = Icons.Rounded.Share,
                                    label = "Share",
                                    highlighted = false,
                                    onClick = { onShareTrack(track) }
                                )
                            }
                        }
                    }

                    1 -> {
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
                                    Text(
                                        track.title,
                                        color = colors.text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(
                                            iterations = Int.MAX_VALUE,
                                            repeatDelayMillis = 1800,
                                            initialDelayMillis = 1200
                                        )
                                    )
                                    Text(track.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = onEnterFullScreenLyrics, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.Rounded.Fullscreen,
                                        contentDescription = "Full-screen lyrics",
                                        tint = colors.accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            LyricsView(
                                lines = ui.lyricsLines,
                                positionMs = ui.positionMs,
                                loading = ui.lyricsLoading,
                                enabled = settings.lyricsEnabled,
                                onSeek = { player.seekTo(it) },
                                onShareLines = onShareLyrics,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    2 -> {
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
                                    if (idx > 0) {
                                        IconButton(onClick = { player.moveQueueItem(idx, idx - 1) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up", tint = colors.muted, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    if (idx < ui.queue.lastIndex) {
                                        IconButton(onClick = { player.moveQueueItem(idx, idx + 1) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down", tint = colors.muted, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    if (ui.queue.size > 1 && !isCur) {
                                        IconButton(onClick = { player.removeQueueItem(idx) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = colors.muted, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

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

            Spacer(Modifier.height(14.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = { player.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = if (ui.shuffle) colors.accent else colors.muted.copy(alpha = 0.72f), modifier = Modifier.size(20.dp))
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
                    Icon(icon, contentDescription = "Repeat", tint = if (ui.repeatMode > 0) colors.accent else colors.muted.copy(alpha = 0.72f), modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(12.dp))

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
                                .clickable { onSelectTab(idx) }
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

        if (showSleepTimerDialog) {
            val sleepOptions = listOf(
                0 to "Off",
                10 to "10 minutes",
                15 to "15 minutes",
                30 to "30 minutes",
                45 to "45 minutes",
                60 to "60 minutes",
                -1 to "End of current track"
            )
            AlertDialog(
                onDismissRequest = { showSleepTimerDialog = false },
                title = { Text("Sleep timer", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (ui.sleepTimerLabel.isNotBlank()) {
                            Text(
                                "Active: ${ui.sleepTimerLabel}",
                                color = colors.accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                        }
                        sleepOptions.forEach { (mins, label) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        player.setSleepTimerMinutes(mins)
                                        showSleepTimerDialog = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                            ) {
                                Text(label, color = colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSleepTimerDialog = false }) { Text("Close") }
                }
            )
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
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .liquidGlass(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = label, tint = if (highlighted) colors.accent else colors.text, modifier = Modifier.size(16.dp))
        Text(label, color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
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

private fun Modifier.swipeDownToDismiss(onDismiss: () -> Unit): Modifier =
    this.pointerInput(Unit) {
        var totalDown = 0f
        detectVerticalDragGestures(
            onDragStart = { totalDown = 0f },
            onDragEnd = {
                if (totalDown > 48f) onDismiss()
                totalDown = 0f
            },
            onDragCancel = { totalDown = 0f },
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                totalDown += dragAmount
            }
        )
    }

/**
 * Shared artwork swipe gesture container for all Now Playing UI styles (Classic, M3 Expressive, Blur Glass):
 * - Vertical swipe up/down -> Next / Previous track
 * - Horizontal swipe left/right -> Playback seek scrub with live floating preview pill
 */
@Composable
private fun ArtworkSwipeContainer(
    trackId: String,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean = true,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeek: (Long) -> Unit,
    onDoubleTap: (() -> Unit)? = null,
    onVerticalDragProgress: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    var gestureAxis by remember { mutableIntStateOf(0) } // 0=none, 1=vertical, 2=horizontal
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var lastSwipeDir by remember { mutableIntStateOf(1) } // 1=up/next, -1=down/prev
    var scrubStartMs by remember { mutableLongStateOf(0L) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    val latestPosMs by rememberUpdatedState(positionMs)
    val latestDurMs by rememberUpdatedState(durationMs)

    // Silky 1-to-1 damped finger tracking while dragging vertically; snaps back softly if cancelled
    val targetDragOffsetY = if (gestureAxis == 1) (dragY * 0.72f).coerceIn(-220f, 220f) else 0f
    LaunchedEffect(targetDragOffsetY) {
        onVerticalDragProgress?.invoke(targetDragOffsetY)
    }
    val animOffsetY by animateFloatAsState(
        targetValue = targetDragOffsetY,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "art_drag_y"
    )
    val dragProgress = (kotlin.math.abs(animOffsetY) / 220f).coerceIn(0f, 1f)

    var tapFeedbackToken by remember { mutableIntStateOf(0) }
    var tapFeedbackWasPlaying by remember { mutableStateOf(isPlaying) }
    var showTapBadge by remember { mutableStateOf(false) }
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestDoubleTap by rememberUpdatedState(onDoubleTap)

    LaunchedEffect(tapFeedbackToken) {
        if (tapFeedbackToken > 0) {
            showTapBadge = true
            delay(480L)
            showTapBadge = false
        }
    }
    val badgeAlpha by animateFloatAsState(
        targetValue = if (showTapBadge) 1f else 0f,
        animationSpec = tween(220),
        label = "double_tap_badge_alpha"
    )
    val badgeScale by animateFloatAsState(
        targetValue = if (showTapBadge) 1f else 0.78f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "double_tap_badge_scale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .pointerInput(trackId) {
                detectTapGestures(
                    onDoubleTap = {
                        latestDoubleTap?.let { cb ->
                            tapFeedbackWasPlaying = !latestIsPlaying
                            tapFeedbackToken++
                            cb()
                        }
                    }
                )
            }
            .pointerInput(trackId) {
            detectDragGestures(
                onDragStart = {
                    gestureAxis = 0
                    dragX = 0f
                    dragY = 0f
                    scrubStartMs = latestPosMs
                    scrubTargetMs = latestPosMs
                },
                onDragEnd = {
                    if (gestureAxis == 1) {
                        if (dragY < -80f) {
                            lastSwipeDir = 1
                            onNext()
                        } else if (dragY > 80f) {
                            lastSwipeDir = -1
                            onPrev()
                        }
                    } else if (gestureAxis == 2 && kotlin.math.abs(dragX) > 18f) {
                        onSeek(scrubTargetMs)
                    }
                    gestureAxis = 0
                    dragX = 0f
                    dragY = 0f
                    onVerticalDragProgress?.invoke(0f)
                },
                onDragCancel = {
                    gestureAxis = 0
                    dragX = 0f
                    dragY = 0f
                    onVerticalDragProgress?.invoke(0f)
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    dragX += dragAmount.x
                    dragY += dragAmount.y
                    if (gestureAxis == 0) {
                        val ax = kotlin.math.abs(dragX)
                        val ay = kotlin.math.abs(dragY)
                        if (ax > 16f || ay > 16f) {
                            gestureAxis = if (ay >= ax) 1 else 2
                        }
                    }
                    if (gestureAxis == 2) {
                        val dur = latestDurMs.coerceAtLeast(1L)
                        val spanMs = dur.coerceAtMost(90_000L)
                        val frac = dragX / size.width.coerceAtLeast(1).toFloat()
                        scrubTargetMs = (scrubStartMs + (frac * spanMs).toLong()).coerceIn(0L, dur)
                    }
                }
            )
        }
    ) {
        AnimatedContent(
            targetState = trackId,
            transitionSpec = {
                val dir = if (lastSwipeDir >= 0) 1 else -1
                (slideInVertically(tween(380, easing = FastOutSlowInEasing)) { (it * 0.85f * dir).toInt() } +
                    fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                    scaleIn(tween(380, easing = FastOutSlowInEasing), initialScale = 0.92f))
                    .togetherWith(
                        slideOutVertically(tween(320, easing = FastOutSlowInEasing)) { (-it * 0.85f * dir).toInt() } +
                            fadeOut(tween(220)) +
                            scaleOut(tween(320, easing = FastOutSlowInEasing), targetScale = 0.92f)
                    )
            },
            label = "art_track_transition",
            modifier = Modifier.graphicsLayer {
                translationY = animOffsetY
                val scale = 1f - dragProgress * 0.05f
                scaleX = scale
                scaleY = scale
                alpha = 1f - dragProgress * 0.20f
            }
        ) { _ ->
            Box(contentAlignment = Alignment.Center) {
                content()
            }
        }
        if (gestureAxis == 1 && kotlin.math.abs(dragY) > 28f) {
            val isNext = dragY < 0f
            val ready = kotlin.math.abs(dragY) >= 80f
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = if (ready) 0.76f else 0.52f))
                    .border(1.dp, Color.White.copy(alpha = if (ready) 0.36f else 0.18f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Icon(
                    if (isNext) Icons.Rounded.SkipNext else Icons.Rounded.SkipPrevious,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (isNext) "Next track" else "Previous track",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else if (gestureAxis == 2 && kotlin.math.abs(dragX) > 18f) {
            val deltaSec = (scrubTargetMs - scrubStartMs) / 1000L
            val sign = if (deltaSec >= 0L) "+" else ""
            val targetLabel = InnerTubeClient.formatDuration(scrubTargetMs / 1000L).ifEmpty { "0:00" }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.76f))
                    .border(1.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Icon(
                    if (deltaSec >= 0L) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "${sign}${deltaSec}s  ·  $targetLabel",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (badgeAlpha > 0.01f) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .graphicsLayer {
                        alpha = badgeAlpha
                        scaleX = badgeScale
                        scaleY = badgeScale
                    }
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            ) {
                Icon(
                    imageVector = if (tapFeedbackWasPlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }
        }
    }
}


@Composable
private fun FullScreenLyricsOverlay(
    track: Track,
    ui: PlayerUiState,
    lyricsEnabled: Boolean,
    glow1: Color,
    glow2: Color,
    player: PlayerController,
    onExit: () -> Unit,
    onShareLyrics: (List<String>) -> Unit
) {
    val colors = LocalOpusColors.current
    val baseBg = if (colors.isDark) Color(0xFF0A0A0F) else colors.bg
    val fsBackdrop = rememberLayerBackdrop()
    val fsHazeState = remember { HazeState() }
    val fsHazeStyle = remember(colors.isDark) {
        HazeStyle(
            backgroundColor = Color.Transparent,
            tint = HazeTint(if (colors.isDark) Color(0x280A0C14) else Color(0x45FFFFFF)),
            blurRadius = 22.dp,
            noiseFactor = 0.06f
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(baseBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        // Live backdrop + haze layer (refracted by the Liquid Glass lyric lens, header, and transport pill)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(fsBackdrop)
                .haze(state = fsHazeState)
        ) {
            if (track.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = InnerTubeClient.upgradeThumbUrl(track.thumbnail, track.id),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Modifier.blur(36.dp, BlurredEdgeTreatment.Rectangle)
                            } else Modifier
                        )
                        .graphicsLayer { alpha = if (colors.isDark) 0.48f else 0.24f }
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                lerp(baseBg, glow1, 0.34f).copy(alpha = 0.64f),
                                lerp(baseBg, glow2, 0.22f).copy(alpha = 0.56f),
                                lerp(baseBg, glow1, 0.26f).copy(alpha = 0.82f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // Compact Liquid Glass Header: artwork + marquee title + Exit Full Screen
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .simpmusicLiquidGlass(
                        backdrop = fsBackdrop,
                        hazeState = fsHazeState,
                        hazeStyle = fsHazeStyle,
                        shape = RoundedCornerShape(20.dp),
                        enabled = true,
                        tintAmount = 0.22f,
                        blurDp = 8f,
                        refractionHeightDp = 14f,
                        refractionAmountDp = 24f
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                AsyncImage(
                    model = InnerTubeClient.upgradeThumbUrl(track.thumbnail, track.id),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(9.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = colors.text,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(
                            iterations = Int.MAX_VALUE,
                            repeatDelayMillis = 1800,
                            initialDelayMillis = 1200
                        )
                    )
                    Text(
                        text = track.channel,
                        color = colors.muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onExit, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.FullscreenExit,
                        contentDescription = "Exit full-screen lyrics",
                        tint = colors.text,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Full-height synced lyrics canvas with Liquid Glass + Haze active line lens
            LyricsView(
                lines = ui.lyricsLines,
                positionMs = ui.positionMs,
                loading = ui.lyricsLoading,
                enabled = lyricsEnabled,
                onSeek = { player.seekTo(it) },
                onShareLines = onShareLyrics,
                fullScreen = true,
                glassBackdrop = fsBackdrop,
                glassHazeState = fsHazeState,
                glassHazeStyle = fsHazeStyle,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))

            // Minimal floating Liquid Glass transport pill at bottom
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .simpmusicLiquidGlass(
                        backdrop = fsBackdrop,
                        hazeState = fsHazeState,
                        hazeStyle = fsHazeStyle,
                        shape = RoundedCornerShape(999.dp),
                        enabled = true,
                        tintAmount = 0.22f,
                        blurDp = 8f,
                        refractionHeightDp = 14f,
                        refractionAmountDp = 24f
                    )
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    text = InnerTubeClient.formatDuration(ui.positionMs / 1000L).ifEmpty { "0:00" },
                    color = colors.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IconButton(onClick = { player.playPrev() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = colors.text, modifier = Modifier.size(24.dp))
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .clickable { player.togglePlayPause() }
                    ) {
                        Icon(
                            if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = if (colors.isDark) Color(0xFF0A0A0E) else Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(onClick = { player.playNext() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = colors.text, modifier = Modifier.size(24.dp))
                    }
                }
                Text(
                    text = InnerTubeClient.formatDuration(ui.durationMs / 1000L).ifEmpty { "0:00" },
                    color = colors.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
