package com.opus.music.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.opus.music.OpusApp
import com.opus.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/**
 * Owns the real ExoPlayer playlist and hardened streaming pipeline:
 *  - 256 MB LRU disk stream cache (SimpleCache) keyed by stable opus://stream/<id> URI,
 *  - fast music-tuned DefaultLoadControl (1s playback start, 60s max buffer),
 *  - lazy per-track InnerTube URL resolution with automatic client-switching error recovery,
 *  - backed-off retries across all healthy InnerTube clients (up to 4 retries per track),
 *  - cancelable next-track prefetch deduplicated against ExoPlayer's own pre-buffering,
 *  - automatic network-reconnect recovery when a transient drop halts playback,
 *  - signed-in YouTube Music watch-history playback ping on STATE_READY,
 *  - resilient infinite YouTube Music radio queue top-up with retry + local fallback.
 */
@OptIn(UnstableApi::class)
class OpusPlaybackService : MediaSessionService() {
    companion object {
        /** Fetch more radio tracks once this many (or fewer) songs remain after the current one. */
        private const val LOW_WATER = 3
        private const val MAX_CONSECUTIVE_ERRORS = 8
        private const val MAX_RETRIES_PER_TRACK = 4
        private const val STREAM_CACHE_MAX_BYTES = 256L * 1024L * 1024L
        // Start pre-buffering the NEXT track on the incoming deck well before the fade window begins.
        private const val CROSSFADE_PREPARE_LEAD_MS = 6_000L
        private const val CROSSFADE_RETRY_DELAY_MS = 1_000L
        private val RETRY_BACKOFF_MS = longArrayOf(350L, 900L, 1_800L, 3_000L)
    }

    private var mediaSession: MediaSession? = null
    private var activePlayer: ExoPlayer? = null
    private var secondaryPlayer: ExoPlayer? = null
    private var primaryListener: Player.Listener? = null
    private var audioSessionListener: Player.Listener? = null
    private var routedFactoryRef: DataSource.Factory? = null
    private var audioAttrsRef: AudioAttributes? = null
    private var crossfadeJob: Job? = null
    private var crossfadeActive = false
    private var crossfadingFromId: String? = null
    private var crossfadingToId: String? = null
    private var crossfadeRetryForId: String? = null
    private var crossfadeRetryAfterMs: Long = 0L
    private var prefetchedForId: String? = null
    private var streamCache: SimpleCache? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val extendMutex = Mutex()
    private var prefetchJob: Job? = null
    private var retryJob: Job? = null
    private var consecutiveErrors = 0
    private var stoppedByError = false
    private val retryCounts = HashMap<String, Int>()
    // Keep the watch-history de-duplication cache bounded during long radio sessions.
    private val reportedIds = LinkedHashSet<String>()
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val app: OpusApp get() = application as OpusApp

