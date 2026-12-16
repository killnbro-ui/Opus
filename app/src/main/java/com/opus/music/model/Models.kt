package com.opus.music.model

import org.json.JSONArray
import org.json.JSONObject

data class Track(
    val id: String,
    val title: String,
    val channel: String,
    val durationSec: Long = 0L,
    val durationStr: String = "",
    val thumbnail: String = "",
    val qualityLabel: String = "",
    val localFile: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("channel", channel)
        put("durationSec", durationSec)
        put("durationStr", durationStr)
        put("thumbnail", thumbnail)
        put("qualityLabel", qualityLabel)
        if (localFile != null) put("localFile", localFile)
    }

    companion object {
        fun fromJson(o: JSONObject): Track = Track(
            id = o.optString("id", ""),
            title = o.optString("title", "Unknown"),
            channel = o.optString("channel", ""),
            durationSec = o.optLong("durationSec", 0L),
            durationStr = o.optString("durationStr", ""),
            thumbnail = o.optString("thumbnail", ""),
            qualityLabel = o.optString("qualityLabel", ""),
            localFile = o.optString("localFile", "").ifBlank { null }
        )
    }
}

data class Playlist(
    val id: String,
    val name: String,
    val tracks: List<Track> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): Playlist {
            val arr = o.optJSONArray("tracks") ?: JSONArray()
            val list = mutableListOf<Track>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(Track.fromJson(it)) }
            }
            return Playlist(
                id = o.optString("id", ""),
                name = o.optString("name", "Playlist"),
                tracks = list
            )
        }
    }
}

enum class SearchFilter(val label: String, val ytmParams: String?) {
    TOP("Top", null),
    SONGS("Songs", "EgWKAQIIAWoKEAMQBBAJEAoQBQ=="),
    ARTISTS("Artists", "EgWKAQIgAWoKEAMQBBAJEAoQBQ=="),
    ALBUMS("Albums", "EgWKAQIYAWoKEAMQBBAJEAoQBQ=="),
    PLAYLISTS("Playlists", "EgWKAQIoAWoKEAMQBBAJEAoQBQ=="),
    VIDEOS("Videos", "EgWKAQIQAWoKEAMQBBAJEAoQBQ==")
}

data class BrowseItem(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val thumbnail: String = "",
    val kind: String = "album" // "artist", "album", "playlist"
)

data class SearchBundle(
    val query: String,
    val filter: SearchFilter,
    val tracks: List<Track> = emptyList(),
    val collections: List<BrowseItem> = emptyList()
)

data class HomeShelfItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val thumbnail: String = "",
    val track: Track? = null,
    val collection: BrowseItem? = null
)

data class HomeShelf(
    val id: String,
    val title: String,
    val strapline: String = "",
    val style: String = "carousel", // "quick_picks" (4-row horizontal pager), "carousel" (square cover-art row)
    val items: List<HomeShelfItem> = emptyList()
)

data class StreamInfo(
    val id: String,
    val title: String,
    val channel: String,
    val durationSec: Long,
    val thumbnail: String,
    val audioUrl: String,
    val mimeType: String,
    val bitrateKbps: Int,
    val codecLabel: String,
    val qualityLabel: String,
    val userAgent: String,
    val sponsorSegments: List<Pair<Double, Double>> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val clientTag: String = "",
    val expireAtMs: Long = 0L,
    val playbackTrackingUrl: String = "",
    val contentLength: Long = -1L
)

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class LyricsResult(
    val trackId: String,
    val found: Boolean,
    val synced: Boolean,
    val lines: List<LyricLine> = emptyList(),
    val plain: String = ""
)

