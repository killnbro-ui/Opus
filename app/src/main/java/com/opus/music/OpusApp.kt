package com.opus.music

import androidx.multidex.MultiDexApplication
import com.opus.music.data.InnerTubeClient
import com.opus.music.data.LibraryStore
import com.opus.music.model.Track
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide singletons shared by the UI (MainActivity / PlayerController) and the background
 * playback service, so queue handling no longer depends on the Activity staying alive.
 */
class OpusApp : MultiDexApplication() {
    lateinit var innerTube: InnerTubeClient
        private set
    lateinit var store: LibraryStore
        private set

    /** Full Track details by video id, shared between the UI and the playback service. */
    val trackRegistry = ConcurrentHashMap<String, Track>()

    override fun onCreate() {
        super.onCreate()
        innerTube = InnerTubeClient()
        store = LibraryStore(applicationContext)
    }

    companion object {
        const val VERSION_NAME = "1.0.6"
        const val VERSION_CODE = 8
    }
}
