package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.model.TmdbAvailability
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Matches the library items against TMDb and downloads their metadata (rules from docs/LIBRARY_PLAN.md §3.4 and §3.5).
 * Only the cleaned title and the year are sent to TMDb; no path, host or user name.
 */
class MetadataEnricher(
    /** Read once at the start of every [enrich], so a key changed in Settings applies to the next run. */
    private val apiProvider: suspend () -> TmdbApi?,
    private val clock: () -> Long,
    private val parallelism: Int = 3,
) {
    /** Fixed api (or null = no key). */
    constructor(api: TmdbApi?, clock: () -> Long, parallelism: Int = 3) : this({ api }, clock, parallelism)

    data class Result(val library: Library, val availability: TmdbAvailability)

    /** Does not throw for TMDb errors. onUpdate is called every 5 items. force=true also retries NOT_FOUND and ERROR. */
    suspend fun enrich(
        library: Library,
        force: Boolean = false,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onUpdate: suspend (Library) -> Unit = {},
    ): Result {
        val api = apiProvider() ?: return Result(markNoKey(library), TmdbAvailability.NO_KEY)
        return Run(api, library, force, onProgress, onUpdate).execute()
    }

    // ---- no key ----

    private fun markNoKey(library: Library): Library {
        fun MatchState.noKey(): MatchState = when (status) {
            MatchStatus.PENDING, MatchStatus.ERROR, MatchStatus.NOT_FOUND -> copy(status = MatchStatus.NO_KEY)
            else -> this
        }
        return library.copy(
            movies = library.movies.map { it.copy(match = it.match.noKey()) },
            shows = library.shows.map { it.copy(match = it.match.noKey()) },
        )
    }

    // ---- execution ----

    private sealed interface Resolution {
        data class Found(val id: Int, val low: List<Int>?) : Resolution
        data object NotFound : Resolution
    }

    /** refresh = details only, with the id already known (stale metadata): no search, `match` unchanged. */
    private class Job(val isShow: Boolean, val index: Int, val refresh: Boolean = false)

    private class KnownShow(val meta: ShowMeta, val episodes: Map<Pair<Int, Int>, EpisodeMeta>)

    private inner class Run(
        val api: TmdbApi,
        val library: Library,
        val force: Boolean,
        val onProgress: (Int, Int) -> Unit,
        val onUpdate: suspend (Library) -> Unit,
    ) {
        private val lock = Mutex()
        private val movies = library.movies.toMutableList()
        private val shows = library.shows.toMutableList()
        private val cache = library.searchCache.toMutableMap()
        private val knownMovies = HashMap<Int, MovieMeta>()
        private val knownShows = HashMap<Int, KnownShow>()

        @Volatile private var unauthorized = false
        @Volatile private var tripped = false
        private val transportFailures = AtomicInteger(0)
        private val consecutiveFailures = AtomicInteger(0)
        private val successes = AtomicInteger(0)
        private var done = 0

        suspend fun execute(): Result {
            val now = clock()
            seedKnown(now)
            val jobs = buildList {
                movies.forEachIndexed { i, m ->
                    if (due(m.match, now)) add(Job(false, i)) else if (needsRefresh(m)) add(Job(false, i, refresh = true))
                }
                shows.forEachIndexed { i, s ->
                    if (due(s.match, now)) add(Job(true, i)) else if (needsRefresh(s, now)) add(Job(true, i, refresh = true))
                }
            }
            val total = jobs.size
            if (total > 0) {
                val permits = Semaphore(parallelism.coerceAtLeast(1))
                coroutineScope {
                    jobs.map { job -> async { permits.withPermit { runJob(job, total) } } }.awaitAll()
                }
            }
            val availability = when {
                unauthorized -> TmdbAvailability.INVALID_KEY
                tripped || (transportFailures.get() > 0 && successes.get() == 0) -> TmdbAvailability.UNREACHABLE
                else -> TmdbAvailability.AVAILABLE
            }
            return Result(finalLibrary(), availability)
        }

        private fun due(m: MatchState, now: Long): Boolean = when (m.status) {
            MatchStatus.PENDING, MatchStatus.ERROR, MatchStatus.NO_KEY -> true
            MatchStatus.NOT_FOUND ->
                force || m.lastAttemptMs == null || now - m.lastAttemptMs >= NOT_FOUND_RETRY_MS
            MatchStatus.MATCHED, MatchStatus.LOW_CONFIDENCE -> false
        }

        // ---- already saved metadata that needs refreshing (docs/METADATA_PLAN.md §2) ----

        private fun isMatched(m: MatchState): Boolean =
            m.status == MatchStatus.MATCHED || m.status == MatchStatus.LOW_CONFIDENCE

        private fun needsRefresh(item: MovieItem): Boolean {
            val meta = item.meta ?: return false
            return isMatched(item.match) && meta.metaSchema < MetaSchema.CURRENT
        }

        /**
         * Old schema, or numbered episodes without metadata (season or episode that arrived later)
         * with details older than 7 days. Episodes without a number do not count: they will never have metadata.
         */
        private fun needsRefresh(item: ShowItem, now: Long): Boolean {
            val meta = item.meta ?: return false
            if (!isMatched(item.match)) return false
            if (meta.metaSchema < MetaSchema.CURRENT) return true
            val missingEpisodes = item.episodes.any { it.episode != null && it.meta == null }
            return missingEpisodes && now - meta.fetchedMs > EPISODES_REFRESH_MS
        }

        /** Metadata that needs refreshing is not added to the known ones: otherwise it would be reused and no call would be made. */
        private fun seedKnown(now: Long) {
            for (m in movies) {
                if (needsRefresh(m)) continue
                m.meta?.let { knownMovies.putIfAbsent(it.tmdbId, it) }
            }
            for (s in shows) {
                if (needsRefresh(s, now)) continue
                val meta = s.meta ?: continue
                val eps = HashMap<Pair<Int, Int>, EpisodeMeta>()
                for (e in s.episodes) e.meta?.let { eps[it.season to it.episode] = it }
                val prev = knownShows[meta.tmdbId]
                knownShows[meta.tmdbId] = KnownShow(prev?.meta ?: meta, (prev?.episodes ?: emptyMap()) + eps)
            }
        }

        private suspend fun runJob(job: Job, total: Int) {
            if (unauthorized) return
            val now = clock()
            try {
                if (job.refresh) {
                    if (job.isShow) {
                        val updated = refreshShow(shows[job.index], now)
                        commit(total) { shows[job.index] = updated }
                    } else {
                        val updated = refreshMovie(movies[job.index], now)
                        commit(total) { movies[job.index] = updated }
                    }
                } else if (job.isShow) {
                    val updated = processShow(shows[job.index], now)
                    commit(total) { shows[job.index] = updated }
                } else {
                    val updated = processMovie(movies[job.index], now)
                    commit(total) { movies[job.index] = updated }
                }
            } catch (e: TmdbException.Unauthorized) {
                unauthorized = true // the item stays as it is: the key is wrong, not the title
            }
        }

        private suspend fun commit(total: Int, apply: () -> Unit) {
            lock.withLock {
                apply()
                done++
                onProgress(done, total)
                if (done % UPDATE_EVERY == 0) onUpdate(snapshot())
            }
        }

        private fun snapshot(): Library =
            library.copy(movies = movies.toList(), shows = shows.toList(), searchCache = cache.toMap())

        // ---- guarded calls ----

        /** Before every call: stops the items after a 401 or after the network is evidently down. */
        private fun gate() {
            if (unauthorized) throw TmdbException.Unauthorized()
            if (tripped) throw TmdbException.Network("Skipped")
        }

        private fun ok() {
            successes.incrementAndGet()
            consecutiveFailures.set(0)
        }

        private fun transportFailure() {
            transportFailures.incrementAndGet()
            if (consecutiveFailures.incrementAndGet() >= TRIP_AFTER) tripped = true
        }

        private suspend fun <T> call(block: suspend () -> T): T {
            gate()
            try {
                return block().also { ok() }
            } catch (e: TmdbException.NotFound) {
                ok() // TMDb answered
                throw e
            }
        }

        private fun failed(e: Exception, now: Long, match: MatchState): MatchState {
            if (e is TmdbException.NotFound) return match.copy(MatchStatus.NOT_FOUND, match.attempts + 1, now, emptyList())
            if (e is TmdbException.Network || e is TmdbException.Server || e is TmdbException.RateLimited) transportFailure()
            return match.copy(MatchStatus.ERROR, match.attempts + 1, now)
        }

        // ---- details only ----

        /** On error: the old metadata and the state are kept; a missing network still counts towards the stop. */
        private fun <T> keepOld(e: Exception, item: T): T {
            if (e is TmdbException.Network || e is TmdbException.Server || e is TmdbException.RateLimited) transportFailure()
            return item
        }

        private suspend fun refreshMovie(item: MovieItem, now: Long): MovieItem {
            val id = item.meta?.tmdbId ?: return item
            try {
                val meta = lock.withLock { knownMovies[id] }
                    ?: call { api.movie(id, now) }.also { m -> lock.withLock { knownMovies[id] = m } }
                return item.copy(meta = meta)
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return keepOld(e, item)
            }
        }

        private suspend fun refreshShow(item: ShowItem, now: Long): ShowItem {
            val id = item.meta?.tmdbId ?: return item
            try {
                val seasons = item.episodes.map { it.season }.toSet()
                val details = call { api.show(id, seasons, now) }
                val fresh = details.episodes.associateBy { it.season to it.episode }
                lock.withLock {
                    val prev = knownShows[id]
                    knownShows[id] = KnownShow(details.meta, (prev?.episodes ?: emptyMap()) + fresh)
                }
                val episodes = item.episodes.map { ep ->
                    val found = ep.episode?.let { fresh[ep.season to it] }
                    if (found != null) ep.copy(meta = found) else ep
                }
                return item.copy(meta = details.meta, episodes = episodes)
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return keepOld(e, item)
            }
        }

        // ---- movies ----

        private suspend fun processMovie(item: MovieItem, now: Long): MovieItem {
            try {
                val resolution = idFromKey(item.key, "m:tmdb:")?.let { Resolution.Found(it, null) }
                    ?: resolve(false, item.localTitle, item.altTitles, item.year, now)
                if (resolution !is Resolution.Found) return item.copy(match = notFound(item.match, now))
                val meta = lock.withLock { knownMovies[resolution.id] }
                    ?: call { api.movie(resolution.id, now) }.also { m -> lock.withLock { knownMovies[resolution.id] = m } }
                return item.copy(meta = meta, match = matched(item.match, resolution, now))
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return item.copy(match = failed(e, now, item.match))
            }
        }

        // ---- TV shows ----

        private suspend fun processShow(item: ShowItem, now: Long): ShowItem {
            try {
                val resolution = idFromKey(item.key, "s:tmdb:")?.let { Resolution.Found(it, null) }
                    ?: resolve(true, item.localTitle, item.altTitles, item.year, now)
                if (resolution !is Resolution.Found) return item.copy(match = notFound(item.match, now))
                val seasons = item.episodes.map { it.season }.toSet()
                val known = lock.withLock { knownShows[resolution.id] }
                val show = if (known != null) {
                    known
                } else {
                    val details = call { api.show(resolution.id, seasons, now) }
                    KnownShow(details.meta, details.episodes.associateBy { it.season to it.episode })
                        .also { k -> lock.withLock { knownShows[resolution.id] = k } }
                }
                val episodes = item.episodes.map { ep ->
                    val found = ep.episode?.let { show.episodes[ep.season to it] }
                    if (found != null) ep.copy(meta = found) else ep
                }
                return item.copy(meta = show.meta, episodes = episodes, match = matched(item.match, resolution, now))
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return item.copy(match = failed(e, now, item.match))
            }
        }

        // ---- search ----

        private fun matched(prev: MatchState, r: Resolution.Found, now: Long): MatchState =
            if (r.low == null) MatchState(MatchStatus.MATCHED, prev.attempts + 1, now, emptyList())
            else MatchState(MatchStatus.LOW_CONFIDENCE, prev.attempts + 1, now, r.low)

        private fun notFound(prev: MatchState, now: Long): MatchState =
            MatchState(MatchStatus.NOT_FOUND, prev.attempts + 1, now, emptyList())

        private fun idFromKey(key: String, prefix: String): Int? =
            if (key.startsWith(prefix)) key.substring(prefix.length).toIntOrNull() else null

        /**
         * At most 3 searches (title with year, title without year, alternative titles without year),
         * results merged into a single list, stopping at the first confident pick.
         */
        private suspend fun resolve(isShow: Boolean, title: String, alts: List<String>, year: Int?, now: Long): Resolution {
            val cacheKey = "${if (isShow) "tv" else "movie"}|it|${TitleFold.fold(title)}|${year ?: ""}"
            val cached = lock.withLock { cache[cacheKey] }
            if (cached != null && cached.ids.isNotEmpty() && now - cached.atMs < CACHE_TTL_MS) {
                return Resolution.Found(cached.ids.first(), null)
            }

            val passes = LinkedHashMap<Pair<String, Int?>, Unit>()
            if (year != null) passes[TitleFold.fold(title) to year] = Unit
            passes[TitleFold.fold(title) to null] = Unit
            val queries = ArrayList<Pair<String, Int?>>()
            if (year != null) queries.add(title to year)
            queries.add(title to null)
            for (alt in alts) if (passes.putIfAbsent(TitleFold.fold(alt) to null, Unit) == null) queries.add(alt to null)

            val pool = LinkedHashMap<Int, TmdbCandidate>()
            for ((query, queryYear) in queries.take(MAX_SEARCHES)) {
                if (TitleFold.fold(query).isEmpty()) continue
                val results = call { if (isShow) api.searchShows(query, queryYear) else api.searchMovies(query, queryYear) }
                for (c in results) pool.putIfAbsent(c.id, c)
                val ranked = TmdbMatcher.rank(query, year, pool.values.toList(), isShow)
                val pick = TmdbMatcher.pick(query, year, ranked)
                if (pick is TmdbMatcher.Pick.Confident) {
                    lock.withLock { cache[cacheKey] = CachedSearch(listOf(pick.id), now) }
                    return Resolution.Found(pick.id, null)
                }
            }
            val ranked = TmdbMatcher.rank(title, year, pool.values.toList(), isShow)
            return when (val pick = TmdbMatcher.pick(title, year, ranked)) {
                is TmdbMatcher.Pick.Confident -> Resolution.Found(pick.id, null) // should not happen: already handled above
                is TmdbMatcher.Pick.Low -> Resolution.Found(pick.ids.first(), pick.ids)
                TmdbMatcher.Pick.None -> Resolution.NotFound
            }
        }

        // ---- final result: merging items with the same id, cache cleanup ----

        private fun finalLibrary(): Library {
            val now = clock()
            val liveCache = cache.filterValues { now - it.atMs < CACHE_TTL_MS }
            return library.copy(
                movies = mergeMovies(movies),
                shows = mergeShows(shows),
                searchCache = liveCache,
            )
        }

        private fun mergeMovies(items: List<MovieItem>): List<MovieItem> {
            val groups = items.indices.filter { items[it].match.status == MatchStatus.MATCHED && items[it].meta != null }
                .groupBy { items[it].meta!!.tmdbId }.values.filter { it.size > 1 }
            if (groups.isEmpty()) return items
            val out = items.toMutableList()
            val drop = HashSet<Int>()
            for (g in groups) {
                val keep = g.first()
                val rest = g.drop(1).map { items[it] }
                val k = items[keep]
                out[keep] = k.copy(
                    files = (k.files + rest.flatMap { it.files }).distinctBy { it.path },
                    altTitles = mergeTitles(k.localTitle, k.altTitles, rest.map { it.localTitle to it.altTitles }),
                    addedMs = minOf(k.addedMs, rest.minOf { it.addedMs }),
                    year = k.year ?: rest.firstNotNullOfOrNull { it.year },
                )
                drop.addAll(g.drop(1))
            }
            return out.filterIndexed { i, _ -> i !in drop }
        }

        private fun mergeShows(items: List<ShowItem>): List<ShowItem> {
            val groups = items.indices.filter { items[it].match.status == MatchStatus.MATCHED && items[it].meta != null }
                .groupBy { items[it].meta!!.tmdbId }.values.filter { it.size > 1 }
            if (groups.isEmpty()) return items
            val out = items.toMutableList()
            val drop = HashSet<Int>()
            for (g in groups) {
                val keep = g.first()
                val rest = g.drop(1).map { items[it] }
                val k = items[keep]
                out[keep] = k.copy(
                    episodes = (k.episodes + rest.flatMap { it.episodes }).distinctBy { it.file.path },
                    altTitles = mergeTitles(k.localTitle, k.altTitles, rest.map { it.localTitle to it.altTitles }),
                    addedMs = minOf(k.addedMs, rest.minOf { it.addedMs }),
                    year = k.year ?: rest.firstNotNullOfOrNull { it.year },
                )
                drop.addAll(g.drop(1))
            }
            return out.filterIndexed { i, _ -> i !in drop }
        }

        private fun mergeTitles(main: String, alts: List<String>, others: List<Pair<String, List<String>>>): List<String> {
            val seen = hashSetOf(TitleFold.fold(main))
            val out = ArrayList<String>()
            for (t in alts + others.flatMap { listOf(it.first) + it.second }) if (seen.add(TitleFold.fold(t))) out.add(t)
            return out
        }
    }

    private companion object {
        const val UPDATE_EVERY = 5
        const val MAX_SEARCHES = 3
        const val TRIP_AFTER = 3
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val CACHE_TTL_MS = 30 * DAY_MS
        const val NOT_FOUND_RETRY_MS = 7 * DAY_MS
        const val EPISODES_REFRESH_MS = 7 * DAY_MS
    }
}