data class AppSettings(
    val themeMode: Int = 0, // 0=Dark, 1=Light, 2=Baby Pink, 3=AMOLED
    val playerStyle: Int = 0, // 0=Classic Glass, 1=Material 3 Expressive, 2=Blur Liquid Glass
    val glowEnabled: Boolean = true,
    val lyricsEnabled: Boolean = true,
    val sponsorBlock: Boolean = true,
    val autoUpdateCheck: Boolean = true,
    val ytCookies: String = "",
    val listenTogetherName: String = "",
    val listenTogetherServer: String = "",
    val profileAvatarPath: String = "",
    val liquidGlassEnabled: Boolean = true,
    val liquidGlassTint: Float = 0.36f,
    val accentColorHex: String = "",
    val eqEnabled: Boolean = false,
    val eqPreset: String = "Flat",
    val eqBands: List<Int> = listOf(0, 0, 0, 0, 0),
    val bassBoostStrength: Int = 0,
    val volumeNormalization: Boolean = false,
    val gaplessPlayback: Boolean = true,
    val crossfadeSeconds: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("themeMode", themeMode)
        put("darkTheme", themeMode == 0 || themeMode == 3)
        put("playerStyle", playerStyle)
        put("glowEnabled", glowEnabled)
        put("lyricsEnabled", lyricsEnabled)
        put("sponsorBlock", sponsorBlock)
        put("autoUpdateCheck", autoUpdateCheck)
        put("ytCookies", ytCookies)
        put("listenTogetherName", listenTogetherName)
        put("listenTogetherServer", listenTogetherServer)
        put("profileAvatarPath", profileAvatarPath)
        put("liquidGlassEnabled", liquidGlassEnabled)
        put("liquidGlassTint", liquidGlassTint.toDouble())
        put("accentColorHex", accentColorHex)
        put("eqEnabled", eqEnabled)
        put("eqPreset", eqPreset)
        put("eqBands", JSONArray().apply { eqBands.forEach { put(it) } })
        put("bassBoostStrength", bassBoostStrength)
        put("volumeNormalization", volumeNormalization)
        put("gaplessPlayback", gaplessPlayback)
        put("crossfadeSeconds", crossfadeSeconds)
    }

    companion object {
        fun fromJson(o: JSONObject?): AppSettings {
            if (o == null) return AppSettings()
            val mode = if (o.has("themeMode")) {
                o.optInt("themeMode", 0).coerceIn(0, 3)
            } else {
                if (o.optBoolean("darkTheme", true)) 0 else 1
            }
            val bandsArr = o.optJSONArray("eqBands")
            val parsedBands = if (bandsArr != null && bandsArr.length() == 5) {
                List(5) { idx -> bandsArr.optInt(idx, 0).coerceIn(-1200, 1200) }
            } else {
                listOf(0, 0, 0, 0, 0)
            }
            return AppSettings(
                themeMode = mode,
                playerStyle = o.optInt("playerStyle", 0).coerceIn(0, 2),
                glowEnabled = o.optBoolean("glowEnabled", true),
                lyricsEnabled = o.optBoolean("lyricsEnabled", true),
                sponsorBlock = o.optBoolean("sponsorBlock", true),
                autoUpdateCheck = o.optBoolean("autoUpdateCheck", true),
                ytCookies = o.optString("ytCookies", ""),
                listenTogetherName = o.optString("listenTogetherName", ""),
                listenTogetherServer = o.optString("listenTogetherServer", ""),
                profileAvatarPath = o.optString("profileAvatarPath", ""),
                liquidGlassEnabled = o.optBoolean("liquidGlassEnabled", true),
                liquidGlassTint = o.optDouble("liquidGlassTint", 0.36).toFloat().coerceIn(0f, 1f),
                accentColorHex = o.optString("accentColorHex", ""),
                eqEnabled = o.optBoolean("eqEnabled", false),
                eqPreset = o.optString("eqPreset", "Flat"),
                eqBands = parsedBands,
                bassBoostStrength = o.optInt("bassBoostStrength", 0).coerceIn(0, 1000),
                volumeNormalization = o.optBoolean("volumeNormalization", false),
                gaplessPlayback = o.optBoolean("gaplessPlayback", true),
                crossfadeSeconds = o.optInt("crossfadeSeconds", 0).coerceIn(0, 12)
            )
        }
    }
}

data class LibraryData(
    val liked: List<Track> = emptyList(),
    val history: List<Track> = emptyList(),
    val downloads: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val recentSearches: List<String> = emptyList(),
    val playCounts: Map<String, Int> = emptyMap()
)
