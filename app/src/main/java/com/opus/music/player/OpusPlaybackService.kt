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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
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
        private val RETRY_BACKOFF_MS = longArrayOf(350L, 900L, 1_800L, 3_000L)
    }

    private var mediaSession: MediaSession? = null
    private val audioProcessor by lazy { OpusAudioProcessor { status -> app.dspStatus = status } }
    private var fadeOutPlayer: ExoPlayer? = null
    private var crossfadeJob: Job? = null
    private var crossfadeActive = false
    private var crossfadingFromId: String? = null
    private var prefetchedForId: String? = null
    private var streamCache: SimpleCache? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val extendMutex = Mutex()
    private var prefetchJob: Job? = null
    private var retryJob: Job? = null
    private var consecutiveErrors = 0
    private var stoppedByError = false
    private val retryCounts = HashMap<String, Int>()
    private val reportedIds = HashSet<String>()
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
        val mediaSourceFactory = DefaultMediaSourceFactory(routedFactory)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                60_000, // maxBufferMs
                1_000,  // bufferForPlaybackMs (fast music start)
                2_000   // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        audioProcessor.updateSettings(app.store.state.value.settings)
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(audioProcessor))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }
        }

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                retryJob?.cancel()
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
                ) {
                    if (!crossfadeActive || mediaItem?.mediaId == crossfadingFromId) {
                        cancelCrossfade(player)
                    }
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
                if (!playWhenReady) {
                    cancelCrossfade(player)
                }
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    stoppedByError = false
                    retryJob?.cancel()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handleError(player)
            }
        })

        // Track active audio session id (for Device System Equalizer launcher)
        app.activeAudioSessionId = player.audioSessionId
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                app.activeAudioSessionId = audioSessionId
            }
        })

        // Live-apply software DSP EQ, BassBoost, and Volume Normalization instantly on any Settings change
        scope.launch {
            app.store.state.collect { libData ->
                audioProcessor.updateSettings(libData.settings)
            }
        }

        // Gapless pre-resolver + true dual-deck overlapping Crossfade loop
        scope.launch {
            while (true) {
                delay(120L)
                val s = app.store.state.value.settings
                val curItem = player.currentMediaItem
                val dur = player.duration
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
                        player.hasNextMediaItem() &&
                        player.repeatMode != Player.REPEAT_MODE_ONE &&
                        dur > cfMs + 3_000L &&
                        remaining in 800L..cfMs
                    ) {
                        startDualDeckCrossfade(
                            mainPlayer = player,
                            routedFactory = routedFactory,
                            audioAttrs = audioAttrs,
                            outgoingItem = curItem,
                            startPosMs = pos,
                            fadeMs = remaining.coerceAtMost(cfMs)
                        )
                    }
                }
            }
        }

        registerNetworkRecovery(player)

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, com.opus.music.MainActivity::class.java)
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val sessionPi = PendingIntent.getActivity(this, 0, launchIntent, piFlags)

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionPi)
            .build()
    }

    /** Automatically resumes playback when connectivity returns after a transient network drop. */
    private fun registerNetworkRecovery(player: ExoPlayer) {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        if (!stoppedByError) return@launch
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
        if (!reportedIds.add(videoId)) return
        scope.launch(Dispatchers.IO) {
            app.innerTube.reportPlayback(stream, cookies)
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
        mediaSession?.player?.let { player ->
            player.playWhenReady = false
            player.pause()
            player.stop()
            player.clearMediaItems()
        }
        stopSelf()
    }

    private fun cancelCrossfade(mainPlayer: ExoPlayer?) {
        crossfadeJob?.cancel()
        crossfadeJob = null
        try {
            fadeOutPlayer?.stop()
            fadeOutPlayer?.release()
        } catch (_: Throwable) {
        }
        fadeOutPlayer = null
        crossfadeActive = false
        crossfadingFromId = null
        mainPlayer?.let {
            if (it.volume < 0.99f) it.volume = 1f
        }
    }

    private fun startDualDeckCrossfade(
        mainPlayer: ExoPlayer,
        routedFactory: DataSource.Factory,
        audioAttrs: AudioAttributes,
        outgoingItem: MediaItem,
        startPosMs: Long,
        fadeMs: Long
    ) {
        cancelCrossfade(mainPlayer)
        crossfadeActive = true
        crossfadingFromId = outgoingItem.mediaId

        val outgoing = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(routedFactory))
            .setAudioAttributes(audioAttrs, false) // Do NOT steal audio focus from mainPlayer
            .build()
        fadeOutPlayer = outgoing

        outgoing.setMediaItem(outgoingItem, startPosMs)
        outgoing.volume = 1f
        outgoing.playWhenReady = true
        outgoing.prepare()

        crossfadeJob = scope.launch {
            try {
                // Wait briefly for cached outgoing track to become READY (~20-60ms from SimpleCache)
                var waited = 0L
                while (outgoing.playbackState == Player.STATE_BUFFERING && waited < 900L) {
                    delay(25L)
                    waited += 25L
                }
                if (!mainPlayer.isPlaying || mainPlayer.currentMediaItem?.mediaId != outgoingItem.mediaId || !mainPlayer.hasNextMediaItem()) {
                    cancelCrossfade(mainPlayer)
                    return@launch
                }

                // Immediately advance mainPlayer to Track B at 0 volume while Track A continues on outgoing deck
                mainPlayer.volume = 0.01f
                mainPlayer.seekToNextMediaItem()

                // Equal-power cosine/sine crossfade curve over fadeMs
                val durationMs = fadeMs.coerceAtLeast(1000L)
                val t0 = System.currentTimeMillis()
                while (true) {
                    val elapsed = System.currentTimeMillis() - t0
                    val progress = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val outVol = kotlin.math.cos(progress * Math.PI / 2.0).toFloat().coerceIn(0f, 1f)
                    val inVol = kotlin.math.sin(progress * Math.PI / 2.0).toFloat().coerceIn(0f, 1f)
                    outgoing.volume = outVol
                    mainPlayer.volume = inVol
                    if (progress >= 1f || !mainPlayer.isPlaying) break
                    delay(40L)
                }
            } finally {
                try {
                    outgoing.stop()
                    outgoing.release()
                } catch (_: Throwable) {
                }
                if (fadeOutPlayer === outgoing) fadeOutPlayer = null
                mainPlayer.volume = 1f
                crossfadeActive = false
            }
        }
    }

    override fun onDestroy() {
        cancelCrossfade(mediaSession?.player as? ExoPlayer)
        try {
            networkCallback?.let { cb -> connectivityManager?.unregisterNetworkCallback(cb) }
        } catch (_: Exception) {
        }
        networkCallback = null
        connectivityManager = null
        retryJob?.cancel()
        prefetchJob?.cancel()
        scope.cancel()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        try {
            streamCache?.release()
        } catch (_: Exception) {
        }
        streamCache = null
        super.onDestroy()
    }
}
