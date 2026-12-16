package com.opus.music.ui.screens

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
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opus.music.data.SearchEngine
import com.opus.music.model.BrowseItem
import com.opus.music.model.SearchBundle
import com.opus.music.model.SearchFilter
import com.opus.music.model.Track
import com.opus.music.ui.components.CollectionRow
import com.opus.music.ui.components.PinkHeart
import com.opus.music.ui.components.TrackRow
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class BrowseCategoryTile(
    val title: String,
    val query: String,
    val startColor: Color,
    val endColor: Color
)

private val BROWSE_TILES = listOf(
    BrowseCategoryTile("Trending Hits", "top trending music hits 2026 official audio", Color(0xFFE63946), Color(0xFF9B1B30)),
    BrowseCategoryTile("Late Night", "late night drive synthwave chill", Color(0xFF3A0CA3), Color(0xFF7209B7)),
    BrowseCategoryTile("Lo-Fi & Focus", "lofi chill beats instrumental", Color(0xFF2A9D8F), Color(0xFF1D4E89)),
    BrowseCategoryTile("Punjabi & Desi", "latest punjabi hindi hits official audio", Color(0xFFF77F00), Color(0xFFD62828)),
    BrowseCategoryTile("Workout", "high energy workout hip hop hits", Color(0xFFD90429), Color(0xFF590D22)),
    BrowseCategoryTile("Indie & Acoustic", "indie acoustic chill songs", Color(0xFF43AA8B), Color(0xFF277DA1)),
    BrowseCategoryTile("Hip-Hop & Rap", "hip hop rap hits official audio", Color(0xFF6D597A), Color(0xFF355070)),
    BrowseCategoryTile("Rock Classics", "classic rock anthems official audio", Color(0xFFB56576), Color(0xFF4A4E69))
)

/**
 * Dedicated Spotify / SimpMusic-style Search Screen:
 *  - Live YouTube Music-only autocomplete suggestions while typing (debounced 220ms),
 *  - Filter chips: Top / Songs / Artists / Albums / Playlists / Videos,
 *  - Recent searches + 2-column colorful glass "Browse All" mood/genre grid when query is empty,
 *  - Opens Artists, Albums, and Playlists directly via BrowseCollectionContent.
 */
