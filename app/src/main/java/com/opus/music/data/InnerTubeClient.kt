package com.opus.music.data

import com.opus.music.model.StreamInfo
import com.opus.music.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class InnerTubeClient {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val streamCache = ConcurrentHashMap<String, StreamInfo>()
    @Volatile var lastExtractError: String = ""

    companion object {
        const val VISIONOS_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Safari/605.1.15"
        const val IOS_UA =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        const val TV_UA =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        const val VR_UA =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun upgradeThumbUrl(url: String, videoId: String = ""): String {
            if (url.isBlank()) {
                return if (videoId.isNotBlank()) "https://i.ytimg.com/vi/$videoId/sddefault.jpg" else ""
            }
            var u = url
            // YouTube Music album art (lh3.googleusercontent.com / yt3.ggpht.com): force 1080x1080 crisp square
            if (u.contains("googleusercontent.com") || u.contains("ggpht.com")) {
                u = u.replace(Regex("=w\\d+-h\\d+[^&?]*"), "=w1080-h1080-l95-rj")
                u = u.replace(Regex("=s\\d+[^&?]*"), "=w1080-h1080-l95-rj")
                return u
            }
            // Standard YouTube thumbnails: upgrade low-res default/mqdefault/hqdefault to sddefault
            if (u.contains("i.ytimg.com/vi/")) {
                u = u.replace("/default.jpg", "/sddefault.jpg")
                    .replace("/mqdefault.jpg", "/sddefault.jpg")
                    .replace("/hqdefault.jpg", "/sddefault.jpg")
            }
            return u
        }

        fun formatDuration(sec: Long): String {
            if (sec <= 0L) return ""
            val h = sec / 3600
            val m = (sec % 3600) / 60
            val s = sec % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }

        private fun qualityScore(mime: String, kbps: Double): Double {
            val m = mime.lowercase()
            val mult = when {
                m.contains("flac") -> 2.0
                m.contains("opus") -> 1.25
                m.contains("mp4a") || m.contains("aac") -> 1.0
                else -> 0.85
            }
            return kbps * mult
        }
    }

    @Volatile
    private var cachedVisitorData: String = ""

    private fun getVisitorData(): String {
        if (cachedVisitorData.isNotBlank()) return cachedVisitorData
        return try {
            val payload = JSONObject().put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "WEB")
                put("clientVersion", "2.20250401.00.00")
                put("hl", "en")
            }))
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                .header("User-Agent", WEB_UA)
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val vd = JSONObject(resp.body?.string() ?: "{}")
                        .optJSONObject("responseContext")
                        ?.optString("visitorData", "") ?: ""
                    if (vd.isNotBlank()) cachedVisitorData = vd
                }
            }
            cachedVisitorData
        } catch (_: Exception) {
            ""
        }
    }

    /** Multi-client InnerTube audio extractor: VISIONOS -> IOS 20.10.4 -> TVHTML5 -> ANDROID_VR. */
    suspend fun extractAudio(
        videoId: String,
        cookies: String = "",
        forceRefresh: Boolean = false
    ): StreamInfo? = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            streamCache[videoId]?.let { cached ->
                if (System.currentTimeMillis() - cached.fetchedAtMs < 25 * 60 * 1000L) {
                    return@withContext cached
                }
            }
        }
        coroutineScope {
            val sbDeferred = async {
                withTimeoutOrNull(380L) { fetchSponsorBlock(videoId) } ?: emptyList()
            }
            val vd = getVisitorData()
            val errors = mutableListOf<String>()

            // 1. VISIONOS (fast, full-length direct URLs, no PO token)
            tryClient(
                tag = "VIS",
                videoId = videoId,
                clientObj = JSONObject().apply {
                    put("clientName", "VISIONOS")
                    put("clientVersion", "1.02")
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice14,1")
                    put("osName", "visionOS")
                    put("osVersion", "2.2")
                    put("hl", "en")
                    if (vd.isNotBlank()) put("visitorData", vd)
                },
                clientIdHeader = "101",
                clientVerHeader = "1.02",
                userAgent = VISIONOS_UA,
                cookies = "",
                visitorData = vd,
                sb = sbDeferred,
                errors = errors
            )?.let { streamCache[videoId] = it; return@coroutineScope it }

            // 2. IOS 20.10.4 (no params — returns direct audio formats)
            tryClient(
                tag = "IOS",
                videoId = videoId,
                clientObj = JSONObject().apply {
                    put("clientName", "IOS")
                    put("clientVersion", "20.10.4")
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.2.22D82")
                    put("hl", "en")
                    if (vd.isNotBlank()) put("visitorData", vd)
                },
                clientIdHeader = "5",
                clientVerHeader = "20.10.4",
                userAgent = IOS_UA,
                cookies = "",
                visitorData = vd,
                sb = sbDeferred,
                errors = errors
            )?.let { streamCache[videoId] = it; return@coroutineScope it }

            // 3. TVHTML5 (supports authenticated cookies if user linked YouTube)
            tryClient(
                tag = "TV",
                videoId = videoId,
                clientObj = JSONObject().apply {
                    put("clientName", "TVHTML5")
                    put("clientVersion", "7.20250401.16.00")
                    put("hl", "en")
                    if (vd.isNotBlank()) put("visitorData", vd)
                },
                clientIdHeader = "7",
                clientVerHeader = "7.20250401.16.00",
                userAgent = TV_UA,
                cookies = cookies,
                visitorData = vd,
                sb = sbDeferred,
                errors = errors
            )?.let { streamCache[videoId] = it; return@coroutineScope it }

            // 4. ANDROID_VR 1.65.10 with visitorData
            tryClient(
                tag = "VR",
                videoId = videoId,
                clientObj = JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", "1.65.10")
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("androidSdkVersion", 32)
                    put("hl", "en")
                    if (vd.isNotBlank()) put("visitorData", vd)
                },
                clientIdHeader = "28",
                clientVerHeader = "1.65.10",
                userAgent = VR_UA,
                cookies = "",
                visitorData = vd,
                sb = sbDeferred,
                errors = errors
            )?.let { streamCache[videoId] = it; return@coroutineScope it }

            lastExtractError = errors.joinToString(" | ")
            null
        }
    }

    private suspend fun tryClient(
        tag: String,
        videoId: String,
        clientObj: JSONObject,
        clientIdHeader: String,
        clientVerHeader: String,
        userAgent: String,
        cookies: String,
        visitorData: String,
        sb: kotlinx.coroutines.Deferred<List<Pair<Double, Double>>>,
        errors: MutableList<String>
    ): StreamInfo? {
        return try {
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("context", JSONObject().put("client", clientObj))
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            val rb = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .header("User-Agent", userAgent)
                .header("X-YouTube-Client-Name", clientIdHeader)
                .header("X-YouTube-Client-Version", clientVerHeader)
                .post(payload.toString().toRequestBody(jsonMedia))
            if (visitorData.isNotBlank()) {
                rb.header("X-Goog-Visitor-Id", visitorData)
            }
            if (cookies.isNotBlank()) {
                rb.header("Cookie", cookies)
                rb.header("Origin", "https://www.youtube.com")
                buildSapisidHash(cookies, "https://www.youtube.com")?.let {
                    rb.header("Authorization", it)
                }
            }
            val body = http.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    errors.add("$tag HTTP ${resp.code}")
                    return null
                }
                resp.body?.string() ?: run { errors.add("$tag empty"); return null }
            }
            val root = JSONObject(body)
            val status = root.optJSONObject("playabilityStatus")?.optString("status", "") ?: ""
            if (status != "OK") {
                errors.add("$tag $status")
                return null
            }

            val sd = root.optJSONObject("streamingData")
            var bestFmt: JSONObject? = null
            var bestScore = -1.0
            var bestKbps = 0.0

            // Prefer audio-only adaptiveFormats first
            val adaptive = sd?.optJSONArray("adaptiveFormats")
            if (adaptive != null) {
                for (i in 0 until adaptive.length()) {
                    val f = adaptive.optJSONObject(i) ?: continue
                    val mime = f.optString("mimeType", "")
                    val url = f.optString("url", "")
                    if (!mime.startsWith("audio/") || url.isBlank()) continue
                    val kbps = f.optDouble("averageBitrate", f.optDouble("bitrate", 0.0)) / 1000.0
                    val score = qualityScore(mime, kbps)
                    if (score > bestScore) { bestScore = score; bestFmt = f; bestKbps = kbps }
                }
            }
            // Fallback to progressive formats (e.g. VISIONOS muxed mp4 with AAC audio) if no audio-only direct URL
            if (bestFmt == null) {
                val prog = sd?.optJSONArray("formats")
                if (prog != null) {
                    for (i in 0 until prog.length()) {
                        val f = prog.optJSONObject(i) ?: continue
                        val url = f.optString("url", "")
                        if (url.isBlank()) continue
                        val kbps = f.optDouble("bitrate", 128000.0) / 1000.0
                        if (bestFmt == null || kbps > bestKbps) {
                            bestFmt = f
                            bestKbps = kbps
                        }
                    }
                }
            }

            val fmt = bestFmt ?: run {
                errors.add("$tag no-url")
                return null
            }
            val audioUrl = fmt.optString("url", "")
            val rawMime = fmt.optString("mimeType", "audio/mp4")
            val cleanMime = rawMime.substringBefore(";").trim()
            val codec = when {
                rawMime.contains("flac", true) -> "FLAC"
                rawMime.contains("opus", true) -> "Opus"
                rawMime.contains("mp4a", true) || rawMime.contains("mp4", true) -> "AAC"
                else -> "Audio"
            }
            val kbpsInt = bestKbps.toInt().coerceAtMost(320)
            val qLabel = if (kbpsInt > 0) "$codec · $kbpsInt kbps" else codec

            val vdObj = root.optJSONObject("videoDetails")
            val title = vdObj?.optString("title", "Unknown") ?: "Unknown"
            val author = vdObj?.optString("author", "") ?: ""
            val dur = vdObj?.optString("lengthSeconds", "0")?.toLongOrNull() ?: 0L
            val thumbs = vdObj?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val rawThumb = if (thumbs != null && thumbs.length() > 0) {
                thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "") ?: ""
            } else ""
            val thumb = upgradeThumbUrl(rawThumb, videoId)

            StreamInfo(
                id = videoId,
                title = title,
                channel = author,
                durationSec = dur,
                thumbnail = thumb,
                audioUrl = audioUrl,
                mimeType = cleanMime,
                bitrateKbps = kbpsInt,
                codecLabel = codec,
                qualityLabel = qLabel,
                userAgent = userAgent,
                sponsorSegments = sb.await()
            )
        } catch (e: Exception) {
            errors.add("$tag ${e.javaClass.simpleName}")
            null
        }
    }

    private fun fetchSponsorBlock(videoId: String): List<Pair<Double, Double>> {
        return try {
            val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=%5B%22music_offtopic%22,%22sponsor%22,%22intro%22,%22outro%22%5D"
            val req = Request.Builder().url(url).header("User-Agent", "OpusAndroid/1.0").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string() ?: return emptyList())
                val out = mutableListOf<Pair<Double, Double>>()
                for (i in 0 until arr.length()) {
                    val seg = arr.optJSONObject(i)?.optJSONArray("segment") ?: continue
                    if (seg.length() >= 2) {
                        out.add(seg.optDouble(0, 0.0) to seg.optDouble(1, 0.0))
                    }
                }
                out
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Fast YouTube Music search via InnerTube WEB_REMIX. */
    suspend fun searchMusic(query: String, limit: Int = 25): List<Track> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val payload = JSONObject().apply {
            put("query", trimmed)
            put("params", "EgWKAQIIAWoMEAMQBBAJEAoQBRAV")
            put("context", musicContext())
        }
        val req = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://music.youtube.com")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", "1.20250101.01.00")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        val tracks = mutableListOf<Track>()
        val seen = HashSet<String>()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val root = JSONObject(resp.body?.string() ?: "{}")
                    collectMusicTracks(root, tracks, seen, limit)
                }
            }
        } catch (_: Exception) {}

        if (tracks.isEmpty()) {
            val ytPayload = JSONObject().apply {
                put("query", "$trimmed audio")
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20250101.00.00")
                    put("hl", "en")
                    put("gl", "US")
                }))
            }
            val ytReq = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                .header("User-Agent", WEB_UA)
                .post(ytPayload.toString().toRequestBody(jsonMedia))
                .build()
            try {
                http.newCall(ytReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = JSONObject(resp.body?.string() ?: "{}")
                        collectMusicTracks(root, tracks, seen, limit)
                    }
                }
            } catch (_: Exception) {}
        }
        tracks
    }

    /** Fetches YouTube Music Quick Picks (personalized if cookies are saved). */
    suspend fun fetchQuickPicks(cookies: String = "", limit: Int = 20): List<Track> = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("browseId", "FEmusic_home")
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
            buildSapisidHash(cookies, "https://music.youtube.com")?.let {
                rb.header("Authorization", it)
            }
        }

        val tracks = mutableListOf<Track>()
        val seen = HashSet<String>()
        try {
            http.newCall(rb.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val root = JSONObject(resp.body?.string() ?: "{}")
                    collectMusicTracks(root, tracks, seen, limit)
                }
            }
        } catch (_: Exception) {}

        if (tracks.isEmpty()) {
            return@withContext searchMusic("top hits 2026 official audio", limit)
        }
        tracks
    }

    /** Infinite YouTube Music Radio autoplay for a seed track. */
    suspend fun fetchRadio(videoId: String, cookies: String = "", limit: Int = 20): List<Track> = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
            put("isAudioOnly", true)
            put("context", musicContext())
        }
        val rb = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/next?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://music.youtube.com")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", "1.20250101.01.00")
            .post(payload.toString().toRequestBody(jsonMedia))

        if (cookies.isNotBlank()) {
            rb.header("Cookie", cookies)
            buildSapisidHash(cookies, "https://music.youtube.com")?.let {
                rb.header("Authorization", it)
            }
        }

        val tracks = mutableListOf<Track>()
        val seen = HashSet<String>().apply { add(videoId) }
        try {
            http.newCall(rb.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val root = JSONObject(resp.body?.string() ?: "{}")
                    collectMusicTracks(root, tracks, seen, limit)
                }
            }
        } catch (_: Exception) {}
        tracks
    }

    private fun musicContext(): JSONObject = JSONObject().put("client", JSONObject().apply {
        put("clientName", "WEB_REMIX")
        put("clientVersion", "1.20250101.01.00")
        put("hl", "en")
        put("gl", "US")
    })

    private fun buildSapisidHash(cookies: String, origin: String): String? {
        val map = cookies.split(";").mapNotNull {
            val idx = it.indexOf('=')
            if (idx > 0) it.substring(0, idx).trim() to it.substring(idx + 1).trim() else null
        }.toMap()
        val sapisid = map["SAPISID"] ?: map["__Secure-3PAPISID"] ?: return null
        val ts = System.currentTimeMillis() / 1000L
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$ts $sapisid $origin".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$digest"
    }

    private fun collectMusicTracks(node: Any?, out: MutableList<Track>, seen: MutableSet<String>, limit: Int) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { item ->
                    parseResponsiveItem(item)?.let { t ->
                        if (t.id.length == 11 && seen.add(t.id)) out.add(t)
                    }
                }
                node.optJSONObject("playlistPanelVideoRenderer")?.let { item ->
                    val id = item.optString("videoId", "")
                    if (id.length == 11 && seen.add(id)) {
                        val title = extractRunsText(item.optJSONObject("title"))
                        val artist = extractRunsText(item.optJSONObject("longBylineText"))
                            .substringBefore(" • ").trim()
                        val durStr = extractRunsText(item.optJSONObject("lengthText"))
                        val thumb = extractBestThumb(item.optJSONObject("thumbnail"), id)
                        if (title.isNotBlank()) {
                            out.add(Track(id = id, title = title, channel = artist, durationStr = durStr, thumbnail = thumb))
                        }
                    }
                }
                node.optJSONObject("videoRenderer")?.let { item ->
                    val id = item.optString("videoId", "")
                    if (id.length == 11 && seen.add(id)) {
                        val title = extractRunsText(item.optJSONObject("title"))
                        val artist = extractRunsText(item.optJSONObject("ownerText"))
                        val durStr = extractRunsText(item.optJSONObject("lengthText"))
                        val thumb = extractBestThumb(item.optJSONObject("thumbnail"), id)
                        if (title.isNotBlank()) {
                            out.add(Track(id = id, title = title, channel = artist, durationStr = durStr, thumbnail = thumb))
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectMusicTracks(node.opt(keys.next()), out, seen, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectMusicTracks(node.opt(i), out, seen, limit)
                }
            }
        }
    }

    private fun parseResponsiveItem(item: JSONObject): Track? {
        val vid = item.optJSONObject("playlistItemData")?.optString("videoId", "")
            ?.ifBlank { null }
            ?: item.optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId", "")
            ?: return null
        if (vid.length != 11) return null

        val cols = item.optJSONArray("flexColumns") ?: return null
        val title = cols.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.let(::extractRunsText)
            ?.trim() ?: ""
        if (title.isBlank()) return null

        val subText = cols.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.let(::extractRunsText) ?: ""
        val parts = subText.split(" • ").map { it.trim() }.filter { it.isNotBlank() }
        val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) } ?: ""
        val durStr = parts.lastOrNull { it.contains(":") } ?: ""
        val thumb = extractBestThumb(
            item.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail"),
            vid
        )
        return Track(id = vid, title = title, channel = artist, durationStr = durStr, thumbnail = thumb)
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
            if (url.startsWith("http")) return upgradeThumbUrl(url, videoId)
        }
        return upgradeThumbUrl("", videoId)
    }
}
