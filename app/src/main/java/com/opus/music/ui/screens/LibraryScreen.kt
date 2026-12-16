package com.opus.music.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.opus.music.data.InnerTubeClient
import com.opus.music.model.BrowseItem
import com.opus.music.model.LibraryData
import com.opus.music.model.Playlist
import com.opus.music.model.Track
import com.opus.music.ui.components.PinkHeart
import com.opus.music.ui.components.TrackRow
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass

@Composable
fun LibraryContent(
    lib: LibraryData,
    currentTrackId: String?,
    onPlayList: (List<Track>, Int) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onImportSpotify: () -> Unit,
    onOpenListenTogether: () -> Unit = {},
    onBucketOpenChange: (Boolean) -> Unit = {},
    closeBucketSignal: Int = 0,
    onDownloadAll: ((List<Track>) -> Unit)? = null,
    downloadProgress: String? = null,
    onPlayNext: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onRemoveDownloads: ((Set<String>) -> Unit)? = null,
    onImportLocalAudio: (() -> Unit)? = null,
    onShareTrack: ((Track) -> Unit)? = null,
    bottomPadding: Dp
) {
    val colors = LocalOpusColors.current
    var section by rememberSaveable { mutableIntStateOf(0) } // 0=Your library (Bento), 1=Playlists, 2=History, 3=Offline
    var openedBucket by rememberSaveable { mutableStateOf<String?>(null) } // "favorite", "most_played", "downloaded", "history"
    LaunchedEffect(openedBucket) {
        onBucketOpenChange(openedBucket != null)
    }
    LaunchedEffect(closeBucketSignal) {
        if (closeBucketSignal > 0) openedBucket = null
    }
    DisposableEffect(Unit) {
        onDispose { onBucketOpenChange(false) }
    }

    val downloadedIds = remember(lib.downloads) { lib.downloads.map { it.id }.toSet() }
    val mostPlayed = remember(lib.history, lib.liked, lib.playCounts) {
        val pool = (lib.history + lib.liked).distinctBy { it.id }
        if (lib.playCounts.isEmpty()) pool.take(50)
        else pool.sortedByDescending { lib.playCounts[it.id] ?: 0 }.take(50)
    }

    val topArtists = remember(lib.history, lib.liked) {
        val counts = LinkedHashMap<String, Int>()
        for (t in (lib.history + lib.liked)) {
            val ch = t.channel.trim()
            if (ch.isNotBlank()) counts[ch] = (counts[ch] ?: 0) + 1
        }
        counts.entries.sortedByDescending { it.value }.map { it.key }.take(5)
    }

    // Drill-down tracklist with SimpMusic Mirror Glass Hero Header
    val activeBucket = openedBucket
    if (activeBucket != null) {
        val (title, subtitle, tracks) = when (activeBucket) {
            "favorite" -> Triple("Favorite", "Your liked songs", lib.liked)
            "most_played" -> Triple("Most Played", "Your heavy rotation", mostPlayed)
            "downloaded" -> Triple("Downloaded", "Available offline", lib.downloads)
            else -> Triple("History", "Recently played", lib.history)
        }
        MirrorGlassCollectionScaffold(
            title = title,
            subtitle = subtitle,
            metaLine = "${tracks.size} tracks",
            heroArtUrl = tracks.firstOrNull()?.thumbnail ?: "",
            tracks = tracks,
            downloadedIds = downloadedIds,
            loading = false,
            themeMode = lib.settings.themeMode,
            currentTrackId = currentTrackId,
            onBack = { openedBucket = null },
            onPlayAll = { if (tracks.isNotEmpty()) onPlayList(tracks, 0) },
            onShufflePlay = { if (tracks.isNotEmpty()) onPlayList(tracks, tracks.indices.random()) },
            onPlayTrack = { list, idx -> onPlayList(list, idx) },
            onDownloadAll = if (activeBucket != "downloaded") onDownloadAll else null,
            downloadProgress = downloadProgress,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onRemoveDownloads = if (activeBucket == "downloaded") onRemoveDownloads else null,
            onImportLocalAudio = if (activeBucket == "downloaded") onImportLocalAudio else null,
            onShareTrack = onShareTrack,
            bottomPadding = bottomPadding
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // SimpMusic-style horizontal pill tabs
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val tabs = listOf(
                0 to "Your library",
                1 to "Playlists",
                2 to "History",
                3 to if (lib.downloads.isNotEmpty()) "Offline (${lib.downloads.size})" else "Offline"
            )
            items(tabs) { (idx, label) ->
                val sel = section == idx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (sel) colors.accent.copy(alpha = 0.25f) else Color.Transparent)
                        .border(
                            width = 1.dp,
                            color = if (sel) colors.accent else colors.glassRim,
                            shape = RoundedCornerShape(999.dp)
                        )
                        .clickable { section = idx }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = label,
                        color = if (sel) colors.accent else colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        when (section) {
            0 -> {
                // SimpMusic Bento Library Overview
                LazyColumn(
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    item {
                        FavoriteHeroBentoCard(
                            count = lib.liked.size,
                            thumbs = lib.liked.take(3).map { it.thumbnail },
                            onClick = { openedBucket = "favorite" }
                        )
                    }

                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            BentoSquareCard(
                                title = "Most Played",
                                subtitle = "${mostPlayed.size} songs",
                                thumbs = mostPlayed.take(2).map { it.thumbnail },
                                fallbackIcon = Icons.Rounded.TrendingUp,
                                onClick = { openedBucket = "most_played" },
                                modifier = Modifier.weight(1f)
                            )
                            BentoSquareCard(
                                title = "Downloaded",
                                subtitle = "${lib.downloads.size} songs",
                                thumbs = lib.downloads.take(2).map { it.thumbnail },
                                fallbackIcon = Icons.Rounded.DownloadDone,
                                onClick = { openedBucket = "downloaded" },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            BentoSquareCard(
                                title = "History",
                                subtitle = "${lib.history.size} songs",
                                thumbs = lib.history.take(2).map { it.thumbnail },
                                fallbackIcon = Icons.Rounded.History,
                                onClick = { openedBucket = "history" },
                                modifier = Modifier.weight(1f)
                            )
                            BentoSquareCard(
                                title = "Playlists",
                                subtitle = "${lib.playlists.size} playlists",
                                thumbs = lib.playlists.mapNotNull { it.tracks.firstOrNull()?.thumbnail }.take(2),
                                fallbackIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                                onClick = { section = 1 },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidGlass(RoundedCornerShape(16.dp))
                                    .clickable(onClick = onOpenListenTogether)
                                    .padding(vertical = 12.dp, horizontal = 10.dp)
                            ) {
                                Icon(Icons.Rounded.Groups, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Listen Together", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidGlass(RoundedCornerShape(16.dp))
                                    .clickable(onClick = onImportSpotify)
                                    .padding(vertical = 12.dp, horizontal = 10.dp)
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = Color(0xFF1DB954), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import Spotify", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    if (topArtists.isNotEmpty()) {
                        item {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(20.dp))
                                    .padding(16.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                                        mostPlayed.take(3).forEach { t ->
                                            AsyncImage(
                                                model = InnerTubeClient.upgradeThumbUrl(t.thumbnail),
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .border(1.5.dp, colors.bg, CircleShape)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "YOUR MUSIC TASTE",
                                        color = colors.muted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
                                    )
                                }
                                Text(
                                    text = "Anchored by ${topArtists.first()}",
                                    color = colors.text,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Heavy rotation across ${topArtists.joinToString(", ")} — ${lib.liked.size} favorites and ${lib.history.size} recent plays shaping your Opus Home shelves.",
                                    color = colors.muted,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                var playlistSort by rememberSaveable { mutableIntStateOf(0) } // 0=Recent, 1=A-Z, 2=Most tracks
                val sortedPlaylists = remember(lib.playlists, playlistSort) {
                    when (playlistSort) {
                        1 -> lib.playlists.sortedBy { it.name.lowercase() }
                        2 -> lib.playlists.sortedByDescending { it.tracks.size }
                        else -> lib.playlists
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidGlass(RoundedCornerShape(14.dp))
                                    .clickable(onClick = onCreatePlaylist)
                                    .padding(vertical = 12.dp, horizontal = 10.dp)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("New Playlist", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidGlass(RoundedCornerShape(14.dp))
                                    .clickable(onClick = onImportSpotify)
                                    .padding(vertical = 12.dp, horizontal = 10.dp)
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = Color(0xFF1DB954), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import Spotify", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }

                    if (lib.playlists.isNotEmpty()) {
                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${lib.playlists.size} ${if (lib.playlists.size == 1) "playlist" else "playlists"}",
                                    color = colors.muted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(0 to "Recent", 1 to "A–Z", 2 to "Most songs").forEach { (idx, label) ->
                                        val sel = playlistSort == idx
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (sel) colors.accent.copy(alpha = 0.22f) else colors.glassTop)
                                                .border(
                                                    0.75.dp,
                                                    if (sel) colors.accent.copy(alpha = 0.45f) else Color.Transparent,
                                                    RoundedCornerShape(999.dp)
                                                )
                                                .clickable { playlistSort = idx }
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (sel) colors.accent else colors.muted,
                                                fontSize = 11.sp,
                                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        items(sortedPlaylists, key = { it.id }) { pl ->
                            val offlineCount = remember(pl.tracks, downloadedIds) {
                                pl.tracks.count { downloadedIds.contains(it.id) || !it.localFile.isNullOrBlank() }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(16.dp))
                                    .clickable { onOpenPlaylist(pl) }
                                    .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
                            ) {
                                val art = pl.tracks.firstOrNull()?.thumbnail
                                if (!art.isNullOrBlank()) {
                                    AsyncImage(
                                        model = InnerTubeClient.upgradeThumbUrl(art),
                                        contentDescription = pl.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(11.dp))
                                    )
                                } else {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(colors.glassTop)
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = colors.muted, modifier = Modifier.size(24.dp))
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(pl.name, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("${pl.tracks.size} ${if (pl.tracks.size == 1) "track" else "tracks"}", color = colors.muted, fontSize = 12.sp)
                                        if (offlineCount > 0) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(Color(0xFF34D399).copy(alpha = 0.16f))
                                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                                            ) {
                                                Icon(Icons.Rounded.DownloadDone, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(11.dp))
                                                Text(
                                                    if (offlineCount == pl.tracks.size) "Offline" else "$offlineCount offline",
                                                    color = Color(0xFF34D399),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { if (pl.tracks.isNotEmpty()) onPlayList(pl.tracks, 0) },
                                    enabled = pl.tracks.isNotEmpty()
                                ) {
                                    Icon(
                                        Icons.Rounded.PlayArrow,
                                        contentDescription = "Play all",
                                        tint = if (pl.tracks.isNotEmpty()) colors.text else colors.muted.copy(alpha = 0.4f)
                                    )
                                }
                            }
                        }
                    } else {
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 36.dp, start = 16.dp, end = 16.dp)
                                    .liquidGlass(RoundedCornerShape(22.dp))
                                    .padding(horizontal = 20.dp, vertical = 28.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent.copy(alpha = 0.16f))
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = colors.accent, modifier = Modifier.size(26.dp))
                                }
                                Text("No playlists yet", color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Create a playlist to group your favorite songs, or import an existing public Spotify playlist.",
                                    color = colors.muted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                val isOfflineTab = section == 3
                val list = if (section == 2) lib.history else lib.downloads
                var selectMode by remember(section) { mutableStateOf(false) }
                var selectedIds by remember(section) { mutableStateOf(setOf<String>()) }

                if (list.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(RoundedCornerShape(22.dp))
                                .padding(horizontal = 22.dp, vertical = 28.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent.copy(alpha = 0.16f))
                            ) {
                                Icon(
                                    if (isOfflineTab) Icons.Rounded.DownloadDone else Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text(
                                if (isOfflineTab) "No offline tracks yet" else "Your listening history is empty",
                                color = colors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                if (isOfflineTab) "Download tracks from Now Playing or any playlist to listen without internet, or import audio files from your phone."
                                else "Songs you play will appear here so you can jump back in anytime.",
                                color = colors.muted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 18.sp
                            )
                            if (isOfflineTab && onImportLocalAudio != null) {
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(colors.accent.copy(alpha = 0.22f))
                                        .border(1.dp, colors.accent.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                                        .clickable(onClick = onImportLocalAudio)
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
                                ) {
                                    Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                                    Text("Import local audio", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                } else {
                    if (isOfflineTab && onRemoveDownloads != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            if (selectMode) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${selectedIds.size} selected",
                                        color = colors.accent,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val allSelected = selectedIds.size == list.size
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(colors.glassTop)
                                            .clickable {
                                                selectedIds = if (allSelected) emptySet() else list.map { it.id }.toSet()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            if (allSelected) "Clear" else "Select all",
                                            color = colors.text,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (selectedIds.isNotEmpty()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color(0xFFD93838))
                                                .clickable {
                                                    onRemoveDownloads(selectedIds)
                                                    selectedIds = emptySet()
                                                    selectMode = false
                                                }
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                            Text("Delete (${selectedIds.size})", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(colors.glassTop)
                                            .clickable {
                                                selectMode = false
                                                selectedIds = emptySet()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text("Done", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            } else {
                                Column {
                                    Text(
                                        text = "${list.size} offline ${if (list.size == 1) "track" else "tracks"}",
                                        color = colors.text,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Long-press a track to multi-select",
                                        color = colors.muted,
                                        fontSize = 10.sp
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (onImportLocalAudio != null) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(colors.accent.copy(alpha = 0.20f))
                                                .clickable(onClick = onImportLocalAudio)
                                                .padding(horizontal = 11.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.accent, modifier = Modifier.size(15.dp))
                                            Text("Import", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(colors.glassTop)
                                            .clickable {
                                                selectMode = true
                                                selectedIds = emptySet()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Rounded.Checklist, contentDescription = null, tint = colors.accent, modifier = Modifier.size(15.dp))
                                        Text("Select & delete", color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(bottom = bottomPadding),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(list) { idx, t ->
                            if (isOfflineTab && selectMode) {
                                val checked = selectedIds.contains(t.id)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedIds = if (checked) selectedIds - t.id else selectedIds + t.id
                                        }
                                        .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            selectedIds = if (checked) selectedIds - t.id else selectedIds + t.id
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = colors.accent,
                                            uncheckedColor = colors.muted
                                        )
                                    )
                                    AsyncImage(
                                        model = InnerTubeClient.upgradeThumbUrl(t.thumbnail),
                                        contentDescription = t.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(46.dp).clip(RoundedCornerShape(9.dp))
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(t.title, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(t.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            } else {
                                TrackRow(
                                    track = t,
                                    isCurrent = t.id == currentTrackId,
                                    isDownloaded = isOfflineTab || downloadedIds.contains(t.id),
                                    onLongClick = if (isOfflineTab && onRemoveDownloads != null) ({
                                        selectMode = true
                                        selectedIds = setOf(t.id)
                                    }) else null,
                                    onPlayNext = onPlayNext?.let { cb -> { cb(t) } },
                                    onAddToQueue = onAddToQueue?.let { cb -> { cb(t) } },
                                    onShare = onShareTrack?.let { cb -> { cb(t) } },
                                    onDeleteOffline = if (isOfflineTab && onRemoveDownloads != null) ({ onRemoveDownloads(setOf(t.id)) }) else null
                                ) { onPlayList(list, idx) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteHeroBentoCard(
    count: Int,
    thumbs: List<String>,
    onClick: () -> Unit
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp)
            .liquidGlass(RoundedCornerShape(22.dp), alphaBoost = 1.04f)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = "Favorite", color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(text = "$count songs", color = colors.muted, fontSize = 13.sp)
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.width(146.dp).height(94.dp)
        ) {
            if (thumbs.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.accent.copy(alpha = 0.22f))
                ) {
                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = colors.accent, modifier = Modifier.size(34.dp))
                }
            } else {
                val padded = List(3) { idx -> thumbs.getOrElse(idx) { thumbs.first() } }
                val angles = listOf(-12f, 0f, 12f)
                val offsets = listOf((-32).dp, 0.dp, 32.dp)
                val sizes = listOf(66.dp, 74.dp, 68.dp)
                for (i in 0..2) {
                    AsyncImage(
                        model = InnerTubeClient.upgradeThumbUrl(padded[i]),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .offset(x = offsets[i])
                            .size(sizes[i])
                            .graphicsLayer { rotationZ = angles[i] }
                            .shadow(8.dp, RoundedCornerShape(12.dp))
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                    )
                }
            }
        }
    }
}

@Composable
private fun BentoSquareCard(
    title: String,
    subtitle: String,
    thumbs: List<String>,
    fallbackIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalOpusColors.current
    Column(
        verticalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .height(128.dp)
            .liquidGlass(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Box(
            contentAlignment = Alignment.TopEnd,
            modifier = Modifier.fillMaxWidth().height(54.dp)
        ) {
            if (thumbs.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.glassTop)
                ) {
                    Icon(fallbackIcon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(24.dp))
                }
            } else if (thumbs.size == 1) {
                AsyncImage(
                    model = InnerTubeClient.upgradeThumbUrl(thumbs[0]),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(50.dp).clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(modifier = Modifier.width(74.dp).height(52.dp)) {
                    AsyncImage(
                        model = InnerTubeClient.upgradeThumbUrl(thumbs[1]),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(44.dp)
                            .graphicsLayer { rotationZ = -8f }
                            .clip(RoundedCornerShape(10.dp))
                    )
                    AsyncImage(
                        model = InnerTubeClient.upgradeThumbUrl(thumbs[0]),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(48.dp)
                            .graphicsLayer { rotationZ = 6f }
                            .shadow(6.dp, RoundedCornerShape(10.dp))
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                    )
                }
            }
        }
        Column {
            Text(text = title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text = subtitle, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * SimpMusic Mirror Liquid Glass Hero Detail Scaffold (used for Playlists, Artists, Albums, and Library Collections).
 * Full-bleed hero artwork at top, vertically mirrored & blurred reflection below behind the centered title,
 * frosted glass floating back + action pill at top, and Shuffle / White Play Pill / Save-or-Delete action row.
 */
@Composable
private fun MirrorGlassCollectionScaffold(
    title: String,
    subtitle: String,
    metaLine: String,
    heroArtUrl: String,
    tracks: List<Track>,
    downloadedIds: Set<String> = emptySet(),
    loading: Boolean,
    themeMode: Int,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    secondaryActionIcon: ImageVector? = null,
    secondaryActionLabel: String = "",
    onSecondaryAction: (() -> Unit)? = null,
    onDownloadAll: ((List<Track>) -> Unit)? = null,
    downloadProgress: String? = null,
    onPlayNext: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onRemoveDownloads: ((Set<String>) -> Unit)? = null,
    onImportLocalAudio: (() -> Unit)? = null,
    onShareTrack: ((Track) -> Unit)? = null,
    bottomPadding: Dp
) {
    val colors = LocalOpusColors.current
    var searchOpen by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var filterQuery by remember { mutableStateOf("") }
    val filteredTracks = remember(tracks, filterQuery) {
        val q = filterQuery.trim()
        if (q.isBlank()) tracks
        else tracks.filter {
            it.title.contains(q, ignoreCase = true) || it.channel.contains(q, ignoreCase = true)
        }
    }

    val upgradedArt = remember(heroArtUrl) {
        if (heroArtUrl.isNotBlank()) InnerTubeClient.upgradeThumbUrl(heroArtUrl) else ""
    }
    val accentIsBright = colors.accent.luminance() > 0.52f
    val playBtnFg = if (accentIsBright) Color(0xFF0E1016) else Color.White
    val heroShadow = Shadow(
        color = if (colors.isDark) Color.Black.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.65f),
        offset = Offset(0f, 1.5f),
        blurRadius = 8f
    )
    val glassPillBg = if (colors.isDark) colors.glassBase.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.58f)
    val glassPillBorder = colors.glassRim

    Box(modifier = Modifier.fillMaxSize().background(colors.bg)) {
        // Whole-screen translucent blurred album-art backdrop (continuous, zero seams)
        if (upgradedArt.isNotBlank()) {
            AsyncImage(
                model = upgradedArt,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.45f
                        scaleY = 1.45f
                        alpha = if (themeMode == 3) 0.34f else if (colors.isDark) 0.52f else 0.38f
                    }
                    .then(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(75.dp, BlurredEdgeTreatment.Unbounded)
                        } else Modifier
                    )
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.42f to colors.bg.copy(alpha = if (colors.isDark) 0.26f else 0.42f),
                        1.00f to colors.bg.copy(alpha = if (colors.isDark) 0.44f else 0.58f)
                    )
                )
        )

        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding),
            modifier = Modifier.fillMaxSize()
        ) {
            // Unified Seamless Hero + Mirror Glass Reflection Header melting into blur-transparent body
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(470.dp)
                    ) {
                        if (upgradedArt.isNotBlank()) {
                            // Top artwork dissolved seamlessly into the full-bleed blurred backdrop via DstIn alpha mask
                            AsyncImage(
                                model = upgradedArt,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(360.dp)
                                    .align(Alignment.TopCenter)
                                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                0.00f to Color.Black,
                                                0.45f to Color.Black,
                                                0.78f to Color.Black.copy(alpha = 0.35f),
                                                1.00f to Color.Transparent
                                            ),
                                            blendMode = BlendMode.DstIn
                                        )
                                    }
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(310.dp)
                                    .align(Alignment.TopCenter)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(colors.accent.copy(alpha = 0.28f), Color.Transparent)
                                        )
                                    )
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.QueueMusic,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.25f),
                                    modifier = Modifier.size(84.dp).align(Alignment.Center)
                                )
                            }
                        }

                        // 3. Single continuous smooth scrim spanning the entire 470dp header:
                        //    - softly darkens status bar at top
                        //    - blurs/melts the exact 310dp join (0.50 -> 0.72) so NO seam can ever appear even on pure white art
                        //    - reaches 100% solid darkBase before 1.0f so it joins the tracklist invisibly
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.00f to Color.Black.copy(alpha = 0.28f),
                                        0.20f to Color.Transparent,
                                        1.00f to Color.Transparent
                                    )
                                )
                        )

                        // 4. Centered Title, Subtitle, Metadata + Action Row anchored cleanly in the lower blended zone
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 18.dp)
                        ) {
                            Text(
                                text = title,
                                color = colors.text,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(shadow = heroShadow)
                            )
                            if (subtitle.isNotBlank()) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = subtitle,
                                    color = colors.text.copy(alpha = 0.84f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(shadow = heroShadow)
                                )
                            }
                            if (metaLine.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = metaLine,
                                    color = colors.muted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    style = TextStyle(shadow = heroShadow)
                                )
                            }

                            Spacer(Modifier.height(18.dp))

                            // Action buttons row (matching SimpMusic Playlist/Artist controls)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(glassPillBg)
                                        .border(1.dp, glassPillBorder, CircleShape)
                                        .clickable(enabled = tracks.isNotEmpty(), onClick = onShufflePlay)
                                ) {
                                    Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = colors.text, modifier = Modifier.size(22.dp))
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .width(136.dp)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(colors.accent)
                                        .clickable(enabled = tracks.isNotEmpty(), onClick = onPlayAll)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = playBtnFg, modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play", color = playBtnFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                }

                                if (onDownloadAll != null && tracks.isNotEmpty()) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(glassPillBg)
                                            .border(1.dp, glassPillBorder, CircleShape)
                                            .clickable(enabled = downloadProgress == null) { onDownloadAll(tracks) }
                                    ) {
                                        if (downloadProgress != null) {
                                            CircularProgressIndicator(
                                                color = colors.accent,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        } else {
                                            Icon(Icons.Rounded.Download, contentDescription = "Download all offline", tint = colors.text, modifier = Modifier.size(21.dp))
                                        }
                                    }
                                }

                                if (secondaryActionIcon != null && onSecondaryAction != null) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(glassPillBg)
                                            .border(1.dp, glassPillBorder, CircleShape)
                                            .clickable(onClick = onSecondaryAction)
                                    ) {
                                        Icon(secondaryActionIcon, contentDescription = secondaryActionLabel, tint = colors.text, modifier = Modifier.size(21.dp))
                                    }
                                }
                            }
                            if (!downloadProgress.isNullOrBlank()) {
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(glassPillBg)
                                        .border(1.dp, colors.accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                        .padding(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = downloadProgress,
                                        color = colors.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // Optional inline filter bar when magnifying glass is tapped
                    if (searchOpen) {
                        OutlinedTextField(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            singleLine = true,
                            placeholder = { Text("Filter tracks…", color = colors.muted) },
                            trailingIcon = {
                                if (filterQuery.isNotEmpty()) {
                                    IconButton(onClick = { filterQuery = "" }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = colors.text)
                                    }
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = colors.text,
                                unfocusedTextColor = colors.text,
                                focusedBorderColor = colors.accent.copy(alpha = 0.70f),
                                unfocusedBorderColor = glassPillBorder
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    // Track count label + optional Select & Delete toolbar for offline downloads
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (selectMode) "${selectedIds.size} selected" else "${filteredTracks.size} tracks",
                            color = if (selectMode) colors.accent else colors.text.copy(alpha = 0.80f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (onRemoveDownloads != null || onImportLocalAudio != null) {
                            if (selectMode && onRemoveDownloads != null && filteredTracks.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val allSel = selectedIds.size == filteredTracks.size
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color.White.copy(alpha = 0.14f))
                                            .clickable {
                                                selectedIds = if (allSel) emptySet() else filteredTracks.map { it.id }.toSet()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(if (allSel) "Clear" else "All", color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (selectedIds.isNotEmpty()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color(0xFFD93838))
                                                .clickable {
                                                    onRemoveDownloads(selectedIds)
                                                    selectedIds = emptySet()
                                                    selectMode = false
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                            Text("Delete (${selectedIds.size})", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color.White.copy(alpha = 0.14f))
                                            .clickable { selectMode = false; selectedIds = emptySet() }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text("Done", color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (onImportLocalAudio != null) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(colors.accent)
                                                .clickable(onClick = onImportLocalAudio)
                                                .padding(horizontal = 11.dp, vertical = 5.dp)
                                        ) {
                                            Icon(Icons.Rounded.Add, contentDescription = null, tint = playBtnFg, modifier = Modifier.size(14.dp))
                                            Text("Import", color = playBtnFg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    if (onRemoveDownloads != null && filteredTracks.isNotEmpty()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color.White.copy(alpha = 0.14f))
                                                .clickable { selectMode = true; selectedIds = emptySet() }
                                                .padding(horizontal = 11.dp, vertical = 5.dp)
                                        ) {
                                            Icon(Icons.Rounded.Checklist, contentDescription = null, tint = colors.text, modifier = Modifier.size(14.dp))
                                            Text("Select & delete", color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        if (themeMode == 2) {
                            PinkHeart(size = 44.dp, pulse = true)
                        } else {
                            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp)
                        }
                    }
                }
            } else if (filteredTracks.isEmpty()) {
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 32.dp)
                            .liquidGlass(RoundedCornerShape(20.dp))
                            .padding(horizontal = 20.dp, vertical = 24.dp)
                    ) {
                        Icon(
                            if (filterQuery.isNotBlank()) Icons.Rounded.SearchOff else Icons.AutoMirrored.Rounded.QueueMusic,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            if (filterQuery.isNotBlank()) "No tracks match '$filterQuery'" else "No tracks here yet",
                            color = colors.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        if (filterQuery.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.accent.copy(alpha = 0.22f))
                                    .clickable { filterQuery = "" }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text("Clear filter", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else if (onImportLocalAudio != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.accent)
                                    .clickable(onClick = onImportLocalAudio)
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text("Import local audio", color = playBtnFg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(filteredTracks) { idx, t ->
                    if (selectMode && onRemoveDownloads != null) {
                        val checked = selectedIds.contains(t.id)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedIds = if (checked) selectedIds - t.id else selectedIds + t.id
                                }
                                .padding(start = 6.dp, end = 14.dp, top = 5.dp, bottom = 5.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selectedIds = if (checked) selectedIds - t.id else selectedIds + t.id
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.accent,
                                    uncheckedColor = colors.muted
                                )
                            )
                            AsyncImage(
                                model = InnerTubeClient.upgradeThumbUrl(t.thumbnail),
                                contentDescription = t.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(46.dp).clip(RoundedCornerShape(9.dp))
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(t.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } else {
                        TrackRow(
                            track = t,
                            isCurrent = t.id == currentTrackId,
                            isDownloaded = downloadedIds.contains(t.id) || onRemoveDownloads != null,
                            onLongClick = if (onRemoveDownloads != null) ({
                                selectMode = true
                                selectedIds = setOf(t.id)
                            }) else null,
                            onPlayNext = onPlayNext?.let { cb -> { cb(t) } },
                            onAddToQueue = onAddToQueue?.let { cb -> { cb(t) } },
                            onShare = onShareTrack?.let { cb -> { cb(t) } },
                            onDeleteOffline = onRemoveDownloads?.let { cb -> { cb(setOf(t.id)) } }
                        ) {
                            onPlayTrack(filteredTracks, idx)
                        }
                    }
                }
            }
        }

        // Top Floating Liquid Glass Controls (Back circle + Right glass pill capsule)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .align(Alignment.TopCenter)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(glassPillBg)
                    .border(1.dp, glassPillBorder, CircleShape)
                    .clickable(onClick = onBack)
            ) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = "Back", tint = colors.text, modifier = Modifier.size(26.dp))
            }

            Spacer(Modifier.weight(1f))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(42.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(glassPillBg)
                    .border(1.dp, glassPillBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp)
            ) {
                IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) filterQuery = "" }, modifier = Modifier.size(38.dp)) {
                    Icon(
                        if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Filter tracks",
                        tint = colors.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (secondaryActionIcon != null && onSecondaryAction != null) {
                    IconButton(onClick = onSecondaryAction, modifier = Modifier.size(38.dp)) {
                        Icon(
                            secondaryActionIcon,
                            contentDescription = secondaryActionLabel,
                            tint = colors.text,
                            modifier = Modifier.size(20.dp)
                        )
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
    onDownloadAll: ((List<Track>) -> Unit)? = null,
    downloadProgress: String? = null,
    onPlayNext: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onShareTrack: ((Track) -> Unit)? = null,
    bottomPadding: Dp
) {
    MirrorGlassCollectionScaffold(
        title = playlist.name,
        subtitle = "Opus Playlist",
        metaLine = "${playlist.tracks.size} tracks",
        heroArtUrl = playlist.tracks.firstOrNull()?.thumbnail ?: "",
        tracks = playlist.tracks,
        loading = false,
        themeMode = 0,
        currentTrackId = currentTrackId,
        onBack = onBack,
        onPlayAll = { if (playlist.tracks.isNotEmpty()) onPlayList(playlist.tracks, 0) },
        onShufflePlay = { if (playlist.tracks.isNotEmpty()) onShufflePlay(playlist.tracks) },
        onPlayTrack = onPlayList,
        secondaryActionIcon = Icons.Rounded.DeleteOutline,
        secondaryActionLabel = "Delete playlist",
        onSecondaryAction = onDeletePlaylist,
        onDownloadAll = onDownloadAll,
        downloadProgress = downloadProgress,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onShareTrack = onShareTrack,
        bottomPadding = bottomPadding
    )
}

/**
 * SimpMusic Mirror Liquid Glass detail view for tapped Artists, Albums, and YTM Playlists.
 */
@Composable
fun BrowseCollectionContent(
    item: BrowseItem,
    tracks: List<Track>,
    loading: Boolean,
    currentTrackId: String?,
    themeMode: Int,
    onBack: () -> Unit,
    onPlayList: (List<Track>, Int) -> Unit,
    onShufflePlay: (List<Track>) -> Unit,
    onSaveAsPlaylist: (String, List<Track>) -> Unit,
    onDownloadAll: ((List<Track>) -> Unit)? = null,
    downloadProgress: String? = null,
    onPlayNext: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onShareTrack: ((Track) -> Unit)? = null,
    bottomPadding: Dp
) {
    val kindLabel = item.kind.replaceFirstChar { it.uppercase() }
    val heroArt = item.thumbnail.ifBlank { tracks.firstOrNull()?.thumbnail ?: "" }
    MirrorGlassCollectionScaffold(
        title = item.title,
        subtitle = item.subtitle.ifBlank { "YouTube Music" },
        metaLine = kindLabel,
        heroArtUrl = heroArt,
        tracks = tracks,
        loading = loading,
        themeMode = themeMode,
        currentTrackId = currentTrackId,
        onBack = onBack,
        onPlayAll = { if (tracks.isNotEmpty()) onPlayList(tracks, 0) },
        onShufflePlay = { if (tracks.isNotEmpty()) onShufflePlay(tracks) },
        onPlayTrack = onPlayList,
        secondaryActionIcon = Icons.Rounded.PlaylistAdd,
        secondaryActionLabel = "Save as playlist",
        onSecondaryAction = if (tracks.isNotEmpty()) ({ onSaveAsPlaylist(item.title, tracks) }) else null,
        onDownloadAll = onDownloadAll,
        downloadProgress = downloadProgress,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onShareTrack = onShareTrack,
        bottomPadding = bottomPadding
    )
}
