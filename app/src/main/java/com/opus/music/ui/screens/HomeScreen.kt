package com.opus.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.opus.music.data.HomeMoodChip
import com.opus.music.data.InnerTubeClient
import com.opus.music.model.BrowseItem
import com.opus.music.model.HomeShelf
import com.opus.music.model.HomeShelfItem
import com.opus.music.model.Playlist
import com.opus.music.model.Track
import com.opus.music.ui.components.PinkHeart
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass

/**
 * SimpMusic-inspired Home Screen with real YouTube Music Home shelves & Opus Liquid Glass:
 *  - Horizontal YTM mood chips (All / Relax / Workout / Focus / Commute / ...),
 *  - 2-column compact "Jump Back In" quick-resume tiles,
 *  - SimpMusic-style 4-row horizontal-paging "Quick picks" grid with "Play all" & Refresh,
 *  - Real YouTube Music Home shelves (Listen again, Forgotten favorites, Trending, New releases, Albums)
 *    rendered as rich 148dp horizontal cover-art carousels with circular avatars for Artists,
 *  - Your Playlists horizontal carousel.
 */
@Composable
fun HomeFeedContent(
    moods: List<HomeMoodChip>,
    selectedMood: HomeMoodChip,
    onSelectMood: (HomeMoodChip) -> Unit,
    jumpBackIn: List<Track>,
    quickPicks: List<Track>,
    shelves: List<HomeShelf>,
    loading: Boolean,
    playlists: List<Playlist>,
    currentTrackId: String?,
    onPlayList: (List<Track>, Int) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onOpenCollection: (BrowseItem) -> Unit,
    onRefreshQuickPicks: () -> Unit,
    onPlayRadio: (Track) -> Unit,
    themeMode: Int = 0,
    bottomPadding: Dp
) {
    val colors = LocalOpusColors.current
    LazyColumn(
        contentPadding = PaddingValues(bottom = bottomPadding),
        modifier = Modifier.fillMaxSize()
    ) {
        // Real YouTube Music Mood Filter Pills
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(moods, key = { it.id }) { mood ->
                    val sel = mood.id == selectedMood.id
                    Box(
                        modifier = Modifier
                            .liquidGlass(RoundedCornerShape(999.dp))
                            .background(
                                if (sel) colors.accent.copy(alpha = 0.20f) else Color.Transparent,
                                RoundedCornerShape(999.dp)
                            )
                            .clickable { onSelectMood(mood) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = mood.label,
                            color = if (sel) colors.accent else colors.text,
                            fontSize = 12.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Spotify / SimpMusic 2-column "Jump Back In" quick-resume tiles
        if (selectedMood.id == "all" && jumpBackIn.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    jumpBackIn.chunked(2).forEach { pair ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            pair.forEach { t ->
                                val isCur = t.id == currentTrackId
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .liquidGlass(RoundedCornerShape(12.dp))
                                        .clickable { onPlayRadio(t) }
                                        .padding(end = 8.dp)
                                ) {
                                    AsyncImage(
                                        model = InnerTubeClient.upgradeThumbUrl(t.thumbnail, t.id),
                                        contentDescription = t.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = t.title,
                                        color = if (isCur) colors.accent else colors.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        lineHeight = 14.sp,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (loading) {
            item {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    if (themeMode == 2) {
                        PinkHeart(size = 46.dp, pulse = true)
                    } else {
                        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp)
                    }
                }
            }
        } else {
            // SimpMusic-style 4-row horizontal paging "Quick picks" section
            if (quickPicks.isNotEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "START RADIO FROM A SONG",
                                    color = colors.muted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    text = if (selectedMood.id == "all") "Quick picks" else "${selectedMood.label} picks",
                                    color = colors.text,
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .liquidGlass(RoundedCornerShape(999.dp))
                                    .clickable { onPlayList(quickPicks, 0) }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Text("Play all", color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.width(4.dp))
                            IconButton(onClick = onRefreshQuickPicks, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = colors.muted, modifier = Modifier.size(18.dp))
                            }
                        }

                        // 4-row horizontal columns (SimpMusic / YTM Quick Picks layout)
                        val columns = quickPicks.chunked(4)
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(columns) { col ->
                                Column(
                                    modifier = Modifier.width(292.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    col.forEach { t ->
                                        QuickPickCompactRow(
                                            track = t,
                                            isCurrent = t.id == currentTrackId,
                                            onClick = { onPlayRadio(t) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Real YouTube Music Home Shelves (Listen again, Forgotten favorites, Trending, New releases, Albums...)
            items(shelves, key = { it.id }) { shelf ->
                YtmHomeShelfSection(
                    shelf = shelf,
                    currentTrackId = currentTrackId,
                    onPlayRadio = onPlayRadio,
                    onPlayList = onPlayList,
                    onOpenCollection = onOpenCollection
                )
            }

            // Your Local & Imported Playlists
            if (playlists.isNotEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 18.dp)) {
                        Text(
                            "Your playlists",
                            color = colors.text,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(playlists, key = { it.id }) { pl ->
                                Column(
                                    modifier = Modifier
                                        .width(142.dp)
                                        .clickable { onOpenPlaylist(pl) }
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(142.dp)
                                            .liquidGlass(RoundedCornerShape(16.dp))
                                    ) {
                                        val art = pl.tracks.firstOrNull()?.thumbnail
                                        if (art != null) {
                                            AsyncImage(
                                                model = InnerTubeClient.upgradeThumbUrl(art),
                                                contentDescription = pl.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
                                            )
                                        } else {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.QueueMusic,
                                                contentDescription = null,
                                                tint = colors.muted,
                                                modifier = Modifier.size(38.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(7.dp))
                                    Text(
                                        pl.name,
                                        color = colors.text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text("${pl.tracks.size} tracks", color = colors.muted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPickCompactRow(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        AsyncImage(
            model = InnerTubeClient.upgradeThumbUrl(track.thumbnail, track.id),
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isCurrent) colors.accent else colors.text,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = track.channel,
                color = colors.muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            Icons.Rounded.PlayArrow,
            contentDescription = "Play",
            tint = if (isCurrent) colors.accent else colors.muted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun YtmHomeShelfSection(
    shelf: HomeShelf,
    currentTrackId: String?,
    onPlayRadio: (Track) -> Unit,
    onPlayList: (List<Track>, Int) -> Unit,
    onOpenCollection: (BrowseItem) -> Unit
) {
    val colors = LocalOpusColors.current
    val playableTracks = shelf.items.mapNotNull { it.track }

    Column(modifier = Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Column(Modifier.weight(1f)) {
                if (shelf.strapline.isNotBlank()) {
                    Text(
                        text = shelf.strapline.uppercase(),
                        color = colors.muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.7.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = shelf.title,
                    color = colors.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (playableTracks.size >= 2) {
                Box(
                    modifier = Modifier
                        .liquidGlass(RoundedCornerShape(999.dp))
                        .clickable { onPlayList(playableTracks, 0) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text("Play all", color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (shelf.style == "quick_picks" && playableTracks.size >= 4) {
            val cols = playableTracks.chunked(4)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(cols) { col ->
                    Column(
                        modifier = Modifier.width(292.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        col.forEach { t ->
                            QuickPickCompactRow(
                                track = t,
                                isCurrent = t.id == currentTrackId,
                                onClick = { onPlayRadio(t) }
                            )
                        }
                    }
                }
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(shelf.items, key = { it.id }) { item ->
                    ShelfCoverCard(
                        item = item,
                        isCurrent = item.track?.id == currentTrackId,
                        onClick = {
                            when {
                                item.track != null -> onPlayRadio(item.track)
                                item.collection != null -> onOpenCollection(item.collection)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfCoverCard(
    item: HomeShelfItem,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    val isArtist = item.collection?.kind == "artist"
    val artShape = if (isArtist) CircleShape else RoundedCornerShape(16.dp)

    Column(
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
        modifier = Modifier
            .width(146.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(146.dp)
                .clip(artShape)
                .liquidGlass(artShape)
        ) {
            AsyncImage(
                model = InnerTubeClient.upgradeThumbUrl(item.thumbnail, item.track?.id ?: ""),
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(artShape)
            )
            // Subtle bottom scrim + floating play badge on playable song cards
            if (item.track != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))
                            )
                        )
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (isCurrent) colors.accent else Color.Black.copy(alpha = 0.62f))
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = item.title,
            color = if (isCurrent) colors.accent else colors.text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (item.subtitle.isNotBlank()) {
            Text(
                text = item.subtitle,
                color = colors.muted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
