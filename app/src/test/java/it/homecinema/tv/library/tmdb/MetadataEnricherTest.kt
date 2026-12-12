package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.SeasonMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TmdbAvailability
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataEnricherTest {
    private val now = 1_000_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private class FakeApi : TmdbApi {
        var movieSearch: (String, Int?) -> List<TmdbCandidate> = { _, _ -> emptyList() }
        var showSearch: (String, Int?) -> List<TmdbCandidate> = { _, _ -> emptyList() }
        var searchDelayMs = 0L
        val movieSearches = mutableListOf<Pair<String, Int?>>()
        val showSearches = mutableListOf<Pair<String, Int?>>()
        val movieCalls = mutableListOf<Int>()
        val showCalls = mutableListOf<Pair<Int, Set<Int>>>()
        var running = 0
        var maxRunning = 0
        var textless: String? = null

        override suspend fun searchMovies(query: String, year: Int?): List<TmdbCandidate> {
            movieSearches += query to year
            running++
            maxRunning = maxOf(maxRunning, running)
            try {
                if (searchDelayMs > 0) delay(searchDelayMs)
                return movieSearch(query, year)
            } finally {
                running--
            }
        }

        override suspend fun searchShows(query: String, year: Int?): List<TmdbCandidate> {
            showSearches += query to year
            return showSearch(query, year)
        }

        override suspend fun movie(id: Int, nowMs: Long): MovieMeta {
            movieCalls += id
            return movieMeta(id, "Movie $id", nowMs).copy(textlessBackdropPath = textless)
        }

        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
            showCalls += id to seasons
            val eps = seasons.flatMap { s -> (1..3).map { e -> EpisodeMeta(s, e, "S${s}E$e", null, null, null) } }
            return ShowDetails(
                ShowMeta(id, "Show $id", null, null, 2023, emptyList(), null, null, emptyList(),
                    seasons.map { SeasonMeta(it, null, null, null, 3) }, nowMs, textlessBackdropPath = textless),
                eps,
            )
        }
    }

    private companion object {
        fun movieMeta(id: Int, title: String, fetched: Long) =
            MovieMeta(id, title, null, null, null, null, emptyList(), null, null, emptyList(), null, fetched)
    }

    private fun movie(title: String, year: Int? = null, key: String = LibraryKeys.movie(title, year),
                      match: MatchState = MatchState(), alts: List<String> = emptyList(), path: String = "/$title.mkv") =
        MovieItem(key, title, year, alts, listOf(FileRef(path, 1, 1)), 100, match = match)

    private fun show(title: String, seasons: List<Int>, key: String = LibraryKeys.show(title), year: Int? = null) =
        ShowItem(key, title, year, emptyList(),
            seasons.flatMapIndexed { i, s ->
                (1..2).map { e -> EpisodeItem(FileRef("/$title/s$s/e$e.mkv", 1, 1), s, e, null) }
            }, 100)

    private fun lib(movies: List<MovieItem> = emptyList(), shows: List<ShowItem> = emptyList(),
                    cache: Map<String, CachedSearch> = emptyMap()) =
        Library(sourceId = "src", movies = movies, shows = shows, searchCache = cache)

    private fun enricher(api: TmdbApi?, parallelism: Int = 3) = MetadataEnricher(api, { now }, parallelism)

    private fun cand(id: Int, title: String, year: Int? = null, pop: Double = 1.0) =
        TmdbCandidate(id, title, title, year, pop)

    @Test fun withoutApiNoCallsAndNoKey() = runTest {
        val matched = movie("Already done", match = MatchState(MatchStatus.MATCHED, 1, 5))
        val r = enricher(null).enrich(lib(movies = listOf(movie("Contact"), matched), shows = listOf(show("Silo", listOf(1)))))
        assertEquals(TmdbAvailability.NO_KEY, r.availability)
        assertEquals(MatchStatus.NO_KEY, r.library.movies[0].match.status)
        assertEquals(MatchStatus.MATCHED, r.library.movies[1].match.status)
        assertEquals(MatchStatus.NO_KEY, r.library.shows[0].match.status)
    }

    @Test fun noKeyIsRetriedWhenTheKeyArrives() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> listOf(cand(10, "Contact", 1997)) } }
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact", match = MatchState(MatchStatus.NO_KEY)))))
        assertEquals(MatchStatus.MATCHED, r.library.movies.single().match.status)
        assertEquals(TmdbAvailability.AVAILABLE, r.availability)
    }

    @Test fun newMatchSavesTheTextlessBackdrop() = runTest {
        val api = FakeApi().apply {
            textless = "/textless.jpg"
            movieSearch = { _, _ -> listOf(cand(10, "Contact", 1997)) }
            showSearch = { _, _ -> listOf(cand(5, "Silo", 2023)) }
        }
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact", 1997)), shows = listOf(show("Silo", listOf(1), year = 2023))))
        assertEquals("/textless.jpg", r.library.movies.single().meta?.textlessBackdropPath)
        assertEquals("/textless.jpg", r.library.shows.single().meta?.textlessBackdropPath)
    }

    @Test fun unauthorizedStopsEverythingAndItemsStayUnmarked() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> throw TmdbException.Unauthorized() } }
        val items = (1..4).map { movie("Title $it") } 
        val r = enricher(api, parallelism = 1).enrich(lib(movies = items, shows = listOf(show("Silo", listOf(1)))))
        assertEquals(TmdbAvailability.INVALID_KEY, r.availability)
        assertEquals(1, api.movieSearches.size)
        assertTrue(api.showSearches.isEmpty())
        assertTrue(r.library.movies.all { it.match.status == MatchStatus.PENDING && it.match.attempts == 0 })
        assertEquals(MatchStatus.PENDING, r.library.shows.single().match.status)
    }

    @Test fun networkErrorSetsErrorAndUnreachable() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> throw TmdbException.Network("UnknownHostException") } }
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact"), movie("Other"))))
        assertEquals(TmdbAvailability.UNREACHABLE, r.availability)
        assertTrue(r.library.movies.all { it.match.status == MatchStatus.ERROR && it.match.attempts == 1 })
    }

    @Test fun missingNetworkDoesNotWaitForATimeoutPerItem() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> throw TmdbException.Network("SocketTimeoutException") } }
        val r = enricher(api, parallelism = 1).enrich(lib(movies = (1..20).map { movie("Title $it") }))
        assertEquals(TmdbAvailability.UNREACHABLE, r.availability)
        assertTrue(r.library.movies.all { it.match.status == MatchStatus.ERROR })
        assertTrue(api.movieSearches.size < 20)
    }

    @Test fun detailsErrorAfterSearchSetsError() = runTest {
        val base = FakeApi()
        val api = object : TmdbApi by base {
            override suspend fun searchMovies(query: String, year: Int?) = listOf(cand(10, "Contact", 1997))
            override suspend fun movie(id: Int, nowMs: Long): MovieMeta = throw TmdbException.Server(500)
        }
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact"))))
        assertEquals(MatchStatus.ERROR, r.library.movies.single().match.status)
        assertNull(r.library.movies.single().meta)
        // the successful search stays in the cache: next round only the details are needed
        assertTrue(r.library.searchCache.containsKey("movie|it|contact|"))
    }

    @Test fun cachedSearchDoesNotRepeatTheCall() = runTest {
        val api = FakeApi()
        val cache = mapOf("movie|it|contact|1997" to CachedSearch(listOf(10), now - 29 * day))
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact", 1997)), cache = cache))
        assertTrue(api.movieSearches.isEmpty())
        assertEquals(listOf(10), api.movieCalls)
        assertEquals(MatchStatus.MATCHED, r.library.movies.single().match.status)
        assertEquals(10, r.library.movies.single().meta?.tmdbId)
    }

    @Test fun cachedSearchExpiredAfter30DaysIsRepeated() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> listOf(cand(11, "Contact", 1997)) } }
        val cache = mapOf("movie|it|contact|1997" to CachedSearch(listOf(10), now - 31 * day))
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact", 1997)), cache = cache))
        assertEquals(1, api.movieSearches.size)
        assertEquals(11, r.library.movies.single().meta?.tmdbId)
        assertEquals(now, r.library.searchCache["movie|it|contact|1997"]?.atMs)
    }

    @Test fun itemWithTmdbIdFromTheNameDoesNotSearch() = runTest {
        val api = FakeApi()
        val r = enricher(api).enrich(
            lib(movies = listOf(movie("Contact", 1997, key = LibraryKeys.movie("Contact", 1997, 77))),
                shows = listOf(show("Silo", listOf(1), key = LibraryKeys.show("Silo", 99)))),
        )
        assertTrue(api.movieSearches.isEmpty())
        assertTrue(api.showSearches.isEmpty())
        assertEquals(listOf(77), api.movieCalls)
        assertEquals(99, api.showCalls.single().first)
        assertEquals(MatchStatus.MATCHED, r.library.movies.single().match.status)
        assertEquals(MatchStatus.MATCHED, r.library.shows.single().match.status)
    }

    @Test fun forAShowOnlyTheLocallyPresentSeasonsAreRequested() = runTest {
        val api = FakeApi().apply { showSearch = { _, _ -> listOf(cand(5, "Silo", 2023, 100.0)) } }
        val r = enricher(api).enrich(lib(shows = listOf(show("Silo", listOf(1, 3)))))
        assertEquals(setOf(1, 3), api.showCalls.single().second)
        val s = r.library.shows.single()
        assertEquals(MatchStatus.MATCHED, s.match.status)
        assertEquals("Show 5", s.meta?.title)
        assertTrue(s.episodes.all { it.meta != null && it.meta!!.season == it.season && it.meta!!.episode == it.episode })
    }

    @Test fun twoItemsWithTheSameIdAreMerged() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> listOf(cand(10, "Contact", 1997)) } }
        val a = movie("Contact", path = "/a.mkv")
        val b = movie("Contacto", path = "/b.mkv", alts = listOf("Contato")).copy(addedMs = 50)
        val r = enricher(api, parallelism = 1).enrich(lib(movies = listOf(a, b)))
        val m = r.library.movies.single()
        assertEquals(setOf("/a.mkv", "/b.mkv"), m.files.map { it.path }.toSet())
        assertEquals(setOf("Contacto", "Contato"), m.altTitles.toSet())
        assertEquals(50L, m.addedMs)
        assertEquals("m:contact:", m.key)
        assertEquals(listOf(10), api.movieCalls) // the details are not downloaded twice
    }

    @Test fun matchedIsNotSearchedAgain() = runTest {
        val api = FakeApi()
        // current schema: with schema 1 (the default) the details refresh would start (MetadataRefreshTest)
        val done = movie("Contact", match = MatchState(MatchStatus.MATCHED, 1, 5))
            .copy(meta = movieMeta(10, "Contact", 5).copy(metaSchema = MetaSchema.CURRENT))
        val r = enricher(api).enrich(lib(movies = listOf(done)))
        assertTrue(api.movieSearches.isEmpty() && api.movieCalls.isEmpty())
        assertEquals(done, r.library.movies.single())
    }

    @Test fun notFoundRetriedAfter7DaysOrWithForce() = runTest {
        fun nf(ageDays: Long) = movie("Contact", match = MatchState(MatchStatus.NOT_FOUND, 1, now - ageDays * day))
        val fresh = FakeApi()
        enricher(fresh).enrich(lib(movies = listOf(nf(6))))
        assertTrue(fresh.movieSearches.isEmpty())

        val old = FakeApi()
        val r = enricher(old).enrich(lib(movies = listOf(nf(8))))
        assertEquals(1, old.movieSearches.size)
        assertEquals(2, r.library.movies.single().match.attempts)
        assertEquals(MatchStatus.NOT_FOUND, r.library.movies.single().match.status)

        val forced = FakeApi()
        enricher(forced).enrich(lib(movies = listOf(nf(1))), force = true)
        assertEquals(1, forced.movieSearches.size)
    }

    @Test fun errorIsAlwaysRetried() = runTest {
        val api = FakeApi().apply { movieSearch = { _, _ -> listOf(cand(10, "Contact", 1997)) } }
        val r = enricher(api).enrich(lib(movies = listOf(movie("Contact", match = MatchState(MatchStatus.ERROR, 3, now - 1)))))
        assertEquals(MatchStatus.MATCHED, r.library.movies.single().match.status)
        assertEquals(4, r.library.movies.single().match.attempts)
    }

    @Test fun noResultWithinThreeSearches() = runTest {
        val api = FakeApi()
        val item = movie("Title", 2001, alts = listOf("Alt one", "Alt two", "Alt three"))
        val r = enricher(api).enrich(lib(movies = listOf(item)))
        assertEquals(listOf("Title" to 2001, "Title" to null, "Alt one" to null), api.movieSearches)
        assertEquals(MatchStatus.NOT_FOUND, r.library.movies.single().match.status)
        assertNull(r.library.movies.single().meta)
    }

    @Test fun secondPassWithoutYearOnlyIfTheFirstIsNotDecisive() = runTest {
        val api = FakeApi().apply { movieSearch = { _, y -> if (y == 1997) listOf(cand(10, "Contact", 1997)) else emptyList() } }
        enricher(api).enrich(lib(movies = listOf(movie("Contact", 1997))))
        assertEquals(listOf("Contact" to 1997), api.movieSearches)
    }

    @Test fun lowConfidencePicksTheFirstAndSavesTheCandidates() = runTest {
        val api = FakeApi().apply {
            movieSearch = { _, _ -> (1..7).map { cand(100 + it, "Something different $it", 2000 + it, it.toDouble()) } }
        }
        val r = enricher(api).enrich(lib(movies = listOf(movie("xyzzy plugh"))))
        val m = r.library.movies.single()
        assertEquals(MatchStatus.LOW_CONFIDENCE, m.match.status)
        assertEquals(5, m.match.candidateIds.size)
        assertNotNull(m.meta)
        assertEquals(m.match.candidateIds.first(), m.meta?.tmdbId)
        // the uncertain case does not enter the cache of confident searches
        assertTrue(r.library.searchCache.isEmpty())
    }

    @Test fun onUpdateEveryFiveItems() = runTest {
        val api = FakeApi().apply { movieSearch = { q, _ -> listOf(cand(q.filter { it.isDigit() }.toInt(), q)) } }
        val updates = mutableListOf<Int>()
        val progress = mutableListOf<Pair<Int, Int>>()
        val items = (1..12).map { movie("Movie $it") }
        val r = enricher(api).enrich(
            lib(movies = items),
            onProgress = { d, t -> progress += d to t },
            onUpdate = { updates += it.movies.count { m -> m.match.status == MatchStatus.MATCHED } },
        )
        assertEquals(listOf(5, 10), updates)
        assertEquals(12 to 12, progress.last())
        assertEquals(12, r.library.movies.size)
    }

    @Test fun atMostThreeInParallel() = runTest {
        val api = FakeApi().apply {
            searchDelayMs = 100
            movieSearch = { q, _ -> listOf(cand(q.filter { it.isDigit() }.toInt(), q)) }
        }
        enricher(api).enrich(lib(movies = (1..10).map { movie("Movie $it") }))
        assertEquals(3, api.maxRunning)
    }

    @Test fun onlyTitleAndYearGoToTmdb() = runTest {
        val api = FakeApi()
        enricher(api).enrich(lib(movies = listOf(movie("Contact", 1997, path = "/smb/host/user/Contact (1997).mkv"))))
        assertEquals(listOf("Contact" to 1997, "Contact" to null), api.movieSearches)
    }

    @Test fun providerReadOnEveryEnrich() = runTest {
        var current: TmdbApi? = null
        var reads = 0
        val e = MetadataEnricher({ reads++; current }, { now })
        val first = e.enrich(lib(movies = listOf(movie("Contact"))))
        assertEquals(TmdbAvailability.NO_KEY, first.availability)
        assertEquals(MatchStatus.NO_KEY, first.library.movies.single().match.status)

        // A key arrives between two runs: the same enricher picks it up without being rebuilt.
        current = FakeApi().apply { movieSearch = { _, _ -> listOf(cand(10, "Contact", 1997)) } }
        val second = e.enrich(first.library)
        assertEquals(TmdbAvailability.AVAILABLE, second.availability)
        assertEquals(MatchStatus.MATCHED, second.library.movies.single().match.status)
        assertEquals(2, reads)
    }
}
