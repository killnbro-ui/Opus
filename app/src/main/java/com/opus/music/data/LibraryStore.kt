package com.opus.music.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.opus.music.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class LibraryStore(private val context: Context) {
    private val file = File(context.filesDir, "opus_library.json")
    private val atomicFile = AtomicFile(file)
    val downloadsDir: File = File(context.filesDir, "downloads").apply { mkdirs() }

    private val stateLock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "opus-library-io").apply { isDaemon = true }
    }
    private val pendingWrite = AtomicBoolean(false)

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<LibraryData> = _state.asStateFlow()

    private fun loadFromDisk(): LibraryData {
        if (!file.exists() && !File(file.path + ".bak").exists()) return LibraryData()
        return try {
            val root = JSONObject(atomicFile.openRead().bufferedReader().use { it.readText() })
            fun parseTracks(key: String): List<Track> {
                val arr = root.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(Track::fromJson) }
            }
            val plsArr = root.optJSONArray("playlists") ?: JSONArray()
            val pls = (0 until plsArr.length()).mapNotNull { plsArr.optJSONObject(it)?.let(Playlist::fromJson) }
            val searchesArr = root.optJSONArray("recentSearches") ?: JSONArray()
            val searches = (0 until searchesArr.length())
                .mapNotNull { searchesArr.optString(it, "").trim().ifBlank { null } }
            val countsObj = root.optJSONObject("playCounts")
            val counts = LinkedHashMap<String, Int>()
            if (countsObj != null) {
                val keys = countsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = countsObj.optInt(k, 0)
                    if (v > 0) counts[k] = v
                }
            }
            LibraryData(
                liked = parseTracks("liked"),
                history = parseTracks("history"),
                downloads = parseTracks("downloads").filter { it.localFile != null && File(it.localFile).exists() },
                playlists = pls,
                settings = AppSettings.fromJson(root.optJSONObject("settings")),
                recentSearches = searches,
                playCounts = counts
            )
        } catch (error: Exception) {
            // Preserve a damaged file for diagnosis/recovery instead of silently erasing it.
            runCatching {
                if (file.exists()) {
                    val damaged = File(context.filesDir, "opus_library.json.corrupt")
                    if (!damaged.exists()) file.copyTo(damaged, overwrite = false)
                }
            }
            Log.e("OpusLibrary", "Could not load library; using an empty in-memory library", error)
            LibraryData()
        }
    }

    /**
     * Atomically updates in-memory state under [stateLock] and schedules a coalesced,
     * serialized disk write on [ioExecutor] so UI frames are never blocked and concurrent
     * mutations never race or lose updates.
     */
    private fun mutate(transform: (LibraryData) -> LibraryData): LibraryData {
        val next = synchronized(stateLock) {
            val updated = transform(_state.value)
            _state.value = updated
            updated
        }
        schedulePersist()
        return next
    }

    private fun schedulePersist() {
        if (pendingWrite.compareAndSet(false, true)) {
            ioExecutor.execute {
                while (pendingWrite.compareAndSet(true, false)) {
                    val snapshot = synchronized(stateLock) { _state.value }
                    writeToDisk(snapshot)
                }
            }
        }
    }

    private fun writeToDisk(data: LibraryData) {
        try {
            val countsObj = JSONObject()
            for ((k, v) in data.playCounts) {
                countsObj.put(k, v)
            }
            val root = JSONObject().apply {
                put("liked", JSONArray().apply { data.liked.forEach { put(it.toJson()) } })
                put("history", JSONArray().apply { data.history.forEach { put(it.toJson()) } })
                put("downloads", JSONArray().apply { data.downloads.forEach { put(it.toJson()) } })
                put("playlists", JSONArray().apply { data.playlists.forEach { put(it.toJson()) } })
                put("settings", data.settings.toJson())
                put("recentSearches", JSONArray().apply { data.recentSearches.forEach { put(it) } })
                put("playCounts", countsObj)
            }
            val output = atomicFile.startWrite()
            try {
                output.write(root.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
                atomicFile.finishWrite(output)
            } catch (error: Exception) {
                atomicFile.failWrite(output)
                throw error
            }
        } catch (error: Exception) {
            Log.e("OpusLibrary", "Could not persist library changes", error)
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        mutate { cur -> cur.copy(settings = transform(cur.settings)) }
    }

    fun toggleLike(track: Track): Boolean {
        var nowLiked = false
        mutate { cur ->
            val exists = cur.liked.any { it.id == track.id }
            nowLiked = !exists
            val updated = if (exists) cur.liked.filterNot { it.id == track.id } else listOf(track) + cur.liked
            cur.copy(liked = updated)
        }
        return nowLiked
    }

    fun isLiked(id: String): Boolean = _state.value.liked.any { it.id == id }

    fun addHistory(track: Track) {
        mutate { cur ->
            val dedup = listOf(track) + cur.history.filterNot { it.id == track.id }
            val updatedCounts = LinkedHashMap(cur.playCounts)
            val prev = updatedCounts[track.id] ?: 0
            updatedCounts[track.id] = prev + 1
            cur.copy(history = dedup.take(80), playCounts = updatedCounts)
        }
    }

    fun clearHistory() {
        mutate { cur -> cur.copy(history = emptyList(), playCounts = emptyMap()) }
    }

    fun addRecentSearch(query: String) {
        val q = query.trim()
        if (q.length < 2) return
        mutate { cur ->
            val updated = (listOf(q) + cur.recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(12)
            cur.copy(recentSearches = updated)
        }
    }

    fun removeRecentSearch(query: String) {
        mutate { cur ->
            cur.copy(recentSearches = cur.recentSearches.filterNot { it.equals(query, ignoreCase = true) })
        }
    }

    fun clearRecentSearches() {
        mutate { cur -> cur.copy(recentSearches = emptyList()) }
    }

    fun clearDownloads() {
        var pathsToDelete: List<String> = emptyList()
        mutate { cur ->
            pathsToDelete = cur.downloads.mapNotNull { it.localFile }
            cur.copy(downloads = emptyList())
        }
        ioExecutor.execute {
            pathsToDelete.forEach { runCatching { File(it).delete() } }
            downloadsDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun addDownload(track: Track) {
        mutate { cur ->
            val updated = listOf(track) + cur.downloads.filterNot { it.id == track.id }
            cur.copy(downloads = updated)
        }
    }

    fun removeDownload(id: String) {
        var pathToDelete: String? = null
        mutate { cur ->
            pathToDelete = cur.downloads.find { it.id == id }?.localFile
            cur.copy(downloads = cur.downloads.filterNot { it.id == id })
        }
        ioExecutor.execute {
            pathToDelete?.let { path -> runCatching { File(path).delete() } }
            runCatching { File(downloadsDir, "${id}_art.jpg").delete() }
        }
    }

    fun findOffline(id: String): Track? =
        _state.value.downloads.find { it.id == id && it.localFile != null && File(it.localFile).exists() }

    fun createPlaylist(name: String, initialTrack: Track? = null): Playlist {
        val pl = Playlist(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "My Playlist" },
            tracks = if (initialTrack != null) listOf(initialTrack) else emptyList()
        )
        mutate { cur -> cur.copy(playlists = listOf(pl) + cur.playlists) }
        return pl
    }

    fun createPlaylistWithTracks(name: String, tracks: List<Track>): Playlist {
        val pl = Playlist(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "Imported Playlist" },
            tracks = tracks.distinctBy { it.id }
        )
        mutate { cur -> cur.copy(playlists = listOf(pl) + cur.playlists) }
        return pl
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        mutate { cur ->
            val updated = cur.playlists.map { pl ->
                if (pl.id == playlistId && pl.tracks.none { it.id == track.id }) {
                    pl.copy(tracks = pl.tracks + track)
                } else pl
            }
            cur.copy(playlists = updated)
        }
    }

    fun deletePlaylist(playlistId: String) {
        mutate { cur -> cur.copy(playlists = cur.playlists.filterNot { it.id == playlistId }) }
    }
}
