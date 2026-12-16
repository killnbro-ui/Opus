package com.opus.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import java.io.File
import java.io.FileOutputStream
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.opus.music.ui.components.LocalLiquidBackdrop
import com.opus.music.ui.components.simpmusicLiquidGlass
import com.opus.music.data.AppUpdateInfo
import com.opus.music.data.AppUpdater
import com.opus.music.data.HomeFeedState
import com.opus.music.data.HomeMoodChip
import com.opus.music.data.HomeRepository
import com.opus.music.data.InnerTubeClient
import com.opus.music.data.LibraryStore
import com.opus.music.data.ListenTogetherManager
import com.opus.music.data.LyricsRepository
import com.opus.music.data.SearchEngine
import com.opus.music.data.SpotifyImporter
import com.opus.music.model.BrowseItem
import com.opus.music.model.LibraryData
import com.opus.music.model.Track
import com.opus.music.player.PlayerController
import com.opus.music.player.PlayerUiState
import com.opus.music.ui.components.OpusTopBar
import com.opus.music.ui.screens.*
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.OpusTheme
import com.opus.music.ui.theme.liquidGlass
import kotlinx.coroutines.launch
import java.util.Calendar

class MainActivity : ComponentActivity() {
    private lateinit var store: LibraryStore
    private lateinit var innerTube: InnerTubeClient
    private lateinit var player: PlayerController

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* media notification works either way */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val app = application as OpusApp
        store = app.store
        innerTube = app.innerTube
        player = app.playerController

        setContent {
            val lib by store.state.collectAsState()
            val ui by player.ui.collectAsState()

            OpusTheme(themeMode = lib.settings.themeMode, customAccentHex = lib.settings.accentColorHex) {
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
        // Keep OpusApp.playerController alive so sleep timer & SponsorBlock keep working in background
        super.onDestroy()
    }
}

private fun homeGreeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Late night"
    }
}

