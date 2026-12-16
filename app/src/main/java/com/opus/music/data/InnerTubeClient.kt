package com.opus.music.data

import com.opus.music.model.BrowseItem
import com.opus.music.model.HomeShelf
import com.opus.music.model.HomeShelfItem
import com.opus.music.model.StreamInfo
import com.opus.music.model.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class InnerTubeClient {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val sponsorHttp: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(500, TimeUnit.MILLISECONDS)
            .readTimeout(700, TimeUnit.MILLISECONDS)
            .callTimeout(900, TimeUnit.MILLISECONDS)
            .build()
    }

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val streamCache = ConcurrentHashMap<String, StreamInfo>()
    private val clientCooldownUntil = ConcurrentHashMap<String, Long>()
    private val inFlightLock = Any()
    private val inFlightExtracts = HashMap<String, CompletableDeferred<StreamInfo?>>()
    @Volatile var lastExtractError: String = ""

    // Cached brand-channel / authuser headers for signed-in sessions
    private val authLock = Any()
    @Volatile private var lastAuthCookies: String = ""
    @Volatile private var cachedAuthUser: String = "0"
    @Volatile private var cachedPageId: String = ""

    /** Returns the already-resolved stream for a track (if cached) without hitting the network. */
    fun peekStream(videoId: String): StreamInfo? = streamCache[videoId]

    /**
     * Drops a cached stream URL so the next extractAudio() fetches a fresh one (used after playback errors).
     * Also puts the failed client on a short cooldown and discards cached visitorData so retries immediately
     * switch to a healthy InnerTube client with a fresh session.
     */
    fun invalidate(videoId: String, failedClientTag: String = "") {
        val prev = streamCache.remove(videoId)
        val tagToCool = failedClientTag.ifBlank { prev?.clientTag ?: "" }
        if (tagToCool.isNotBlank()) {
            markClientFailed(tagToCool)
        }
        if (tagToCool.isBlank()) {
            cachedVisitorData = ""
        }
    }

    fun markClientFailed(tag: String) {
        if (tag.isNotBlank()) {
            clientCooldownUntil[tag] = System.currentTimeMillis() + CLIENT_COOLDOWN_MS
        }
    }

    /** Called by ExoPlayer only once googlevideo actually buffers and reaches STATE_READY. */
    fun markClientHealthy(tag: String) {
        if (tag.isNotBlank()) {
            clientCooldownUntil.remove(tag)
        }
    }

    private fun isClientHealthy(tag: String): Boolean {
        val until = clientCooldownUntil[tag] ?: return true
        return System.currentTimeMillis() >= until
    }

    private fun isStreamFresh(stream: StreamInfo): Boolean {
        val now = System.currentTimeMillis()
        if (stream.expireAtMs > 0L) {
            return now < stream.expireAtMs - EXPIRE_SAFETY_MARGIN_MS
        }
        return now - stream.fetchedAtMs < STREAM_CACHE_TTL_MS
    }

    companion object {
        /** Strips CR/LF, control chars, and non-ASCII bytes so OkHttp header validation never throws. */
        fun sanitizeCookieHeader(raw: String): String {
            if (raw.isBlank()) return ""
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                if (ch.code in 0x20..0x7E) sb.append(ch)
            }
            return sb.toString().trim()
        }

        /** Fallback TTL if googlevideo URL has no &expire= parameter. */
        private const val STREAM_CACHE_TTL_MS = 40 * 60 * 1000L
        /** Refresh cached URLs 10 minutes before googlevideo's real expiry timestamp. */
        private const val EXPIRE_SAFETY_MARGIN_MS = 10 * 60 * 1000L
        /** Temporarily deprioritize a client that returned 403 / LOGIN_REQUIRED / playback failure. */
        private const val CLIENT_COOLDOWN_MS = 15 * 60 * 1000L

        private val EXPIRE_REGEX = Regex("[?&]expire=(\\d+)")
        private const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        private val DISCOVERY_QUERIES = listOf(
            "top hits official audio", "trending pop songs official audio", "chill indie hits official audio",
            "viral music hits official audio", "bollywood latest hits official audio", "hip hop new releases official audio",
            "lofi chill beats official audio", "rock classics official audio", "electronic dance hits official audio",
            "acoustic love songs official audio", "punjabi latest hits official audio", "k-pop hits official audio"
        )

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
                return if (videoId.isNotBlank() && !videoId.startsWith("local_")) "https://i.ytimg.com/vi/$videoId/sddefault.jpg" else ""
            }
            var u = url
            if (u.contains("googleusercontent.com") || u.contains("ggpht.com")) {
                u = u.replace(Regex("=w\\d+-h\\d+[^&?]*"), "=w1080-h1080-l95-rj")
                u = u.replace(Regex("=s\\d+[^&?]*"), "=w1080-h1080-l95-rj")
                return u
            }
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

        private fun parseExpireMs(url: String): Long {
            val sec = EXPIRE_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return 0L
            return sec * 1000L
        }

        private fun generateCpn(): String {
            val sb = StringBuilder(16)
            for (i in 0 until 16) {
                sb.append(CPN_ALPHABET[Random.nextInt(CPN_ALPHABET.length)])
            }
            return sb.toString()
        }

        /**
         * Scores adaptive audio formats with SimpMusic-style quality + original-track awareness:
         *  - Strongly prefers original/default audio tracks over AI-dubbed foreign language tracks.
         *  - Prefers Opus (itag 774 / 251) and Premium 256kbps AAC (itag 141) over lower-bitrate streams.
         */
        private fun qualityScore(fmt: JSONObject, mime: String, kbps: Double): Double {
            val m = mime.lowercase()
            val itag = fmt.optInt("itag", 0)
            val mult = when {
                m.contains("flac") -> 2.0
                itag == 774 -> 1.40 // High-bitrate Opus (256 kbps)
                itag == 141 -> 1.35 // YouTube Music Premium 256 kbps AAC
                m.contains("opus") -> 1.25
                m.contains("mp4a") || m.contains("aac") -> 1.0
                else -> 0.85
            }
            var score = kbps * mult

            // Multi-audio track check: avoid AI-dubbed tracks when an original/default track exists
            val audioTrack = fmt.optJSONObject("audioTrack")
            if (audioTrack != null) {
                val isDefault = audioTrack.optBoolean("audioIsDefault", false)
                val displayName = audioTrack.optString("displayName", "").lowercase()
                val isOriginal = displayName.contains("original")
                val isDubbed = displayName.contains("dubbed") || displayName.contains("auto-dubbed")
                if (isOriginal) score += 600.0
                else if (isDefault && !isDubbed) score += 500.0
                else if (isDubbed) score -= 400.0
            } else {
                // Single-track audio (no multi-audio dubs)
                score += 500.0
            }
            return score
        }
    }

    private data class ClientSpec(
        val tag: String,
        val clientIdHeader: String,
        val clientVerHeader: String,
        val userAgent: String,
        val sendCookies: Boolean,
        val thirdPartyEmbed: Boolean = false,
        val buildClientObj: (visitorData: String) -> JSONObject
    )

    private fun allClients(): List<ClientSpec> = listOf(
        ClientSpec(
            tag = "TV",
            clientIdHeader = "7",
            clientVerHeader = "7.20250401.16.00",
            userAgent = TV_UA,
            sendCookies = true
        ) { vd ->
            JSONObject().apply {
                put("clientName", "TVHTML5")
                put("clientVersion", "7.20250401.16.00")
                put("hl", "en")
                if (vd.isNotBlank()) put("visitorData", vd)
            }
        },
        ClientSpec(
            tag = "VIS",
            clientIdHeader = "101",
            clientVerHeader = "1.02",
            userAgent = VISIONOS_UA,
            sendCookies = false
        ) { vd ->
            JSONObject().apply {
                put("clientName", "VISIONOS")
                put("clientVersion", "1.02")
                put("deviceMake", "Apple")
                put("deviceModel", "RealityDevice14,1")
                put("osName", "visionOS")
                put("osVersion", "2.2")
                put("hl", "en")
                if (vd.isNotBlank()) put("visitorData", vd)
            }
        },
        ClientSpec(
            tag = "IOS",
            clientIdHeader = "5",
            clientVerHeader = "20.10.4",
            userAgent = IOS_UA,
            sendCookies = false
        ) { vd ->
            JSONObject().apply {
                put("clientName", "IOS")
                put("clientVersion", "20.10.4")
                put("deviceMake", "Apple")
                put("deviceModel", "iPhone16,2")
                put("osName", "iPhone")
                put("osVersion", "18.3.2.22D82")
                put("hl", "en")
                if (vd.isNotBlank()) put("visitorData", vd)
            }
        },
        ClientSpec(
            tag = "VR",
            clientIdHeader = "28",
            clientVerHeader = "1.65.10",
            userAgent = VR_UA,
            sendCookies = false
        ) { vd ->
            JSONObject().apply {
                put("clientName", "ANDROID_VR")
                put("clientVersion", "1.65.10")
                put("deviceMake", "Oculus")
                put("deviceModel", "Quest 3")
                put("osName", "Android")
                put("osVersion", "12L")
                put("androidSdkVersion", 32)
                put("hl", "en")
                if (vd.isNotBlank()) put("visitorData", vd)
            }
        },
        ClientSpec(
            tag = "TV_EMB",
            clientIdHeader = "85",
            clientVerHeader = "2.0",
            userAgent = TV_UA,
            sendCookies = true,
            thirdPartyEmbed = true
        ) { vd ->
            JSONObject().apply {
                put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")
                put("clientVersion", "2.0")
                put("hl", "en")
                if (vd.isNotBlank()) put("visitorData", vd)
            }
        },
        ClientSpec(
            tag = "WEB_EMB",
            clientIdHeader = "56",
            clientVerHeader = "1.20250401.01.00",
            userAgent = WEB_UA,
            sendCookies = false,
            thirdPartyEmbed = true
        ) { vd ->
            JSONObject().apply {
                put("clientName", "WEB_EMBEDDED_PLAYER")
                put("clientVersion", "1.20250401.01.00")
                put("hl", "en")
                if (vd.isNotBlank()) put("visitorData", vd)
            }
        }
    )

    @Volatile
    private var cachedVisitorData: String = ""

    private fun getVisitorData(forceNew: Boolean = false): String {
        if (!forceNew && cachedVisitorData.isNotBlank()) return cachedVisitorData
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

    /**
     * Lazily detects the active YouTube Music channel's authuser / brand pageId from account_menu
     * so signed-in brand-channel users load their real library & authenticated streams.
     */
    private fun ensureAccountHeaders(rawCookies: String) {
        val cookies = sanitizeCookieHeader(rawCookies)
        if (cookies.isBlank()) return
        if (cookies == lastAuthCookies) return
        synchronized(authLock) {
            if (cookies == lastAuthCookies) return
            lastAuthCookies = cookies
            cachedAuthUser = "0"
            cachedPageId = ""
            try {
                val payload = JSONObject().put("context", musicContext())
                val rb = Request.Builder()
                    .url("https://music.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false")
                    .header("User-Agent", WEB_UA)
                    .header("Origin", "https://music.youtube.com")
                    .header("X-YouTube-Client-Name", "67")
                    .header("X-YouTube-Client-Version", "1.20250101.01.00")
                    .header("Cookie", cookies)
                    .post(payload.toString().toRequestBody(jsonMedia))
                buildSapisidHash(cookies, "https://music.youtube.com")?.let { rb.header("Authorization", it) }
                http.newCall(rb.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val text = resp.body?.string() ?: ""
                        // Look for delegatedSessionId (brand account pageId) and authuser index if present
                        val pageMatch = Regex("\"delegatedSessionId\"\\s*:\\s*\"([^\"]+)\"").find(text)
                        if (pageMatch != null) {
                            cachedPageId = pageMatch.groupValues[1]
                        }
                        val authMatch = Regex("authuser=(\\d+)").find(text)
                        if (authMatch != null) {
                            cachedAuthUser = authMatch.groupValues[1]
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun attachAuthHeaders(rb: Request.Builder, rawCookies: String, origin: String) {
        val cookies = sanitizeCookieHeader(rawCookies)
        if (cookies.isBlank()) return
        ensureAccountHeaders(cookies)
        try {
            rb.header("Cookie", cookies)
            rb.header("Origin", origin)
            rb.header("X-Goog-Authuser", sanitizeCookieHeader(cachedAuthUser).ifBlank { "0" })
            val safePageId = sanitizeCookieHeader(cachedPageId)
            if (safePageId.isNotBlank()) {
                rb.header("X-Goog-Pageid", safePageId)
            }
            buildSapisidHash(cookies, origin)?.let {
                rb.header("Authorization", it)
            }
        } catch (_: IllegalArgumentException) {
            // Ignore malformed header values rather than crashing playback/search
        }
    }

    /**
     * SimpMusic-grade multi-client InnerTube audio extractor:
     *  - Signed-in: prioritizes authenticated TVHTML5 (unlocks 256kbps Premium & avoids bot checks) -> VIS -> IOS -> VR -> TV_EMB -> WEB_EMB.
     *  - Anonymous: VIS -> IOS -> VR -> TV_EMB -> WEB_EMB -> TV.
     *  - Deprioritizes recently failed clients (3-min cooldown) and rotates visitorData on total failure.
     */
    suspend fun extractAudio(
        videoId: String,
        cookies: String = "",
        forceRefresh: Boolean = false,
        excludeClientTag: String = ""
    ): StreamInfo? = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            streamCache[videoId]?.let { cached ->
                if (isStreamFresh(cached)) {
                    return@withContext cached
                }
            }
        }

        // Deduplicate concurrent prefetchNext + ExoPlayer ResolvingDataSource calls for the same track
        val canDedup = !forceRefresh && excludeClientTag.isBlank()
        var ownerDeferred: CompletableDeferred<StreamInfo?>? = null
        if (canDedup) {
            val existing = synchronized(inFlightLock) {
                val active = inFlightExtracts[videoId]
                if (active != null) {
                    active
                } else {
                    val created = CompletableDeferred<StreamInfo?>()
                    inFlightExtracts[videoId] = created
                    ownerDeferred = created
                    null
                }
            }
            if (existing != null) {
                return@withContext existing.await()
            }
        }

        var finalResult: StreamInfo? = null
        try {
            finalResult = coroutineScope {
                val sbDeferred = async {
                    withTimeoutOrNull(380L) { fetchSponsorBlock(videoId) } ?: emptyList()
                }
                if (forceRefresh) {
                    streamCache.remove(videoId)
                }
                val vd = getVisitorData(forceNew = forceRefresh)
                val errors = mutableListOf<String>()

                // Late-2026 priority: VISIONOS & TVHTML5 bypass PO-token 403 cutoffs; ANDROID_VR/IOS are last resort
                val baseOrder = if (cookies.isNotBlank()) {
                    listOf("TV", "VIS", "TV_EMB", "WEB_EMB", "IOS", "VR")
                } else {
                    listOf("VIS", "TV_EMB", "TV", "WEB_EMB", "IOS", "VR")
                }
                val byTag = allClients().associateBy { it.tag }
                val ordered = baseOrder.mapNotNull { byTag[it] }

                // Try healthy non-excluded clients first, then cooled-down / excluded clients as last resort
                val primary = ordered.filter { it.tag != excludeClientTag && isClientHealthy(it.tag) }
                val secondary = ordered.filter { it !in primary }

                for (spec in primary + secondary) {
                    tryClient(
                        spec = spec,
                        videoId = videoId,
                        cookies = if (spec.sendCookies) cookies else "",
                        visitorData = vd,
                        sb = sbDeferred,
                        errors = errors
                    )?.let {
                        sbDeferred.cancel()
                        streamCache[videoId] = it
                        return@coroutineScope it
                    }
                }

                // If every client failed on a potentially stale visitorData, rotate visitorData once and retry top 3
                if (!forceRefresh) {
                    val freshVd = getVisitorData(forceNew = true)
                    if (freshVd.isNotBlank() && freshVd != vd) {
                        val retryTags = if (cookies.isNotBlank()) listOf("TV", "VIS", "TV_EMB") else listOf("VIS", "TV_EMB", "TV")
                        for (tag in retryTags) {
                            val spec = byTag[tag] ?: continue
                            tryClient(
                                spec = spec,
                                videoId = videoId,
                                cookies = if (spec.sendCookies) cookies else "",
                                visitorData = freshVd,
                                sb = sbDeferred,
                                errors = errors
                            )?.let {
                                sbDeferred.cancel()
                                streamCache[videoId] = it
                                return@coroutineScope it
                            }
                        }
                    }
                }

                sbDeferred.cancel()
                lastExtractError = errors.joinToString(" | ")
                null
            }
            finalResult
        } finally {
            ownerDeferred?.let { deferred ->
                synchronized(inFlightLock) {
                    if (inFlightExtracts[videoId] === deferred) {
                        inFlightExtracts.remove(videoId)
                    }
                }
                deferred.complete(finalResult)
            }
        }
    }

    private suspend fun tryClient(
        spec: ClientSpec,
        videoId: String,
        cookies: String,
        visitorData: String,
        sb: kotlinx.coroutines.Deferred<List<Pair<Double, Double>>>,
        errors: MutableList<String>
    ): StreamInfo? {
        return try {
            val ctxObj = JSONObject().put("client", spec.buildClientObj(visitorData))
            if (spec.thirdPartyEmbed) {
                ctxObj.put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
            }
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("context", ctxObj)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            val rb = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .header("User-Agent", spec.userAgent)
                .header("X-YouTube-Client-Name", spec.clientIdHeader)
                .header("X-YouTube-Client-Version", spec.clientVerHeader)
                .post(payload.toString().toRequestBody(jsonMedia))
            if (visitorData.isNotBlank()) {
                rb.header("X-Goog-Visitor-Id", visitorData)
            }
            if (cookies.isNotBlank()) {
                attachAuthHeaders(rb, cookies, "https://www.youtube.com")
            }
            val body = http.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 403 || resp.code == 429) markClientFailed(spec.tag)
                    errors.add("${spec.tag} HTTP ${resp.code}")
                    return null
                }
                resp.body?.string() ?: run { errors.add("${spec.tag} empty"); return null }
            }
            val root = JSONObject(body)
            val status = root.optJSONObject("playabilityStatus")?.optString("status", "") ?: ""
            if (status != "OK") {
                if (status == "LOGIN_REQUIRED") markClientFailed(spec.tag)
                errors.add("${spec.tag} $status")
                return null
            }

            val sd = root.optJSONObject("streamingData")
            var bestFmt: JSONObject? = null
            var bestScore = -1.0
            var bestKbps = 0.0

            // Prefer audio-only adaptiveFormats with original/default audio track scoring
            val adaptive = sd?.optJSONArray("adaptiveFormats")
            if (adaptive != null) {
                for (i in 0 until adaptive.length()) {
                    val f = adaptive.optJSONObject(i) ?: continue
                    val mime = f.optString("mimeType", "")
                    val url = f.optString("url", "")
                    if (!mime.startsWith("audio/") || url.isBlank()) continue
                    val kbps = f.optDouble("averageBitrate", f.optDouble("bitrate", 0.0)) / 1000.0
                    val score = qualityScore(f, mime, kbps)
                    if (score > bestScore) { bestScore = score; bestFmt = f; bestKbps = kbps }
                }
            }
            // Fallback to progressive formats (e.g. VISIONOS muxed mp4 with AAC audio)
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

            var fmt = bestFmt ?: run {
                errors.add("${spec.tag} no-url")
                return null
            }
            var audioUrl = fmt.optString("url", "")

            // Verify googlevideo accepts this URL past the 1 MiB / 60s gate (catches mid-song 403s upfront)
            val initLen = fmt.optString("contentLength", "-1").toLongOrNull() ?: -1L
            if (!probeStreamUrl(audioUrl, spec.userAgent, initLen)) {
                // If adaptive audio 403'd (common on VISIONOS/TV), try progressive format on the same client
                var progFallback: JSONObject? = null
                var progKbps = 0.0
                val prog = sd?.optJSONArray("formats")
                if (prog != null) {
                    for (i in 0 until prog.length()) {
                        val f = prog.optJSONObject(i) ?: continue
                        val u = f.optString("url", "")
                        if (u.isBlank() || u == audioUrl) continue
                        val kbps = f.optDouble("bitrate", 128000.0) / 1000.0
                        if (progFallback == null || kbps > progKbps) {
                            progFallback = f
                            progKbps = kbps
                        }
                    }
                }
                val fallbackUrl = progFallback?.optString("url", "") ?: ""
                val fbLen = progFallback?.optString("contentLength", "-1")?.toLongOrNull() ?: -1L
                if (progFallback != null && fallbackUrl.isNotBlank() && probeStreamUrl(fallbackUrl, spec.userAgent, fbLen)) {
                    fmt = progFallback
                    audioUrl = fallbackUrl
                    bestKbps = progKbps
                } else {
                    markClientFailed(spec.tag)
                    errors.add("${spec.tag} gvs-403")
                    return null
                }
            }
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
            val contentLength = fmt.optString("contentLength", "-1").toLongOrNull() ?: -1L
            val expireAtMs = parseExpireMs(audioUrl)
            val trackingUrl = root.optJSONObject("playbackTracking")
                ?.optJSONObject("videostatsPlaybackUrl")
                ?.optString("baseUrl", "") ?: ""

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
                userAgent = spec.userAgent,
                sponsorSegments = if (sb.isCompleted) sb.await() else (withTimeoutOrNull(150L) { sb.await() } ?: emptyList()),
                clientTag = spec.tag,
                expireAtMs = expireAtMs,
                playbackTrackingUrl = trackingUrl,
                contentLength = contentLength
            )
        } catch (e: Exception) {
            errors.add("${spec.tag} ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * Fast 1-byte Range probe against googlevideo using the exact same OkHttpClient & IP stack as playback.
     * When contentLength > 1.2 MB, probes past the 1 MiB (~60s) attestation cutoff so clients that 403
     * mid-song are caught immediately before ExoPlayer starts playing.
     */
    private fun probeStreamUrl(url: String, userAgent: String, contentLength: Long = -1L): Boolean {
        return try {
            val probeOffset = if (contentLength > 1_200_000L) {
                (contentLength * 2L / 3L).coerceIn(1_200_000L, contentLength - 1L)
            } else {
                0L
            }
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=$probeOffset-$probeOffset")
                .header("Accept-Encoding", "identity")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * SimpMusic-style "Send back to Google" watch-history ping: notifies YouTube Music when a signed-in
     * user plays a track so their real YTM algorithm and FEmusic_home Quick Picks keep improving.
     */
    suspend fun reportPlayback(stream: StreamInfo, cookies: String) = withContext(Dispatchers.IO) {
        if (cookies.isBlank() || stream.playbackTrackingUrl.isBlank()) return@withContext
        try {
            val base = stream.playbackTrackingUrl
                .replace("https://s.youtube.com", "https://music.youtube.com")
            val sep = if (base.contains("?")) "&" else "?"
            val url = "${base}${sep}cpn=${generateCpn()}&ver=2&c=WEB_REMIX&cver=1.20250101.01.00"
            val rb = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_UA)
                .header("Referer", "https://music.youtube.com/")
                .get()
            attachAuthHeaders(rb, cookies, "https://music.youtube.com")
            http.newCall(rb.build()).execute().use { /* fire-and-forget */ }
        } catch (_: Exception) {
        }
    }

    private suspend fun fetchSponsorBlock(videoId: String): List<Pair<Double, Double>> =
        suspendCancellableCoroutine { cont ->
            try {
                val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=%5B%22music_offtopic%22,%22sponsor%22,%22intro%22,%22outro%22%5D"
                val req = Request.Builder().url(url).header("User-Agent", "OpusAndroid/1.0").build()
                val call = sponsorHttp.newCall(req)
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resume(emptyList())
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use { resp ->
                                if (!resp.isSuccessful) emptyList()
                                else {
                                    val bodyStr = resp.body?.string().orEmpty()
                                    if (bodyStr.isBlank()) emptyList()
                                    else {
                                        val arr = JSONArray(bodyStr)
                                        val out = mutableListOf<Pair<Double, Double>>()
                                        for (i in 0 until arr.length()) {
                                            val seg = arr.optJSONObject(i)?.optJSONArray("segment") ?: continue
                                            if (seg.length() >= 2) {
                                                out.add(seg.optDouble(0, 0.0) to seg.optDouble(1, 0.0))
                                            }
                                        }
                                        out
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            emptyList()
                        }
                        if (cont.isActive) cont.resume(result)
                    }
                })
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(emptyList())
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

    private class Candidate(val track: Track, var score: Double = 0.0)

    /**
     * Builds a fresh, personalised "Quick picks" list on every call.
     */
    suspend fun fetchQuickPicks(
        cookies: String = "",
        recentIds: List<String> = emptyList(),
        likedIds: List<String> = emptyList(),
        playedIds: Set<String> = emptySet(),
        excludeIds: Set<String> = emptySet(),
        limit: Int = 12
    ): List<Track> = withContext(Dispatchers.IO) {
        val seeds = pickSeeds(recentIds, likedIds)
        val candidates = LinkedHashMap<String, Candidate>()
        fun addAll(list: List<Track>, weight: Double) {
            val n = list.size.coerceAtLeast(1)
            list.forEachIndexed { rank, t ->
                val c = candidates.getOrPut(t.id) { Candidate(t) }
                c.score += weight * (1.0 + (n - rank).toDouble() / n)
            }
        }

        coroutineScope {
            val radioJobs = seeds.mapIndexed { i, id ->
                async { (if (i == 0) 1.4 else 1.0) to fetchRadio(id, cookies, 30) }
            }
            val homeJob = async { fetchHomeFeed(cookies, 80) }
            val discoveryJob = if (seeds.size < 2) async { searchMusic(DISCOVERY_QUERIES.random(), 20) } else null

            for (job in radioJobs) {
                val (w, list) = job.await()
                addAll(list, w)
            }
            addAll(homeJob.await(), 1.0)
            discoveryJob?.await()?.let { addAll(it, 0.8) }
        }

        if (candidates.size < limit) {
            addAll(searchMusic(DISCOVERY_QUERIES.random(), 25), 0.6)
        }

        val liked = likedIds.toHashSet()
        val ranked = candidates.values.map { c ->
            var s = c.score + Random.nextDouble() * 1.5
            if (c.track.id in excludeIds) s -= 10.0
            if (c.track.id in playedIds) s -= 2.5
            if (c.track.id in liked) s -= 1.0
            c.track to s
        }.sortedByDescending { it.second }.map { it.first }

        val out = ArrayList<Track>(limit)
        val perArtist = HashMap<String, Int>()
        for (t in ranked) {
            if (out.size >= limit) break
            val key = t.channel.trim().lowercase()
            val n = perArtist[key] ?: 0
            if (key.isEmpty() || n < 2) {
                out.add(t)
                perArtist[key] = n + 1
            }
        }
        if (out.size < limit) {
            for (t in ranked) {
                if (out.size >= limit) break
                if (t !in out) out.add(t)
            }
        }
        out
    }

    private fun <T> weightedPick(items: List<T>): T? {
        if (items.isEmpty()) return null
        val weights = items.indices.map { 1.0 / (it + 1) }
        var r = Random.nextDouble() * weights.sum()
        for (i in items.indices) {
            r -= weights[i]
            if (r <= 0.0) return items[i]
        }
        return items.last()
    }

    private fun pickSeeds(recent: List<String>, liked: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        recent.firstOrNull()?.let { out.add(it) }
        repeat(2) {
            weightedPick(recent.drop(1).take(20).filterNot { it in out })?.let { out.add(it) }
        }
        liked.shuffled().firstOrNull { it !in out }?.let { out.add(it) }
        return out.toList()
    }

    private suspend fun fetchHomeFeed(cookies: String, limit: Int): List<Track> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Track>()
        val seen = HashSet<String>()
        try {
            var root = browseJson("FEmusic_home", null, cookies) ?: return@withContext out
            collectMusicTracks(root, out, seen, limit)
            var token = findContinuation(root)
            var pages = 0
            while (token != null && out.size < limit && pages < 3) {
                root = browseJson(null, token, cookies) ?: break
                collectMusicTracks(root, out, seen, limit)
                token = findContinuation(root)
                pages++
            }
        } catch (_: Exception) {
        }
        out
    }

    /**
     * Fetches real YouTube Music Home shelves (Quick picks, Listen again, Forgotten favorites, Trending,
     * New releases, Recommended albums/playlists) plus YTM's native mood filter chips (Relax, Workout, etc.).
     */
    suspend fun fetchHomeShelves(
        cookies: String = "",
        params: String? = null,
        maxPages: Int = 3
    ): Pair<List<HomeShelf>, List<Pair<String, String>>> = withContext(Dispatchers.IO) {
        val shelves = mutableListOf<HomeShelf>()
        val seenTitles = HashSet<String>()
        val moods = mutableListOf<Pair<String, String>>()
        val seenMoods = HashSet<String>()
        try {
            var root = browseJson("FEmusic_home", null, cookies, params) ?: return@withContext (shelves to moods)
            collectMoodChips(root, moods, seenMoods)
            collectHomeShelves(root, shelves, seenTitles)
            var token = findContinuation(root)
            var pages = 1
            while (token != null && pages < maxPages && shelves.size < 10) {
                root = browseJson(null, token, cookies, null) ?: break
                collectHomeShelves(root, shelves, seenTitles)
                token = findContinuation(root)
                pages++
            }
        } catch (_: Exception) {
        }
        shelves to moods
    }

    private fun collectMoodChips(
        node: Any?,
        out: MutableList<Pair<String, String>>,
        seen: MutableSet<String>
    ) {
        if (node == null || out.size >= 10) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("chipCloudChipRenderer")?.let { chip ->
                    val label = extractRunsText(chip.optJSONObject("text")).trim()
                    val ep = chip.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                    val bId = ep?.optString("browseId", "") ?: ""
                    val p = ep?.optString("params", "") ?: ""
                    if (label.isNotBlank() && bId == "FEmusic_home" && p.isNotBlank() && seen.add(label.lowercase())) {
                        out.add(label to p)
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < 10) {
                    collectMoodChips(node.opt(keys.next()), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= 10) break
                    collectMoodChips(node.opt(i), out, seen)
                }
            }
        }
    }

    private fun collectHomeShelves(
        node: Any?,
        out: MutableList<HomeShelf>,
        seenTitles: MutableSet<String>
    ) {
        if (node == null || out.size >= 12) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicCarouselShelfRenderer")?.let { shelf ->
                    val header = shelf.optJSONObject("header")
                        ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                    val title = extractRunsText(header?.optJSONObject("title")).trim()
                    val strapline = extractRunsText(header?.optJSONObject("strapline")).trim()
                    val contents = shelf.optJSONArray("contents")
                    if (title.isNotBlank() && contents != null && seenTitles.add(title.lowercase())) {
                        val items = mutableListOf<HomeShelfItem>()
                        val seenIds = HashSet<String>()
                        var responsiveCount = 0
                        for (i in 0 until contents.length()) {
                            val entry = contents.optJSONObject(i) ?: continue
                            entry.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
                                parseResponsiveItem(r)?.let { t ->
                                    if (seenIds.add(t.id)) {
                                        responsiveCount++
                                        items.add(
                                            HomeShelfItem(
                                                id = t.id,
                                                title = t.title,
                                                subtitle = t.channel,
                                                thumbnail = t.thumbnail,
                                                track = t
                                            )
                                        )
                                    }
                                }
                            }
                            entry.optJSONObject("musicTwoRowItemRenderer")?.let { r ->
                                parseTwoRowShelfItem(r)?.let { si ->
                                    if (seenIds.add(si.id)) items.add(si)
                                }
                            }
                        }
                        if (items.isNotEmpty()) {
                            val style = if (responsiveCount >= items.size / 2 && responsiveCount >= 4) {
                                "quick_picks"
                            } else {
                                "carousel"
                            }
                            out.add(
                                HomeShelf(
                                    id = "shelf_${out.size}_${title.lowercase().replace(" ", "_")}",
                                    title = title,
                                    strapline = strapline,
                                    style = style,
                                    items = items
                                )
                            )
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < 12) {
                    collectHomeShelves(node.opt(keys.next()), out, seenTitles)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= 12) break
                    collectHomeShelves(node.opt(i), out, seenTitles)
                }
            }
        }
    }

    private fun parseTwoRowShelfItem(item: JSONObject): HomeShelfItem? {
        val title = extractRunsText(item.optJSONObject("title")).trim()
        if (title.isBlank()) return null
        val subtitle = extractRunsText(item.optJSONObject("subtitle")).trim()
        val nav = item.optJSONObject("navigationEndpoint")
        val watchId = nav?.optJSONObject("watchEndpoint")?.optString("videoId", "") ?: ""
        val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId", "") ?: ""
        val thumbObj = item.optJSONObject("thumbnailRenderer")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")

        if (watchId.length == 11) {
            val artist = subtitle.split(" • ").map { it.trim() }
                .firstOrNull { it.isNotBlank() && !it.equals("Song", true) && !it.equals("Video", true) } ?: ""
            val thumb = extractBestThumb(thumbObj, watchId)
            val track = Track(id = watchId, title = title, channel = artist, thumbnail = thumb)
            return HomeShelfItem(
                id = watchId,
                title = title,
                subtitle = artist.ifBlank { subtitle },
                thumbnail = thumb,
                track = track
            )
        }
        if (browseId.isNotBlank()) {
            val thumb = extractBestThumb(thumbObj, "")
            val subLower = subtitle.lowercase()
            val kind = when {
                browseId.startsWith("UC") || subLower.startsWith("artist") -> "artist"
                browseId.startsWith("MPRE") || browseId.startsWith("OLAK") ||
                    subLower.startsWith("album") || subLower.startsWith("single") || subLower.startsWith("ep") -> "album"
                else -> "playlist"
            }
            val col = BrowseItem(browseId = browseId, title = title, subtitle = subtitle, thumbnail = thumb, kind = kind)
            return HomeShelfItem(
                id = browseId,
                title = title,
                subtitle = subtitle,
                thumbnail = thumb,
                collection = col
            )
        }
        return null
    }

    private fun browseJson(
        browseId: String?,
        continuation: String?,
        cookies: String,
        params: String? = null
    ): JSONObject? {
        val url = if (continuation != null) {
            "https://music.youtube.com/youtubei/v1/browse?ctoken=$continuation&continuation=$continuation&type=next&prettyPrint=false"
        } else {
            "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
        }
        val payload = JSONObject().apply {
            if (browseId != null) put("browseId", browseId)
            if (!params.isNullOrBlank()) put("params", params)
            put("context", musicContext())
        }
        val rb = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://music.youtube.com")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", "1.20250101.01.00")
            .post(payload.toString().toRequestBody(jsonMedia))
        if (cookies.isNotBlank()) {
            attachAuthHeaders(rb, cookies, "https://music.youtube.com")
        }
        return http.newCall(rb.build()).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body?.string() ?: "{}")
        }
    }

    private fun findContinuation(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val tok = node.optJSONObject("nextContinuationData")?.optString("continuation", "") ?: ""
                if (tok.isNotBlank()) return tok
                val keys = node.keys()
                while (keys.hasNext()) {
                    findContinuation(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findContinuation(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    /** Infinite YouTube Music Radio autoplay for a seed track. */
    suspend fun fetchRadio(videoId: String, cookies: String = "", limit: Int = 20): List<Track> = withContext(Dispatchers.IO) {
        val advanced = radioRequest(videoId, cookies, advanced = true, limit = limit)
        if (advanced.isNotEmpty()) advanced else radioRequest(videoId, cookies, advanced = false, limit = limit)
    }

    private fun radioRequest(videoId: String, cookies: String, advanced: Boolean, limit: Int): List<Track> {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
            put("isAudioOnly", true)
            if (advanced) {
                put("params", "wAEB")
                put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
                put("enablePersistentPlaylistPanel", true)
            }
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
            attachAuthHeaders(rb, cookies, "https://music.youtube.com")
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
        } catch (_: Exception) {
        }
        return tracks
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
                node.optJSONObject("musicTwoRowItemRenderer")?.let { item ->
                    val id = item.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
                        ?.optString("videoId", "") ?: ""
                    if (id.length == 11 && seen.add(id)) {
                        val title = extractRunsText(item.optJSONObject("title"))
                        val artist = extractRunsText(item.optJSONObject("subtitle"))
                            .split(" • ").map { it.trim() }
                            .firstOrNull { it.isNotBlank() && !it.equals("Song", true) && !it.equals("Video", true) } ?: ""
                        val thumb = extractBestThumb(
                            item.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")
                                ?.optJSONObject("thumbnail"),
                            id
                        )
                        if (title.isNotBlank()) {
                            out.add(Track(id = id, title = title, channel = artist, thumbnail = thumb))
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
