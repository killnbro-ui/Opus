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
        """(?i)\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?|visualizer|mv)|lyric(?:s)?(?:\s*video)?|audio|hd|4k|hq|full\s*song|explicit|clean|remastered[^)\]]*|feat\.?[^)\]]*|ft\.?[^)\]]*)[\)\]]"""
    )
    private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")

    private fun cleanMeta(rawTitle: String, rawArtist: String): Pair<String, String> {
        var artist = rawArtist
            .replace(" - Topic", "")
            .replace("VEVO", "")
            .replace("Official", "")
            .trim()
        var title = noiseRegex.replace(rawTitle.trim(), "").substringBefore(" | ").trim()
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
        for (line in raw.lines()) {
            val text = lrcRegex.replace(line, "").trim()
            for (m in lrcRegex.findAll(line)) {
                val mins = m.groupValues[1].toLongOrNull() ?: 0L
                val secs = m.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = m.groupValues[3]
                val ms = when (fracStr.length) {
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    3 -> fracStr.toLongOrNull() ?: 0L
                    else -> 0L
                }
                out.add(LyricLine(mins * 60_000L + secs * 1000L + ms, text.ifEmpty { "♪" }))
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
        val startMs = minOf(14_000.0, dur * 0.06)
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

    suspend fun fetchLyrics(trackId: String, rawTitle: String, rawArtist: String, durationSec: Long): LyricsResult =
        withContext(Dispatchers.IO) {
            cache[trackId]?.let { return@withContext it }
            val (title, artist) = cleanMeta(rawTitle, rawArtist)
            if (title.isBlank()) {
                return@withContext LyricsResult(trackId, found = false, synced = false)
            }

            var bestRec: JSONObject? = null
            var plainFallback: JSONObject? = null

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
                            if (obj.optString("syncedLyrics", "").isNotBlank()) {
                                bestRec = obj
                            } else if (obj.optString("plainLyrics", "").isNotBlank()) {
                                plainFallback = obj
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            if (bestRec == null) {
                try {
                    val q = if (artist.isBlank()) title else "$title $artist"
                    val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                        .addQueryParameter("q", q)
                        .build()
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "OpusAndroid/1.0")
                        .build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val arr = JSONArray(resp.body?.string() ?: "[]")
                            var bestDiff = Long.MAX_VALUE
                            for (i in 0 until arr.length()) {
                                val item = arr.optJSONObject(i) ?: continue
                                if (item.optString("syncedLyrics", "").isNotBlank()) {
                                    val d = item.optLong("duration", 0L)
                                    val diff = if (durationSec > 0 && d > 0) abs(d - durationSec) else 0L
                                    if (diff < bestDiff) {
                                        bestDiff = diff
                                        bestRec = item
                                    }
                                } else if (plainFallback == null && item.optString("plainLyrics", "").isNotBlank()) {
                                    plainFallback = item
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            val rec = bestRec ?: plainFallback
            val res = if (rec != null) {
                val syncedRaw = rec.optString("syncedLyrics", "")
                val plain = rec.optString("plainLyrics", "")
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

            cache[trackId] = res
            res
        }
}
