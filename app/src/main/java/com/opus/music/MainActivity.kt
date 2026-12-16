package com.opus.music

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.opus.music.data.InnerTubeClient
import androidx.compose.ui.platform.LocalContext
import com.opus.music.BuildConfig
import com.opus.music.data.AppUpdateInfo
import com.opus.music.data.AppUpdater
import com.opus.music.data.SpotifyImporter
import com.opus.music.data.LibraryStore
import com.opus.music.data.LyricsRepository
import com.opus.music.model.Track
import com.opus.music.player.PlayerController
import com.opus.music.ui.screens.*
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.OpusTheme
import com.opus.music.ui.theme.liquidGlass
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var store: LibraryStore
    private lateinit var innerTube: InnerTubeClient
    private lateinit var player: PlayerController

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* media notification works either way */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Android 13+: without this the lock-screen / notification player controls never show up.
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Shared with the playback service, so the queue keeps working even if this Activity is destroyed.
        val app = application as OpusApp
        store = app.store
        innerTube = app.innerTube
        player = PlayerController(applicationContext, innerTube, store, LyricsRepository(innerTube.http), app.trackRegistry)

        setContent {
            val lib by store.state.collectAsState()
            val ui by player.ui.collectAsState()

            OpusTheme(themeMode = lib.settings.themeMode) {
                OpusMobileApp(
                    lib = lib,
                    ui = ui,
                    innerTube = innerTube,
                    store = store,
                    player = player
                )
            }
        }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

