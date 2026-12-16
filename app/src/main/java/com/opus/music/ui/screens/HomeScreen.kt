package com.opus.music.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import com.opus.music.data.InnerTubeClient
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.opus.music.R
import com.opus.music.model.LibraryData
import com.opus.music.model.Playlist
import com.opus.music.model.Track
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass

/** Pixel-art heart used as the Baby Pink theme's logo / home artwork (drawn without smoothing so it stays crisp). */
@Composable
fun PinkHeart(size: androidx.compose.ui.unit.Dp, pulse: Boolean = false, modifier: Modifier = Modifier) {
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

@Composable
fun TopSearchHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    ytLinked: Boolean,
    themeMode: Int,
    onToggleTheme: () -> Unit,
    onLinkYouTube: () -> Unit
) {
    val colors = LocalOpusColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .liquidGlass(RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            if (themeMode == 2) {
                PinkHeart(size = 30.dp)
            } else {
                Image(
                    painter = painterResource(R.drawable.opus_logo),
                    contentDescription = "Opus",
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("Opus", color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .liquidGlass(RoundedCornerShape(999.dp))
                    .clickable(onClick = onLinkYouTube)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    if (ytLinked) "YT Linked" else "Link YT",
                    color = if (ytLinked) colors.accent else colors.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = onToggleTheme, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = when (themeMode) {
                        0 -> Icons.Rounded.DarkMode
                        1 -> Icons.Rounded.LightMode
                        2 -> Icons.Rounded.Favorite
                        else -> Icons.Rounded.AcUnit
                    },
                    contentDescription = "Theme",
                    tint = if (themeMode == 2 || themeMode == 3) colors.accent else colors.text,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // Unified Liquid Glass search pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .liquidGlass(RoundedCornerShape(999.dp), alphaBoost = 0.85f)
                .padding(horizontal = 14.dp)
        ) {
            Icon(Icons.Rounded.Search, contentDescription = "Search", tint = colors.muted, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("Search songs, albums, artists…", color = colors.muted, fontSize = 14.sp)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = colors.muted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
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
            Text(
                text = track.channel,
                color = colors.muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (track.durationStr.isNotBlank()) {
            Text(track.durationStr, color = colors.muted, fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
        }
        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = colors.muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun HomeFeedContent(
    quickPicks: List<Track>,
    searchResults: List<Track>?,
    loading: Boolean,
    playlists: List<Playlist>,
    currentTrackId: String?,
    onPlayList: (List<Track>, Int) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onRefreshQuickPicks: () -> Unit,
    onPlayRadio: (Track) -> Unit,
    themeMode: Int = 0,
    bottomPadding: androidx.compose.ui.unit.Dp
) {
    val colors = LocalOpusColors.current
    LazyColumn(
        contentPadding = PaddingValues(bottom = bottomPadding),
        modifier = Modifier.fillMaxSize()
    ) {
        if (themeMode == 2 && searchResults == null) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
                    PinkHeart(size = 128.dp, pulse = true)
                }
            }
        }
        if (loading) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    if (themeMode == 2) {
                        PinkHeart(size = 44.dp, pulse = true)
                    } else {
                        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp)
                    }
                }
            }
        }
        if (searchResults != null) {
            item {
                Text(
                    "Search results",
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            itemsIndexed(searchResults) { idx, t ->
                TrackRow(t, isCurrent = t.id == currentTrackId) { onPlayList(searchResults, idx) }
            }
        } else {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text("Quick picks", color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onRefreshQuickPicks, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = colors.muted, modifier = Modifier.size(18.dp))
                    }
                }
            }
            items(quickPicks, key = { it.id }) { t ->
                TrackRow(t, isCurrent = t.id == currentTrackId) { onPlayRadio(t) }
            }
            if (playlists.isNotEmpty()) {
                item {
                    Text(
                        "Your playlists",
                        color = colors.text,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 10.dp)
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(playlists) { pl ->
                            Column(
                                modifier = Modifier
                                    .width(126.dp)
                                    .clickable { onOpenPlaylist(pl) }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(126.dp)
                                        .liquidGlass(RoundedCornerShape(14.dp))
                                ) {
                                    val art = pl.tracks.firstOrNull()?.thumbnail
                                    if (art != null) {
                                        AsyncImage(
                                            model = InnerTubeClient.upgradeThumbUrl(art),
                                            contentDescription = pl.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                                        )
                                    } else {
                                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = colors.muted, modifier = Modifier.size(36.dp))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(pl.name, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${pl.tracks.size} tracks", color = colors.muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ExploreContent(
    onPickMood: (String) -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp
) {
    val colors = LocalOpusColors.current
    val moods = listOf(
        "Trending Hits 2026" to "top trending music hits 2026 official audio",
        "Late Night Drive" to "late night drive synthwave chill mix",
        "Lo-Fi & Focus" to "lofi hip hop chill beats",
        "Punjabi & Desi" to "latest punjabi hindi hits official audio",
        "Workout Energy" to "high energy workout phonk hip hop",
        "Acoustic & Indie" to "indie acoustic chill songs"
    )
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Text("Explore moods & genres", color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        }
        items(moods) { (label, query) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(16.dp))
                    .clickable { onPickMood(query) }
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                Icon(Icons.Rounded.Explore, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Text(label, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted)
            }
        }
    }
}

@Composable
fun LibraryContent(
    lib: LibraryData,
    currentTrackId: String?,
    onPlayList: (List<Track>, Int) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onImportSpotify: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp
) {
    val colors = LocalOpusColors.current
    var section by remember { mutableIntStateOf(0) } // 0=Liked, 1=Offline, 2=History, 3=Playlists
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            listOf("Liked", if (lib.downloads.isNotEmpty()) "Offline (${lib.downloads.size})" else "Offline", "History", "Playlists").forEachIndexed { idx, label ->
                val sel = section == idx
                Box(
                    modifier = Modifier
                        .liquidGlass(RoundedCornerShape(999.dp))
                        .background(if (sel) colors.glassTop else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(999.dp))
                        .clickable { section = idx }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(label, color = if (sel) colors.accent else colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val list = when (section) {
            0 -> lib.liked
            1 -> lib.downloads
            2 -> lib.history
            else -> emptyList()
        }
        if (section == 3) {
            LazyColumn(
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(RoundedCornerShape(14.dp))
                            .clickable(onClick = onCreatePlaylist)
                            .padding(14.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.accent)
                        Spacer(Modifier.width(10.dp))
                        Text("New Playlist", color = colors.text, fontWeight = FontWeight.SemiBold)
                    }
                }
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(RoundedCornerShape(14.dp))
                            .clickable(onClick = onImportSpotify)
                            .padding(14.dp)
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = androidx.compose.ui.graphics.Color(0xFF1DB954))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Import Spotify Playlist", color = colors.text, fontWeight = FontWeight.SemiBold)
                            Text("Paste any public Spotify playlist link", color = colors.muted, fontSize = 11.sp)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted)
                    }
                }
                items(lib.playlists) { pl ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(RoundedCornerShape(14.dp))
                            .clickable { onOpenPlaylist(pl) }
                            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
                    ) {
                        val art = pl.tracks.firstOrNull()?.thumbnail
                        if (art != null) {
                            AsyncImage(
                                model = InnerTubeClient.upgradeThumbUrl(art),
                                contentDescription = pl.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                            )
                        } else {
                            Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = colors.muted, modifier = Modifier.size(32.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, color = colors.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${pl.tracks.size} tracks", color = colors.muted, fontSize = 12.sp)
                        }
                        IconButton(onClick = { if (pl.tracks.isNotEmpty()) onPlayList(pl.tracks, 0) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play all", tint = colors.text)
                        }
                    }
                }
            }
        } else {
            if (list.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Nothing here yet", color = colors.muted)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = bottomPadding),
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(list) { idx, t ->
                        TrackRow(t, isCurrent = t.id == currentTrackId) { onPlayList(list, idx) }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistDetailContent(
    playlist: Playlist,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlayList: (List<Track>, Int) -> Unit,
    onShufflePlay: (List<Track>) -> Unit,
    onDeletePlaylist: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp
) {
    val colors = LocalOpusColors.current
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBackIosNew, contentDescription = "Back", tint = colors.text, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(playlist.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${playlist.tracks.size} tracks", color = colors.muted, fontSize = 12.sp)
            }
            if (playlist.tracks.isNotEmpty()) {
                IconButton(onClick = { onShufflePlay(playlist.tracks) }) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = colors.text)
                }
                IconButton(onClick = { onPlayList(playlist.tracks, 0) }) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play all", tint = colors.accent)
                }
            }
            IconButton(onClick = onDeletePlaylist) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete playlist", tint = colors.muted)
            }
        }

        if (playlist.tracks.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No tracks in this playlist yet", color = colors.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = bottomPadding),
                modifier = Modifier.weight(1f)
            ) {
                itemsIndexed(playlist.tracks) { idx, t ->
                    TrackRow(t, isCurrent = t.id == currentTrackId) {
                        onPlayList(playlist.tracks, idx)
                    }
                }
            }
        }
    }
}
