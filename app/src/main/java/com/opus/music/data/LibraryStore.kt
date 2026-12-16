package com.opus.music.data

import android.content.Context
import com.opus.music.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LibraryStore(private val context: Context) {
    private val file = File(context.filesDir, "opus_library.json")
    val downloadsDir: File = File(context.filesDir, "downloads").apply { mkdirs() }

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<LibraryData> = _state.asStateFlow()

    private fun loadFromDisk(): LibraryData {
        if (!file.exists()) return LibraryData()
        return try {
            val root = JSONObject(file.readText())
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
        } catch (_: Exception) {
            LibraryData()
        }
    }

    @Synchronized
    private fun save(data: LibraryData) {
        _state.value = data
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
            val tmp = File(context.filesDir, "opus_library.json.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(file)
        } catch (_: Exception) {}
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val cur = _state.value
        save(cur.copy(settings = transform(cur.settings)))
    }

    fun toggleLike(track: Track): Boolean {
        val cur = _state.value
        val exists = cur.liked.any { it.id == track.id }
        val updated = if (exists) cur.liked.filterNot { it.id == track.id } else listOf(track) + cur.liked
        save(cur.copy(liked = updated))
        return !exists
    }

    fun isLiked(id: String): Boolean = _state.value.liked.any { it.id == id }

    fun addHistory(track: Track) {
        val cur = _state.value
        val dedup = listOf(track) + cur.history.filterNot { it.id == track.id }
        val updatedCounts = LinkedHashMap(cur.playCounts)
        val prev = updatedCounts[track.id] ?: 0
        updatedCounts[track.id] = prev + 1
        save(cur.copy(history = dedup.take(80), playCounts = updatedCounts))
    }

    fun clearHistory() {
        save(_state.value.copy(history = emptyList(), playCounts = emptyMap()))
    }

    fun addRecentSearch(query: String) {
        val q = query.trim()
        if (q.length < 2) return
        val cur = _state.value
        val updated = (listOf(q) + cur.recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(12)
        save(cur.copy(recentSearches = updated))
    }

    fun removeRecentSearch(query: String) {
        val cur = _state.value
        save(cur.copy(recentSearches = cur.recentSearches.filterNot { it.equals(query, ignoreCase = true) }))
    }

    fun clearRecentSearches() {
        save(_state.value.copy(recentSearches = emptyList()))
    }

    fun clearDownloads() {
        val cur = _state.value
        cur.downloads.forEach { t -> t.localFile?.let { File(it).delete() } }
        downloadsDir.listFiles()?.forEach { it.delete() }
        save(cur.copy(downloads = emptyList()))
    }

    fun addDownload(track: Track) {
        val cur = _state.value
        val updated = listOf(track) + cur.downloads.filterNot { it.id == track.id }
        save(cur.copy(downloads = updated))
    }

    fun removeDownload(id: String) {
        val cur = _state.value
        cur.downloads.find { it.id == id }?.localFile?.let { File(it).delete() }
        save(cur.copy(downloads = cur.downloads.filterNot { it.id == id }))
    }

    fun findOffline(id: String): Track? =
        _state.value.downloads.find { it.id == id && it.localFile != null && File(it.localFile).exists() }

    fun createPlaylist(name: String, initialTrack: Track? = null): Playlist {
        val cur = _state.value
        val pl = Playlist(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "My Playlist" },
            tracks = if (initialTrack != null) listOf(initialTrack) else emptyList()
        )
        save(cur.copy(playlists = listOf(pl) + cur.playlists))
        return pl
    }

    fun createPlaylistWithTracks(name: String, tracks: List<Track>): Playlist {
        val cur = _state.value
        val pl = Playlist(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "Imported Playlist" },
            tracks = tracks.distinctBy { it.id }
        )
        save(cur.copy(playlists = listOf(pl) + cur.playlists))
        return pl
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        val cur = _state.value
        val updated = cur.playlists.map { pl ->
            if (pl.id == playlistId && pl.tracks.none { it.id == track.id }) {
                pl.copy(tracks = pl.tracks + track)
            } else pl
        }
        save(cur.copy(playlists = updated))
    }

    fun deletePlaylist(playlistId: String) {
        val cur = _state.value
        save(cur.copy(playlists = cur.playlists.filterNot { it.id == playlistId }))
    }
}
