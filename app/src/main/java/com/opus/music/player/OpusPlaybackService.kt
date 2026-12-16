package com.opus.music.player

import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.opus.music.OpusApp
import com.opus.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Owns the real ExoPlayer playlist. Everything that keeps music going lives here (not in the Activity):
 *  - stream URLs are resolved lazily per track (so they never expire while queued),
 *  - the queue is topped up with YouTube Music radio before it runs out,
 *  - failed tracks are retried once with a fresh URL, then skipped.
 */
@OptIn(UnstableApi::class)
class OpusPlaybackService : MediaSessionService() {
    companion object {
        /** Fetch more radio tracks once this many (or fewer) songs remain after the current one. */
        private const val LOW_WATER = 3
        private const val MAX_CONSECUTIVE_ERRORS = 6
    }

    private var mediaSession: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val extendMutex = Mutex()
    private var consecutiveErrors = 0
    private val retriedIds = HashSet<String>()

    private val app: OpusApp get() = application as OpusApp

    override fun onCreate() {
        super.onCreate()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
        val upstream = DefaultDataSource.Factory(this, httpFactory)
        val dataSourceFactory = ResolvingDataSource.Factory(
            upstream,
            ResolvingDataSource.Resolver { spec -> resolveStream(spec) }
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem == null) return
                app.trackRegistry[mediaItem.mediaId]?.let { app.store.addHistory(it) }
                prefetchNext(player)
                ensureQueue(player)
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        consecutiveErrors = 0
                        player.currentMediaItem?.mediaId?.let { retriedIds.remove(it) }
                    }
                    Player.STATE_ENDED -> onQueueEnded(player)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handleError(player)
            }
        })

        mediaSession = MediaSession.Builder(this, player).build()
    }

    /** Resolves opus://stream/<id> to a signed googlevideo URL (runs on ExoPlayer's loader thread, never on main). */
    private fun resolveStream(spec: DataSpec): DataSpec {
        val uri: Uri = spec.uri
        if (uri.scheme != STREAM_SCHEME) return spec
        val id = uri.lastPathSegment ?: throw IOException("Bad stream uri")
        val cookies = app.store.state.value.settings.ytCookies
        val stream = try {
            runBlocking { app.innerTube.extractAudio(id, cookies = cookies) }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
        if (stream == null) {
            throw IOException("Stream unavailable: ${app.innerTube.lastExtractError.ifBlank { "unknown" }}")
        }
        return spec.withUri(Uri.parse(stream.audioUrl))
            .withAdditionalHeaders(mapOf("User-Agent" to stream.userAgent))
    }

    /** Warm the stream cache for the upcoming track so the switch is instant. */
    private fun prefetchNext(player: Player) {
        if (!player.hasNextMediaItem()) return
        val next = player.getMediaItemAt(player.nextMediaItemIndex)
        if (next.localConfiguration?.uri?.scheme != STREAM_SCHEME) return
        val cookies = app.store.state.value.settings.ytCookies
        scope.launch(Dispatchers.IO) {
            try {
                app.innerTube.extractAudio(next.mediaId, cookies = cookies)
            } catch (_: Exception) {
            }
        }
    }

    /** Top up the queue with radio tracks while there is still plenty of music left to play. */
    private fun ensureQueue(player: Player) {
        if (player.repeatMode != Player.REPEAT_MODE_OFF) return
        val remaining = if (player.shuffleModeEnabled) {
            if (player.hasNextMediaItem()) Int.MAX_VALUE else 0
        } else {
            player.mediaItemCount - player.currentMediaItemIndex - 1
        }
        if (remaining <= LOW_WATER) {
            scope.launch { extendQueue(player) }
        }
    }

    private fun onQueueEnded(player: Player) {
        scope.launch {
            val oldCount = player.mediaItemCount
            extendQueue(player)
            if (player.playbackState == Player.STATE_ENDED) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                } else if (player.mediaItemCount > oldCount) {
                    player.seekTo(oldCount, 0L)
                } else {
                    return@launch
                }
                player.play()
            }
        }
    }

    private fun handleError(player: Player) {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        val isStream = item.localConfiguration?.uri?.scheme == STREAM_SCHEME
        val idx = player.currentMediaItemIndex

        // 1st failure of a streamed track: the URL probably expired or was refused -> fetch a fresh one and resume.
        if (isStream && retriedIds.add(id)) {
            app.innerTube.invalidate(id)
            val resumeAt = player.currentPosition.coerceAtLeast(0L)
            player.seekTo(idx, resumeAt)
            player.prepare()
            player.play()
            return
        }

        // Still failing: skip to the next song (topping the queue up first if we're at the end).
        consecutiveErrors++
        if (consecutiveErrors > MAX_CONSECUTIVE_ERRORS) return
        scope.launch {
            val oldCount = player.mediaItemCount
            if (!player.hasNextMediaItem() && player.repeatMode == Player.REPEAT_MODE_OFF) {
                extendQueue(player)
            }
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
            } else if (player.mediaItemCount > oldCount) {
                player.seekTo(oldCount, 0L)
            } else {
                return@launch
            }
            player.prepare()
            player.play()
        }
    }

    /**
     * Appends fresh YouTube Music radio tracks (seeded by what's playing now, the previous track and a couple of
     * the listener's recent/liked songs), skipping anything already queued or heard very recently.
     */
    private suspend fun extendQueue(player: Player): Int {
        if (!extendMutex.tryLock()) {
            extendMutex.withLock { }
            return 0
        }
        try {
            val store = app.store
            val lib = store.state.value
            val cookies = lib.settings.ytCookies

            val queued = HashSet<String>()
            for (i in 0 until player.mediaItemCount) queued.add(player.getMediaItemAt(i).mediaId)
            val recent = lib.history.take(25).map { it.id }.toSet()

            val seeds = LinkedHashSet<String>()
            player.currentMediaItem?.mediaId?.let { seeds.add(it) }
            val idx = player.currentMediaItemIndex
            if (idx > 0 && idx - 1 < player.mediaItemCount) seeds.add(player.getMediaItemAt(idx - 1).mediaId)
            (lib.history.take(12) + lib.liked.take(12)).shuffled().take(2).forEach { seeds.add(it.id) }

            val fresh = LinkedHashMap<String, Track>()
            val stale = LinkedHashMap<String, Track>() // heard recently, only used if nothing else is available
            for (seed in seeds) {
                for (t in app.innerTube.fetchRadio(seed, cookies, 30)) {
                    if (t.id in queued || t.id in fresh) continue
                    if (t.id in recent) {
                        if (t.id !in stale) stale[t.id] = t // (no putIfAbsent: needs API 24, minSdk is 21)
                    } else {
                        fresh[t.id] = t
                    }
                }
                if (fresh.size >= 10) break
            }
            val toAdd = (if (fresh.isNotEmpty()) fresh.values.toList() else stale.values.toList()).take(20)
            if (toAdd.isEmpty()) return 0

            val items = toAdd.map { t ->
                app.trackRegistry[t.id] = t
                t.toMediaItem(store.findOffline(t.id)?.localFile)
            }
            player.addMediaItems(items)
            return items.size
        } finally {
            extendMutex.unlock()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /**
     * Stop playback immediately when the user swipes Opus away from Recent Apps.
     * (Locking the screen or switching apps does NOT trigger onTaskRemoved, so background playback still works.)
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        mediaSession?.player?.let { player ->
            player.playWhenReady = false
            player.pause()
            player.stop()
            player.clearMediaItems()
        }
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
