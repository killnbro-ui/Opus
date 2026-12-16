package com.opus.music.data

import com.opus.music.model.BrowseItem
import com.opus.music.model.SearchBundle
import com.opus.music.model.SearchFilter
import com.opus.music.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dedicated Spotify/SimpMusic-style Search & Browse Engine decoupled from UI screens:
 *  - Live YouTube Music-only autocomplete via music/get_search_suggestions,
 *  - Categorized search (Top / Songs / Artists / Albums / Playlists / Videos),
 *  - Hardcoded always-on anti-compilation/slop filter that preserves unverified indie artists,
 *  - Direct Artist / Album / Playlist browsing via InnerTube browseId.
 */
class SearchEngine(private val innerTube: InnerTubeClient) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    companion object {
        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val SLOP_TITLE_REGEX = Regex(
            "(?i)\\b(1\\s*hour|2\\s*hour|3\\s*hour|10\\s*hour|nonstop|non-stop|jukebox|megamix|full\\s*album\\s*mix|" +
                "compilation|best\\s+of\\s+20\\d\\d|top\\s+\\d+\\s+(songs|hits)|mashup\\s+mix|dj\\s+remix\\s+mix|" +
                "8d\\s+audio|subliminal|sped\\s+up\\s+loop|slowed\\s*\\+\\s*reverb\\s+mix|back\\s+to\\s+back\\s+hits|" +
                "playlist\\s+mix|study\\s+beats\\s+mix|sleep\\s+music\\s+\\d+\\s*h)\\b"
        )

        private val SLOP_CHANNEL_REGEX = Regex(
            "(?i)\\b(jukebox|nonstop\\s+hits|top\\s+hits\\s+mix|lofi\\s+radio\\s+24/7|music\\s+compilation|" +
                "best\\s+songs\\s+collection|dj\\s+remix\\s+zone|subliminal)\\b"
        )