    override fun onCreate() {
        super.onCreate()

        // Derive from InnerTubeClient's OkHttpClient (shares ConnectionPool & DNS/IPv4/IPv6 stack on 5G,
        // with a generous 25s read timeout so weak mobile signal never triggers premature drops)
        val streamHttpClient = app.innerTube.http.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
        val httpFactory = DataSource.Factory { OkHttpStreamDataSource(streamHttpClient) }
        val localFactory = DefaultDataSource.Factory(this, httpFactory)
        val resolvingUpstream = ResolvingDataSource.Factory(
            localFactory,
            ResolvingDataSource.Resolver { spec -> resolveStream(spec) }
        )

        val cache = try {
            val cacheDir = File(this.cacheDir, "opus_stream_cache")
            SimpleCache(
                cacheDir,
                LeastRecentlyUsedCacheEvictor(STREAM_CACHE_MAX_BYTES),
                StandaloneDatabaseProvider(this)
            )
        } catch (_: Exception) {
            null
        }
        streamCache = cache

        val streamFactory: DataSource.Factory = if (cache != null) {
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(resolvingUpstream)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            resolvingUpstream
        }

        // Route opus://stream/<id> through SimpleCache; local file:// downloads bypass cache directly.
        val routedFactory = DataSource.Factory {
            RoutingDataSource(
                streamDs = streamFactory.createDataSource(),
                localDs = localFactory.createDataSource()
            )
        }
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        routedFactoryRef = routedFactory
        audioAttrsRef = audioAttrs

        val initialPlayer = buildDeck(handleAudioFocus = true)
        activePlayer = initialPlayer
        attachPrimaryListeners(initialPlayer)

        // Gapless pre-resolver + Spotify-style true dual-deck ping-pong Crossfade loop
        scope.launch {
            while (true) {
                delay(100L)
                val player = activePlayer ?: continue
                val s = app.store.state.value.settings
                val curItem = player.currentMediaItem
                val reportedDuration = player.duration
                val dur = if (reportedDuration > 0L) reportedDuration else {
                    knownTrackDurationMs(curItem)
                }
                val pos = player.currentPosition
                if (player.isPlaying && curItem != null && dur > 8_000L) {
                    val remaining = (dur - pos).coerceAtLeast(0L)
                    // Gapless: ensure next track's stream is resolved well before the boundary
                    if ((s.gaplessPlayback || s.crossfadeSeconds > 0) && remaining <= 25_000L && prefetchedForId != curItem.mediaId) {
                        prefetchedForId = curItem.mediaId
                        prefetchNext(player)
                    }
                    val cfSec = s.crossfadeSeconds.coerceIn(0, 12)
                    val cfMs = cfSec * 1000L
                    if (cfSec > 0 &&
                        !crossfadeActive &&
                        crossfadingFromId != curItem.mediaId &&
                        (crossfadeRetryForId != curItem.mediaId || System.currentTimeMillis() >= crossfadeRetryAfterMs) &&
                        player.hasNextMediaItem() &&
                        player.repeatMode != Player.REPEAT_MODE_ONE &&
                        dur > cfMs + 3_000L &&
                        remaining > 250L &&
                        remaining <= (cfMs + CROSSFADE_PREPARE_LEAD_MS)
                    ) {
                        startSpotifyCrossfade(
                            outgoing = player,
                            outgoingItem = curItem,
                            fadeMs = cfMs,
                            trackDurationMs = dur
                        )
                    }
                }
            }
        }

        registerNetworkRecovery()

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, com.opus.music.MainActivity::class.java)
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val sessionPi = PendingIntent.getActivity(this, 0, launchIntent, piFlags)

