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
    val fetchedAtMs: Long = System.currentTimeMillis()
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
    val themeMode: Int = 0, // 0=Dark, 1=Light, 2=Baby Pink, 3=Christmas
    val glowEnabled: Boolean = true,
    val lyricsEnabled: Boolean = true,
    val sponsorBlock: Boolean = true,
    val autoUpdateCheck: Boolean = true,
    val ytCookies: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("themeMode", themeMode)
        put("darkTheme", themeMode == 0)
        put("glowEnabled", glowEnabled)
        put("lyricsEnabled", lyricsEnabled)
        put("sponsorBlock", sponsorBlock)
        put("autoUpdateCheck", autoUpdateCheck)
        put("ytCookies", ytCookies)
    }

    companion object {
        fun fromJson(o: JSONObject?): AppSettings {
            if (o == null) return AppSettings()
            val mode = if (o.has("themeMode")) {
                o.optInt("themeMode", 0).coerceIn(0, 3)
            } else {
                if (o.optBoolean("darkTheme", true)) 0 else 1
            }
            return AppSettings(
                themeMode = mode,
                glowEnabled = o.optBoolean("glowEnabled", true),
                lyricsEnabled = o.optBoolean("lyricsEnabled", true),
                sponsorBlock = o.optBoolean("sponsorBlock", true),
                autoUpdateCheck = o.optBoolean("autoUpdateCheck", true),
                ytCookies = o.optString("ytCookies", "")
            )
        }
    }
}

data class LibraryData(
    val liked: List<Track> = emptyList(),
    val history: List<Track> = emptyList(),
    val downloads: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val settings: AppSettings = AppSettings()
)
