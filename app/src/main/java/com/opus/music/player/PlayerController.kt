package com.opus.music.player

import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.graphics.get
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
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
    val glowColor1: Color = Color(0xFFFF4E45),
    val glowColor2: Color = Color(0xFF4ECDC4),
    val lyrics: LyricsResult? = null,
    val lyricsLines: List<LyricLine> = emptyList(),
    val lyricsLoading: Boolean = false,
    val toastMessage: String? = null
)

class PlayerController(
    context: Context,
    val innerTube: InnerTubeClient,
    val store: LibraryStore,
    val lyricsRepo: LyricsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var pendingMediaItem: Pair<MediaItem, Triple<Track, String, Boolean>>? = null
    private var retriedCurrent = false
    private var playJob: Job? = null
    private var sponsorSegments: List<Pair<Double, Double>> = emptyList()
    private val skippedSegments = HashSet<String>()

    private val _ui = MutableStateFlow(PlayerUiState())
    val ui: StateFlow<PlayerUiState> = _ui.asStateFlow()

    init {
        val token = SessionToken(context, ComponentName(context, OpusPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            try {
                val mc = future.get()
                controller = mc
                mc.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _ui.value = _ui.value.copy(isPlaying = isPlaying)
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            _ui.value = _ui.value.copy(isLoading = false)
                        } else if (state == Player.STATE_ENDED) {
                            onTrackEnded()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val cur = _ui.value.currentTrack
                        if (cur != null && !retriedCurrent) {
                            retriedCurrent = true
                            scope.launch {
                                val fresh = innerTube.extractAudio(cur.id, cookies = store.state.value.settings.ytCookies, forceRefresh = true)
                                if (fresh != null) {
                                    OpusPlaybackService.activeUserAgent = fresh.userAgent
                                    startExoPlayer(cur, fresh.audioUrl.toUri(), fresh.qualityLabel, offline = false)
                                } else {
                                    _ui.value = _ui.value.copy(isLoading = false, isPlaying = false)
                                    showToast("Playback error: ${error.errorCodeName}")
                                }
                            }
                        } else {
                            _ui.value = _ui.value.copy(isLoading = false, isPlaying = false)
                            showToast("Playback error: ${error.errorCodeName}")
                        }
                    }
                })
                pendingMediaItem?.let { (item, meta) ->
                    pendingMediaItem = null
                    mc.setMediaItem(item)
                    mc.prepare()
                    mc.play()
                    _ui.value = _ui.value.copy(
                        currentTrack = meta.first,
                        isLoading = false,
                        isPlaying = true,
                        qualityLabel = meta.second,
                        offlinePlaying = meta.third
                    )
                }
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
                    var updatedLines = cur.lyricsLines
                    // Rebuild estimated auto-sync lines once real duration is known for plain lyrics
                    if (dur > 15_000L && cur.lyrics != null && !cur.lyrics.synced && cur.lyrics.plain.isNotBlank() && cur.durationMs != dur) {
                        updatedLines = lyricsRepo.buildAutoSyncedLines(cur.lyrics.plain, dur)
                    }
                    _ui.value = cur.copy(
                        positionMs = pos,
                        durationMs = if (dur > 0L) dur else cur.durationMs,
                        isPlaying = mc.isPlaying,
                        lyricsLines = updatedLines
                    )
                    if (store.state.value.settings.sponsorBlock && sponsorSegments.isNotEmpty()) {
                        val posSec = pos / 1000.0
                        for ((start, end) in sponsorSegments) {
                            val key = "${cur.currentTrack?.id}:$start"
                            if (posSec >= start && posSec < end - 0.5 && skippedSegments.add(key)) {
                                mc.seekTo((end * 1000.0).toLong())
                                showToast("Skipped non-music segment")
                            }
                        }
                    }
                }
                delay(250.milliseconds)
            }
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

    fun playList(tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        _ui.value = _ui.value.copy(queue = tracks, queueIndex = idx)
        loadAndPlay(tracks[idx])
    }

    fun playQueueIndex(index: Int) {
        val q = _ui.value.queue
        if (index !in q.indices) return
        _ui.value = _ui.value.copy(queueIndex = index)
        loadAndPlay(q[index])
    }

    private fun loadAndPlay(track: Track) {
        playJob?.cancel()
        skippedSegments.clear()
        retriedCurrent = false
        sponsorSegments = emptyList()

        _ui.value = _ui.value.copy(
            currentTrack = track,
            isLoading = true,
            positionMs = 0L,
            durationMs = track.durationSec * 1000L,
            qualityLabel = track.qualityLabel,
            offlinePlaying = false,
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

        // Fetch lyrics in parallel if enabled
        if (store.state.value.settings.lyricsEnabled) {
            fetchLyricsFor(track)
        }

        playJob = scope.launch {
            val offline = store.findOffline(track.id)
            val localPath = offline?.localFile
            if (offline != null && localPath != null) {
                val uri = File(localPath).toUri()
                startExoPlayer(track, uri, offline.qualityLabel.ifBlank { "Offline" }, offline = true)
                store.addHistory(track)
                prefetchNextAndRadio(track)
                return@launch
            }

            val stream = innerTube.extractAudio(track.id, cookies = store.state.value.settings.ytCookies)
            if (stream == null) {
                _ui.value = _ui.value.copy(isLoading = false)
                val reason = innerTube.lastExtractError.ifBlank { "stream unavailable" }
                showToast("Could not load audio ($reason)")
                return@launch
            }

            sponsorSegments = stream.sponsorSegments
            val enriched = track.copy(
                title = track.title.ifBlank { stream.title },
                channel = track.channel.ifBlank { stream.channel },
                durationSec = if (stream.durationSec > 0) stream.durationSec else track.durationSec,
                thumbnail = track.thumbnail.ifBlank { stream.thumbnail },
                qualityLabel = stream.qualityLabel
            )
            store.addHistory(enriched)
            OpusPlaybackService.activeUserAgent = stream.userAgent
            startExoPlayer(enriched, stream.audioUrl.toUri(), stream.qualityLabel, offline = false)
            prefetchNextAndRadio(enriched)
        }
    }

    private fun startExoPlayer(track: Track, uri: Uri, quality: String, offline: Boolean) {
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.channel)
        if (track.thumbnail.isNotBlank()) {
            metaBuilder.setArtworkUri(track.thumbnail.toUri())
        }
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMediaId(track.id)
            .setMediaMetadata(metaBuilder.build())
            .build()
        val mc = controller
        if (mc == null) {
            pendingMediaItem = item to Triple(track, quality, offline)
            return
        }
        mc.setMediaItem(item)
        mc.prepare()
        mc.play()
        _ui.value = _ui.value.copy(
            currentTrack = track,
            isLoading = false,
            isPlaying = true,
            qualityLabel = quality,
            offlinePlaying = offline,
            durationMs = if (track.durationSec > 0) track.durationSec * 1000L else _ui.value.durationMs
        )
    }

    private fun prefetchNextAndRadio(current: Track) {
        scope.launch(Dispatchers.IO) {
            val st = _ui.value
            val next = st.queue.getOrNull(st.queueIndex + 1)
            if (next != null) {
                innerTube.extractAudio(next.id, cookies = store.state.value.settings.ytCookies)
            } else if (st.queue.size <= st.queueIndex + 2) {
                val radio = innerTube.fetchRadio(current.id, store.state.value.settings.ytCookies, 18)
                if (radio.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        val curQ = _ui.value.queue
                        val existingIds = curQ.map { it.id }.toSet()
                        val toAdd = radio.filterNot { it.id in existingIds }
                        if (toAdd.isNotEmpty()) {
                            _ui.value = _ui.value.copy(queue = curQ + toAdd)
                        }
                    }
                }
            }
        }
    }

    fun fetchLyricsFor(track: Track) {
        scope.launch {
            _ui.value = _ui.value.copy(lyricsLoading = true)
            val res = lyricsRepo.fetchLyrics(track.id, track.title, track.channel, track.durationSec)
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
        val mc = controller ?: return
        if (mc.isPlaying) mc.pause() else mc.play()
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms.coerceAtLeast(0L))
        _ui.value = _ui.value.copy(positionMs = ms.coerceAtLeast(0L))
    }

    fun playNext() {
        val st = _ui.value
        if (st.queue.isEmpty()) return
        val nextIdx = if (st.shuffle && st.queue.size > 1) {
            (st.queue.indices).filter { it != st.queueIndex }.random()
        } else {
            val n = st.queueIndex + 1
            if (n < st.queue.size) n else if (st.repeatMode == 1) 0 else return
        }
        playQueueIndex(nextIdx)
    }

    fun playPrev() {
        val mc = controller
        if (mc != null && mc.currentPosition > 3500L) {
            seekTo(0L)
            return
        }
        val st = _ui.value
        if (st.queue.isEmpty()) return
        val prevIdx = (st.queueIndex - 1).coerceAtLeast(0)
        playQueueIndex(prevIdx)
    }

    private fun onTrackEnded() {
        val st = _ui.value
        if (st.repeatMode == 2 && st.currentTrack != null) {
            seekTo(0L)
            controller?.play()
            return
        }
        playNext()
    }

    fun toggleShuffle() {
        _ui.value = _ui.value.copy(shuffle = !_ui.value.shuffle)
    }

    fun cycleRepeat() {
        _ui.value = _ui.value.copy(repeatMode = (_ui.value.repeatMode + 1) % 3)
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
        controller?.release()
    }
}