@Composable
fun SearchScreen(
    searchEngine: SearchEngine,
    cookies: String,
    recentSearches: List<String>,
    currentTrackId: String?,
    themeMode: Int,
    onAddRecentSearch: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onPlayList: (List<Track>, Int) -> Unit,
    onPlayRadio: (Track) -> Unit,
    onOpenCollection: (BrowseItem) -> Unit,
    onPlayNext: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onShareTrack: ((Track) -> Unit)? = null,
    bottomPadding: Dp
) {
    val colors = LocalOpusColors.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    var query by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(SearchFilter.TOP) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var showSuggestions by remember { mutableStateOf(false) }
    var bundle by remember { mutableStateOf<SearchBundle?>(null) }
    var loading by remember { mutableStateOf(false) }

    fun executeSearch(q: String, filter: SearchFilter = activeFilter) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        query = clean
        activeFilter = filter
        showSuggestions = false
        suggestions = emptyList()
        keyboard?.hide()
        onAddRecentSearch(clean)
        scope.launch {
            loading = true
            bundle = searchEngine.search(clean, filter, cookies, 25)
            loading = false
        }
    }

    // Debounced live YouTube Music autocomplete while typing
    LaunchedEffect(query, showSuggestions) {
        if (!showSuggestions || query.trim().length < 2) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(220L)
        suggestions = searchEngine.suggest(query)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Dedicated Liquid Glass Search Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .height(46.dp)
                .liquidGlass(RoundedCornerShape(999.dp), alphaBoost = 0.92f)
                .padding(horizontal = 14.dp)
        ) {
            Icon(Icons.Rounded.Search, contentDescription = "Search", tint = colors.muted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("What do you want to play?", color = colors.muted, fontSize = 14.sp)
                }
                BasicTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        if (it.isBlank()) {
                            bundle = null
                            suggestions = emptyList()
                            showSuggestions = false
                        } else {
                            showSuggestions = true
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { executeSearch(query) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = {
                        query = ""
                        bundle = null
                        suggestions = emptyList()
                        showSuggestions = false
                    },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = colors.muted, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Category Filter Chips (shown once a search has been run)
        if (bundle != null && !showSuggestions) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(SearchFilter.entries) { f ->
                    val sel = f == activeFilter
                    Box(
                        modifier = Modifier
                            .liquidGlass(RoundedCornerShape(999.dp))
                            .background(
                                if (sel) colors.glassTop else Color.Transparent,
                                RoundedCornerShape(999.dp)
                            )
                            .clickable {
                                if (f != activeFilter) executeSearch(bundle?.query ?: query, f)
                            }
                            .padding(horizontal = 13.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = f.label,
                            color = if (sel) colors.accent else colors.text,
                            fontSize = 12.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Main Scroll Area: Live Suggestions OR Loading OR Categorized Results OR Recent + Browse All
        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            if (showSuggestions && suggestions.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .liquidGlass(RoundedCornerShape(18.dp))
                            .padding(vertical = 6.dp)
                    ) {
                        suggestions.forEach { s ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { executeSearch(s) }
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = s,
                                    color = colors.text,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(Icons.Rounded.NorthWest, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            } else if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        if (themeMode == 2) {
                            PinkHeart(size = 44.dp, pulse = true)
                        } else {
                            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp)
                        }
                    }
                }
            } else if (bundle != null) {
                val res = bundle ?: return@LazyColumn
                if (res.collections.isEmpty() && res.tracks.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                            Text("No ${res.filter.label.lowercase()} found for \"${res.query}\"", color = colors.muted, fontSize = 14.sp)
                        }
                    }
                }
                if (res.collections.isNotEmpty()) {
                    item {
                        val header = when (res.filter) {
                            SearchFilter.ARTISTS -> "Artists"
                            SearchFilter.ALBUMS -> "Albums"
                            SearchFilter.PLAYLISTS -> "Playlists"
                            else -> "Artists & Albums"
                        }
                        Text(
                            text = header,
                            color = colors.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    items(res.collections, key = { it.browseId }) { item ->
                        CollectionRow(item = item, onClick = { onOpenCollection(item) })
                    }
                }
                if (res.tracks.isNotEmpty()) {
                    item {
                        val header = if (res.filter == SearchFilter.VIDEOS) "Music Videos" else "Songs"
                        Text(
                            text = header,
                            color = colors.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    itemsIndexed(res.tracks, key = { _, t -> t.id }) { idx, t ->
                        TrackRow(
                            track = t,
                            isCurrent = t.id == currentTrackId,
                            onPlayNext = onPlayNext?.let { cb -> { cb(t) } },
                            onAddToQueue = onAddToQueue?.let { cb -> { cb(t) } },
                            onShare = onShareTrack?.let { cb -> { cb(t) } }
                        ) {
                            if (res.filter == SearchFilter.SONGS || res.filter == SearchFilter.TOP) {
                                onPlayRadio(t)
                            } else {
                                onPlayList(res.tracks, idx)
                            }
                        }
                    }
                }
            } else {
                // Empty query: Recent Searches + Spotify-style Browse All Grid
                if (recentSearches.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Text(
                                "Recent searches",
                                color = colors.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "Clear",
                                color = colors.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onClearRecentSearches)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(recentSearches, key = { it }) { term ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .liquidGlass(RoundedCornerShape(999.dp))
                                        .clickable { executeSearch(term) }
                                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.History, contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(term, color = colors.text, fontSize = 12.sp, maxLines = 1)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Remove",
                                        tint = colors.muted,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onRemoveRecentSearch(term) }
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        "Browse all",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
                    )
                }

                item {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    ) {
                        BROWSE_TILES.chunked(2).forEach { pair ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                pair.forEach { tile ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(82.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(
                                                        tile.startColor.copy(alpha = 0.86f),
                                                        tile.endColor.copy(alpha = 0.86f)
                                                    )
                                                )
                                            )
                                            .clickable { executeSearch(tile.query, SearchFilter.SONGS) }
                                            .padding(14.dp)
                                    ) {
                                        Text(
                                            text = tile.title,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.align(Alignment.TopStart)
                                        )
                                        Icon(
                                            Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.28f),
                                            modifier = Modifier
                                                .size(30.dp)
                                                .align(Alignment.BottomEnd)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
