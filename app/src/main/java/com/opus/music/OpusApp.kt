package com.opus.music

import androidx.multidex.MultiDexApplication
import com.opus.music.data.InnerTubeClient
import com.opus.music.data.LibraryStore
import com.opus.music.data.LyricsRepository
import com.opus.music.model.Track
import com.opus.music.player.PlayerController
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide singletons shared by the UI (MainActivity / PlayerController) and the background
 * playback service, so queue handling, sleep timer, and SponsorBlock skipping stay alive even
 * after the user leaves MainActivity with Back.
 */
class OpusApp : MultiDexApplication() {
    lateinit var innerTube: InnerTubeClient
        private set
    lateinit var store: LibraryStore
        private set
    lateinit var playerController: PlayerController
        private set

    /** Full Track details by video id, shared between the UI and the playback service. */
    val trackRegistry = ConcurrentHashMap<String, Track>()

    @Volatile var activeAudioSessionId: Int = 0

    override fun onCreate() {
        super.onCreate()
        innerTube = InnerTubeClient()
        store = LibraryStore(applicationContext)
        playerController = PlayerController(
            context = applicationContext,
            innerTube = innerTube,
            store = store,
            lyricsRepo = LyricsRepository(innerTube.http),
            registry = trackRegistry
        )
    }

    companion object {
        val VERSION_NAME: String get() = BuildConfig.VERSION_NAME
        val VERSION_CODE: Int get() = BuildConfig.VERSION_CODE
    }
}