        mediaSession = MediaSession.Builder(this, initialPlayer)
            .setSessionActivity(sessionPi)
            .build()
    }

    private fun buildDeck(handleAudioFocus: Boolean): ExoPlayer {
        val factory = routedFactoryRef ?: throw IllegalStateException("routedFactory not initialized")
        val attrs = audioAttrsRef ?: AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                60_000, // maxBufferMs
                1_000,  // bufferForPlaybackMs (fast music start)
                2_000   // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setLoadControl(loadControl)
            .setAudioAttributes(attrs, handleAudioFocus)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }

    private fun attachPrimaryListeners(player: ExoPlayer) {
        val mainListener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (activePlayer !== player) return
                retryJob?.cancel()
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
                ) {
                    val isCrossfadeAdvance = crossfadeActive && mediaItem?.mediaId == crossfadingToId
                    if (!isCrossfadeAdvance) cancelCrossfade(player)
                    consecutiveErrors = 0
                    stoppedByError = false
                    mediaItem?.mediaId?.let { retryCounts.remove(it) }
                }
                if (mediaItem == null) return
                app.trackRegistry[mediaItem.mediaId]?.let { app.store.addHistory(it) }
                prefetchNext(player)
                ensureQueue(player)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (activePlayer !== player) return
                when (state) {
                    Player.STATE_READY -> {
                        consecutiveErrors = 0
                        stoppedByError = false
                        retryJob?.cancel()
                        val item = player.currentMediaItem
                        val id = item?.mediaId
                        if (id != null) {
                            retryCounts.remove(id)
                            // Only mark an InnerTube client healthy once googlevideo actually streams audio
                            app.innerTube.peekStream(id)?.clientTag?.let { tag ->
                                app.innerTube.markClientHealthy(tag)
                            }
                            reportWatchHistoryIfNeeded(id)
                        }
                        ensureQueue(player)
                    }
                    Player.STATE_ENDED -> onQueueEnded(player)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (activePlayer !== player) return
                if (!playWhenReady) {
                    cancelCrossfade(player)
                }
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    stoppedByError = false
                    retryJob?.cancel()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (activePlayer !== player) return
                handleError(player)
            }
        }

        val sessionListener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (activePlayer === player) {
                    app.activeAudioSessionId = audioSessionId
                }
            }
        }

        primaryListener = mainListener
        audioSessionListener = sessionListener
        player.addListener(mainListener)
        player.addListener(sessionListener)
        app.activeAudioSessionId = player.audioSessionId
    }

    private fun detachPrimaryListeners(player: ExoPlayer) {
        primaryListener?.let { player.removeListener(it) }
        audioSessionListener?.let { player.removeListener(it) }
        primaryListener = null
        audioSessionListener = null
    }

    /** Automatically resumes playback when connectivity returns after a transient network drop. */
    private fun registerNetworkRecovery() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        if (!stoppedByError) return@launch
                        val player = activePlayer ?: return@launch
                        val item = player.currentMediaItem ?: return@launch
                        val id = item.mediaId
                        stoppedByError = false
                        consecutiveErrors = 0
                        retryCounts.remove(id)
                        app.innerTube.invalidate(id)
                        withContext(Dispatchers.IO) {
                            try {
                                streamCache?.removeResource("$STREAM_SCHEME://stream/$id")
                            } catch (_: Exception) {
                            }
                        }
                        val resumeAt = player.currentPosition.coerceAtLeast(0L)
                        player.seekTo(player.currentMediaItemIndex, resumeAt)
                        player.prepare()
                        player.play()
                    }
                }
            }
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
            connectivityManager = cm
            networkCallback = cb
        } catch (_: Exception) {
        }
    }


    /**
     * Lightweight OkHttp-backed DataSource sharing InnerTubeClient's OkHttpClient.
     * Prevents dual-stack IPv4/IPv6 mismatches between /youtubei/v1/player and googlevideo.com on 5G
     * and guarantees the exact InnerTube client User-Agent is sent on every redirect.
     */
    private class OkHttpStreamDataSource(
        private val client: okhttp3.OkHttpClient
    ) : BaseDataSource(true) {
        private var currentSpec: DataSpec? = null
        private var response: okhttp3.Response? = null
        private var stream: java.io.InputStream? = null
        private var opened = false
        private var bytesToRead: Long = C.LENGTH_UNSET.toLong()
        private var bytesRead: Long = 0L

        override fun open(dataSpec: DataSpec): Long {
            currentSpec = dataSpec
            bytesRead = 0L
            bytesToRead = 0L
            transferInitializing(dataSpec)

            val rb = okhttp3.Request.Builder().url(dataSpec.uri.toString())
            for ((k, v) in dataSpec.httpRequestHeaders) {
                rb.header(k, v)
            }
            if (dataSpec.position > 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
                val range = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    "bytes=${dataSpec.position}-${dataSpec.position + dataSpec.length - 1}"
                } else {
                    "bytes=${dataSpec.position}-"
                }
                rb.header("Range", range)
            }
            rb.header("Accept-Encoding", "identity")

            val resp = client.newCall(rb.build()).execute()
            response = resp
            if (resp.code == 416) {
                closeQuietly()
                bytesToRead = 0L
                opened = true
                transferStarted(dataSpec)
                return 0L
            }
            if (!resp.isSuccessful) {
                val code = resp.code
                closeQuietly()
                throw IOException("HTTP $code")
            }
            val body = resp.body ?: run {
                closeQuietly()
                throw IOException("Empty stream body")
            }
            val rawStream = body.byteStream()
            // If server ignored Range and returned 200 OK on a seek, skip cleanly to requested offset
            if (resp.code == 200 && dataSpec.position > 0L) {
                var toSkip = dataSpec.position
                val skipBuf = ByteArray(8192)
                while (toSkip > 0L) {
                    val skipped = rawStream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), toSkip).toInt())
                    if (skipped == -1) break
                    toSkip -= skipped
                }
            }
            stream = rawStream
            val contentLength = if (resp.code == 200 && dataSpec.position > 0L && body.contentLength() > 0L) {
                (body.contentLength() - dataSpec.position).coerceAtLeast(0L)
            } else {
                body.contentLength()
            }
            bytesToRead = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                contentLength != -1L -> contentLength
                else -> C.LENGTH_UNSET.toLong()
            }
            opened = true
            transferStarted(dataSpec)
            return bytesToRead
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val toRead = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
                val remaining = bytesToRead - bytesRead
                if (remaining <= 0L) return C.RESULT_END_OF_INPUT
                minOf(length.toLong(), remaining).toInt()
            } else {
                length
            }
            val read = stream?.read(buffer, offset, toRead) ?: -1
            if (read == -1) return C.RESULT_END_OF_INPUT
            bytesRead += read
            bytesTransferred(read)
            return read
        }

        override fun getUri(): Uri? =
            response?.request?.url?.toString()?.let { Uri.parse(it) } ?: currentSpec?.uri

        override fun getResponseHeaders(): MutableMap<String, MutableList<String>> {
            val out = mutableMapOf<String, MutableList<String>>()
            response?.headers?.toMultimap()?.forEach { (k, v) ->
                out[k] = v.toMutableList()
            }
            return out
        }

        override fun close() {
            closeQuietly()
            if (opened) {
                opened = false
                transferEnded()
            }
            currentSpec = null
        }

        private fun closeQuietly() {
            try { stream?.close() } catch (_: Exception) {}
            try { response?.close() } catch (_: Exception) {}
            stream = null
            response = null
        }
    }

    /** Routes opus://stream/<id> to cached resolving DataSource and file:// directly to local DataSource. */
    private class RoutingDataSource(
        private val streamDs: DataSource,
        private val localDs: DataSource
    ) : DataSource {
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            streamDs.addTransferListener(transferListener)
            localDs.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val target = if (dataSpec.uri.scheme == STREAM_SCHEME) streamDs else localDs
            active = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): MutableMap<String, MutableList<String>> {
            return active?.responseHeaders ?: mutableMapOf()
        }

        override fun close() {
            try {
                active?.close()
            } finally {
                active = null
            }
        }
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

    /** Warm the stream cache for the upcoming track; cancels any prior stale prefetch on skip. */
    private fun prefetchNext(player: Player) {
        prefetchJob?.cancel()
        if (!player.hasNextMediaItem()) return
        val next = player.getMediaItemAt(player.nextMediaItemIndex)
        if (next.localConfiguration?.uri?.scheme != STREAM_SCHEME) return
        val cookies = app.store.state.value.settings.ytCookies
        prefetchJob = scope.launch(Dispatchers.IO) {
            try {
                app.innerTube.extractAudio(next.mediaId, cookies = cookies)
            } catch (_: Exception) {
            }
        }
    }

    /** Sends a single watch-history ping back to YouTube Music when signed in and playback is ready. */
    private fun reportWatchHistoryIfNeeded(videoId: String) {
        val cookies = app.store.state.value.settings.ytCookies
        if (cookies.isBlank()) return
        val stream = app.innerTube.peekStream(videoId) ?: return
        if (stream.playbackTrackingUrl.isBlank()) return
        synchronized(reportedIds) {
            if (!reportedIds.add(videoId)) return
            while (reportedIds.size > 4096) {
                val oldest = reportedIds.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                } else break
            }
        }
        scope.launch(Dispatchers.IO) {
            runCatching { app.innerTube.reportPlayback(stream, cookies) }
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
            if (player.playbackState == Player.STATE_ENDED &&
                !player.hasNextMediaItem() &&
                player.mediaItemCount <= oldCount
            ) {
                // Retry once after a short backoff in case fetchRadio hit a transient blip
                delay(1_200L)
                extendQueue(player, allowLocalFallback = true)
            }
            if (player.playbackState == Player.STATE_ENDED) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                } else if (player.mediaItemCount > oldCount) {
                    player.seekTo(oldCount, 0L)
                } else {
                    stoppedByError = true
                    return@launch
                }
                player.prepare()
                player.play()
            }
        }
    }

    private fun handleError(player: Player) {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        val isStream = item.localConfiguration?.uri?.scheme == STREAM_SCHEME
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.coerceAtLeast(0L)

        // If error fired at the very end of the current track while pre-buffering next, advance cleanly
        if (dur > 5_000L && pos >= dur - 1_500L && player.hasNextMediaItem()) {
            retryJob?.cancel()
            retryJob = scope.launch {
                val nextId = player.getMediaItemAt(player.nextMediaItemIndex).mediaId
                val nextTag = app.innerTube.peekStream(nextId)?.clientTag ?: ""
                app.innerTube.invalidate(nextId, nextTag)
                withContext(Dispatchers.IO) {
                    try {
                        streamCache?.removeResource("$STREAM_SCHEME://stream/$nextId")
                    } catch (_: Exception) {
                    }
                }
                delay(350L)
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            }
            return
        }

        // Up to 4 backed-off retries across all healthy InnerTube clients (evicting corrupt partial cache off-main)
        val attempts = retryCounts[id] ?: 0
        if (isStream && attempts < MAX_RETRIES_PER_TRACK) {
            retryCounts[id] = attempts + 1
            val failedTag = app.innerTube.peekStream(id)?.clientTag ?: ""
            app.innerTube.invalidate(id, failedTag)
            val backoff = RETRY_BACKOFF_MS[attempts.coerceIn(0, RETRY_BACKOFF_MS.lastIndex)]
            retryJob?.cancel()
            retryJob = scope.launch {
                withContext(Dispatchers.IO) {
                    try {
                        streamCache?.removeResource("$STREAM_SCHEME://stream/$id")
                    } catch (_: Exception) {
                    }
                }
                delay(backoff)
                // Only resume if the user hasn't manually switched tracks during the backoff window
                if (player.currentMediaItem?.mediaId != id) return@launch
                player.seekTo(idx, pos)
                player.prepare()
                player.play()
            }
            return
        }

        // Still failing after all client retries: skip to the next song (topping up queue first if at end)
        consecutiveErrors++
        if (consecutiveErrors > MAX_CONSECUTIVE_ERRORS) {
            stoppedByError = true
            return
        }
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(600L)
            val oldCount = player.mediaItemCount
            if (!player.hasNextMediaItem() && player.repeatMode == Player.REPEAT_MODE_OFF) {
                extendQueue(player, allowLocalFallback = true)
            }
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
            } else if (player.mediaItemCount > oldCount) {
                player.seekTo(oldCount, 0L)
            } else {
                stoppedByError = true
                return@launch
            }
            player.prepare()
            player.play()
        }
    }

    /**
     * Appends fresh YouTube Music radio tracks (seeded by what's playing now, the previous track and a couple of
     * the listener's recent/liked songs), skipping anything already queued or heard very recently.
     * When [allowLocalFallback] is true and online radio returns nothing, falls back to local library/offline tracks
     * so playback never stops dead.
     */
    private suspend fun extendQueue(player: Player, allowLocalFallback: Boolean = false): Int {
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
            val stale = LinkedHashMap<String, Track>()
            for (seed in seeds) {
                for (t in app.innerTube.fetchRadio(seed, cookies, 30)) {
                    if (t.id in queued || t.id in fresh) continue
                    if (t.id in recent) {
                        if (t.id !in stale) stale[t.id] = t
                    } else {
                        fresh[t.id] = t
                    }
                }
                if (fresh.size >= 10) break
            }
            var toAdd = (if (fresh.isNotEmpty()) fresh.values.toList() else stale.values.toList()).take(20)

            // Fallback to local downloads / liked / history if online radio returned nothing
            if (toAdd.isEmpty() && allowLocalFallback) {
                val localPool = LinkedHashMap<String, Track>()
                lib.downloads.shuffled().forEach { t ->
                    if (t.id !in queued && t.id !in localPool) localPool[t.id] = t
                }
                (lib.liked + lib.history).shuffled().forEach { t ->
                    if (t.id !in queued && t.id !in localPool) localPool[t.id] = t
                }
                toAdd = localPool.values.take(15)
            }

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
        cancelCrossfade(activePlayer)
        (activePlayer ?: mediaSession?.player)?.let { player ->
            player.playWhenReady = false
            player.pause()
            player.stop()
            player.clearMediaItems()
        }
        stopSelf()
    }

    /**
     * ExoPlayer may report TIME_UNSET for live/streamed items even when the catalog has
     * a reliable duration. Use the track metadata as a fallback so crossfade is not
     * silently disabled for those streams.
     */
    private fun knownTrackDurationMs(item: MediaItem?): Long {
        if (item == null) return 0L
        val metadataSeconds = item.mediaMetadata.extras?.getLong("opus_dur_sec", 0L) ?: 0L
        if (metadataSeconds > 0L) return metadataSeconds * 1_000L
        val streamSeconds = app.innerTube.peekStream(item.mediaId)?.durationSec ?: 0L
        if (streamSeconds > 0L) return streamSeconds * 1_000L
        val track = app.trackRegistry[item.mediaId] ?: return 0L
        if (track.durationSec > 0L) return track.durationSec * 1_000L
        val parts = track.durationStr.split(':').map { it.trim().toLongOrNull() ?: return 0L }
        if (parts.isEmpty() || parts.size > 3 || parts.any { it < 0L }) return 0L
        val seconds = parts.fold(0L) { acc, value ->
            if (acc > (Long.MAX_VALUE - value) / 60L) return 0L
            acc * 60L + value
        }
        return seconds * 1_000L
    }

    private fun cancelCrossfade(currentPlayer: ExoPlayer? = activePlayer) {
        crossfadeJob?.cancel()
        crossfadeJob = null
        val spare = secondaryPlayer
        secondaryPlayer = null
        if (spare != null && spare !== activePlayer) {
            try {
                spare.playWhenReady = false
                spare.stop()
                spare.release()
            } catch (_: Throwable) {
            }
        }
        crossfadeActive = false
        crossfadingFromId = null
        crossfadingToId = null
        crossfadeRetryForId = null
        crossfadeRetryAfterMs = 0L
        currentPlayer?.let { p ->
            if (p.volume < 0.99f) p.volume = 1f
            audioAttrsRef?.let { attrs ->
                try {
                    p.setAudioAttributes(attrs, true)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Spotify-style true dual-deck ping-pong crossfade:
     *  - The currently playing track (`outgoing`) is NEVER paused, sought, or cloned mid-song.
     *  - The NEXT track is pre-buffered silently from 0ms on a second deck (`incoming`).
     *  - At the fade boundary, `incoming` starts playing at 0ms muted, `mediaSession.player`
     *    atomically promotes `incoming`, and both tracks overlap with a 60fps smoothstep
     *    equal-power curve while `outgoing` melts out cleanly and releases.
     */
    private fun startSpotifyCrossfade(
        outgoing: ExoPlayer,
        outgoingItem: MediaItem,
        fadeMs: Long,
        trackDurationMs: Long
    ) {
        val nextIndex = outgoing.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET || nextIndex !in 0 until outgoing.mediaItemCount) return
        val nextItem = outgoing.getMediaItemAt(nextIndex)

        cancelCrossfade(outgoing)
        crossfadeActive = true
        crossfadingFromId = outgoingItem.mediaId
        crossfadingToId = nextItem.mediaId

        // Snapshot full queue so Next, Previous, Repeat, and Shuffle stay seamless after deck handoff.
        val queueSnapshot = List(outgoing.mediaItemCount) { idx -> outgoing.getMediaItemAt(idx) }
        val incoming = buildDeck(handleAudioFocus = false)
        secondaryPlayer = incoming
        incoming.repeatMode = outgoing.repeatMode
        incoming.shuffleModeEnabled = outgoing.shuffleModeEnabled
        incoming.volume = 0f
        incoming.playWhenReady = false
        incoming.setMediaItems(queueSnapshot, nextIndex, 0L)
        incoming.prepare()

        crossfadeJob = scope.launch {
            var promoted = false
            try {
                // 1. Wait for the incoming NEXT track to buffer at 0ms while outgoing plays untouched.
                while (incoming.playbackState != Player.STATE_READY &&
                    incoming.playbackState != Player.STATE_ENDED &&
                    activePlayer === outgoing &&
                    outgoing.isPlaying &&
                    outgoing.currentMediaItem?.mediaId == outgoingItem.mediaId &&
                    outgoing.hasNextMediaItem()
                ) {
                    if (incoming.playbackState == Player.STATE_IDLE) break
                    delay(25L)
                }

                if (incoming.playbackState != Player.STATE_READY ||
                    activePlayer !== outgoing ||
                    !outgoing.isPlaying ||
                    outgoing.currentMediaItem?.mediaId != outgoingItem.mediaId ||
                    outgoing.nextMediaItemIndex != nextIndex ||
                    outgoing.getMediaItemAt(nextIndex).mediaId != nextItem.mediaId
                ) {
                    return@launch
                }

                // 2. Wait for the exact configured fade boundary while outgoing plays uninterrupted.
                while (activePlayer === outgoing &&
                    outgoing.isPlaying &&
                    outgoing.currentMediaItem?.mediaId == outgoingItem.mediaId &&
                    outgoing.hasNextMediaItem() &&
                    ((outgoing.duration.takeIf { it > 0L } ?: trackDurationMs) - outgoing.currentPosition) > fadeMs
                ) {
                    delay(16L)
                }

                if (activePlayer !== outgoing ||
                    !outgoing.isPlaying ||
                    outgoing.currentMediaItem?.mediaId != outgoingItem.mediaId ||
                    outgoing.nextMediaItemIndex != nextIndex ||
                    outgoing.getMediaItemAt(nextIndex).mediaId != nextItem.mediaId
                ) {
                    return@launch
                }

                // 3. Start incoming track at 0ms muted so its audio renderer is live before volume rises.
                incoming.volume = 0f
                incoming.play()
                var startWait = 0L
                while (!incoming.isPlaying && startWait < 1_000L) {
                    if (activePlayer !== outgoing ||
                        !outgoing.isPlaying ||
                        outgoing.currentMediaItem?.mediaId != outgoingItem.mediaId
                    ) {
                        return@launch
                    }
                    delay(8L)
                    startWait += 8L
                }
                if (!incoming.isPlaying ||
                    activePlayer !== outgoing ||
                    !outgoing.isPlaying ||
                    outgoing.currentMediaItem?.mediaId != outgoingItem.mediaId
                ) {
                    return@launch
                }

                // 4. Sync any radio/user items appended to the queue tail during pre-buffering.
                if (outgoing.mediaItemCount > incoming.mediaItemCount) {
                    val extras = (incoming.mediaItemCount until outgoing.mediaItemCount)
                        .map { outgoing.getMediaItemAt(it) }
                    if (extras.isNotEmpty()) incoming.addMediaItems(extras)
                }
                incoming.repeatMode = outgoing.repeatMode

                // 5. Promote incoming deck to MediaSession atomically (outgoing keeps playing smoothly!).
                detachPrimaryListeners(outgoing)
                activePlayer = incoming
                secondaryPlayer = outgoing
                promoted = true
                attachPrimaryListeners(incoming)
                mediaSession?.player = incoming

                app.trackRegistry[nextItem.mediaId]?.let { app.store.addHistory(it) }
                reportWatchHistoryIfNeeded(nextItem.mediaId)
                prefetchNext(incoming)
                ensureQueue(incoming)

                // 6. 60fps smoothstep equal-power crossfade — zero discontinuity on either track.
                val outDur = outgoing.duration.takeIf { it > 0L } ?: trackDurationMs
                val outRem = if (outDur > 0L) (outDur - outgoing.currentPosition).coerceAtLeast(250L) else fadeMs
                val actualFadeMs = minOf(fadeMs.coerceAtLeast(250L), outRem).coerceAtLeast(250L)
                val t0 = System.nanoTime()
                val fadeNanos = actualFadeMs * 1_000_000L

                while (true) {
                    val progress = ((System.nanoTime() - t0).toDouble() / fadeNanos.toDouble()).coerceIn(0.0, 1.0)
                    val eased = progress * progress * (3.0 - 2.0 * progress)
                    val outVol = kotlin.math.cos(eased * Math.PI / 2.0).toFloat().coerceIn(0f, 1f)
                    val inVol = kotlin.math.sin(eased * Math.PI / 2.0).toFloat().coerceIn(0f, 1f)
                    outgoing.volume = outVol
                    incoming.volume = inVol
                    if (progress >= 1.0 || !incoming.playWhenReady || !incoming.isPlaying) break
                    delay(16L)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // If anything failed before promotion, outgoing remains untouched at full volume.
            } finally {
                if (promoted) {
                    incoming.volume = 1f
                    try {
                        outgoing.playWhenReady = false
                        outgoing.stop()
                        outgoing.release()
                    } catch (_: Throwable) {
                    }
                    if (secondaryPlayer === outgoing) secondaryPlayer = null
                    // Transfer audio focus cleanly to the newly active deck now that outgoing released it.
                    audioAttrsRef?.let { attrs ->
                        try {
                            incoming.setAudioAttributes(attrs, true)
                        } catch (_: Throwable) {
                        }
                    }
                    crossfadeRetryForId = null
                    crossfadeRetryAfterMs = 0L
                } else {
                    try {
                        incoming.playWhenReady = false
                        incoming.stop()
                        incoming.release()
                    } catch (_: Throwable) {
                    }
                    if (secondaryPlayer === incoming) secondaryPlayer = null
                    outgoing.volume = 1f
                    crossfadeRetryForId = outgoingItem.mediaId
                    crossfadeRetryAfterMs = System.currentTimeMillis() + CROSSFADE_RETRY_DELAY_MS
                }
                crossfadingFromId = null
                crossfadingToId = null
                crossfadeActive = false
            }
        }
    }

    override fun onDestroy() {
        cancelCrossfade(activePlayer)
        try {
            networkCallback?.let { cb -> connectivityManager?.unregisterNetworkCallback(cb) }
        } catch (_: Exception) {
        }
        networkCallback = null
        connectivityManager = null
        retryJob?.cancel()
        prefetchJob?.cancel()
        scope.cancel()
        activePlayer?.let { detachPrimaryListeners(it) }
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        activePlayer = null
        try {
            streamCache?.release()
        } catch (_: Exception) {
        }
        streamCache = null
        super.onDestroy()
    }
}
