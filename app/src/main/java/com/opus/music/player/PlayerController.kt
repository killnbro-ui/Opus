package com.opus.music.player

import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.graphics.get
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.opus.music.data.InnerTubeClient
import com.opus.music.data.LibraryStore
import com.opus.music.data.LyricsRepository
import com.opus.music.model.LyricLine
import com.opus.music.model.LyricsResult
import com.opus.music.model.Track
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

data class PlayerUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val qualityLabel: String = "",
    val offlinePlaying: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0, // 0=off, 1=all, 2=one
    val glowColor1: Color = Color(0xFF8DA89F),
    val glowColor2: Color = Color(0xFF5D7682),
    val lyrics: LyricsResult? = null,
    val lyricsLines: List<LyricLine> = emptyList(),
    val lyricsLoading: Boolean = false,
    val toastMessage: String? = null,
    val sleepTimerEndMs: Long = 0L, // 0=off, -1=end of track, >0=epoch ms
    val sleepTimerLabel: String = "",
    val playlistDownloadProgress: String? = null
)

/**
 * UI-side mirror of the playback service. The real queue lives inside the service's ExoPlayer
 * (so music keeps going when the Activity is gone); this class sends commands to it and reflects its state.
 */
class PlayerController(
    context: Context,
    val innerTube: InnerTubeClient,
    val store: LibraryStore,
    val lyricsRepo: LyricsRepository,
    private val registry: MutableMap<String, Track>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private val pending = ArrayList<(MediaController) -> Unit>()
    private var sponsorSegments: List<Pair<Double, Double>> = emptyList()
    private var streamInfoForId: String? = null
    private val skippedSegments = HashSet<String>()

    private val _ui = MutableStateFlow(PlayerUiState())
    val ui: StateFlow<PlayerUiState> = _ui.asStateFlow()

    private fun repeatToUi(mode: Int): Int = when (mode) {
        Player.REPEAT_MODE_ALL -> 1
        Player.REPEAT_MODE_ONE -> 2
        else -> 0
    }

    private fun repeatFromUi(mode: Int): Int = when (mode) {
        1 -> Player.REPEAT_MODE_ALL
        2 -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _ui.value = _ui.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(state: Int) {
            _ui.value = _ui.value.copy(isLoading = state == Player.STATE_BUFFERING)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (_ui.value.sleepTimerEndMs == -1L && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                controller?.pause()
                _ui.value = _ui.value.copy(sleepTimerEndMs = 0L, sleepTimerLabel = "")
                showToast("Sleep timer paused playback")
            }
            controller?.let { handleTransition(it, mediaItem) }
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            controller?.let { syncQueue(it) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _ui.value = _ui.value.copy(repeatMode = repeatToUi(repeatMode))
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _ui.value = _ui.value.copy(shuffle = shuffleModeEnabled)
        }

        private var lastErrorTrackId: String? = null
        private var consecutiveErrorForTrack: Int = 0

        override fun onPlayerError(error: PlaybackException) {
            val curId = controller?.currentMediaItem?.mediaId
            if (curId != null && curId == lastErrorTrackId) {
                consecutiveErrorForTrack++
            } else {
                lastErrorTrackId = curId
                consecutiveErrorForTrack = 1
            }
            // Stay silent on the first transient IO/CDN retry (service recovers in ~350ms)
            val isIo = error.errorCodeName.startsWith("ERROR_CODE_IO_")
            if (isIo && consecutiveErrorForTrack <= 1) return
            val label = if (isIo) "Reconnecting stream…" else "Audio error (${error.errorCodeName})"
            showToast(label)
        }
    }

    init {
        val token = SessionToken(context, ComponentName(context, OpusPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            try {
                val mc = future.get()
                controller = mc
                mc.addListener(listener)
                _ui.value = _ui.value.copy(
                    isPlaying = mc.isPlaying,
                    shuffle = mc.shuffleModeEnabled,
                    repeatMode = repeatToUi(mc.repeatMode)
                )
                // Re-attach to whatever the service is already playing (e.g. Activity was recreated).
                syncQueue(mc)
                if (mc.mediaItemCount > 0) handleTransition(mc, mc.currentMediaItem)
                val todo = pending.toList()
                pending.clear()
                todo.forEach { it(mc) }
            } catch (e: Exception) {
                showToast("Player service error: ${e.message ?: "unknown"}")
            }
        }, ContextCompat.getMainExecutor(context))

        // Lightweight 250ms position & SponsorBlock ticker
        scope.launch {
            while (isActive) {
                val mc = controller
                if (mc != null && _ui.value.currentTrack != null) {
                    val pos = mc.currentPosition.coerceAtLeast(0L)
                    val dur = mc.duration.coerceAtLeast(0L)
                    val cur = _ui.value
                    val curId = cur.currentTrack?.id

                    // Pick up quality label + SponsorBlock segments once the service has resolved this track's stream
                    var quality = cur.qualityLabel
                    if (curId != null && streamInfoForId != curId) {
                        innerTube.peekStream(curId)?.let { si ->
                            streamInfoForId = curId
                            sponsorSegments = si.sponsorSegments
                            if (!cur.offlinePlaying) quality = si.qualityLabel
                        }
                    }

                    var updatedLines = cur.lyricsLines
                    // Rebuild estimated auto-sync lines once real duration is known for plain lyrics
                    if (dur > 15_000L && cur.lyrics != null && !cur.lyrics.synced && cur.lyrics.plain.isNotBlank() && cur.durationMs != dur) {
                        updatedLines = lyricsRepo.buildAutoSyncedLines(cur.lyrics.plain, dur)
                    }
                    // Update Sleep Timer countdown & smooth fade-out pause
                    var sleepEnd = cur.sleepTimerEndMs
                    var sleepLbl = cur.sleepTimerLabel
                    if (sleepEnd > 0L) {
                        val leftMs = sleepEnd - System.currentTimeMillis()
                        if (leftMs <= 0L) {
                            mc.pause()
                            mc.volume = 1f
                            sleepEnd = 0L
                            sleepLbl = ""
                            showToast("Sleep timer paused playback")
                        } else {
                            if (leftMs <= 3000L && mc.isPlaying) {
                                mc.volume = (leftMs / 3000f).coerceIn(0.05f, 1f)
                            }
                            val totalSec = (leftMs + 999L) / 1000L
                            sleepLbl = String.format("%d:%02d", totalSec / 60L, totalSec % 60L)
                        }
                    } else if (sleepEnd == -1L) {
                        sleepLbl = "End of track"
                    }

                    _ui.value = cur.copy(
                        positionMs = pos,
                        durationMs = if (dur > 0L) dur else cur.durationMs,
                        isPlaying = mc.isPlaying,
                        qualityLabel = quality,
                        lyricsLines = updatedLines,
                        sleepTimerEndMs = sleepEnd,
                        sleepTimerLabel = sleepLbl
                    )
                    if (store.state.value.settings.sponsorBlock && sponsorSegments.isNotEmpty()) {
                        val posSec = pos / 1000.0
                        for ((start, end) in sponsorSegments) {
                            val key = "$curId:$start"
                            if (posSec >= start && posSec < end - 0.5 && skippedSegments.add(key)) {
                                mc.seekTo((end * 1000.0).toLong())
                                showToast("Skipped non-music segment")
                            }
                        }
                    }
                }
                delay(if (_ui.value.isPlaying) 100.milliseconds else 250.milliseconds)
            }
        }
    }

    private fun withController(block: (MediaController) -> Unit) {
        val mc = controller
        if (mc != null) block(mc) else pending.add(block)
    }

    private fun syncQueue(mc: MediaController) {
        val n = mc.mediaItemCount
        val list = ArrayList<Track>(n)
        for (i in 0 until n) list.add(mc.getMediaItemAt(i).toTrack(registry))
        _ui.value = _ui.value.copy(
            queue = list,
            queueIndex = if (n == 0) -1 else mc.currentMediaItemIndex
        )
    }

    private fun handleTransition(mc: MediaController, item: MediaItem?) {
        if (item == null) return
        val track = item.toTrack(registry)
        val offline = item.isOfflineFile()
        skippedSegments.clear()
        sponsorSegments = emptyList()
        streamInfoForId = null
        val offlineLabel = if (offline) store.findOffline(track.id)?.qualityLabel?.ifBlank { "Offline" } ?: "Offline" else null
        _ui.value = _ui.value.copy(
            currentTrack = track,
            queueIndex = mc.currentMediaItemIndex,
            positionMs = 0L,
            durationMs = track.durationSec * 1000L,
            qualityLabel = offlineLabel ?: track.qualityLabel,
            offlinePlaying = offline,
            lyrics = null,
            lyricsLines = emptyList(),
            lyricsLoading = store.state.value.settings.lyricsEnabled
        )

        // Extract 2-color vibrant glow palette in background
        scope.launch(Dispatchers.IO) {
            extractPalette(track.thumbnail)?.let { (c1, c2) ->
                withContext(Dispatchers.Main) {
                    if (_ui.value.currentTrack?.id == track.id) {
                        _ui.value = _ui.value.copy(glowColor1 = c1, glowColor2 = c2)
                    }
                }
            }
        }
        if (store.state.value.settings.lyricsEnabled) {
            fetchLyricsFor(track)
        }
    }

    fun showToast(msg: String) {
        _ui.value = _ui.value.copy(toastMessage = msg)
        scope.launch {
            delay(2600.milliseconds)
            if (_ui.value.toastMessage == msg) {
                _ui.value = _ui.value.copy(toastMessage = null)
            }
        }
    }

    /** Play a fixed list (playlist, library, search results). Radio keeps going automatically after it ends. */
    fun playList(tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        val items = tracks.map { t ->
            registry[t.id] = t
            t.toMediaItem(store.findOffline(t.id)?.localFile)
        }
        _ui.value = _ui.value.copy(
            queue = tracks,
            queueIndex = idx,
            currentTrack = tracks[idx],
            isLoading = true,
            positionMs = 0L
        )
        withController { mc ->
            mc.setMediaItems(items, idx, 0L)
            mc.prepare()
            mc.play()
        }
    }

    /** YouTube-Music style: play this song, then an endless radio of similar songs. */
    fun playRadio(track: Track) = playList(listOf(track), 0)

    fun playQueueIndex(index: Int) {
        withController { mc ->
            if (index !in 0 until mc.mediaItemCount) return@withController
            mc.seekTo(index, 0L)
            if (mc.playbackState == Player.STATE_IDLE) mc.prepare()
            mc.play()
        }
    }

    fun fetchLyricsFor(track: Track) {
        scope.launch {
            _ui.value = _ui.value.copy(lyricsLoading = true)
            val bestDurSec = track.durationSec.takeIf { it > 10L }
                ?: (_ui.value.durationMs / 1000L).takeIf { it > 10L }
                ?: innerTube.peekStream(track.id)?.durationSec
                ?: 0L
            val res = lyricsRepo.fetchLyrics(track.id, track.title, track.channel, bestDurSec)
            if (_ui.value.currentTrack?.id == track.id) {
                val dur = _ui.value.durationMs.takeIf { it > 15_000L } ?: (track.durationSec * 1000L)
                val displayLines = when {
                    res.synced && res.lines.isNotEmpty() -> res.lines
                    res.plain.isNotBlank() -> lyricsRepo.buildAutoSyncedLines(res.plain, dur)
                    else -> emptyList()
                }
                _ui.value = _ui.value.copy(
                    lyrics = res,
                    lyricsLines = displayLines,
                    lyricsLoading = false
                )
            }
        }
    }

    fun togglePlayPause() {
        withController { mc ->
            if (mc.isPlaying) {
                mc.pause()
            } else {
                if (mc.playbackState == Player.STATE_IDLE) mc.prepare()
                mc.play()
            }
        }
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms.coerceAtLeast(0L))
        _ui.value = _ui.value.copy(positionMs = ms.coerceAtLeast(0L))
    }

    fun playNext() {
        withController { mc ->
            if (mc.hasNextMediaItem()) {
                mc.seekToNextMediaItem()
                if (mc.playbackState == Player.STATE_IDLE) mc.prepare()
                mc.play()
            } else {
                showToast("Finding more songs…")
            }
        }
    }

    fun playPrev() {
        withController { mc ->
            if (mc.currentPosition > 3500L || !mc.hasPreviousMediaItem()) {
                mc.seekTo(0L)
            } else {
                mc.seekToPreviousMediaItem()
                mc.play()
            }
        }
    }

    fun toggleShuffle() {
        val next = !_ui.value.shuffle
        _ui.value = _ui.value.copy(shuffle = next)
        withController { it.shuffleModeEnabled = next }
    }

    fun cycleRepeat() {
        val next = (_ui.value.repeatMode + 1) % 3
        _ui.value = _ui.value.copy(repeatMode = next)
        withController { it.repeatMode = repeatFromUi(next) }
    }

    fun playNextInQueue(track: Track) {
        withController { mc ->
            if (mc.mediaItemCount == 0) {
                playList(listOf(track), 0)
                return@withController
            }
            registry[track.id] = track
            val item = track.toMediaItem(store.findOffline(track.id)?.localFile)
            val insertIdx = (mc.currentMediaItemIndex + 1).coerceIn(0, mc.mediaItemCount)
            mc.addMediaItem(insertIdx, item)
            syncQueue(mc)
            showToast("Playing next: ${track.title}")
        }
    }

    fun addToQueue(track: Track) {
        withController { mc ->
            if (mc.mediaItemCount == 0) {
                playList(listOf(track), 0)
                return@withController
            }
            registry[track.id] = track
            val item = track.toMediaItem(store.findOffline(track.id)?.localFile)
            mc.addMediaItem(item)
            syncQueue(mc)
            showToast("Added to queue: ${track.title}")
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        withController { mc ->
            if (fromIndex == toIndex) return@withController
            if (fromIndex !in 0 until mc.mediaItemCount || toIndex !in 0 until mc.mediaItemCount) return@withController
            mc.moveMediaItem(fromIndex, toIndex)
            syncQueue(mc)
        }
    }

    fun removeQueueItem(index: Int) {
        withController { mc ->
            if (index !in 0 until mc.mediaItemCount) return@withController
            mc.removeMediaItem(index)
            syncQueue(mc)
        }
    }

    /** minutes: 0 = Off, -1 = End of current track, >0 = countdown in minutes. */
    fun setSleepTimerMinutes(minutes: Int) {
        when {
            minutes == 0 -> {
                withController { it.volume = 1f }
                _ui.value = _ui.value.copy(sleepTimerEndMs = 0L, sleepTimerLabel = "")
                showToast("Sleep timer off")
            }
            minutes < 0 -> {
                _ui.value = _ui.value.copy(sleepTimerEndMs = -1L, sleepTimerLabel = "End of track")
                showToast("Sleep timer: end of current track")
            }
            else -> {
                val end = System.currentTimeMillis() + minutes * 60_000L
                _ui.value = _ui.value.copy(sleepTimerEndMs = end, sleepTimerLabel = "${minutes}:00")
                showToast("Sleep timer set for $minutes min")
            }
        }
    }

    fun downloadPlaylist(tracks: List<Track>, title: String = "Playlist") {
        val pendingTracks = tracks.filter { store.findOffline(it.id) == null }
        if (pendingTracks.isEmpty()) {
            showToast("All tracks in $title are already saved offline")
            return
        }
        showToast("Saving ${pendingTracks.size} tracks offline…")
        scope.launch(Dispatchers.IO) {
            var saved = 0
            val total = pendingTracks.size
            for ((idx, track) in pendingTracks.withIndex()) {
                withContext(Dispatchers.Main) {
                    _ui.value = _ui.value.copy(playlistDownloadProgress = "Saving ${idx + 1}/$total…")
                }
                if (downloadTrackBlocking(track)) saved++
            }
            withContext(Dispatchers.Main) {
                _ui.value = _ui.value.copy(playlistDownloadProgress = null)
                showToast("Saved $saved/$total tracks offline")
            }
        }
    }

    private suspend fun downloadTrackBlocking(track: Track): Boolean {
        val tmp = File(store.downloadsDir, "${track.id}.tmp")
        return try {
            val stream = innerTube.extractAudio(track.id, cookies = store.state.value.settings.ytCookies)
                ?: return false
            val ext = if (stream.mimeType.contains("mp4", ignoreCase = true)) "m4a" else "webm"
            val dest = File(store.downloadsDir, "${track.id}.$ext")
            store.downloadsDir.mkdirs()

            val dlClient = innerTube.http.newBuilder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                .build()

            val chunkSize = 2L * 1024L * 1024L
            var offset = 0L
            var totalLen = -1L
            tmp.outputStream().use { out ->
                while (true) {
                    val end = if (totalLen > 0) min(offset + chunkSize - 1, totalLen - 1) else offset + chunkSize - 1
                    val req = Request.Builder()
                        .url(stream.audioUrl)
                        .header("User-Agent", stream.userAgent)
                        .header("Range", "bytes=$offset-$end")
                        .build()
                    var chunkBytes = 0L
                    var isFullResponse = false
                    dlClient.newCall(req).execute().use { resp ->
                        if (resp.code == 416) {
                            totalLen = offset
                            return@use
                        }
                        if (!resp.isSuccessful) return false
                        if (resp.code == 200) {
                            isFullResponse = true
                        } else {
                            val cr = resp.header("Content-Range") ?: ""
                            val slash = cr.lastIndexOf('/')
                            if (slash > 0) {
                                cr.substring(slash + 1).trim().toLongOrNull()?.let { totalLen = it }
                            }
                        }
                        resp.body?.byteStream()?.use { input ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                chunkBytes += n
                            }
                        }
                    }
                    if (isFullResponse || chunkBytes == 0L) break
                    offset += chunkBytes
                    if (totalLen > 0 && offset >= totalLen) break
                }
            }
            if (tmp.length() < 8_192L) {
                tmp.delete()
                return false
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            store.addDownload(track.copy(localFile = dest.absolutePath))
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    fun downloadTrack(track: Track) {
        if (store.findOffline(track.id) != null) {
            store.removeDownload(track.id)
            showToast("Removed from offline downloads")
            return
        }
        showToast("Downloading ${track.title}…")
        scope.launch(Dispatchers.IO) {
            val tmp = File(store.downloadsDir, "${track.id}.tmp")
            try {
                val stream = innerTube.extractAudio(track.id, cookies = store.state.value.settings.ytCookies)
                    ?: throw Exception(innerTube.lastExtractError.ifBlank { "Stream unavailable" })
                val ext = if (stream.mimeType.contains("mp4", ignoreCase = true)) "m4a" else "webm"
                val dest = File(store.downloadsDir, "${track.id}.$ext")
                store.downloadsDir.mkdirs()

                val dlClient = innerTube.http.newBuilder()
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                    .build()

                // Download in 2 MB Range chunks so YouTube CDN stays fast and unthrottled
                val chunkSize = 2L * 1024L * 1024L
                var offset = 0L
                var totalLen = -1L
                tmp.outputStream().use { out ->
                    while (true) {
                        val end = if (totalLen > 0) min(offset + chunkSize - 1, totalLen - 1) else offset + chunkSize - 1
                        val req = Request.Builder()
                            .url(stream.audioUrl)
                            .header("User-Agent", stream.userAgent)
                            .header("Range", "bytes=$offset-$end")
                            .build()
                        var chunkBytes = 0L
                        var isFullResponse = false
                        dlClient.newCall(req).execute().use { resp ->
                            if (resp.code == 416) {
                                totalLen = offset
                                return@use
                            }
                            if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                            if (resp.code == 200) {
                                isFullResponse = true
                            } else {
                                val cr = resp.header("Content-Range") ?: ""
                                val slash = cr.lastIndexOf('/')
                                if (slash > 0) {
                                    cr.substring(slash + 1).trim().toLongOrNull()?.let { totalLen = it }
                                }
                            }
                            resp.body?.byteStream()?.use { input ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    chunkBytes += n
                                }
                            }
                        }
                        if (isFullResponse || chunkBytes <= 0L) break
                        offset += chunkBytes
                        if (totalLen in 1..offset) break
                    }
                }
                if (tmp.length() < 1024L) {
                    tmp.delete()
                    throw Exception("Empty audio file")
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                val saved = track.copy(
                    title = track.title.ifBlank { stream.title },
                    channel = track.channel.ifBlank { stream.channel },
                    durationSec = if (stream.durationSec > 0) stream.durationSec else track.durationSec,
                    thumbnail = track.thumbnail.ifBlank { stream.thumbnail },
                    qualityLabel = stream.qualityLabel,
                    localFile = dest.absolutePath
                )
                store.addDownload(saved)
                withContext(Dispatchers.Main) { showToast("Saved offline: ${saved.title}") }
            } catch (e: Exception) {
                tmp.delete()
                withContext(Dispatchers.Main) { showToast("Download failed: ${e.message ?: "error"}") }
            }
        }
    }

    /** Lightweight 2-color vibrant palette extractor (skips black letterbox bars, <5ms). */
    private fun extractPalette(thumbUrl: String): Pair<Color, Color>? {
        if (thumbUrl.isBlank()) return null
        return try {
            val req = Request.Builder().url(thumbUrl).build()
            val bytes = innerTube.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                r.body?.bytes() ?: return null
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val w = bmp.width
            val h = bmp.height
            if (w < 8 || h < 8) return null

            class Bin(var w: Double = 0.0, var r: Double = 0.0, var g: Double = 0.0, var b: Double = 0.0, var hue: Double = 0.0)
            val bins = Array(18) { Bin(hue = it * 20.0 + 10.0) }
            val x0 = (w * 0.12).toInt()
            val x1 = (w * 0.88).toInt()
            val y0 = (h * 0.12).toInt()
            val y1 = (h * 0.88).toInt()
            val stepX = max(1, (x1 - x0) / 24)
            val stepY = max(1, (y1 - y0) / 24)
            val hsv = FloatArray(3)

            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    val px = bmp[x, y]
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    android.graphics.Color.RGBToHSV(r, g, b, hsv)
                    val sat = hsv[1].toDouble()
                    val v = hsv[2].toDouble()
                    if (v in 0.14..0.94) {
                        val weight = (sat * sat + 0.04) * max(0.05, 1.0 - abs(v - 0.58) * 1.2)
                        val bi = min(17, (hsv[0] / 20f).toInt().coerceIn(0, 17))
                        bins[bi].w += weight
                        bins[bi].r += r * weight
                        bins[bi].g += g * weight
                        bins[bi].b += b * weight
                    }
                    x += stepX
                }
                y += stepY
            }
            bmp.recycle()
            val ranked = bins.filter { it.w > 0.01 }.sortedByDescending { it.w }
            if (ranked.isEmpty()) return null
            val p1 = ranked[0]
            val p2 = ranked.firstOrNull {
                val d = abs(it.hue - p1.hue)
                min(d, 360.0 - d) >= 40.0
            } ?: ranked.getOrNull(1) ?: p1

            fun toColor(bin: Bin): Color {
                val r = (bin.r / bin.w).toInt().coerceIn(0, 255)
                val g = (bin.g / bin.w).toInt().coerceIn(0, 255)
                val b = (bin.b / bin.w).toInt().coerceIn(0, 255)
                val f = FloatArray(3)
                android.graphics.Color.RGBToHSV(r, g, b, f)
                f[1] = f[1].coerceIn(0.45f, 0.88f)
                f[2] = f[2].coerceIn(0.55f, 0.86f)
                return Color(android.graphics.Color.HSVToColor(f))
            }
            toColor(p1) to toColor(p2)
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        scope.cancel()
        // Only detaches the UI; playback keeps running in the service.
        controller?.removeListener(listener)
        controller?.release()
    }
}
