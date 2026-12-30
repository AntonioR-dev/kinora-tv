package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.DuplicateMerger
import it.homecinema.tv.library.TitlePatch
import it.homecinema.tv.library.TitleResult
import it.homecinema.tv.library.TitleType
import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FixType
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TitleFix
import it.homecinema.tv.library.model.TitleFixes
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.model.ownAltTitles
import it.homecinema.tv.library.model.ownYear
import it.homecinema.tv.library.model.paths
import it.homecinema.tv.library.store.MetaCacheStorage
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
    /** Metadata language (BCP-47 tag), read once at the start of every [enrich]. */
    private val languageProvider: suspend () -> String = { MetadataLanguage.LEGACY },
    /** Language of the one retry of a search that was not confident (null = no retry), given the chosen language. */
    private val searchFallback: (String) -> String? = { null },
    /** The api for a language. When null, [apiProvider] is used (whatever the language). Null result = no key. */
    private val apiForLanguage: (suspend (String) -> TmdbApi?)? = null,
    /** Metadata of the other languages, so that going back to one downloads nothing (docs/PROFILES_PLAN.md §2). */
    private val metaCache: MetaCacheStorage? = null,
) {
    /** Fixed api (or null = no key). */
    constructor(api: TmdbApi?, clock: () -> Long, parallelism: Int = 3) : this({ api }, clock, parallelism)

    /** [unmerged]: [library] before the titles with the same id were joined. */
    data class Result(val library: Library, val availability: TmdbAvailability, val unmerged: Library = library)

    /** Does not throw for TMDb errors. onUpdate is called every 5 items. force=true also retries NOT_FOUND and ERROR. */
    suspend fun enrich(
        library: Library,
        force: Boolean = false,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onUpdate: suspend (Library) -> Unit = {},
        /** The ids chosen by the user: they win over the key, the cached search and the search. */
        fixes: TitleFixes = TitleFixes(),
    ): Result {
        // Read once: the cache swap, the calls and the labels of this run all use this language.
        val language = languageProvider()
        // Cached text applies at once, with or without a key.
        val local = localize(library, language)
        if (local != library) onUpdate(local)
        val forLanguage = apiForLanguage
        val api = (if (forLanguage != null) forLanguage(language) else apiProvider())
            ?: return Result(markNoKey(local), TmdbAvailability.NO_KEY)
        val result = Run(api, language, local, force, onProgress, onUpdate, fixes).execute()
        if (result.availability == TmdbAvailability.AVAILABLE) remember(result.library, language)
        return result
    }

    // ---- one title ----

    sealed interface Fetched {
        /** [language]: the one the metadata was asked in. */
        data class Ready(val patch: TitlePatch, val language: String) : Fetched
        data class Failed(val result: TitleResult) : Fetched
    }

    /**
     * New metadata for the title [key] of [library], which is not changed. A title with a known id (matched, or
     * from its key) is downloaded again, whatever is already saved; any other one is searched again, ignoring the
     * cached search. All or nothing: any error gives [Fetched.Failed]. With a [fix], its id is the one downloaded.
     */
    suspend fun fetchTitle(library: Library, type: TitleType, key: String, fix: TitleFix? = null): Fetched {
        val movie = if (type == TitleType.MOVIE) library.movies.firstOrNull { it.key == key } else null
        val show = if (type == TitleType.SHOW) library.shows.firstOrNull { it.key == key } else null
        if (movie == null && show == null) return Fetched.Failed(TitleResult.Gone)
        val language = languageProvider()
        val forLanguage = apiForLanguage
        val api = (if (forLanguage != null) forLanguage(language) else apiProvider())
            ?: return Fetched.Failed(TitleResult.NoKey)
        val state = movie?.match ?: show!!.match
        val current = movie?.meta?.tmdbId ?: show?.meta?.tmdbId
        val id = fix?.tmdbId ?: current
            ?: key.substringAfter(if (movie != null) "m:tmdb:" else "s:tmdb:", "").toIntOrNull()
        val now = clock()
        return try {
            if (id != null) {
                val isMatched = state.status == MatchStatus.MATCHED || state.status == MatchStatus.LOW_CONFIDENCE
                val keeps = if (fix == null) isMatched else state.status == MatchStatus.MATCHED && current == id
                val match = if (keeps) null else MatchState(MatchStatus.MATCHED, state.attempts + 1, now)
                val patch = if (movie != null) {
                    val meta = api.movie(id, now)
                    TitlePatch.Movie(key, meta.copy(metaLanguage = meta.metaLanguage ?: language), match)
                } else {
                    val seasons = show!!.episodes.map { it.season }.toSet()
                    val details = api.show(id, seasons, now)
                    TitlePatch.Show(
                        key,
                        details.meta.copy(metaLanguage = details.meta.metaLanguage ?: language),
                        seasons,
                        details.episodes.associateBy { it.season to it.episode },
                        match,
                    )
                }
                Fetched.Ready(patch, language)
            } else {
                searchTitle(api, language, library, movie, show)
            }
        } catch (_: TmdbException.Unauthorized) {
            Fetched.Failed(TitleResult.InvalidKey)
        } catch (_: TmdbException.NotFound) {
            Fetched.Failed(TitleResult.NotFound)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Fetched.Failed(TitleResult.Unreachable)
        }
    }

    /**
     * What automatic matching says of the title [key], as if it had no metadata and no fix, ignoring the cached
     * search. The library is not changed.
     */
    suspend fun fetchAutomatic(library: Library, type: TitleType, key: String): Fetched {
        val movie = if (type == TitleType.MOVIE) library.movies.firstOrNull { it.key == key } else null
        val show = if (type == TitleType.SHOW) library.shows.firstOrNull { it.key == key } else null
        if (movie == null && show == null) return Fetched.Failed(TitleResult.Gone)
        val language = languageProvider()
        val forLanguage = apiForLanguage
        val api = (if (forLanguage != null) forLanguage(language) else apiProvider())
            ?: return Fetched.Failed(TitleResult.NoKey)
        return try {
            searchTitle(
                api, language, library,
                // Only the title's own names: a merged one could bring the wrong match back.
                movie?.copy(meta = null, match = MatchState(), altTitles = movie.ownAltTitles, year = movie.ownYear),
                show?.copy(
                    meta = null,
                    match = MatchState(),
                    altTitles = show.ownAltTitles,
                    year = show.ownYear,
                    episodes = show.episodes.map { it.copy(meta = null) },
                ),
            )
        } catch (_: TmdbException.Unauthorized) {
            Fetched.Failed(TitleResult.InvalidKey)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Fetched.Failed(TitleResult.Unreachable)
        }
    }

    /** The search cache entry of the title [key]; null if it is not there. */
    fun searchKeyFor(library: Library, type: TitleType, key: String): String? = when (type) {
        TitleType.MOVIE -> library.movies.firstOrNull { it.key == key }?.let { searchKeyOf(false, it.localTitle, it.ownYear) }
        TitleType.SHOW -> library.shows.firstOrNull { it.key == key }?.let { searchKeyOf(true, it.localTitle, it.ownYear) }
    }

    /** Matches one unmatched title again, as [enrich] does, but without the cached search. */
    private suspend fun searchTitle(
        api: TmdbApi,
        language: String,
        library: Library,
        movie: MovieItem?,
        show: ShowItem?,
    ): Fetched {
        val searchKey = searchKeyOf(show != null, movie?.localTitle ?: show!!.localTitle, movie?.year ?: show?.year)
        val alone = library.copy(movies = emptyList(), shows = emptyList(), searchCache = library.searchCache - searchKey)
        val run = Run(api, language, alone, false, { _, _ -> }, {}, TitleFixes())
        val now = clock()
        val newMovie = movie?.let { run.processMovie(it, now) }
        val newShow = show?.let { run.processShow(it, now) }
        return when ((newMovie?.match ?: newShow!!.match).status) {
            MatchStatus.MATCHED, MatchStatus.LOW_CONFIDENCE -> {
                val search = run.searched(searchKey)
                val patch = if (newMovie != null) {
                    TitlePatch.Movie(newMovie.key, newMovie.meta!!, newMovie.match, searchKey, search)
                } else {
                    val item = newShow!!
                    TitlePatch.Show(
                        item.key,
                        item.meta!!,
                        item.episodes.map { it.season }.toSet(),
                        run.episodesOf(item.meta.tmdbId),
                        item.match,
                        searchKey,
                        search,
                    )
                }
                Fetched.Ready(patch, language)
            }
            MatchStatus.NOT_FOUND -> Fetched.Failed(TitleResult.NotFound)
            else -> Fetched.Failed(TitleResult.Unreachable)
        }
    }

    private fun searchKeyOf(isShow: Boolean, title: String, year: Int?): String =
        "${if (isShow) "tv" else "movie"}|${TitleFold.fold(title)}|${year ?: ""}"

    /** The language a run started now would use. */
    suspend fun language(): String = languageProvider()

    // ---- per-language cache ----

    /** Keeps the metadata of [library] (in the current language) in that language's cache. */
    suspend fun rememberCurrent(library: Library) = remember(library, languageProvider())

    /** After a title was downloaded again: its old text is dropped from every language, the new one is kept. */
    suspend fun replaceCached(library: Library, type: TitleType, tmdbId: Int) {
        val store = metaCache ?: return
        for (option in MetadataLanguage.SUPPORTED) {
            guarded {
                val saved = store.load(option.tag) ?: return@guarded
                val there = if (type == TitleType.MOVIE) tmdbId in saved.movies else tmdbId in saved.shows
                if (!there) return@guarded
                store.update(option.tag) { old ->
                    val cache = old ?: saved
                    if (type == TitleType.MOVIE) cache.copy(movies = cache.movies - tmdbId)
                    else cache.copy(shows = cache.shows - tmdbId)
                }
            }
        }
        rememberCurrent(library)
    }

    /** [library] in the current language as far as the cache allows. No network calls. */
    suspend fun localize(library: Library): Library =
        if (metaCache == null) library else localize(library, languageProvider())

    /** Deletes the cached metadata of every language. */
    suspend fun clearCache() {
        guarded { metaCache?.clear() }
    }

    private suspend fun localize(library: Library, language: String): Library {
        val store = metaCache ?: return library
        val present = MetaLanguageCache.languages(library)
        if (present.all { it == language }) return library
        // What is about to be replaced (or was never cached) is kept first.
        present.forEach { remember(library, it) }
        val cache = guarded { store.load(language) } ?: return library
        return MetaLanguageCache.swap(library, cache)
    }

    private suspend fun remember(library: Library, language: String) {
        val store = metaCache ?: return
        guarded {
            val new = MetaLanguageCache.snapshot(library, language)
            if (new.movies.isNotEmpty() || new.shows.isNotEmpty()) {
                store.update(language) { old -> MetaLanguageCache.merge(old, new, library) }
            }
        }
    }

    /** A cache that cannot be read or written must never fail the matching. */
    private suspend fun <T> guarded(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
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
        val language: String,
        val library: Library,
        val force: Boolean,
        val onProgress: (Int, Int) -> Unit,
        val onUpdate: suspend (Library) -> Unit,
        val fixes: TitleFixes,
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
                    val due = fixOf(m)?.let { !isApplied(it, m.meta?.tmdbId, m.match) } ?: due(m.match, now)
                    if (due) add(Job(false, i)) else if (needsRefresh(m)) add(Job(false, i, refresh = true))
                }
                shows.forEachIndexed { i, s ->
                    val due = fixOf(s)?.let { !isApplied(it, s.meta?.tmdbId, s.match) } ?: due(s.match, now)
                    if (due) add(Job(true, i)) else if (needsRefresh(s, now)) add(Job(true, i, refresh = true))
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
            val liveCache = cache.filterValues { clock() - it.atMs < CACHE_TTL_MS }
            val unmerged = snapshot().copy(searchCache = liveCache)
            return Result(merged(unmerged), availability, unmerged)
        }

        private fun fixOf(item: MovieItem): TitleFix? = fixes.find(FixType.MOVIE, item.key, item.paths)

        private fun fixOf(item: ShowItem): TitleFix? = fixes.find(FixType.SHOW, item.key, item.paths)

        private fun isApplied(fix: TitleFix, id: Int?, match: MatchState): Boolean =
            id == fix.tmdbId && match.status == MatchStatus.MATCHED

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
            return isMatched(item.match) &&
                (meta.metaSchema < MetaSchema.CURRENT || (meta.metaLanguage ?: MetadataLanguage.LEGACY) != language)
        }

        /**
         * Old schema, metadata in another language than the current one, or numbered episodes without metadata (season or episode that arrived later)
         * with details older than 7 days. Episodes without a number do not count: they will never have metadata.
         */
        private fun needsRefresh(item: ShowItem, now: Long): Boolean {
            val meta = item.meta ?: return false
            if (!isMatched(item.match)) return false
            if (meta.metaSchema < MetaSchema.CURRENT) return true
            if ((meta.metaLanguage ?: MetadataLanguage.LEGACY) != language) return true
            val missingEpisodes = item.episodes.any { it.episode != null && it.meta == null }
            // 0: a change applied while scanning left episodes that were never asked for.
            return missingEpisodes && (meta.fetchedMs == 0L || now - meta.fetchedMs > EPISODES_REFRESH_MS)
        }

        private fun isCurrent(schema: Int, metaLanguage: String?): Boolean =
            schema >= MetaSchema.CURRENT && (metaLanguage ?: MetadataLanguage.LEGACY) == language

        /**
         * Metadata that needs refreshing, or that is in another schema or language, is not added to the known
         * ones: otherwise it would be reused and no call would be made.
         */
        private fun seedKnown(now: Long) {
            for (m in movies) {
                if (needsRefresh(m)) continue
                val meta = m.meta ?: continue
                if (!isCurrent(meta.metaSchema, meta.metaLanguage)) continue
                knownMovies.putIfAbsent(meta.tmdbId, meta)
            }
            for (s in shows) {
                if (needsRefresh(s, now)) continue
                val meta = s.meta ?: continue
                if (!isCurrent(meta.metaSchema, meta.metaLanguage)) continue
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

        // The metadata always carries the language it was fetched in (also for apis that do not stamp it).
        private fun MovieMeta.stamped(): MovieMeta = copy(metaLanguage = metaLanguage ?: language)

        private fun ShowDetails.stamped(): ShowDetails =
            copy(meta = meta.copy(metaLanguage = meta.metaLanguage ?: language))

        /**
         * The episodes of [item] with the text of [found]. One that is not there keeps what it has, unless that
         * is in another language than this run's: it would pass for this one.
         */
        private fun episodesWith(item: ShowItem, found: Map<Pair<Int, Int>, EpisodeMeta>): List<EpisodeItem> {
            val foreign = item.meta != null && MetaLanguageCache.languageOf(item.meta.metaLanguage) != language
            return item.episodes.map { ep ->
                val text = ep.episode?.let { found[ep.season to it] }
                when {
                    text != null -> ep.copy(meta = text)
                    foreign -> ep.copy(meta = null)
                    else -> ep
                }
            }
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
                    ?: call { api.movie(id, now).stamped() }.also { m -> lock.withLock { knownMovies[id] = m } }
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
                val show = showFor(id, item, now)
                return item.copy(meta = show.meta, episodes = episodesWith(item, show.episodes))
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return keepOld(e, item)
            }
        }

        /**
         * The show [id] with the episodes of [item]: what another item of the same show already got, if that
         * covers all of them (a show split over two keys may not), else a download.
         */
        private suspend fun showFor(id: Int, item: ShowItem, now: Long): KnownShow {
            val known = lock.withLock { knownShows[id] }?.takeIf { k ->
                item.episodes.all { ep -> ep.episode == null || (ep.season to ep.episode) in k.episodes }
            }
            if (known != null) return known
            val seasons = item.episodes.map { it.season }.toSet()
            val details = call { api.show(id, seasons, now).stamped() }
            val fresh = details.episodes.associateBy { it.season to it.episode }
            lock.withLock {
                val prev = knownShows[id]
                knownShows[id] = KnownShow(details.meta, (prev?.episodes ?: emptyMap()) + fresh)
            }
            return KnownShow(details.meta, fresh)
        }

        // ---- movies ----

        suspend fun processMovie(item: MovieItem, now: Long): MovieItem {
            val fix = fixOf(item)
            try {
                val resolution = fix?.let { Resolution.Found(it.tmdbId, null) }
                    ?: idFromKey(item.key, "m:tmdb:")?.let { Resolution.Found(it, null) }
                    ?: resolve(false, item.localTitle, item.altTitles, item.year, now)
                if (resolution !is Resolution.Found) return item.copy(match = notFound(item.match, now))
                val meta = lock.withLock { knownMovies[resolution.id] }
                    ?: call { api.movie(resolution.id, now).stamped() }.also { m -> lock.withLock { knownMovies[resolution.id] = m } }
                return item.copy(meta = meta, match = matched(item.match, resolution, now))
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A fixed title keeps what it has and is tried again at the next run; it is never searched.
                return if (fix != null) keepOld(e, item) else item.copy(match = failed(e, now, item.match))
            }
        }

        // ---- TV shows ----

        suspend fun processShow(item: ShowItem, now: Long): ShowItem {
            val fix = fixOf(item)
            try {
                val resolution = fix?.let { Resolution.Found(it.tmdbId, null) }
                    ?: idFromKey(item.key, "s:tmdb:")?.let { Resolution.Found(it, null) }
                    ?: resolve(true, item.localTitle, item.altTitles, item.year, now)
                if (resolution !is Resolution.Found) return item.copy(match = notFound(item.match, now))
                val show = try {
                    showFor(resolution.id, item, now)
                } catch (e: TmdbException.Unauthorized) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Another item already has the show, if not every episode: enough to stay matched and merged.
                    val partial = lock.withLock { knownShows[resolution.id] } ?: throw e
                    keepOld(e, partial)
                }
                // Text of another show must not stay, not even for the episodes TMDb does not have.
                val base = if (item.meta?.tmdbId == show.meta.tmdbId) item
                else item.copy(meta = null, episodes = item.episodes.map { it.copy(meta = null) })
                val episodes = episodesWith(base, show.episodes)
                return item.copy(meta = show.meta, episodes = episodes, match = matched(item.match, resolution, now))
            } catch (e: TmdbException.Unauthorized) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return if (fix != null) keepOld(e, item) else item.copy(match = failed(e, now, item.match))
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
         * results merged into a single list, stopping at the first confident pick. If nothing is confident in
         * the chosen language, the same searches are repeated once in the fallback language (the interface
         * language, when it differs from the chosen one), only then; the result of that retry is used only if it
         * is confident. A failing retry (other than a bad key) is ignored: the first pass decides.
         */
        private suspend fun resolve(isShow: Boolean, title: String, alts: List<String>, year: Int?, now: Long): Resolution {
            val cacheKey = searchKeyOf(isShow, title, year)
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
            val limited = queries.take(MAX_SEARCHES).filter { TitleFold.fold(it.first).isNotEmpty() }

            val pool = LinkedHashMap<Int, TmdbCandidate>()
            val confident = searchPass(api, limited, pool, isShow, year)
            if (confident != null) return found(cacheKey, confident, now)

            // Retry once in another language, only when the first one found nothing confident.
            val fallbackApi = searchFallback(language)?.let { apiForLanguage?.invoke(it) }
            if (fallbackApi != null) {
                val retry = try {
                    searchPass(fallbackApi, limited, LinkedHashMap(), isShow, year)
                } catch (e: TmdbException.Unauthorized) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The retry is a bonus: keep the outcome of the first pass (LOW_CONFIDENCE / NOT_FOUND), not ERROR.
                    if (e is TmdbException.Network || e is TmdbException.Server || e is TmdbException.RateLimited) transportFailure()
                    null
                }
                if (retry != null) return found(cacheKey, retry, now)
            }

            val ranked = TmdbMatcher.rank(title, year, pool.values.toList(), isShow)
            return when (val pick = TmdbMatcher.pick(title, year, ranked)) {
                is TmdbMatcher.Pick.Confident -> Resolution.Found(pick.id, null) // should not happen: already handled above
                is TmdbMatcher.Pick.Low -> Resolution.Found(pick.ids.first(), pick.ids)
                TmdbMatcher.Pick.None -> Resolution.NotFound
            }
        }

        private suspend fun found(cacheKey: String, id: Int, now: Long): Resolution {
            lock.withLock { cache[cacheKey] = CachedSearch(listOf(id), now) }
            return Resolution.Found(id, null)
        }

        /** Runs the [queries] on [searchApi] accumulating [pool]; the id of the first confident pick, or null. */
        private suspend fun searchPass(
            searchApi: TmdbApi,
            queries: List<Pair<String, Int?>>,
            pool: MutableMap<Int, TmdbCandidate>,
            isShow: Boolean,
            year: Int?,
        ): Int? {
            for ((query, queryYear) in queries) {
                val results = call { if (isShow) searchApi.searchShows(query, queryYear) else searchApi.searchMovies(query, queryYear) }
                for (c in results) pool.putIfAbsent(c.id, c)
                val ranked = TmdbMatcher.rank(query, year, pool.values.toList(), isShow)
                val pick = TmdbMatcher.pick(query, year, ranked)
                if (pick is TmdbMatcher.Pick.Confident) return pick.id
            }
            return null
        }

        // ---- final result: merging items with the same id ----

        private fun merged(unmerged: Library): Library = unmerged.copy(
            movies = DuplicateMerger.movies(unmerged.movies).items,
            shows = DuplicateMerger.shows(unmerged.shows).items,
        )

        fun searched(cacheKey: String): CachedSearch? = cache[cacheKey]

        /** Every episode TMDb gave for the show, also those no item of this run has. */
        fun episodesOf(tmdbId: Int): Map<Pair<Int, Int>, EpisodeMeta> = knownShows[tmdbId]?.episodes.orEmpty()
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
