package com.opus.music.data

import com.opus.music.model.LyricLine
import com.opus.music.model.LyricsResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class LyricsRepository(private val http: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, LyricsResult>()
    private val noiseRegex = Regex(
        """(?i)\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?|visualizer|mv)|lyric(?:s)?(?:\s*video)?|audio|hd|4k|hq|full\s*song|explicit|clean|remastered[^)\]]*|feat\.?[^)\]]*|ft\.?[^)\]]*|slowed[^)\]]*|reverb[^)\]]*)[\)\]]"""
    )
    private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[\.:](\d{1,3}))?]""")
    private val offsetRegex = Regex("""(?i)\[offset:\s*([+-]?\d+)\s*]""")

    private fun JSONObject.nonNullString(key: String): String {
        if (isNull(key)) return ""
        val v = optString(key, "").trim()
        return if (v.equals("null", ignoreCase = true)) "" else v
    }

    private fun cleanMeta(rawTitle: String, rawArtist: String): Pair<String, String> {
        var artist = rawArtist
            .replace(" - Topic", "", ignoreCase = true)
            .replace("VEVO", "", ignoreCase = true)
            .replace("Official", "", ignoreCase = true)
            .substringBefore(",")
            .substringBefore("&")
            .substringBefore(" feat.")
            .substringBefore(" ft.")
            .trim()
        var title = noiseRegex.replace(rawTitle.trim(), "")
            .substringBefore(" | ")
            .substringBefore(" // ")
            .trim()
        val dashIdx = title.indexOf(" - ")
        if (dashIdx > 0) {
            val left = title.substring(0, dashIdx).trim()
            val right = title.substring(dashIdx + 3).trim()
            if (left.isNotEmpty() && right.isNotEmpty()) {
                if (artist.isEmpty() || artist.length > 28 || left.contains(artist, ignoreCase = true)) {
                    artist = left
                }
                title = right
            }
        }
        return title to artist
    }

    private fun parseLrc(raw: String): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        var offsetMs = 0L
        for (line in raw.lines()) {
            offsetRegex.find(line)?.let { m ->
                offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
            }
        }
        for (line in raw.lines()) {
            val matches = lrcRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val text = lrcRegex.replace(line, "").trim()
            for (m in matches) {
                val mins = m.groupValues[1].toLongOrNull() ?: 0L
                val secs = m.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = m.groupValues[3]
                val ms = when (fracStr.length) {
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    3 -> fracStr.toLongOrNull() ?: 0L
                    else -> 0L
                }
                // LRC spec: positive [offset:+N] shifts lyrics earlier (subtract N ms)
                val ts = (mins * 60_000L + secs * 1000L + ms - offsetMs).coerceAtLeast(0L)
                out.add(LyricLine(ts, text.ifEmpty { "♪" }))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    fun buildAutoSyncedLines(plain: String, durationMs: Long): List<LyricLine> {
        val dur = if (durationMs > 15_000L) durationMs else 210_000L
        data class Item(val text: String, val w: Double, var pause: Double = 0.0)
        val items = mutableListOf<Item>()
        var totalWeight = 0.0
        for (r in plain.lines()) {
            val txt = r.trim()
            if (txt.isEmpty()) {
                if (items.isNotEmpty()) items.last().pause += 1.6
                continue
            }
            val w = (txt.length / 26.0).coerceIn(1.0, 4.0)
            items.add(Item(txt, w))
            totalWeight += w
        }
        val totalPause = items.sumOf { it.pause }
        val startMs = minOf(12_000.0, dur * 0.05)
        val endMs = maxOf(startMs + 10_000.0, dur * 0.92)
        val span = maxOf(10_000.0, endMs - startMs)
        val denom = maxOf(1.0, totalWeight + totalPause)
        var acc = 0.0
        return items.map { it ->
            val t = (startMs + (acc / denom) * span).toLong()
            acc += it.w + it.pause
            LyricLine(t, it.text)
        }
    }

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    /**
     * Scores a candidate LRCLIB entry against target title, artist, and duration.
     * Higher score = better match; heavily penalizes wrong duration so synced lyrics stay locked in time.
     */
    private fun scoreCandidate(
        item: JSONObject,
        targetTitle: String,
        targetArtist: String,
        durationSec: Long
    ): Int {
        val hasSynced = item.nonNullString("syncedLyrics").isNotBlank()
        val hasPlain = item.nonNullString("plainLyrics").isNotBlank()
        if (!hasSynced && !hasPlain) return -10_000

        var score = if (hasSynced) 500 else 100
        val candTitle = norm(item.nonNullString("trackName"))
        val candArtist = norm(item.nonNullString("artistName"))
        val tNorm = norm(targetTitle)
        val aNorm = norm(targetArtist)

        if (candTitle == tNorm) score += 260
        else if (candTitle.contains(tNorm) || tNorm.contains(candTitle)) score += 120
        else score -= 220

        if (aNorm.isNotBlank()) {
            if (candArtist == aNorm) score += 220
            else if (candArtist.contains(aNorm) || aNorm.contains(candArtist)) score += 130
            else score -= 140
        }

        val d = item.optDouble("duration", 0.0).toLong()
        if (durationSec > 10L && d > 10L) {
            val diff = abs(d - durationSec)
            score += when {
                diff <= 2L -> 350
                diff <= 5L -> 240
                diff <= 10L -> 80
                diff <= 18L -> -120
                else -> -480 // Avoid wildly mistimed radio edit / live / extended cuts
            }
        }
        return score
    }

    private fun querySearchList(url: okhttp3.HttpUrl): List<JSONObject> {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "OpusAndroid/1.0")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val list = ArrayList<JSONObject>(arr.length())
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(it) }
                }
                list
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchLyrics(trackId: String, rawTitle: String, rawArtist: String, durationSec: Long): LyricsResult =
        withContext(Dispatchers.IO) {
            cache[trackId]?.let { return@withContext it }
            val (title, artist) = cleanMeta(rawTitle, rawArtist)
            if (title.isBlank()) {
                return@withContext LyricsResult(trackId, found = false, synced = false)
            }

            val candidates = ArrayList<JSONObject>()

            // 1. Exact LRCLIB /api/get (uses duration for exact synced version lock)
            if (artist.isNotBlank()) {
                try {
                    val urlB = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                        .addQueryParameter("track_name", title)
                        .addQueryParameter("artist_name", artist)
                    if (durationSec > 10L) urlB.addQueryParameter("duration", durationSec.toString())
                    val req = Request.Builder()
                        .url(urlB.build())
                        .header("User-Agent", "OpusAndroid/1.0")
                        .build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val obj = JSONObject(resp.body?.string() ?: "{}")
                            if (obj.nonNullString("syncedLyrics").isNotBlank() || obj.nonNullString("plainLyrics").isNotBlank()) {
                                candidates.add(obj)
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            // 2. Structured /api/search?track_name=&artist_name= (if exact /get missed or wasn't synced)
            val hasExactSynced = candidates.any { it.nonNullString("syncedLyrics").isNotBlank() }
            if (!hasExactSynced && artist.isNotBlank()) {
                val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                    .addQueryParameter("track_name", title)
                    .addQueryParameter("artist_name", artist)
                    .build()
                candidates.addAll(querySearchList(url))
            }

            // 3. Broad /api/search?q= fallback
            if (candidates.none { it.nonNullString("syncedLyrics").isNotBlank() }) {
                val q = if (artist.isBlank()) title else "$title $artist"
                val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                    .addQueryParameter("q", q)
                    .build()
                candidates.addAll(querySearchList(url))
            }

            // Pick highest-scoring candidate (prefers synced + exact title/artist + tight duration match)
            var bestRec: JSONObject? = null
            var bestScore = Int.MIN_VALUE
            for (cand in candidates) {
                val sc = scoreCandidate(cand, title, artist, durationSec)
                if (sc > bestScore) {
                    bestScore = sc
                    bestRec = cand
                }
            }

            val res = if (bestRec != null && bestScore > -1000) {
                val syncedRaw = bestRec.nonNullString("syncedLyrics")
                val plain = bestRec.nonNullString("plainLyrics")
                val lines = if (syncedRaw.isNotBlank()) parseLrc(syncedRaw) else emptyList()
                LyricsResult(
                    trackId = trackId,
                    found = lines.isNotEmpty() || plain.isNotBlank(),
                    synced = lines.isNotEmpty(),
                    lines = lines,
                    plain = plain
                )
            } else {
                LyricsResult(trackId, found = false, synced = false)
            }

            if (durationSec > 10L || res.synced) {
                cache[trackId] = res
            }
            res
        }
}