@Composable
private fun OpusMobileApp(
    lib: LibraryData,
    ui: PlayerUiState,
    innerTube: InnerTubeClient,
    store: LibraryStore,
    player: PlayerController
) {
    val colors = LocalOpusColors.current
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current

    // Segregated logic engines
    val searchEngine = remember(innerTube) { SearchEngine(innerTube) }
    val homeRepo = remember(innerTube, searchEngine) { HomeRepository(innerTube, searchEngine) }
    val spotifyImporter = remember(innerTube) { SpotifyImporter(innerTube) }
    val appUpdater = remember { AppUpdater() }
    var showSplash by remember { mutableStateOf(true) }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                // Remove old avatar files so Coil always loads fresh
                appContext.filesDir.listFiles()?.filter { it.name.startsWith("profile_avatar_") }?.forEach { it.delete() }
                val dest = File(appContext.filesDir, "profile_avatar_${System.currentTimeMillis()}.jpg")
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { out -> input.copyTo(out) }
                }
                if (dest.exists() && dest.length() > 0L) {
                    store.updateSettings { it.copy(profileAvatarPath = dest.absolutePath) }
                    player.showToast("Profile picture updated")
                }
            } catch (_: Exception) {
                player.showToast("Could not load selected image")
            }
        }
    }

    val localAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                var count = 0
                store.downloadsDir.mkdirs()
                for (uri in uris) {
                    try {
                        var displayName: String? = null
                        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) displayName = c.getString(0)
                        }
                        val cleanName = displayName?.trim().orEmpty()
                        val dotIdx = cleanName.lastIndexOf('.')
                        val ext = if (dotIdx > 0 && dotIdx < cleanName.length - 1) {
                            cleanName.substring(dotIdx + 1).lowercase().filter { it.isLetterOrDigit() }.ifBlank { "mp3" }
                        } else "mp3"
                        val baseName = if (dotIdx > 0) cleanName.substring(0, dotIdx) else cleanName.ifBlank { "Imported Audio" }
                        val id = "local_" + UUID.randomUUID().toString().replace("-", "").take(10)
                        val dest = File(store.downloadsDir, "$id.$ext")
                        appContext.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(dest).use { out -> input.copyTo(out) }
                        }
                        if (!dest.exists() || dest.length() <= 0L) continue

                        var title = baseName
                        var artist = "Local Audio"
                        var durSec = 0L
                        var thumbUri = ""
                        val mmr = MediaMetadataRetriever()
                        try {
                            mmr.setDataSource(dest.absolutePath)
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                                ?.trim()?.takeIf { it.isNotBlank() }?.let { title = it }
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                                ?.trim()?.takeIf { it.isNotBlank() }?.let { artist = it }
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                ?.toLongOrNull()?.let { durSec = (it / 1000L).coerceAtLeast(0L) }
                            mmr.embeddedPicture?.let { picBytes ->
                                if (picBytes.isNotEmpty()) {
                                    val artFile = File(store.downloadsDir, "${id}_art.jpg")
                                    FileOutputStream(artFile).use { it.write(picBytes) }
                                    thumbUri = Uri.fromFile(artFile).toString()
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            try { mmr.release() } catch (_: Exception) {}
                        }

                        store.addDownload(
                            Track(
                                id = id,
                                title = title,
                                channel = artist,
                                durationSec = durSec,
                                durationStr = InnerTubeClient.formatDuration(durSec),
                                thumbnail = thumbUri,
                                localFile = dest.absolutePath
                            )
                        )
                        count++
                    } catch (_: Exception) {
                    }
                }
                count
            }
            if (imported > 0) {
                player.showToast("Imported $imported audio file${if (imported == 1) "" else "s"}")
            } else {
                player.showToast("Could not import selected audio")
            }
        }
    }

    fun shareTrackLink(track: Track) {
        if (track.id.startsWith("local_")) {
            player.showToast("Local audio files don't have a YouTube Music link")
            return
        }
        val url = "https://music.youtube.com/watch?v=${track.id}"
        val text = if (track.channel.isNotBlank()) "${track.title} – ${track.channel}\n$url" else "${track.title}\n$url"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, track.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            appContext.startActivity(Intent.createChooser(sendIntent, "Share song"))
        } catch (_: Exception) {
            player.showToast("No app available to share")
        }
    }
    val listenTogether = remember(innerTube) { ListenTogetherManager(innerTube.http) }
    val roomState by listenTogether.state.collectAsState()
    var listenTogetherOpen by remember { mutableStateOf(false) }
    var userSheetOpen by remember { mutableStateOf(false) }

    DisposableEffect(listenTogether) {
        listenTogether.onToast = { msg -> player.showToast(msg) }
        listenTogether.onRemoteSync = { payload ->
            scope.launch {
                val curTrack = player.ui.value.currentTrack
                if (curTrack?.id != payload.track.id) {
                    player.playList(listOf(payload.track), 0)
                    if (payload.positionMs > 3000L) {
                        kotlinx.coroutines.delay(1400L)
                        player.seekTo(payload.positionMs)
                    }
                } else {
                    if (kotlin.math.abs(player.ui.value.positionMs - payload.positionMs) > 3000L) {
                        player.seekTo(payload.positionMs)
                    }
                    if (player.ui.value.isPlaying != payload.isPlaying) {
                        player.togglePlayPause()
                    }
                }
            }
        }
        onDispose {
            listenTogether.onToast = null
            listenTogether.onRemoteSync = null
            listenTogether.leaveRoom()
        }
    }

    // Broadcast host playback changes to connected Listen Together room
    LaunchedEffect(roomState.inRoom, roomState.isHost, ui.currentTrack?.id, ui.isPlaying, ui.positionMs / 3000L) {
        if (roomState.inRoom && roomState.isHost) {
            listenTogether.broadcastPlayback(ui.currentTrack, ui.isPlaying, ui.positionMs)
        }
    }

    // Navigation: 0=Home, 1=Search, 2=Library, 3=Settings (Spotify / SimpMusic layout)
    var navTab by rememberSaveable { mutableIntStateOf(0) }
    var navDirection by remember { mutableIntStateOf(1) }
    // Persist the tab stack across rotation/activity recreation. Keep it bounded just like
    // the in-memory stack so malformed restored state cannot grow without limit.
    val tabHistory = rememberSaveable(
        saver = listSaver<SnapshotStateList<Int>, Int>(
            save = { it.takeLast(16) },
            restore = { restored -> restored.filter { it in 0..3 }.toMutableStateList() }
        )
    ) { mutableStateListOf<Int>() }
    var closeLibraryBucketSignal by remember { mutableIntStateOf(0) }
    var selectedMood by remember { mutableStateOf(HomeRepository.DEFAULT_MOODS.first()) }
    var homeFeed by remember { mutableStateOf(HomeFeedState()) }
    var feedLoading by remember { mutableStateOf(true) }

    // Detail overlays
    var nowPlayingOpen by remember { mutableStateOf(false) }
    var openedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var openedCollection by rememberSaveable(
        stateSaver = listSaver<BrowseItem?, String>(
            save = { item -> item?.let { listOf(it.browseId, it.title, it.subtitle, it.thumbnail, it.kind) } ?: emptyList() },
            restore = { values ->
                if (values.size == 5) BrowseItem(
                    browseId = values[0], title = values[1], subtitle = values[2],
                    thumbnail = values[3], kind = values[4]
                ) else null
            }
        )
    ) { mutableStateOf(null) }
    var collectionTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var collectionLoading by remember { mutableStateOf(false) }
    var libraryBucketOpen by rememberSaveable { mutableStateOf(false) }

    // Dialog states
    var showYtLogin by remember { mutableStateOf(false) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var showSaveToPlaylistDialog by remember { mutableStateOf(false) }
    var newPlName by remember { mutableStateOf("") }
    var showSpotifyDialog by remember { mutableStateOf(false) }
    var spotifyUrl by remember { mutableStateOf("") }
    var spotifyImporting by remember { mutableStateOf(false) }
    var spotifyStatus by remember { mutableStateOf("") }
    var spotifyProgress by remember { mutableFloatStateOf(0f) }

    // Auto-updater states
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
                    val detail = appUpdater.lastErrorDetail
                    if (detail.isNotBlank()) "Couldn't reach GitHub ($detail)" else "Couldn't reach GitHub – check your connection"
                } else {
                    "You're on the latest version"
                }
            }
        }
    }

    fun loadHomeFeed(mood: HomeMoodChip = selectedMood) {
        selectedMood = mood
        scope.launch {
            feedLoading = true
            val next = homeRepo.loadHome(mood, lib, ui.currentTrack?.id)
            homeFeed = next.copy(
                moods = if (mood.id == "all" && next.moods.isNotEmpty()) next.moods else homeFeed.moods
            )
            feedLoading = false
        }
    }

    fun openBrowseCollection(item: BrowseItem) {
        navDirection = 1
        openedCollection = item
        collectionTracks = emptyList()
        collectionLoading = true
        scope.launch {
            collectionTracks = searchEngine.browseCollection(item, lib.settings.ytCookies)
            collectionLoading = false
        }
    }

    // A restored collection detail has its identity saved, but its transient track list does
    // not. Re-fetch it after activity recreation instead of showing an empty detail page.
    LaunchedEffect(openedCollection?.browseId, lib.settings.ytCookies) {
        val item = openedCollection ?: return@LaunchedEffect
        if (collectionTracks.isEmpty() && !collectionLoading) {
            collectionLoading = true
            try {
                collectionTracks = searchEngine.browseCollection(item, lib.settings.ytCookies)
            } finally {
                collectionLoading = false
            }
        }
    }

    LaunchedEffect(lib.settings.ytCookies) {
        loadHomeFeed(selectedMood)
    }

    fun switchTab(target: Int) {
        navDirection = 1
        openedPlaylistId = null
        openedCollection = null
        if (navTab == 2 && libraryBucketOpen) {
            closeLibraryBucketSignal++
        }
        if (target != navTab) {
            if (tabHistory.lastOrNull() != navTab) {
                tabHistory.add(navTab)
            }
            if (tabHistory.size > 16) tabHistory.removeAt(0)
            navTab = target
        }
    }

    fun navigateBack(): Boolean {
        navDirection = -1
        return when {
            userSheetOpen -> { userSheetOpen = false; true }
            listenTogetherOpen -> { listenTogetherOpen = false; true }
            nowPlayingOpen -> { nowPlayingOpen = false; true }
            openedCollection != null -> { openedCollection = null; true }
            openedPlaylistId != null -> { openedPlaylistId = null; true }
            navTab == 2 && libraryBucketOpen -> { closeLibraryBucketSignal++; true }
            tabHistory.isNotEmpty() -> {
                navTab = tabHistory.removeAt(tabHistory.lastIndex)
                true
            }
            else -> false
        }
    }

    BackHandler(
        enabled = userSheetOpen || listenTogetherOpen || nowPlayingOpen ||
            openedCollection != null || openedPlaylistId != null ||
            (navTab == 2 && libraryBucketOpen) || tabHistory.isNotEmpty()
    ) {
        navigateBack()
    }

    val jumpBackIn = remember(lib.history, lib.liked) { homeRepo.jumpBackIn(lib) }
    val topTitle = when (navTab) {
        0 -> homeGreeting()
        1 -> "Search"
        2 -> "Your Library"
        else -> "Settings"
    }

    val hazeState = remember { HazeState() }
    val liquidBackdrop = rememberLayerBackdrop {
        drawRect(colors.bg)
        drawContent()
    }
    val haptic = LocalHapticFeedback.current
    val lgEnabled = lib.settings.liquidGlassEnabled
    val lgTint = lib.settings.liquidGlassTint
    val frostedGlassStyle = remember(colors.isDark, colors.bg) {
        HazeStyle(
            backgroundColor = colors.bg,
            tints = listOf(HazeTint(color = colors.bg.copy(alpha = if (colors.isDark) 0.54f else 0.64f))),
            blurRadius = 24.dp,
            noiseFactor = 0.22f
        )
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
                        alpha = if (lib.settings.themeMode == 3) 0.07f else if (colors.isDark) 0.14f else 0.08f
                    }
                    .blur(110.dp, BlurredEdgeTreatment.Unbounded)
            )
        }

        val isFullBleedDetail = openedCollection != null || openedPlaylistId != null || (navTab == 2 && libraryBucketOpen)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(liquidBackdrop)
                .haze(state = hazeState)
                .then(if (isFullBleedDetail) Modifier else Modifier.statusBarsPadding())
        ) {
            if (!isFullBleedDetail) OpusTopBar(
                title = topTitle,
                ytLinked = lib.settings.ytCookies.isNotBlank(),
                themeMode = lib.settings.themeMode,
                onCreatePlaylist = { showNewPlaylistDialog = true },
                onToggleTheme = {
                    val next = (lib.settings.themeMode + 1) % 4
                    store.updateSettings { it.copy(themeMode = next) }
                    val name = when (next) {
                        1 -> "Light"
                        2 -> "Baby Pink"
                        3 -> "AMOLED"
                        else -> "Dark"
                    }
                    player.showToast("Theme: $name")
                },
                onLinkYouTube = {
                    if (lib.settings.ytCookies.isNotBlank()) {
                        player.showToast("YouTube Music already linked (manage in Settings)")
                    } else {
                        showYtLogin = true
                    }
                },
                onGoHome = {
                    userSheetOpen = true
                },
                onOpenListenTogether = { listenTogetherOpen = true },
                listenTogetherConnected = roomState.inRoom,
                profileAvatarPath = lib.settings.profileAvatarPath
            )

            val bottomPad = if (ui.currentTrack != null) 168.dp else 98.dp
            val swipeBackThresholdPx = with(LocalDensity.current) { 80.dp.toPx() }
            val canSwipeBack = !nowPlayingOpen && !listenTogetherOpen && !userSheetOpen &&
                (openedCollection != null || openedPlaylistId != null || (navTab == 2 && libraryBucketOpen) || tabHistory.isNotEmpty())
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(canSwipeBack, navTab, openedCollection, openedPlaylistId, libraryBucketOpen, tabHistory.size) {
                        if (!canSwipeBack) return@pointerInput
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
                                if (!triggered && totalDx > swipeBackThresholdPx && totalDx > kotlin.math.abs(totalDy) * 1.35f) {
                                    triggered = true
                                    change.consume()
                                    if (navigateBack()) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    break
                                }
                            }
                        }
                    }
            ) {
                val activeCollection = openedCollection
                val activePl = openedPlaylistId?.let { pid -> lib.playlists.find { it.id == pid } }
                val navPageKey = Triple<String?, String?, Int>(activeCollection?.browseId, activePl?.id, navTab)
                AnimatedContent(
                    targetState = navPageKey,
                    transitionSpec = {
                        val dir = navDirection
                        (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { w -> dir * (w / 5) } +
                            fadeIn(tween(230)))
                            .togetherWith(
                                slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { w -> -dir * (w / 6) } +
                                    fadeOut(tween(180))
                            )
                    },
                    label = "opus_page_transition"
                ) { (colId, plId, curTab) ->
                    val curCollection = if (colId != null) activeCollection else null
                    val curPl = if (plId != null) activePl else null
                if (curCollection != null) {
                    BrowseCollectionContent(
                        item = curCollection,
                        tracks = collectionTracks,
                        loading = collectionLoading,
                        currentTrackId = ui.currentTrack?.id,
                        themeMode = lib.settings.themeMode,
                        onBack = { openedCollection = null },
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onShufflePlay = { list ->
                            if (!player.ui.value.shuffle) player.toggleShuffle()
                            player.playList(list, list.indices.random())
                        },
                        onSaveAsPlaylist = { name, tracks ->
                            store.createPlaylistWithTracks(name, tracks)
                            player.showToast("Saved '$name' to Library")
                        },
                        onDownloadAll = { tracks -> player.downloadPlaylist(tracks) },
                        downloadProgress = ui.playlistDownloadProgress,
                        onPlayNext = { t -> player.playNextInQueue(t) },
                        onAddToQueue = { t -> player.addToQueue(t) },
                        onShareTrack = { t -> shareTrackLink(t) },
                        bottomPadding = bottomPad
                    )
                } else if (curPl != null) {
                    PlaylistDetailContent(
                        playlist = curPl,
                        currentTrackId = ui.currentTrack?.id,
                        onBack = { openedPlaylistId = null },
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onShufflePlay = { list ->
                            if (!player.ui.value.shuffle) player.toggleShuffle()
                            player.playList(list, list.indices.random())
                        },
                        onDeletePlaylist = {
                            store.deletePlaylist(curPl.id)
                            openedPlaylistId = null
                            player.showToast("Deleted '${curPl.name}'")
                        },
                        onDownloadAll = { tracks -> player.downloadPlaylist(tracks) },
                        downloadProgress = ui.playlistDownloadProgress,
                        onPlayNext = { t -> player.playNextInQueue(t) },
                        onAddToQueue = { t -> player.addToQueue(t) },
                        onShareTrack = { t -> shareTrackLink(t) },
                        bottomPadding = bottomPad
                    )
                } else when (curTab) {
                    0 -> HomeFeedContent(
                        moods = homeFeed.moods,
                        selectedMood = selectedMood,
                        onSelectMood = { mood -> loadHomeFeed(mood) },
                        jumpBackIn = jumpBackIn,
                        quickPicks = homeFeed.quickPicks,
                        shelves = homeFeed.shelves,
                        loading = feedLoading,
                        playlists = lib.playlists,
                        currentTrackId = ui.currentTrack?.id,
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onOpenPlaylist = { pl -> openedPlaylistId = pl.id },
                        onOpenCollection = { item -> openBrowseCollection(item) },
                        onRefreshQuickPicks = { loadHomeFeed(selectedMood) },
                        onPlayRadio = { t -> player.playRadio(t) },
                        themeMode = lib.settings.themeMode,
                        bottomPadding = bottomPad
                    )
                    1 -> SearchScreen(
                        searchEngine = searchEngine,
                        cookies = lib.settings.ytCookies,
                        recentSearches = lib.recentSearches,
                        currentTrackId = ui.currentTrack?.id,
                        themeMode = lib.settings.themeMode,
                        onAddRecentSearch = { store.addRecentSearch(it) },
                        onRemoveRecentSearch = { store.removeRecentSearch(it) },
                        onClearRecentSearches = { store.clearRecentSearches() },
                        onPlayList = { list, idx -> player.playList(list, idx) },
                        onPlayRadio = { t -> player.playRadio(t) },
                        onOpenCollection = { item -> openBrowseCollection(item) },
                        onPlayNext = { t -> player.playNextInQueue(t) },
                        onAddToQueue = { t -> player.addToQueue(t) },
                        onShareTrack = { t -> shareTrackLink(t) },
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
                        onOpenListenTogether = { listenTogetherOpen = true },
                        onBucketOpenChange = { libraryBucketOpen = it },
                        closeBucketSignal = closeLibraryBucketSignal,
                        onDownloadAll = { tracks -> player.downloadPlaylist(tracks) },
                        downloadProgress = ui.playlistDownloadProgress,
                        onPlayNext = { t -> player.playNextInQueue(t) },
                        onAddToQueue = { t -> player.addToQueue(t) },
                        onRemoveDownloads = { ids ->
                            ids.forEach { store.removeDownload(it) }
                            player.showToast(if (ids.size == 1) "Deleted offline download" else "Deleted ${ids.size} offline downloads")
                        },
                        onImportLocalAudio = { localAudioPicker.launch(arrayOf("audio/*")) },
                        onShareTrack = { t -> shareTrackLink(t) },
                        bottomPadding = bottomPad
                    )
                    3 -> SettingsContent(
                        lib = lib,
                        versionName = OpusApp.VERSION_NAME,
                        versionCode = OpusApp.VERSION_CODE,
                        checkingUpdate = checkingUpdate,
                        updateMessage = updateMessage,
                        installAllowed = appUpdater.canInstallPackages(appContext),
                        onCheckUpdate = { checkUpdatesNow() },
                        onOpenInstallPermission = { appUpdater.openInstallPermissionSettings(appContext) },
                        onSetTheme = { mode ->
                            store.updateSettings { it.copy(themeMode = mode) }
                        },
                        onPickProfileAvatar = { avatarPicker.launch("image/*") },
                        onResetProfileAvatar = {
                            appContext.filesDir.listFiles()?.filter { it.name.startsWith("profile_avatar_") }?.forEach { it.delete() }
                            store.updateSettings { it.copy(profileAvatarPath = "") }
                            player.showToast("Reset to Opus logo")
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
                        sleepTimerLabel = ui.sleepTimerLabel,
                        onSetSleepTimer = { mins -> player.setSleepTimerMinutes(mins) },
                        onOpenSystemEqualizer = {
                            try {
                                val eqIntent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, appContext.packageName)
                                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                                    val sid = (appContext.applicationContext as? OpusApp)?.activeAudioSessionId ?: 0
                                    if (sid > 0) putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sid)
                                }
                                if (eqIntent.resolveActivity(appContext.packageManager) != null) {
                                    appContext.startActivity(eqIntent)
                                } else {
                                    player.showToast("No system equalizer app found on this device")
                                }
                            } catch (_: Throwable) {
                                player.showToast("Couldn't open system equalizer")
                            }
                        },
                        onClearDownloads = {
                            store.clearDownloads()
                            player.showToast("Downloads deleted")
                        },
                        onFeedback = { msg -> player.showToast(msg) },
                        bottomPadding = bottomPad
                    )
                }
                }
            }
        }

        // Bottom floating Liquid Glass Mini-Player + Spotify-style Floating Navigation Dock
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
                var miniDragX by remember { mutableFloatStateOf(0f) }
                var miniSwipeDir by remember { mutableIntStateOf(1) } // 1=next (left swipe), -1=prev (right swipe)
                val animMiniX by animateFloatAsState(
                    targetValue = (miniDragX * 0.45f).coerceIn(-72f, 72f),
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
                    label = "mini_drag_x"
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .simpmusicLiquidGlass(
                            backdrop = liquidBackdrop,
                            hazeState = hazeState,
                            hazeStyle = frostedGlassStyle,
                            shape = RoundedCornerShape(22.dp),
                            enabled = lgEnabled,
                            tintAmount = lgTint,
                            isCircular = false,
                            blurDp = 6f,
                            refractionHeightDp = 14f,
                            refractionAmountDp = 26f
                        )
                        .clip(RoundedCornerShape(22.dp))
                        .pointerInput(cur.id) {
                            detectHorizontalDragGestures(
                                onDragStart = { miniDragX = 0f },
                                onDragEnd = {
                                    if (miniDragX < -58f) {
                                        miniSwipeDir = 1
                                        player.playNext()
                                    } else if (miniDragX > 58f) {
                                        miniSwipeDir = -1
                                        player.playPrev()
                                    }
                                    miniDragX = 0f
                                },
                                onDragCancel = { miniDragX = 0f },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    miniDragX += dragAmount
                                }
                            )
                        }
                        .clickable { nowPlayingOpen = true }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        AnimatedContent(
                            targetState = cur,
                            transitionSpec = {
                                val dir = if (miniSwipeDir >= 0) 1 else -1
                                (slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { (it * 0.35f * dir).toInt() } +
                                    fadeIn(tween(180)))
                                    .togetherWith(
                                        slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { (-it * 0.35f * dir).toInt() } +
                                            fadeOut(tween(140))
                                    )
                            },
                            label = "mini_track_slide",
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer { translationX = animMiniX }
                        ) { shown ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                AsyncImage(
                                    model = shown.thumbnail,
                                    contentDescription = shown.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(42.dp).clip(RoundedCornerShape(9.dp))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(shown.title, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(shown.channel, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        IconButton(onClick = { player.togglePlayPause() }, modifier = Modifier.size(38.dp)) {
                            Icon(
                                imageVector = if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play/Pause",
                                tint = colors.text
                            )
                        }
                        IconButton(onClick = { miniSwipeDir = 1; player.playNext() }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = colors.text)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(2.5.dp).background(colors.glassRim)) {
                        Box(Modifier.fillMaxWidth(prog).fillMaxHeight().background(colors.accent))
                    }
                }
            }

            // SimpMusic-style Floating Liquid Glass Tab Capsule + Separate Circular Liquid Glass Search FAB
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val dockTabs = listOf(
                    Triple(0, "Home", Icons.Rounded.Home),
                    Triple(2, "Library", Icons.Rounded.LibraryMusic),
                    Triple(3, "Settings", Icons.Rounded.Settings)
                )
                val activeDockPos = dockTabs.indexOfFirst { it.first == navTab }
                BoxWithConstraints(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                        .simpmusicLiquidGlass(
                            backdrop = liquidBackdrop,
                            hazeState = hazeState,
                            hazeStyle = frostedGlassStyle,
                            shape = RoundedCornerShape(999.dp),
                            enabled = lgEnabled,
                            tintAmount = lgTint,
                            isCircular = false,
                            blurDp = 5f,
                            refractionHeightDp = 16f,
                            refractionAmountDp = 28f
                        )
                        .padding(4.dp)
                ) {
                    val density = LocalDensity.current
                    val slotWidth = maxWidth / dockTabs.size
                    val slotWidthPx = with(density) { slotWidth.toPx() }
                    val maxPillOffsetPx = (slotWidthPx * (dockTabs.size - 1)).coerceAtLeast(0f)

                    var isDraggingPill by remember { mutableStateOf(false) }
                    var dragPillPx by remember { mutableFloatStateOf(0f) }
                    var lastHapticSlot by remember { mutableIntStateOf(activeDockPos) }

                    val targetX = if (isDraggingPill) {
                        with(density) { dragPillPx.toDp() }
                    } else if (activeDockPos >= 0) {
                        slotWidth * activeDockPos
                    } else {
                        0.dp
                    }
                    val indicatorOffset by animateDpAsState(
                        targetValue = targetX,
                        animationSpec = if (isDraggingPill) spring(stiffness = 10000f) else spring(dampingRatio = 0.72f, stiffness = 340f),
                        label = "liquid_tab_pill"
                    )
                    val pillAlpha by animateFloatAsState(
                        targetValue = if (isDraggingPill || activeDockPos >= 0) 1f else 0f,
                        animationSpec = tween(180),
                        label = "liquid_tab_pill_alpha"
                    )
                    val isGliding = isDraggingPill || (activeDockPos >= 0 && kotlin.math.abs((indicatorOffset - (slotWidth * activeDockPos)).value) > 2f)
                    val pillScaleX by animateFloatAsState(
                        targetValue = if (isGliding) 1.07f else 1f,
                        animationSpec = spring(dampingRatio = 0.70f, stiffness = 420f),
                        label = "liquid_tab_pill_sx"
                    )
                    val pillScaleY by animateFloatAsState(
                        targetValue = if (isGliding) 1.04f else 1f,
                        animationSpec = spring(dampingRatio = 0.70f, stiffness = 420f),
                        label = "liquid_tab_pill_sy"
                    )

                    if (pillAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .offset(x = indicatorOffset)
                                .width(slotWidth)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    alpha = pillAlpha
                                    scaleX = pillScaleX
                                    scaleY = pillScaleY
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent.copy(alpha = if (isDraggingPill) 0.28f else 0.20f))
                                .border(0.75.dp, colors.accent.copy(alpha = if (isDraggingPill) 0.45f else 0.30f), RoundedCornerShape(999.dp))
                        )
                    }
                    val previewSlot = if (isDraggingPill && slotWidthPx > 0f) {
                        ((dragPillPx + slotWidthPx * 0.5f) / slotWidthPx).toInt().coerceIn(0, dockTabs.lastIndex)
                    } else {
                        activeDockPos
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(dockTabs.size, slotWidthPx, activeDockPos) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        isDraggingPill = true
                                        val startPx = if (activeDockPos >= 0) {
                                            activeDockPos * slotWidthPx
                                        } else {
                                            (offset.x - slotWidthPx * 0.5f).coerceIn(0f, maxPillOffsetPx)
                                        }
                                        dragPillPx = startPx
                                        lastHapticSlot = activeDockPos
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragPillPx = (dragPillPx + dragAmount).coerceIn(0f, maxPillOffsetPx)
                                        val curSlot = if (slotWidthPx > 0f) {
                                            ((dragPillPx + slotWidthPx * 0.5f) / slotWidthPx).toInt().coerceIn(0, dockTabs.lastIndex)
                                        } else 0
                                        if (curSlot != lastHapticSlot) {
                                            lastHapticSlot = curSlot
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    },
                                    onDragEnd = {
                                        val snappedSlot = if (slotWidthPx > 0f) {
                                            ((dragPillPx + slotWidthPx * 0.5f) / slotWidthPx).toInt().coerceIn(0, dockTabs.lastIndex)
                                        } else 0
                                        isDraggingPill = false
                                        switchTab(dockTabs[snappedSlot].first)
                                    },
                                    onDragCancel = {
                                        isDraggingPill = false
                                    }
                                )
                            }
                    ) {
                        dockTabs.forEachIndexed { slotIdx, (idx, label, icon) ->
                            val sel = if (isDraggingPill) previewSlot == slotIdx else navTab == idx
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        switchTab(idx)
                                    }
                            ) {
                                Icon(icon, contentDescription = label, tint = if (sel) colors.accent else colors.muted, modifier = Modifier.size(21.dp))
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = label,
                                    color = if (sel) colors.accent else colors.muted,
                                    fontSize = 11.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                        }
                    }
                }
                val searchSel = navTab == 1
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(60.dp)
                        .simpmusicLiquidGlass(
                            backdrop = liquidBackdrop,
                            hazeState = hazeState,
                            hazeStyle = frostedGlassStyle,
                            shape = CircleShape,
                            enabled = lgEnabled,
                            tintAmount = lgTint,
                            isCircular = true,
                            blurDp = 5f,
                            refractionHeightDp = 14f,
                            refractionAmountDp = 24f
                        )
                        .clip(CircleShape)
                        .background(if (searchSel) colors.accent.copy(alpha = 0.22f) else Color.Transparent, CircleShape)
                        .clickable {
                            switchTab(1)
                        }
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = "Search",
                        tint = if (searchSel) colors.accent else colors.text,
                        modifier = Modifier.size(25.dp)
                    )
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
                onOpenSavePlaylist = { showSaveToPlaylistDialog = true },
                onOpenListenTogether = { listenTogetherOpen = true },
                listenTogetherConnected = roomState.inRoom,
                onCyclePlayerStyle = {
                    val next = (lib.settings.playerStyle + 1) % 3
                    store.updateSettings { it.copy(playerStyle = next) }
                    val styleName = when (next) {
                        1 -> "M3 Expressive"
                        2 -> "Blur Glass"
                        else -> "Classic"
                    }
                    player.showToast("Player UI: $styleName")
                },
                onShareTrack = { t -> shareTrackLink(t) }
            )
        }

        // Listen Together Full-Screen Overlay
        AnimatedVisibility(
            visible = listenTogetherOpen,
            enter = slideInVertically(tween(320)) { it / 2 } + fadeIn(tween(260)),
            exit = slideOutVertically(tween(260)) { it / 2 } + fadeOut(tween(220))
        ) {
            ListenTogetherScreen(
                state = roomState,
                savedUsername = lib.settings.listenTogetherName,
                savedServerUrl = lib.settings.listenTogetherServer,
                onCreateRoom = { name, url ->
                    store.updateSettings { it.copy(listenTogetherName = name, listenTogetherServer = url) }
                    listenTogether.createRoom(name, url)
                },
                onJoinRoom = { code, name, url ->
                    store.updateSettings { it.copy(listenTogetherName = name, listenTogetherServer = url) }
                    listenTogether.joinRoom(code, name, url)
                },
                onLeaveRoom = { listenTogether.leaveRoom() },
                onSaveSettings = { name, url ->
                    store.updateSettings { it.copy(listenTogetherName = name, listenTogetherServer = url) }
                },
                onShowToast = { player.showToast(it) },
                onBack = { listenTogetherOpen = false }
            )
        }

        // User Profile & YouTube Account Quick Sheet (opened from top-left avatar button)
        AnimatedVisibility(
            visible = userSheetOpen,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180))
        ) {
            UserAccountSheet(
                lib = lib,
                onDismiss = { userSheetOpen = false },
                onLinkYouTube = {
                    userSheetOpen = false
                    showYtLogin = true
                },
                onUnlinkYouTube = {
                    store.updateSettings { it.copy(ytCookies = "") }
                    player.showToast("YouTube unlinked")
                },
                onPickAvatar = { avatarPicker.launch("image/*") },
                onResetAvatar = {
                    appContext.filesDir.listFiles()?.filter { it.name.startsWith("profile_avatar_") }?.forEach { it.delete() }
                    store.updateSettings { it.copy(profileAvatarPath = "") }
                    player.showToast("Reset to Opus logo")
                },
                onUpdateDisplayName = { newName ->
                    val clean = newName.trim().take(28)
                    store.updateSettings { it.copy(listenTogetherName = clean) }
                    player.showToast(if (clean.isNotBlank()) "Name set to $clean" else "Name reset")
                },
                onOpenListenTogether = {
                    userSheetOpen = false
                    listenTogetherOpen = true
                },
                onOpenLibrary = {
                    userSheetOpen = false
                    switchTab(2)
                },
                onOpenSettings = {
                    userSheetOpen = false
                    switchTab(3)
                }
            )
        }

        // Minimalistic Off-Black Gradient OPUS Startup Splash
        AnimatedVisibility(
            visible = showSplash,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(420))
        ) {
            OpusStartupSplash(onFinished = { showSplash = false })
        }

        // Toast pill
        ui.toastMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp)
                    .simpmusicLiquidGlass(
                        backdrop = liquidBackdrop,
                        hazeState = hazeState,
                        hazeStyle = frostedGlassStyle,
                        shape = RoundedCornerShape(999.dp),
                        enabled = lgEnabled,
                        tintAmount = (lgTint + 0.15f).coerceAtMost(1f),
                        isCircular = false,
                        blurDp = 8f,
                        refractionHeightDp = 10f,
                        refractionAmountDp = 18f
                    )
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
private fun OpusStartupSplash(onFinished: () -> Unit) {
    val alphaAnim = remember { Animatable(0f) }
    val scaleAnim = remember { Animatable(0.93f) }
    val spacingAnim = remember { Animatable(6f) }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.coroutineScope {
            launch { alphaAnim.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }
            launch { scaleAnim.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
            launch { spacingAnim.animateTo(14f, tween(680, easing = FastOutSlowInEasing)) }
        }
        kotlinx.coroutines.delay(480L)
        onFinished()
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF17171C),
                        Color(0xFF0E0E12),
                        Color(0xFF09090B)
                    )
                )
            )
    ) {
        Text(
            text = "OPUS",
            color = Color(0xFFF2F2F5).copy(alpha = alphaAnim.value),
            fontSize = 32.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = spacingAnim.value.sp,
            modifier = Modifier.graphicsLayer {
                scaleX = scaleAnim.value
                scaleY = scaleAnim.value
            }
        )
    }
}

