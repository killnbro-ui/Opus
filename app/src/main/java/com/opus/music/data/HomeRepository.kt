package com.opus.music.data

import com.opus.music.model.HomeShelf
import com.opus.music.model.HomeShelfItem
import com.opus.music.model.LibraryData
import com.opus.music.model.SearchFilter
import com.opus.music.model.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

data class HomeMoodChip(
    val id: String,
    val label: String,
    val query: String? = null,
    val ytmParams: String? = null
)

data class HomeFeedState(
    val quickPicks: List<Track> = emptyList(),
    val shelves: List<HomeShelf> = emptyList(),
    val moods: List<HomeMoodChip> = HomeRepository.DEFAULT_MOODS
)

/**
 * Dedicated Home feed repository (SimpMusic-style):
 *  - Fetches real YouTube Music Home shelves (Listen again, Forgotten favorites, Trending, New releases, Albums, etc.),
 *  - Parses real YTM Home mood filter chips (Relax, Energize, Workout, Focus, Commute, etc.) with fallback moods,
 *  - Combines with Opus's multi-seed Quick Picks for the 4-row horizontal Quick Picks pager,
 *  - Computes Spotify/SimpMusic-style "Jump Back In" quick-resume tiles.
 */
class HomeRepository(
    private val innerTube: InnerTubeClient,
    private val searchEngine: SearchEngine
) {
    private val shownPicks = LinkedHashSet<String>()

    companion object {
        val DEFAULT_MOODS = listOf(
            HomeMoodChip("all", "All", null, null),
            HomeMoodChip("relax", "Relax", "chill relaxing acoustic songs official audio", null),
            HomeMoodChip("workout", "Workout", "high energy workout hip hop hits official audio", null),
            HomeMoodChip("focus", "Focus", "instrumental focus lofi beats", null),
            HomeMoodChip("commute", "Commute", "feel good drive pop indie songs official audio", null),
            HomeMoodChip("party", "Party", "upbeat dance pop party hits official audio", null),
            HomeMoodChip("romance", "Romance", "romantic love songs official audio", null)
        )
    }

    fun jumpBackIn(lib: LibraryData): List<Track> {
        val out = ArrayList<Track>(6)
        val seen = HashSet<String>()
        for (t in lib.history) {
            if (seen.add(t.id)) out.add(t)
            if (out.size >= 6) return out
        }
        for (t in lib.liked) {
            if (seen.add(t.id)) out.add(t)
            if (out.size >= 6) return out
        }
        return out
    }

    suspend fun loadHome(
        mood: HomeMoodChip,
        lib: LibraryData,
        currentTrackId: String?
    ): HomeFeedState = coroutineScope {
        val cookies = lib.settings.ytCookies

        // If user tapped a real YTM mood chip (with ytmParams), fetch real mood-filtered YTM shelves!
        if (mood.ytmParams != null) {
            val (shelves, _) = innerTube.fetchHomeShelves(cookies = cookies, params = mood.ytmParams, maxPages = 2)
            val qpShelf = shelves.firstOrNull { it.style == "quick_picks" }
            val qpTracks = qpShelf?.items?.mapNotNull { it.track }
                ?.filterNot { SearchEngine.isCompilationOrSlop(it.title, it.channel) }
                ?: emptyList()
            val rest = shelves.filterNot { it.id == qpShelf?.id }
            return@coroutineScope HomeFeedState(
                quickPicks = qpTracks.ifEmpty {
                    shelves.flatMap { it.items }.mapNotNull { it.track }.distinctBy { it.id }.take(12)
                },
                shelves = rest
            )
        }

        // Fallback mood chip without YTM params -> query via SearchEngine
        if (mood.query != null) {
            val tracks = searchEngine.search(
                query = mood.query,
                filter = SearchFilter.SONGS,
                cookies = cookies,
                limit = 16
            ).tracks
            return@coroutineScope HomeFeedState(
                quickPicks = tracks,
                shelves = emptyList()
            )
        }

        // Default "All" Home: fetch real YTM Home shelves + personalized multi-seed Quick Picks in parallel!
        val shelvesJob = async { innerTube.fetchHomeShelves(cookies = cookies, params = null, maxPages = 3) }
        val picksJob = async {
            val recent = (listOfNotNull(currentTrackId) + lib.history.take(25).map { it.id }).distinct()
            innerTube.fetchQuickPicks(
                cookies = cookies,
                recentIds = recent,
                likedIds = lib.liked.take(40).map { it.id },
                playedIds = lib.history.take(40).map { it.id }.toSet(),
                excludeIds = shownPicks.toSet(),
                limit = 16
            ).filterNot { SearchEngine.isCompilationOrSlop(it.title, it.channel) }
        }

        val (rawShelves, ytmMoods) = shelvesJob.await()
        val picks = picksJob.await()
        if (picks.isNotEmpty()) {
            picks.forEach { shownPicks.add(it.id) }
            while (shownPicks.size > 150) shownPicks.remove(shownPicks.first())
        }

        // Deduplicate: drop YTM's raw "Quick picks" shelf since we render our smarter multi-seed Quick Picks at the top
        val filteredShelves = rawShelves.filterNot {
            it.title.equals("Quick picks", ignoreCase = true) ||
                it.strapline.equals("START RADIO FROM A SONG", ignoreCase = true)
        }.map { shelf ->
            shelf.copy(
                items = shelf.items.filter { item ->
                    val t = item.track
                    t == null || !SearchEngine.isCompilationOrSlop(t.title, t.channel)
                }
            )
        }.filter { it.items.isNotEmpty() }

        val finalMoods = if (ytmMoods.isNotEmpty()) {
            listOf(HomeMoodChip("all", "All", null, null)) + ytmMoods.map { (label, params) ->
                HomeMoodChip(
                    id = "ytm_${label.lowercase()}",
                    label = label,
                    query = null,
                    ytmParams = params
                )
            }
        } else {
            DEFAULT_MOODS
        }

        HomeFeedState(
            quickPicks = picks.ifEmpty {
                rawShelves.firstOrNull { it.style == "quick_picks" }?.items?.mapNotNull { it.track } ?: emptyList()
            },
            shelves = filteredShelves,
            moods = finalMoods
        )
    }
}
