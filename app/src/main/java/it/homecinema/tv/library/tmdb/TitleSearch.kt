package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.TitleType
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One result of a manual search. */
data class TitleHit(
    val id: Int,
    val title: String,
    val year: Int?,
    val overview: String?,
    val posterPath: String?,
    /** A request by id returned it. */
    val foundById: Boolean = false,
)

sealed interface SearchOutcome {
    /** Empty when nothing was found. */
    data class Found(val hits: List<TitleHit>) : SearchOutcome
    data object NoKey : SearchOutcome
    data object InvalidKey : SearchOutcome
    data object Unreachable : SearchOutcome
}

/**
 * The search the user makes to correct a match (see [TitleQuery]). Movies search only movies, shows only shows.
 * Nothing here logs: neither what is typed nor what is found.
 */
class TitleSearch(
    /** null = no key. */
    private val api: suspend () -> TmdbApi?,
    private val clock: () -> Long,
    private val currentYear: () -> Int,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    /**
     * [automatic]: the search made on opening, with the file's own title: a title made of digits is shown before
     * the title that has that number as its id. Off the main thread.
     */
    suspend fun search(type: TitleType, typed: String, fileTitle: String, automatic: Boolean = false): SearchOutcome = try {
        withContext(dispatcher) {
            var requests = TitleQuery.requests(typed, type, fileTitle, currentYear())
            if (automatic && typed.trim().all { it.isDigit() }) requests = requests.sortedBy { it is TitleRequest.Id }
            val client = api()
            if (client == null) SearchOutcome.NoKey else ask(client, type, requests)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: TmdbException.Unauthorized) {
        SearchOutcome.InvalidKey
    } catch (_: Exception) {
        SearchOutcome.Unreachable
    }

    /** A request that fails does not discard what the others found; a rejected key ends the search. */
    private suspend fun ask(api: TmdbApi, type: TitleType, requests: List<TitleRequest>): SearchOutcome {
        val hits = ArrayList<TitleHit>()
        var failed = false
        suspend fun add(request: TitleRequest) {
            try {
                hits += run(api, type, request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        requests.forEach { add(it) }
        // A wrong year hides the title: without it, when the year and the text as typed find nothing.
        val first = requests.firstOrNull()
        val typedOnly = requests.size == 2 && (requests[1] as? TitleRequest.Text)?.year == null
        if (hits.isEmpty() && !failed && typedOnly && first is TitleRequest.Text && first.year != null) {
            add(TitleRequest.Text(first.text))
        }
        return if (hits.isEmpty() && failed) SearchOutcome.Unreachable else SearchOutcome.Found(merge(hits))
    }

    private suspend fun run(api: TmdbApi, type: TitleType, request: TitleRequest): List<TitleHit> = when (request) {
        is TitleRequest.Text -> {
            val found = if (type == TitleType.MOVIE) {
                api.searchMovies(request.text, request.year)
            } else {
                api.searchShows(request.text, request.year)
            }
            found.map { TitleHit(it.id, it.title.ifBlank { it.originalTitle }, it.year, it.overview, it.posterPath) }
        }
        is TitleRequest.Id -> try {
            listOf(
                if (type == TitleType.MOVIE) {
                    val m = api.movie(request.id, clock())
                    val year = m.releaseDate?.take(4)?.toIntOrNull()
                    TitleHit(m.tmdbId, m.title, year, m.overview, m.posterPath, foundById = true)
                } else {
                    val s = api.show(request.id, emptySet(), clock()).meta
                    TitleHit(s.tmdbId, s.title, s.firstAirYear, s.overview, s.posterPath, foundById = true)
                },
            )
        } catch (_: TmdbException.NotFound) {
            emptyList()
        }
    }

    /** One hit for each id, in order, at most [MAX_HITS]: a title asked by its id is never the one cut off. */
    private fun merge(all: List<TitleHit>): List<TitleHit> {
        val byId = LinkedHashMap<Int, TitleHit>()
        for (hit in all) {
            val first = byId[hit.id]
            if (first == null) byId[hit.id] = hit
            else if (hit.foundById) byId[hit.id] = first.copy(foundById = true)
        }
        val hits = byId.values.toList()
        if (hits.size <= MAX_HITS) return hits
        val late = hits.drop(MAX_HITS).filter { it.foundById }
        return hits.take(MAX_HITS - late.size) + late
    }

    companion object {
        const val MAX_HITS = 20
    }
}