@Composable
private fun UserAccountSheet(
    lib: LibraryData,
    onDismiss: () -> Unit,
    onLinkYouTube: () -> Unit,
    onUnlinkYouTube: () -> Unit,
    onPickAvatar: () -> Unit,
    onResetAvatar: () -> Unit,
    onUpdateDisplayName: (String) -> Unit,
    onOpenListenTogether: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = LocalOpusColors.current
    val settings = lib.settings
    val ytLinked = settings.ytCookies.isNotBlank()
    val customAvatar = settings.profileAvatarPath.takeIf { it.isNotBlank() && File(it).exists() }
    val displayName = settings.listenTogetherName.trim().ifBlank { "Opus User" }
    var editingName by remember { mutableStateOf(false) }
    var nameDraft by remember(settings.listenTogetherName) { mutableStateOf(settings.listenTogetherName) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(onClick = onDismiss)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(colors.surface)
                .border(1.dp, colors.glassRim, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Drag pill
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.muted.copy(alpha = 0.45f))
            )

            // Profile Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(58.dp)
                        .liquidGlass(CircleShape)
                        .clickable(onClick = onPickAvatar)
                ) {
                    if (customAvatar != null) {
                        AsyncImage(
                            model = File(customAvatar),
                            contentDescription = "Profile photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Person,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable {
                            nameDraft = settings.listenTogetherName
                            editingName = !editingName
                        }
                    ) {
                        Text(
                            displayName,
                            color = colors.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = "Edit name",
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            "Change photo",
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(onClick = onPickAvatar)
                        )
                        if (customAvatar != null) {
                            Text("·", color = colors.muted, fontSize = 12.sp)
                            Text(
                                "Reset",
                                color = colors.muted,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable(onClick = onResetAvatar)
                            )
                        }
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = colors.muted, modifier = Modifier.size(22.dp))
                }
            }

            if (editingName) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { if (it.length <= 28) nameDraft = it },
                        singleLine = true,
                        placeholder = { Text("Your display name", color = colors.muted, fontSize = 13.sp) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.accent)
                            .clickable {
                                onUpdateDisplayName(nameDraft)
                                editingName = false
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Text(
                            "Save",
                            color = if (colors.isDark) Color(0xFF0A0A0E) else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // YouTube Music Account Card
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(20.dp))
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (ytLinked) Color(0x2234D399) else colors.accent.copy(alpha = 0.16f))
                    ) {
                        Icon(
                            if (ytLinked) Icons.Rounded.CheckCircle else Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            tint = if (ytLinked) Color(0xFF34D399) else colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (ytLinked) "YouTube Music linked" else "Link YouTube Music",
                            color = colors.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (ytLinked) "Personalized Home mixes & playlists active" else "Sign in for personalized mixes, likes & playlists",
                            color = colors.muted,
                            fontSize = 12.sp
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (ytLinked) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.glassTop)
                                .clickable(onClick = onLinkYouTube)
                                .padding(vertical = 10.dp)
                        ) {
                            Text("Re-link account", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x28FF5A5F))
                                .clickable(onClick = onUnlinkYouTube)
                                .padding(vertical = 10.dp)
                        ) {
                            Text("Unlink", color = Color(0xFFFF6B70), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent)
                                .clickable(onClick = onLinkYouTube)
                                .padding(vertical = 11.dp)
                        ) {
                            Text(
                                "Sign in with YouTube Music",
                                color = if (colors.isDark) Color(0xFF0A0A0E) else Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Quick Library Stats
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(
                    lib.liked.size.toString() to "Liked",
                    lib.playlists.size.toString() to "Playlists",
                    lib.downloads.size.toString() to "Offline"
                ).forEach { (count, label) ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .liquidGlass(RoundedCornerShape(16.dp))
                            .clickable(onClick = onOpenLibrary)
                            .padding(vertical = 10.dp)
                    ) {
                        Text(count, color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(label, color = colors.muted, fontSize = 11.sp)
                    }
                }
            }

            // Quick Shortcuts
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
                        .padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Rounded.Groups, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Group Play", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlass(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenSettings)
                        .padding(vertical = 12.dp)
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Settings", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