@Composable
private fun OpusMobileApp(
    lib: com.opus.music.model.LibraryData,
    ui: com.opus.music.player.PlayerUiState,
    innerTube: InnerTubeClient,
    store: LibraryStore,
    player: PlayerController
) {
    val colors = LocalOpusColors.current
    val scope = rememberCoroutineScope()

    var navTab by remember { mutableIntStateOf(0) } // 0=Home, 1=Explore, 2=Library, 3=Settings
    var query by remember { mutableStateOf("") }
    var quickPicks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searchResults by remember { mutableStateOf<List<Track>?>(null) }
    var feedLoading by remember { mutableStateOf(true) }
    var nowPlayingOpen by remember { mutableStateOf(false) }
    var showYtLogin by remember { mutableStateOf(false) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var showSaveToPlaylistDialog by remember { mutableStateOf(false) }
    var newPlName by remember { mutableStateOf("") }
    var openedPlaylistId by remember { mutableStateOf<String?>(null) }
    var showSpotifyDialog by remember { mutableStateOf(false) }
    var spotifyUrl by remember { mutableStateOf("") }
    var spotifyImporting by remember { mutableStateOf(false) }
    var spotifyStatus by remember { mutableStateOf("") }
    var spotifyProgress by remember { mutableFloatStateOf(0f) }
    val spotifyImporter = remember(innerTube) { SpotifyImporter(innerTube) }
    val appContext = LocalContext.current
    val appUpdater = remember { AppUpdater() }
    var pendingUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableFloatStateOf(0f) }
    var updateStatus by remember { mutableStateOf("") }

    var checkingUpdate by remember { mutableStateOf(false) }
    var updateMessage by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        if (lib.settings.autoUpdateCheck) {
            pendingUpdate = appUpdater.checkForUpdate()
        }
    }

    fun checkUpdatesNow() {
        scope.launch {
            checkingUpdate = true
            updateMessage = ""
            val upd = appUpdater.checkForUpdate()
            checkingUpdate = false
            if (upd != null) {
                pendingUpdate = upd
                updateMessage = "Update v${upd.version} available"
            } else {
                updateMessage = if (appUpdater.lastCheckFailed) {
                    "Couldn't reach GitHub – check your connection"
                } else {
                    "You're on the latest version"
                }
            }
        }
    }

    // Ids already shown on earlier refreshes (this session) so each refresh brings new songs.
    val shownPicks = remember { LinkedHashSet<String>() }

    fun loadQuickPicks() {
        scope.launch {
            feedLoading = true
            val recent = (listOfNotNull(ui.currentTrack?.id) + lib.history.take(25).map { it.id }).distinct()
            val picks = innerTube.fetchQuickPicks(
                cookies = lib.settings.ytCookies,
                recentIds = recent,
                likedIds = lib.liked.take(40).map { it.id },
                playedIds = lib.history.take(40).map { it.id }.toSet(),
                excludeIds = shownPicks.toSet(),
                limit = 12
            )
            if (picks.isNotEmpty()) {
                quickPicks = picks
                picks.forEach { shownPicks.add(it.id) }
                while (shownPicks.size > 150) shownPicks.remove(shownPicks.first())
            }
            feedLoading = false
        }
    }

    LaunchedEffect(lib.settings.ytCookies) {
        loadQuickPicks()
    }

    BackHandler(enabled = nowPlayingOpen || openedPlaylistId != null || searchResults != null) {
        when {
            nowPlayingOpen -> nowPlayingOpen = false
            openedPlaylistId != null -> openedPlaylistId = null
            else -> {
                searchResults = null
                query = ""
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
    ) {
        if (lib.settings.glowEnabled && ui.currentTrack != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AsyncImage(
                model = ui.currentTrack.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.25f
                        scaleY = 1.25f
                        alpha = if (colors.isDark) 0.14f else 0.08f
                    }
                    .blur(110.dp, BlurredEdgeTreatment.Unbounded)
            )
        }

        if (lib.settings.themeMode == 3) {
            ChristmasBackdrop()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            TopSearchHeader(
                query = query,
                onQueryChange = {
                    query = it
                    if (it.isBlank()) searchResults = null
                },
                onSearch = {
                    if (query.isNotBlank()) {
                        navTab = 0
                        scope.launch {
                            feedLoading = true
                            searchResults = innerTube.searchMusic(query, 25)
                            feedLoading = false
                        }
                    }
                },
                ytLinked = lib.settings.ytCookies.isNotBlank(),
                themeMode = lib.settings.themeMode,
                onToggleTheme = {
                    val next = (lib.settings.themeMode + 1) % 4
                    store.updateSettings { it.copy(themeMode = next) }
                    val name = when (next) {
                        1 -> "Light"
                        2 -> "Baby Pink"
                        3 -> "Christmas"
                        else -> "Dark"
                    }
                    player.showToast("Theme: $name")
                },
                onLinkYouTube = { showYtLogin = true }
            )

            val bottomPad = if (ui.currentTrack != null) 168.dp else 98.dp
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val activePl = openedPlaylistId?.let { pid -> lib.playlists.find { it.id == pid } }
                if (activePl != null) {
                    PlaylistDetailContent(
                        playlist = activePl,
                        currentTrackId = ui.currentTrack?.id,
                        onBack = { openedPlaylistId = null },
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onShufflePlay = { list ->
                            if (!player.ui.value.shuffle) player.toggleShuffle()
                            player.playList(list, list.indices.random())
                        },
                        onDeletePlaylist = {
                            store.deletePlaylist(activePl.id)
                            openedPlaylistId = null
                            player.showToast("Deleted '${activePl.name}'")
                        },
                        bottomPadding = bottomPad
                    )
                } else when (navTab) {
                    0 -> HomeFeedContent(
                        quickPicks = quickPicks,
                        searchResults = searchResults,
                        loading = feedLoading,
                        playlists = lib.playlists,
                        currentTrackId = ui.currentTrack?.id,
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onOpenPlaylist = { pl -> openedPlaylistId = pl.id },
                        onRefreshQuickPicks = { loadQuickPicks() },
                        onPlayRadio = { t -> player.playRadio(t) },
                        themeMode = lib.settings.themeMode,
                        bottomPadding = bottomPad
                    )
                    1 -> ExploreContent(
                        onPickMood = { q ->
                            query = q
                            navTab = 0
                            scope.launch {
                                feedLoading = true
                                searchResults = innerTube.searchMusic(q, 25)
                                feedLoading = false
                            }
                        },
                        bottomPadding = bottomPad
                    )
                    3 -> SettingsContent(
                        lib = lib,
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE,
                        checkingUpdate = checkingUpdate,
                        updateMessage = updateMessage,
                        installAllowed = appUpdater.canInstallPackages(appContext),
                        onCheckUpdate = { checkUpdatesNow() },
                        onOpenInstallPermission = { appUpdater.openInstallPermissionSettings(appContext) },
                        onSetTheme = { mode ->
                            store.updateSettings { it.copy(themeMode = mode) }
                        },
                        onUpdateSettings = { transform -> store.updateSettings(transform) },
                        onLinkYouTube = { showYtLogin = true },
                        onUnlinkYouTube = {
                            store.updateSettings { it.copy(ytCookies = "") }
                            player.showToast("YouTube unlinked")
                        },
                        onClearHistory = {
                            store.clearHistory()
                            player.showToast("History cleared")
                        },
                        onClearDownloads = {
                            store.clearDownloads()
                            player.showToast("Downloads deleted")
                        },
                        bottomPadding = bottomPad
                    )
                    2 -> LibraryContent(
                        lib = lib,
                        currentTrackId = ui.currentTrack?.id,
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onOpenPlaylist = { pl -> openedPlaylistId = pl.id },
                        onCreatePlaylist = { showNewPlaylistDialog = true },
                        onImportSpotify = {
                            spotifyUrl = ""
                            spotifyStatus = ""
                            spotifyProgress = 0f
                            showSpotifyDialog = true
                        },
                        bottomPadding = bottomPad
                    )
                }
            }
        }

        // Bottom floating Liquid Glass Mini-Player + Floating Liquid Glass Navigation Dock
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ui.currentTrack?.let { cur ->
                val dur = ui.durationMs.coerceAtLeast(1L)
                val prog = (ui.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(RoundedCornerShape(18.dp), alphaBoost = 1.05f)
                        .clickable { nowPlayingOpen = true }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        AsyncImage(
                            model = cur.thumbnail,
                            contentDescription = cur.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(9.dp))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cur.title, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(cur.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { player.togglePlayPause() }, modifier = Modifier.size(38.dp)) {
                            Icon(
                                imageVector = if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play/Pause",
                                tint = colors.text
                            )
                        }
                        IconButton(onClick = { player.playNext() }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = colors.text)
                        }
                    }
                    // Glowing crimson progress hairline along the bottom of the mini-player
                    Box(Modifier.fillMaxWidth().height(2.5.dp).background(colors.glassRim)) {
                        Box(Modifier.fillMaxWidth(prog).fillMaxHeight().background(colors.accent))
                    }
                }
            }

            // Floating Liquid Glass Bottom Navigation Dock
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .liquidGlass(RoundedCornerShape(999.dp), alphaBoost = 1.08f)
                    .padding(horizontal = 8.dp)
            ) {
                listOf(
                    Triple(0, "Home", Icons.Rounded.Home),
                    Triple(1, "Explore", Icons.Rounded.Explore),
                    Triple(2, "Library", Icons.Rounded.LibraryMusic),
                    Triple(3, "Settings", Icons.Rounded.Settings)
                ).forEach { (idx, label, icon) ->
                    val sel = navTab == idx
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (sel) colors.glassTop else Color.Transparent)
                            .clickable {
                                openedPlaylistId = null
                                navTab = idx
                                if (idx == 0) {
                                    searchResults = null
                                    query = ""
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(icon, contentDescription = label, tint = if (sel) colors.accent else colors.muted, modifier = Modifier.size(21.dp))
                        Text(label, color = if (sel) colors.accent else colors.muted, fontSize = 11.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }

        // Smooth animated Now Playing Full-Screen Overlay
        AnimatedVisibility(
            visible = nowPlayingOpen && ui.currentTrack != null,
            enter = slideInVertically(tween(360)) { it / 2 } + fadeIn(tween(300)),
            exit = slideOutVertically(tween(300)) { it / 2 } + fadeOut(tween(240))
        ) {
            NowPlayingSheet(
                ui = ui,
                lib = lib,
                player = player,
                onClose = { nowPlayingOpen = false },
                onOpenSavePlaylist = { showSaveToPlaylistDialog = true }
            )
        }

        // Toast pill
        ui.toastMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp)
                    .liquidGlass(RoundedCornerShape(999.dp), alphaBoost = 1.2f)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(msg, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }

    if (showYtLogin) {
        YouTubeLoginDialog(
            onCookiesCaptured = { cookies ->
                store.updateSettings { it.copy(ytCookies = cookies) }
                showYtLogin = false
                player.showToast("YouTube Music linked! Refreshing Quick picks…")
            },
            onDismiss = { showYtLogin = false }
        )
    }

    if (showNewPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false },
            title = { Text("New Playlist") },
            text = {
                OutlinedTextField(
                    value = newPlName,
                    onValueChange = { newPlName = it },
                    placeholder = { Text("Playlist name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPlName.isNotBlank()) {
                        store.createPlaylist(newPlName)
                        newPlName = ""
                    }
                    showNewPlaylistDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylistDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSaveToPlaylistDialog && ui.currentTrack != null) {
        val cur = ui.currentTrack
        AlertDialog(
            onDismissRequest = { showSaveToPlaylistDialog = false },
            title = { Text("Save to playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (lib.playlists.isEmpty()) {
                        Text("No playlists yet. Create one below:")
                    }
                    lib.playlists.forEach { pl ->
                        TextButton(onClick = {
                            store.addTrackToPlaylist(pl.id, cur)
                            showSaveToPlaylistDialog = false
                            player.showToast("Added to ${pl.name}")
                        }) { Text(pl.name) }
                    }
                    OutlinedTextField(
                        value = newPlName,
                        onValueChange = { newPlName = it },
                        placeholder = { Text("Or create new playlist…") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPlName.isNotBlank()) {
                        store.createPlaylist(newPlName, cur)
                        player.showToast("Saved to $newPlName")
                        newPlName = ""
                    }
                    showSaveToPlaylistDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveToPlaylistDialog = false }) { Text("Close") }
            }
        )
    }

    if (showSpotifyDialog) {
        AlertDialog(
            onDismissRequest = { if (!spotifyImporting) showSpotifyDialog = false },
            title = { Text("Transfer Spotify Playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Paste any public Spotify playlist link (open.spotify.com/playlist/… or spotify.link/…).",
                        fontSize = 13.sp,
                        color = colors.muted
                    )
                    OutlinedTextField(
                        value = spotifyUrl,
                        onValueChange = { spotifyUrl = it },
                        placeholder = { Text("https://open.spotify.com/playlist/…") },
                        singleLine = true,
                        enabled = !spotifyImporting,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (spotifyImporting) {
                        if (spotifyProgress > 0f) {
                            LinearProgressIndicator(
                                progress = { spotifyProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (spotifyStatus.isNotBlank()) {
                        Text(spotifyStatus, fontSize = 12.sp, color = colors.muted)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !spotifyImporting && spotifyUrl.isNotBlank(),
                    onClick = {
                        spotifyImporting = true
                        spotifyProgress = 0f
                        spotifyStatus = "Starting import…"
                        scope.launch {
                            val res = spotifyImporter.importPlaylist(spotifyUrl) { done, total, label ->
                                scope.launch {
                                    spotifyStatus = label
                                    spotifyProgress = if (total > 0) done.toFloat() / total.toFloat() else 0f
                                }
                            }
                            spotifyImporting = false
                            res.onSuccess { imported ->
                                store.createPlaylistWithTracks(imported.playlistName, imported.tracks)
                                showSpotifyDialog = false
                                player.showToast("Imported '${imported.playlistName}' (${imported.tracks.size}/${imported.totalFound} tracks)")
                            }.onFailure { err ->
                                spotifyStatus = err.message ?: "Import failed"
                            }
                        }
                    }
                ) { Text(if (spotifyImporting) "Importing…" else "Import") }
            },
            dismissButton = {
                TextButton(
                    enabled = !spotifyImporting,
                    onClick = { showSpotifyDialog = false }
                ) { Text("Cancel") }
            }
        )
    }

    pendingUpdate?.let { upd ->
        AlertDialog(
            onDismissRequest = { if (!updateDownloading) pendingUpdate = null },
            title = { Text("Update Available (v${upd.version})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        upd.releaseNotes.take(400),
                        fontSize = 13.sp,
                        color = colors.muted
                    )
                    if (updateDownloading) {
                        if (updateProgress > 0f) {
                            LinearProgressIndicator(
                                progress = { updateProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (updateStatus.isNotBlank()) {
                        Text(updateStatus, fontSize = 12.sp, color = colors.muted)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !updateDownloading,
                    onClick = {
                        if (!appUpdater.canInstallPackages(appContext)) {
                            updateStatus = "Allow 'Install unknown apps' for Opus, then tap Update Now again."
                            appUpdater.openInstallPermissionSettings(appContext)
                            return@TextButton
                        }
                        updateDownloading = true
                        updateProgress = 0f
                        updateStatus = "Downloading Opus v${upd.version}…"
                        scope.launch {
                            val res = appUpdater.downloadApk(appContext, upd) { done, total ->
                                scope.launch {
                                    if (total > 0L) {
                                        updateProgress = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                        val mbDone = "%.1f".format(done / (1024f * 1024f))
                                        val mbTot = "%.1f".format(total / (1024f * 1024f))
                                        updateStatus = "Downloading $mbDone / $mbTot MB…"
                                    }
                                }
                            }
                            updateDownloading = false
                            res.onSuccess { apkFile ->
                                pendingUpdate = null
                                appUpdater.launchApkInstaller(appContext, apkFile)
                            }.onFailure { err ->
                                updateStatus = err.message ?: "Download failed"
                            }
                        }
                    }
                ) { Text(if (updateDownloading) "Downloading…" else "Update Now") }
            },
            dismissButton = {
                TextButton(
                    enabled = !updateDownloading,
                    onClick = { pendingUpdate = null }
                ) { Text("Later") }
            }
        )
    }
}

@Composable
private fun ChristmasBackdrop() {
    val transition = rememberInfiniteTransition(label = "christmasSnow")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "snowProgress"
    )
    // Deterministic snowflake seeds (xFrac, yOffset, radiusDp, speedMult, alpha)
    val flakes = remember {
        List(28) { i ->
            val h1 = ((i * 73 + 19) % 100) / 100f
            val h2 = ((i * 41 + 7) % 100) / 100f
            val r = 1.6f + (i % 4) * 0.85f
            val spd = 1f + (i % 3) * 0.5f
            val a = 0.22f + (i % 5) * 0.09f
            floatArrayOf(h1, h2, r, spd, a)
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        // Subtle festive bokeh glow: warm crimson top-left + champagne gold top-right
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x2EE63946), Color.Transparent),
                center = Offset(size.width * 0.14f, size.height * 0.10f),
                radius = size.width * 0.72f
            ),
            radius = size.width * 0.72f,
            center = Offset(size.width * 0.14f, size.height * 0.10f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x26FFD166), Color.Transparent),
                center = Offset(size.width * 0.88f, size.height * 0.18f),
                radius = size.width * 0.65f
            ),
            radius = size.width * 0.65f,
            center = Offset(size.width * 0.88f, size.height * 0.18f)
        )
        // Gentle drifting snow
        for (f in flakes) {
            val yFrac = (f[1] + progress * f[3]) % 1f
            val drift = kotlin.math.sin((yFrac * 6.283185f) + f[0] * 12f) * 18f
            val x = (f[0] * size.width + drift).coerceIn(0f, size.width)
            val y = yFrac * size.height
            drawCircle(
                color = Color.White.copy(alpha = f[4]),
                radius = f[2] * density,
                center = Offset(x, y)
            )
        }
    }
}