        /**
         * Hardcoded anti-compilation/slop filter. Never filters out unverified or underrated indie artists;
         * only drops obvious compilation mixes, 1-hour loops, jukeboxes, and non-music slop.
         */
        fun isCompilationOrSlop(title: String, channel: String): Boolean {
            if (SLOP_TITLE_REGEX.containsMatchIn(title)) return true
            if (SLOP_CHANNEL_REGEX.containsMatchIn(channel)) return true
            return false
        }
    }

    private fun musicContext(): JSONObject = JSONObject().put("client", JSONObject().apply {
        put("clientName", "WEB_REMIX")
        put("clientVersion", "1.20250101.01.00")
        put("hl", "en")
        put("gl", "US")
    })

    /** Live YouTube Music-only search autocomplete suggestions while typing. */
    suspend fun suggest(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val payload = JSONObject().apply {
            put("input", trimmed)
            put("context", musicContext())
        }
        val req = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/music/get_search_suggestions?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://music.youtube.com")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", "1.20250101.01.00")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        val out = LinkedHashSet<String>()
        try {
            innerTube.http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val root = JSONObject(resp.body?.string() ?: "{}")
                    collectSuggestions(root, out)
                }
            }
        } catch (_: Exception) {
        }
        out.take(8)
    }

    /** Categorized Spotify/SimpMusic-style search with hardcoded anti-slop filtering. */
    suspend fun search(
        query: String,
        filter: SearchFilter = SearchFilter.TOP,
        cookies: String = "",
        limit: Int = 25
    ): SearchBundle = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext SearchBundle(trimmed, filter)

        val payload = JSONObject().apply {
            put("query", trimmed)
            if (filter.ytmParams != null) {
                put("params", filter.ytmParams)
            }
            put("context", musicContext())
        }
        val rb = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://music.youtube.com")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", "1.20250101.01.00")
            .post(payload.toString().toRequestBody(jsonMedia))
        if (cookies.isNotBlank()) {
            rb.header("Cookie", cookies)
        }

        val tracks = mutableListOf<Track>()
        val collections = mutableListOf<BrowseItem>()
        val seenTrackIds = HashSet<String>()
        val seenBrowseIds = HashSet<String>()

        try {
            innerTube.http.newCall(rb.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val root = JSONObject(resp.body?.string() ?: "{}")
                    collectSearchResults(
                        node = root,
                        filter = filter,
                        tracks = tracks,
                        collections = collections,
                        seenTrackIds = seenTrackIds,
                        seenBrowseIds = seenBrowseIds,
                        limit = limit
                    )
                }
            }
        } catch (_: Exception) {
        }

        // Apply hardcoded anti-compilation/slop filter on songs/top (keep fallback if everything got filtered)
        val cleanTracks = if (filter == SearchFilter.SONGS || filter == SearchFilter.TOP) {
            val filtered = tracks.filterNot { isCompilationOrSlop(it.title, it.channel) }
            if (filtered.isNotEmpty()) filtered else tracks
        } else {
            tracks
        }

        // If Songs/Top returned nothing, fall back to InnerTubeClient.searchMusic
        val finalTracks = if (cleanTracks.isEmpty() && (filter == SearchFilter.TOP || filter == SearchFilter.SONGS)) {
            innerTube.searchMusic(trimmed, limit)
                .filterNot { isCompilationOrSlop(it.title, it.channel) }
        } else {
            cleanTracks
        }

        SearchBundle(
            query = trimmed,
            filter = filter,
            tracks = finalTracks,
            collections = collections
        )
    }

    /** Loads playable tracks for an Artist, Album, or Playlist tapped from Search. */
    suspend fun browseCollection(item: BrowseItem, cookies: String = "", limit: Int = 50): List<Track> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().apply {
                put("browseId", item.browseId)
                put("context", musicContext())
            }
            val rb = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .header("User-Agent", WEB_UA)
                .header("Origin", "https://music.youtube.com")
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20250101.01.00")
                .post(payload.toString().toRequestBody(jsonMedia))
            if (cookies.isNotBlank()) {
                rb.header("Cookie", cookies)
            }

            val tracks = mutableListOf<Track>()
            val seen = HashSet<String>()
            try {
                innerTube.http.newCall(rb.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = JSONObject(resp.body?.string() ?: "{}")
                        collectBrowseTracks(root, item, tracks, seen, limit)
                    }
                }
            } catch (_: Exception) {
            }

            // If an artist browse page only returned a few top tracks, enrich with YTM songs by that artist
            if (item.kind == "artist" && tracks.size < 6) {
                val extra = innerTube.searchMusic(item.title, 20)
                    .filterNot { isCompilationOrSlop(it.title, it.channel) }
                for (t in extra) {
                    if (seen.add(t.id)) tracks.add(t)
                    if (tracks.size >= limit) break
                }
            }
            tracks
        }

    private fun collectSuggestions(node: Any?, out: MutableSet<String>) {
        if (out.size >= 8 || node == null) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("searchSuggestionRenderer")?.let { sr ->
                    val text = sr.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("searchEndpoint")
                        ?.optString("query", "")
                        ?.ifBlank { extractRunsText(sr.optJSONObject("suggestion")) }
                        ?: extractRunsText(sr.optJSONObject("suggestion"))
                    val clean = text.trim()
                    if (clean.isNotBlank() && !isCompilationOrSlop(clean, "")) {
                        out.add(clean)
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < 8) {
                    collectSuggestions(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= 8) break
                    collectSuggestions(node.opt(i), out)
                }
            }
        }
    }

    private fun collectSearchResults(
        node: Any?,
        filter: SearchFilter,
        tracks: MutableList<Track>,
        collections: MutableList<BrowseItem>,
        seenTrackIds: MutableSet<String>,
        seenBrowseIds: MutableSet<String>,
        limit: Int
    ) {
        if (node == null || (tracks.size >= limit && collections.size >= limit)) return
        when (node) {
            is JSONObject -> {
                // Top-result card (Artist / Album / Song hero card on "Top" tab)
                node.optJSONObject("musicCardShelfRenderer")?.let { card ->
                    val title = extractRunsText(card.optJSONObject("title")).trim()
                    val subtitle = extractRunsText(card.optJSONObject("subtitle")).trim()
                    val thumb = extractBestThumb(
                        card.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail"),
                        ""
                    )
                    val nav = card.optJSONObject("title")
                        ?.optJSONArray("runs")?.optJSONObject(0)
                        ?.optJSONObject("navigationEndpoint")
                    val watchId = nav?.optJSONObject("watchEndpoint")?.optString("videoId", "") ?: ""
                    val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId", "") ?: ""
                    if (watchId.length == 11 && seenTrackIds.add(watchId) && title.isNotBlank()) {
                        val artist = subtitle.split(" • ").map { it.trim() }
                            .firstOrNull { it.isNotBlank() && !it.equals("Song", true) && !it.equals("Video", true) } ?: ""
                        tracks.add(Track(id = watchId, title = title, channel = artist, thumbnail = InnerTubeClient.upgradeThumbUrl(thumb, watchId)))
                    } else if (browseId.isNotBlank() && seenBrowseIds.add(browseId) && title.isNotBlank()) {
                        val kind = inferKind(browseId, subtitle)
                        collections.add(BrowseItem(browseId = browseId, title = title, subtitle = subtitle, thumbnail = thumb, kind = kind))
                    }
                }

                // Standard list item (Song, Video, Artist, Album, or Playlist)
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { item ->
                    val vid = extractVideoId(item)
                    val browseId = item.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId", "") ?: ""

                    val cols = item.optJSONArray("flexColumns")
                    val title = cols?.optJSONObject(0)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                        ?.let(::extractRunsText)?.trim() ?: ""
                    val subText = cols?.optJSONObject(1)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                        ?.let(::extractRunsText)?.trim() ?: ""

                    val thumb = extractBestThumb(
                        item.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail"),
                        vid
                    )

                    val wantsCollections = filter == SearchFilter.ARTISTS || filter == SearchFilter.ALBUMS ||
                        filter == SearchFilter.PLAYLISTS || filter == SearchFilter.TOP
                    val wantsTracks = filter == SearchFilter.SONGS || filter == SearchFilter.VIDEOS ||
                        filter == SearchFilter.TOP

                    if (vid.length == 11 && wantsTracks && tracks.size < limit && seenTrackIds.add(vid) && title.isNotBlank()) {
                        val parts = subText.split(" • ").map { it.trim() }.filter { it.isNotBlank() }
                        val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) } ?: ""
                        val durStr = parts.lastOrNull { it.contains(":") } ?: ""
                        tracks.add(Track(id = vid, title = title, channel = artist, durationStr = durStr, thumbnail = thumb))
                    } else if (browseId.isNotBlank() && wantsCollections && collections.size < limit && seenBrowseIds.add(browseId) && title.isNotBlank()) {
                        val kind = inferKind(browseId, subText)
                        val kindMatches = when (filter) {
                            SearchFilter.ARTISTS -> kind == "artist"
                            SearchFilter.ALBUMS -> kind == "album"
                            SearchFilter.PLAYLISTS -> kind == "playlist"
                            else -> true
                        }
                        if (kindMatches) {
                            collections.add(BrowseItem(browseId = browseId, title = title, subtitle = subText, thumbnail = thumb, kind = kind))
                        }
                    }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    collectSearchResults(node.opt(keys.next()), filter, tracks, collections, seenTrackIds, seenBrowseIds, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectSearchResults(node.opt(i), filter, tracks, collections, seenTrackIds, seenBrowseIds, limit)
                }
            }
        }
    }

    private fun collectBrowseTracks(
        node: Any?,
        parent: BrowseItem,
        out: MutableList<Track>,
        seen: MutableSet<String>,
        limit: Int
    ) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { item ->
                    val vid = extractVideoId(item)
                    if (vid.length == 11 && seen.add(vid)) {
                        val cols = item.optJSONArray("flexColumns")
                        val title = cols?.optJSONObject(0)
                            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.optJSONObject("text")
                            ?.let(::extractRunsText)?.trim() ?: ""
                        val subText = cols?.optJSONObject(1)
                            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.optJSONObject("text")
                            ?.let(::extractRunsText)?.trim() ?: ""
                        val fixedDur = item.optJSONArray("fixedColumns")
                            ?.optJSONObject(0)
                            ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                            ?.optJSONObject("text")
                            ?.let(::extractRunsText)?.trim() ?: ""
                        val parts = subText.split(" • ").map { it.trim() }.filter { it.isNotBlank() }
                        val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) && !it.contains(":") }
                            ?: if (parent.kind == "artist") parent.title else parent.subtitle.substringBefore(" • ").trim()
                        val durStr = fixedDur.ifBlank { parts.lastOrNull { it.contains(":") } ?: "" }
                        val rawThumb = extractBestThumb(
                            item.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail"),
                            vid
                        )
                        val thumb = if (rawThumb.isNotBlank() && !rawThumb.contains("sddefault.jpg")) rawThumb
                            else parent.thumbnail.ifBlank { rawThumb }
                        if (title.isNotBlank()) {
                            out.add(Track(id = vid, title = title, channel = artist, durationStr = durStr, thumbnail = thumb))
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectBrowseTracks(node.opt(keys.next()), parent, out, seen, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectBrowseTracks(node.opt(i), parent, out, seen, limit)
                }
            }
        }
    }

    private fun extractVideoId(item: JSONObject): String {
        return item.optJSONObject("playlistItemData")?.optString("videoId", "")?.ifBlank { null }
            ?: item.optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId", "")
            ?: ""
    }

    private fun inferKind(browseId: String, subtitle: String): String {
        val sub = subtitle.lowercase()
        return when {
            browseId.startsWith("UC") || sub.startsWith("artist") -> "artist"
            browseId.startsWith("MPRE") || browseId.startsWith("OLAK") ||
                sub.startsWith("album") || sub.startsWith("single") || sub.startsWith("ep") -> "album"
            else -> "playlist"
        }
    }

    private fun extractRunsText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "") ?: "")
        }
        return sb.toString()
    }

    private fun extractBestThumb(obj: JSONObject?, videoId: String): String {
        val arr = obj?.optJSONArray("thumbnails")
        if (arr != null && arr.length() > 0) {
            val url = arr.optJSONObject(arr.length() - 1)?.optString("url", "") ?: ""
            if (url.startsWith("http")) return InnerTubeClient.upgradeThumbUrl(url, videoId)
        }
        return InnerTubeClient.upgradeThumbUrl("", videoId)
    }
}
