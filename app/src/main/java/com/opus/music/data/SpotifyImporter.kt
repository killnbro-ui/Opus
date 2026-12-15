package com.opus.music.data

import com.opus.music.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class SpotifyImportResult(
    val playlistName: String,
    val tracks: List<Track>,
    val totalFound: Int
)

class SpotifyImporter(private val innerTube: InnerTubeClient) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val browserUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun extractPlaylistId(raw: String): String? {
        val input = raw.trim()
        // Handle spotify:playlist:<id>
        Regex("spotify:playlist:([A-Za-z0-9]+)").find(input)?.let { return it.groupValues[1] }
        // Handle open.spotify.com/playlist/<id> or embed/playlist/<id>
        Regex("playlist/([A-Za-z0-9]+)").find(input)?.let { return it.groupValues[1] }
        // Handle bare 22-char base62 ID
        if (input.matches(Regex("^[A-Za-z0-9]{22}$"))) return input
        return null
    }

    private fun resolvePlaylistId(rawUrl: String): String? {
        extractPlaylistId(rawUrl)?.let { return it }
        // Follow short links like spotify.link/... or spotify.app.link/...
        if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            return try {
                val req = Request.Builder().url(rawUrl.trim()).header("User-Agent", browserUa).build()
                client.newCall(req).execute().use { resp ->
                    extractPlaylistId(resp.request.url.toString())
                        ?: resp.body?.string()?.let { extractPlaylistId(it) }
                }
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    /**
     * Fetches a public Spotify playlist via Spotify's embed page (no API key required)
     * and matches every track on YouTube Music in parallel.
     */
    suspend fun importPlaylist(
        rawUrl: String,
        onProgress: (done: Int, total: Int, label: String) -> Unit
    ): Result<SpotifyImportResult> = withContext(Dispatchers.IO) {
        try {
            onProgress(0, 0, "Resolving Spotify link…")
            val playlistId = resolvePlaylistId(rawUrl)
                ?: return@withContext Result.failure(Exception("Invalid Spotify playlist link"))

            onProgress(0, 0, "Fetching Spotify tracks…")
            val embedUrl = "https://open.spotify.com/embed/playlist/$playlistId"
            val html = client.newCall(
                Request.Builder().url(embedUrl).header("User-Agent", browserUa).build()
            ).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception("Spotify returned HTTP ${resp.code} (is the playlist public?)"))
                }
                resp.body?.string() ?: return@withContext Result.failure(Exception("Empty Spotify response"))
            }

            val nextDataMatch = Regex(
                "<script[^>]*id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            ).find(html)
                ?: return@withContext Result.failure(Exception("Could not read playlist data (make sure it's public)"))

            val root = JSONObject(nextDataMatch.groupValues[1])
            val entity = root
                .optJSONObject("props")
                ?.optJSONObject("pageProps")
                ?.optJSONObject("state")
                ?.optJSONObject("data")
                ?.optJSONObject("entity")
                ?: return@withContext Result.failure(Exception("Playlist entity not found"))

            val playlistName = entity.optString("name", "").ifBlank {
                entity.optString("title", "Spotify Playlist")
            }
            val trackList = entity.optJSONArray("trackList")
                ?: return@withContext Result.failure(Exception("No tracks found in this Spotify playlist"))

            val spotifyTracks = mutableListOf<Pair<String, String>>()
            for (i in 0 until trackList.length()) {
                val item = trackList.optJSONObject(i) ?: continue
                val title = item.optString("title", "").trim()
                val artist = item.optString("subtitle", "").replace('\u00A0', ' ').trim()
                if (title.isNotBlank()) {
                    spotifyTracks.add(title to artist)
                }
            }

            if (spotifyTracks.isEmpty()) {
                return@withContext Result.failure(Exception("Playlist is empty"))
            }

            val total = spotifyTracks.size
            val doneCounter = AtomicInteger(0)
            val sem = Semaphore(4)

            val matched: List<Track> = coroutineScope {
                spotifyTracks.map { (title, artist) ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val query = if (artist.isNotBlank()) "$title $artist" else title
                            val hit = innerTube.searchMusic(query, limit = 1).firstOrNull()
                            val done = doneCounter.incrementAndGet()
                            onProgress(done, total, "Matching $done / $total: $title")
                            hit
                        }
                    }
                }.awaitAll().filterNotNull().distinctBy { it.id }
            }

            if (matched.isEmpty()) {
                return@withContext Result.failure(Exception("Could not match any tracks on YouTube Music"))
            }

            Result.success(
                SpotifyImportResult(
                    playlistName = playlistName,
                    tracks = matched,
                    totalFound = total
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Spotify import failed"))
        }
    }
}
