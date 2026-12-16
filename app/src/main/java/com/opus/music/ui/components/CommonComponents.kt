package com.opus.music.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.io.File
import com.opus.music.R
import com.opus.music.data.InnerTubeClient
import com.opus.music.model.BrowseItem
import com.opus.music.model.Track
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass

/** Pixel-art heart used as the Baby Pink theme's logo / pulsing loader (drawn crisp without smoothing). */
@Composable
fun PinkHeart(size: Dp, pulse: Boolean = false, modifier: Modifier = Modifier) {
    val bitmap = ImageBitmap.imageResource(R.drawable.pink_heart)
    val scale = if (pulse) {
        val t = rememberInfiniteTransition(label = "heartPulse")
        val v by t.animateFloat(
            initialValue = 1f,
            targetValue = 1.07f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "heartScale"
        )
        v
    } else 1f
    Image(
        bitmap = bitmap,
        contentDescription = "Opus",
        filterQuality = FilterQuality.None,
        modifier = modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
    )
}

/**
 * SimpMusic-style single-row top bar:
 *  - Left: Logo / PinkHeart + Greeting / Page title
 *  - Right: Create (+) button, YT Linked pill, and Theme toggle
 */
@Composable
fun OpusTopBar(
    title: String,
    ytLinked: Boolean,
    themeMode: Int,
    onCreatePlaylist: () -> Unit,
    onToggleTheme: () -> Unit,
    onLinkYouTube: () -> Unit,
    onGoHome: () -> Unit = {},
    onOpenListenTogether: () -> Unit = {},
    listenTogetherConnected: Boolean = false,
    profileAvatarPath: String = ""
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .padding(horizontal = 2.dp, vertical = 4.dp)
    ) {
        Box(modifier = Modifier.size(36.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .align(Alignment.Center)
                    .liquidGlass(CircleShape)
                    .clickable(onClick = onGoHome)
            ) {
                val customAvatar = profileAvatarPath.takeIf { it.isNotBlank() && File(it).exists() }
                if (customAvatar != null) {
                    AsyncImage(
                        model = File(customAvatar),
                        contentDescription = "Profile",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                    )
                } else if (themeMode == 2) {
                    PinkHeart(size = 24.dp)
                } else {
                    Image(
                        painter = painterResource(R.drawable.opus_logo),
                        contentDescription = "Opus",
                        colorFilter = ColorFilter.tint(colors.text),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            if (ytLinked) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(Color(0xFF34D399))
                        .border(1.5.dp, colors.bg, CircleShape)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            color = colors.text,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .liquidGlass(CircleShape)
                .clickable(onClick = onOpenListenTogether)
        ) {
            Icon(
                Icons.Rounded.Groups,
                contentDescription = "Listen Together",
                tint = if (listenTogetherConnected) colors.accent else colors.text,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .liquidGlass(CircleShape)
                .clickable(onClick = onToggleTheme)
        ) {
            Icon(
                imageVector = when (themeMode) {
                    0 -> Icons.Rounded.DarkMode
                    1 -> Icons.Rounded.LightMode
                    2 -> Icons.Rounded.Favorite
                    else -> Icons.Rounded.Contrast
                },
                contentDescription = "Theme",
                tint = if (themeMode == 2 || themeMode == 3) colors.accent else colors.text,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    isDownloaded: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onDeleteOffline: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(
                if (onLongClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                else Modifier.clickable(onClick = onClick)
            )
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        AsyncImage(
            model = InnerTubeClient.upgradeThumbUrl(track.thumbnail, track.id),
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(50.dp).clip(RoundedCornerShape(10.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isCurrent) colors.accent else colors.text,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (isDownloaded || !track.localFile.isNullOrBlank()) {
                    Icon(
                        Icons.Rounded.DownloadDone,
                        contentDescription = "Available offline",
                        tint = Color(0xFF34D399),
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = track.channel,
                    color = colors.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (track.durationStr.isNotBlank()) {
            Text(track.durationStr, color = colors.muted, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
        }
        if (onPlayNext != null || onAddToQueue != null || onShare != null || onDeleteOffline != null) {
            var menuExpanded by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More options", tint = colors.muted, modifier = Modifier.size(19.dp))
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (onPlayNext != null) {
                        DropdownMenuItem(
                            text = { Text("Play next") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onPlayNext()
                            }
                        )
                    }
                    if (onAddToQueue != null) {
                        DropdownMenuItem(
                            text = { Text("Add to queue") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onAddToQueue()
                            }
                        )
                    }
                    if (onShare != null) {
                        DropdownMenuItem(
                            text = { Text("Share link") },
                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShare()
                            }
                        )
                    }
                    if (onDeleteOffline != null) {
                        DropdownMenuItem(
                            text = { Text("Delete download", color = Color(0xFFFF5C5C)) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Color(0xFFFF5C5C)) },
                            onClick = {
                                menuExpanded = false
                                onDeleteOffline()
                            }
                        )
                    }
                }
            }
        } else {
            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = colors.muted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun CollectionRow(
    item: BrowseItem,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    val artShape = if (item.kind == "artist") CircleShape else RoundedCornerShape(10.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        AsyncImage(
            model = InnerTubeClient.upgradeThumbUrl(item.thumbnail),
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp).clip(artShape)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = colors.text,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            val fallbackLabel = when (item.kind) {
                "artist" -> "Artist"
                "album" -> "Album"
                else -> "Playlist"
            }
            Text(
                text = item.subtitle.ifBlank { fallbackLabel },
                color = colors.muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = "Open", tint = colors.muted, modifier = Modifier.size(20.dp))
    }
}
