package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaCacheFile
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.SeasonMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.store.MetaCacheStorage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "details only" path for already saved metadata (docs/METADATA_PLAN.md §2). */
class MetadataRefreshTest {
    private val now = 1_000_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private class FakeApi : TmdbApi {
        var movieSearch: (String, Int?) -> List<TmdbCandidate> = { _, _ -> emptyList() }
        var movieError: (() -> Exception)? = null
        var showError: (() -> Exception)? = null
        /** Language written into the texts, and episodes per season. */
        var tag = "New"
        var episodesPerSeason = 2
        var onMovie: () -> Unit = {}
        val searches = mutableListOf<String>()
        val movieCalls = mutableListOf<Int>()
        val showCalls = mutableListOf<Pair<Int, Set<Int>>>()

        val calls get() = searches.size + movieCalls.size + showCalls.size

        override suspend fun searchMovies(query: String, year: Int?): List<TmdbCandidate> {
            searches += "movie:$query"
            return movieSearch(query, year)
        }

        override suspend fun searchShows(query: String, year: Int?): List<TmdbCandidate> {
            searches += "tv:$query"
            return emptyList()
        }

        override suspend fun movie(id: Int, nowMs: Long): MovieMeta {
            movieCalls += id
            movieError?.let { throw it() }
            onMovie()
            return movieMeta(id, "$tag $id", nowMs, MetaSchema.CURRENT).copy(textlessBackdropPath = "/t$id.jpg")
        }

        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
            showCalls += id to seasons
            showError?.let { throw it() }
            val eps = seasons.flatMap { s -> (1..episodesPerSeason).map { e -> EpisodeMeta(s, e, "$tag S${s}E$e", null, null, null) } }
            return ShowDetails(
                showMeta(id, "$tag $id", nowMs, MetaSchema.CURRENT, seasons).copy(textlessBackdropPath = "/t$id.jpg"),
                eps,
            )
        }
    }

    private companion object {
        fun movieMeta(id: Int, title: String, fetched: Long, schema: Int = 1) =
            MovieMeta(id, title, null, null, null, null, emptyList(), null, null, emptyList(), null, fetched,
                metaSchema = schema)

        fun showMeta(id: Int, title: String, fetched: Long, schema: Int = 1, seasons: Set<Int> = setOf(1)) =
            ShowMeta(id, title, null, null, 2023, emptyList(), null, null, emptyList(),
                seasons.map { SeasonMeta(it, null, null, null, 2) }, fetched, metaSchema = schema)
    }

    private val matched = MatchState(MatchStatus.MATCHED, 1, 5)

    private fun oldMovie(title: String, id: Int, schema: Int = 1, match: MatchState = matched) =
        MovieItem(LibraryKeys.movie(title, null), title, null, emptyList(), listOf(FileRef("/$title.mkv", 1, 1)), 100,
            meta = movieMeta(id, "Old $id", 5, schema), match = match)

    /** Episodes 1..2 for every season; those in [withMeta] already have metadata. */
    private fun oldShow(title: String, id: Int, seasons: List<Int>, withMeta: Set<Int>, schema: Int, fetched: Long) =
        ShowItem(LibraryKeys.show(title), title, null, emptyList(),
            seasons.flatMap { s ->
                (1..2).map { e ->
                    val meta = if (s in withMeta) EpisodeMeta(s, e, "Old S${s}E$e", null, null, null) else null
                    EpisodeItem(FileRef("/$title/s$s/e$e.mkv", 1, 1), s, e, null, meta)
                }
            }, 100, meta = showMeta(id, "Old $id", fetched, schema), match = matched)

    private fun lib(movies: List<MovieItem> = emptyList(), shows: List<ShowItem> = emptyList()) =
        Library(sourceId = "src", movies = movies, shows = shows)

    private fun enricher(api: TmdbApi?, parallelism: Int = 3) = MetadataEnricher(api, { now }, parallelism)

    @Test fun oldSchemaSingleDetailsCallAndNoSearches() = runTest {
        val api = FakeApi()
        val item = oldMovie("Contact", 10)
        val r = enricher(api).enrich(lib(movies = listOf(item)))
        assertEquals(listOf(10), api.movieCalls)
        assertTrue(api.searches.isEmpty())
        val m = r.library.movies.single()
        assertEquals(MetaSchema.CURRENT, m.meta?.metaSchema)
        assertEquals("New 10", m.meta?.title)
        assertEquals(item.match, m.match)
        assertEquals(TmdbAvailability.AVAILABLE, r.availability)
    }

    @Test fun lowConfidenceWithOldSchemaKeepsTheCandidates() = runTest {
        val api = FakeApi()
        val low = MatchState(MatchStatus.LOW_CONFIDENCE, 1, 5, listOf(10, 11, 12))
        val r = enricher(api).enrich(lib(movies = listOf(oldMovie("Contact", 10, match = low))))
        assertEquals(listOf(10), api.movieCalls)
        assertTrue(api.searches.isEmpty())
        assertEquals(low, r.library.movies.single().match)
        assertEquals(MetaSchema.CURRENT, r.library.movies.single().meta?.metaSchema)
    }

    // 4K graphics: schema 3 adds the textless backdrop. Titles saved in F4/F5 (schema 2)
    // make a single details call, never a search.
    @Test fun schema2MovieSingleDetailsCallWithTextlessBackdrop() = runTest {
        assertEquals(6, MetaSchema.CURRENT)
        val api = FakeApi()
        val r = enricher(api).enrich(lib(movies = listOf(oldMovie("Contact", 10, schema = 2))))
        assertEquals(listOf(10), api.movieCalls)
        assertTrue(api.searches.isEmpty())
        assertTrue(api.showCalls.isEmpty())
        val meta = r.library.movies.single().meta!!
        assertEquals(MetaSchema.CURRENT, meta.metaSchema)
        assertEquals("/t10.jpg", meta.textlessBackdropPath)
    }

    @Test fun schema2ShowSingleDetailsCallWithTextlessBackdrop() = runTest {
        val api = FakeApi()
        // all episodes with metadata and recent details: only the schema counts
        val show = oldShow("Silo", 5, listOf(1, 2), withMeta = setOf(1, 2), schema = 2, fetched = now - day)
        val r = enricher(api).enrich(lib(shows = listOf(show)))
        assertEquals(listOf(5 to setOf(1, 2)), api.showCalls)
        assertTrue(api.searches.isEmpty())
        assertTrue(api.movieCalls.isEmpty())
        val meta = r.library.shows.single().meta!!
        assertEquals(MetaSchema.CURRENT, meta.metaSchema)
        assertEquals("/t5.jpg", meta.textlessBackdropPath)
    }

    // Schema 4: nearly square logos. Titles saved with schema 3 make a single details call again.
    @Test fun schema3MovieSingleDetailsCall() = runTest {
        val api = FakeApi()
        val r = enricher(api).enrich(lib(movies = listOf(oldMovie("Contact", 10, schema = 3))))
        assertEquals(listOf(10), api.movieCalls)
        assertTrue(api.searches.isEmpty())
        assertTrue(api.showCalls.isEmpty())
        assertEquals(MetaSchema.CURRENT, r.library.movies.single().meta?.metaSchema)
    }

    @Test fun schema3ShowSingleDetailsCall() = runTest {
        val api = FakeApi()
        val show = oldShow("Silo", 5, listOf(1, 2), withMeta = setOf(1, 2), schema = 3, fetched = now - day)
        val r = enricher(api).enrich(lib(shows = listOf(show)))
        assertEquals(listOf(5 to setOf(1, 2)), api.showCalls)
        assertTrue(api.searches.isEmpty())
        assertTrue(api.movieCalls.isEmpty())
        assertEquals(MetaSchema.CURRENT, r.library.shows.single().meta?.metaSchema)
    }

    @Test fun currentSchemaNoCalls() = runTest {
        val api = FakeApi()
        val movie = oldMovie("Contact", 10, schema = MetaSchema.CURRENT)
        val show = oldShow("Silo", 5, listOf(1, 2), withMeta = setOf(1, 2), schema = MetaSchema.CURRENT, fetched = now - 30 * day)
        val input = lib(movies = listOf(movie), shows = listOf(show))
        val r = enricher(api).enrich(input)
        assertEquals(0, api.calls)
        assertEquals(input.movies, r.library.movies)
        assertEquals(input.shows, r.library.shows)
    }

    @Test fun errorKeepsOldMetadataAndUnchangedState() = runTest {
        val api = FakeApi().apply {
            movieError = { TmdbException.Server(500) }
            showError = { TmdbException.NotFound() }
        }
        val movie = oldMovie("Contact", 10)
        val show = oldShow("Silo", 5, listOf(1), withMeta = setOf(1), schema = 1, fetched = 5)
        val r = enricher(api, parallelism = 1).enrich(lib(movies = listOf(movie), shows = listOf(show)))
        assertEquals(listOf(10), api.movieCalls)
        assertEquals(1, api.showCalls.size)
        assertEquals(movie, r.library.movies.single())
        assertEquals(show, r.library.shows.single())
        assertTrue(r.library.movies.none { it.match.status == MatchStatus.ERROR })
    }

    @Test fun missingNetworkStopsEarlyAndKeepsEverything() = runTest {
        val api = FakeApi().apply { movieError = { TmdbException.Network("UnknownHostException") } }
        val items = (1..10).map { oldMovie("Movie $it", it) }
        val r = enricher(api, parallelism = 1).enrich(lib(movies = items))
        assertEquals(TmdbAvailability.UNREACHABLE, r.availability)
        assertTrue(api.movieCalls.size < 10)
        assertEquals(items, r.library.movies)
    }

    @Test fun showWithNewSeasonWithoutMetaAndOldDetailsIsRequested() = runTest {
        val api = FakeApi()
        val show = oldShow("Silo", 5, listOf(1, 2), withMeta = setOf(1), schema = MetaSchema.CURRENT, fetched = now - 8 * day)
        val r = enricher(api).enrich(lib(shows = listOf(show)))
        assertEquals(listOf(5 to setOf(1, 2)), api.showCalls)
        assertTrue(api.searches.isEmpty())
        val s = r.library.shows.single()
        assertEquals(show.match, s.match)
        assertEquals(now, s.meta?.fetchedMs)
        assertTrue(s.episodes.all { it.meta != null && it.meta!!.season == it.season && it.meta!!.episode == it.episode })
        assertTrue(s.episodes.filter { it.season == 2 }.all { it.meta!!.title!!.startsWith("New") })
    }

    @Test fun episodeNotFoundOnTmdbKeepsTheOldMeta() = runTest {
        // TMDb returns only episodes 1..2: the local episode 3 stays without meta, the old ones are not lost
        val api = FakeApi()
        val base = oldShow("Silo", 5, listOf(1), withMeta = setOf(1), schema = 1, fetched = 5)
        val extra = EpisodeItem(FileRef("/Silo/s1/e3.mkv", 1, 1), 1, 3, null, EpisodeMeta(1, 3, "Old S1E3", null, null, null))
        val r = enricher(api).enrich(lib(shows = listOf(base.copy(episodes = base.episodes + extra))))
        val eps = r.library.shows.single().episodes
        assertEquals("Old S1E3", eps.single { it.episode == 3 }.meta?.title)
        assertEquals("New S1E1", eps.single { it.episode == 1 }.meta?.title)
    }

    @Test fun showWithRecentDetailsIsNotRequested() = runTest {
        val api = FakeApi()
        val show = oldShow("Silo", 5, listOf(1, 2), withMeta = setOf(1), schema = MetaSchema.CURRENT, fetched = now - 6 * day)
        val r = enricher(api).enrich(lib(shows = listOf(show)))
        assertEquals(0, api.calls)
        assertEquals(show, r.library.shows.single())
    }

    @Test fun episodesWithoutNumberDoNotMakeTheShowRequested() = runTest {
        val api = FakeApi()
        val base = oldShow("Silo", 5, listOf(1), withMeta = setOf(1), schema = MetaSchema.CURRENT, fetched = now - 30 * day)
        val special = EpisodeItem(FileRef("/Silo/extra.mkv", 1, 1), 1, null, null, null)
        enricher(api).enrich(lib(shows = listOf(base.copy(episodes = base.episodes + special))))
        assertEquals(0, api.calls)
    }

    @Test fun showWithOldSchemaRequestsTheLocalSeasons() = runTest {
        val api = FakeApi()
        val show = oldShow("Silo", 5, listOf(1, 3), withMeta = setOf(1, 3), schema = 1, fetched = now)
        val r = enricher(api).enrich(lib(shows = listOf(show)))
        assertEquals(listOf(5 to setOf(1, 3)), api.showCalls)
        assertEquals(MetaSchema.CURRENT, r.library.shows.single().meta?.metaSchema)
    }

    @Test fun withoutKeyNoCallsAndMetadataIntact() = runTest {
        val movie = oldMovie("Contact", 10)
        val show = oldShow("Silo", 5, listOf(1, 2), withMeta = setOf(1), schema = 1, fetched = 5)
        val r = enricher(null).enrich(lib(movies = listOf(movie), shows = listOf(show)))
        assertEquals(TmdbAvailability.NO_KEY, r.availability)
        assertEquals(movie, r.library.movies.single())
        assertEquals(show, r.library.shows.single())
    }

    @Test fun oldMetadataIsNotReusedFromTheKnownOnes() = runTest {
        // a new item matched to the same id must not receive the metadata with the old schema
        val api = FakeApi().apply { movieSearch = { _, _ -> listOf(TmdbCandidate(10, "Contact", "Contact", 1997, 1.0)) } }
        val fresh = MovieItem(LibraryKeys.movie("Contact", 1997), "Contact", 1997, emptyList(),
            listOf(FileRef("/b.mkv", 1, 1)), 100)
        val r = enricher(api, parallelism = 1).enrich(lib(movies = listOf(fresh, oldMovie("Contacto", 10))))
        assertEquals(listOf(10), api.movieCalls)
        val m = r.library.movies.single() // same id: merged
        assertEquals(MetaSchema.CURRENT, m.meta?.metaSchema)
        assertEquals("New 10", m.meta?.title)
    }

    @Test fun unauthorizedStopsEverything() = runTest {
        val api = FakeApi().apply { movieError = { TmdbException.Unauthorized() } }
        val items = (1..4).map { oldMovie("Movie $it", it) }
        val show = oldShow("Silo", 5, listOf(1), withMeta = setOf(1), schema = 1, fetched = 5)
        val r = enricher(api, parallelism = 1).enrich(lib(movies = items, shows = listOf(show)))
        assertEquals(TmdbAvailability.INVALID_KEY, r.availability)
        assertEquals(1, api.movieCalls.size)
        assertTrue(api.showCalls.isEmpty())
        assertEquals(items, r.library.movies)
        assertEquals(show, r.library.shows.single())
    }

    @Test fun progressAndOnUpdateAlsoCountTheRefreshes() = runTest {
        val api = FakeApi()
        val progress = mutableListOf<Pair<Int, Int>>()
        var updates = 0
        val r = enricher(api).enrich(
            lib(movies = (1..6).map { oldMovie("Movie $it", it) }),
            onProgress = { d, t -> progress += d to t },
            onUpdate = { updates++ },
        )
        assertEquals(6 to 6, progress.last())
        assertEquals(1, updates)
        assertTrue(r.library.movies.all { it.meta?.metaSchema == MetaSchema.CURRENT })
    }

    // ---- per-language cache (docs/PROFILES_PLAN.md §2) ----

    private class MemoryCache(var fail: Boolean = false) : MetaCacheStorage {
        val files = HashMap<String, MetaCacheFile>()
        override suspend fun load(language: String): MetaCacheFile? {
            if (fail) throw java.io.IOException("disk")
            return files[language]
        }
        override suspend fun update(language: String, transform: (MetaCacheFile?) -> MetaCacheFile) {
            if (fail) throw java.io.IOException("disk")
            files[language] = transform(files[language])
        }
        override suspend fun clear() = files.clear()
    }

    private var language = "it-IT"

    private fun cached(api: TmdbApi?, cache: MetaCacheStorage, parallelism: Int = 1) = MetadataEnricher(
        { api }, { now }, parallelism, languageProvider = { language }, metaCache = cache,
    )

    private fun library() = lib(
        movies = listOf(oldMovie("Contact", 10, schema = MetaSchema.CURRENT)),
        shows = listOf(oldShow("Silo", 5, listOf(1), withMeta = setOf(1), schema = MetaSchema.CURRENT, fetched = now)),
    )

    private fun texts(library: Library) =
        library.movies.map { it.meta?.title } + library.shows.flatMap { s ->
            listOf(s.meta?.title) + s.episodes.map { it.meta?.title }
        }

    @Test fun goingBackToALanguageMakesNoCalls() = runTest {
        val cache = MemoryCache()
        val api = FakeApi().apply { tag = "En" }
        val italian = library()

        language = "en-US"
        val english = cached(api, cache).enrich(italian).library
        assertEquals(listOf("En 10", "En 5", "En S1E1", "En S1E2"), texts(english))
        val calls = api.calls

        language = "it-IT"
        var updates = 0
        val back = cached(api, cache).enrich(english, onUpdate = { updates++ }).library
        assertEquals(calls, api.calls)
        assertEquals(1, updates)
        assertEquals(texts(italian), texts(back))
        assertEquals(italian.movies.map { it.match }, back.movies.map { it.match })
        assertEquals(italian.shows.map { it.match }, back.shows.map { it.match })

        language = "en-US"
        assertEquals(texts(english), texts(cached(api, cache).enrich(back).library))
        assertEquals(calls, api.calls)
    }

    // TMDb has 2 episodes, the folder 3: the third must not keep the other language's text, nor cost a call later.
    @Test fun episodeMissingInTheNewLanguageShowsNoTextAndCostsNothingLater() = runTest {
        val cache = MemoryCache()
        val api = FakeApi().apply { tag = "En" }
        val base = library()
        val third = EpisodeItem(FileRef("/Silo/s1/e3.mkv", 1, 1), 1, 3, null, EpisodeMeta(1, 3, "Old S1E3", null, null, null))
        val italian = base.copy(shows = listOf(base.shows.single().let { it.copy(episodes = it.episodes + third) }))

        language = "en-US"
        val english = cached(api, cache).enrich(italian).library
        assertNull(english.shows.single().episodes.single { it.episode == 3 }.meta)
        val calls = api.calls
        language = "it-IT"
        val back = cached(api, cache).enrich(english).library
        assertEquals(texts(italian), texts(back))
        language = "en-US"
        assertEquals(texts(english), texts(cached(api, cache).enrich(back).library))
        assertEquals(calls, api.calls)
    }

    @Test fun cachedTextAppliesWithoutAKey() = runTest {
        val cache = MemoryCache()
        language = "en-US"
        val english = cached(FakeApi().apply { tag = "En" }, cache).enrich(library()).library
        language = "it-IT"
        val r = cached(null, cache).enrich(english)
        assertEquals(TmdbAvailability.NO_KEY, r.availability)
        assertEquals(texts(library()), texts(r.library))
    }

    @Test fun cacheThatCannotBeUsedNeverFailsTheRun() = runTest {
        language = "en-US"
        val r = cached(FakeApi().apply { tag = "En" }, MemoryCache(fail = true)).enrich(library())
        assertEquals(listOf("En 10", "En 5", "En S1E1", "En S1E2"), texts(r.library))
    }

    // The profile is switched while a rematch is running: that run stays in the language it started with.
    @Test fun languageChangingMidRunNeverMixesTexts() = runTest {
        val cache = MemoryCache()
        val api = FakeApi().apply {
            tag = "En"
            onMovie = { language = "fr-FR" }
        }
        language = "en-US"
        val r = cached(api, cache).enrich(library()).library
        assertEquals(setOf("en-US"), MetaLanguageCache.languages(r))
        assertEquals("En 5", cache.files["en-US"]!!.shows[5]!!.meta.title)
        assertNull(cache.files["fr-FR"])
        assertEquals("Old 5", cache.files["it-IT"]!!.shows[5]!!.meta.title)
    }

    @Test fun refreshedShowReusesTheKnownOne() = runTest {
        val api = FakeApi()
        val current = oldShow("Silo", 5, listOf(1), withMeta = setOf(1), schema = MetaSchema.CURRENT, fetched = now)
        val stale = oldShow("Silo (2023)", 5, listOf(1), withMeta = setOf(1), schema = 1, fetched = now)
        val r = enricher(api, parallelism = 1).enrich(lib(shows = listOf(stale, current)))
        assertEquals(0, api.calls)
        assertTrue(r.library.shows.all { it.meta?.metaSchema == MetaSchema.CURRENT })
    }

    @Test
    fun `a show split over two keys keeps the text of every episode`() = runTest {
        fun episode(number: Int, meta: EpisodeMeta?) =
            EpisodeItem(FileRef("/e$number.mkv", 1, 1), 1, number, null, meta)
        val first = ShowItem(
            LibraryKeys.show("Dark"), "Dark", null, emptyList(),
            listOf(episode(1, EpisodeMeta(1, 1, "Old", null, null, null))), 100,
            meta = showMeta(7, "Old 7", now, MetaSchema.CURRENT), match = matched,
        )
        val second = ShowItem("s:tmdb:7", "Buio", null, emptyList(), listOf(episode(2, null)), 100)
        val api = FakeApi()

        val result = MetadataEnricher(api, { now }).enrich(Library(sourceId = "s", shows = listOf(first, second)))

        val show = result.library.shows.single()
        assertEquals(listOf("Old", "New S1E2"), show.episodes.map { it.meta?.title })
    }

    @Test
    fun `a show split over two keys stays together when the download fails`() = runTest {
        fun episode(number: Int, meta: EpisodeMeta?) =
            EpisodeItem(FileRef("/e$number.mkv", 1, 1), 1, number, null, meta)
        val first = ShowItem(
            LibraryKeys.show("Dark"), "Dark", null, emptyList(),
            listOf(episode(1, EpisodeMeta(1, 1, "Old", null, null, null))), 100,
            meta = showMeta(7, "Old 7", now, MetaSchema.CURRENT), match = matched,
        )
        val second = ShowItem("s:tmdb:7", "Buio", null, emptyList(), listOf(episode(2, null)), 100)
        val api = FakeApi().apply { showError = { TmdbException.Network("x") } }

        val result = MetadataEnricher(api, { now }).enrich(Library(sourceId = "s", shows = listOf(first, second)))

        val show = result.library.shows.single()
        assertEquals(listOf("Old", null), show.episodes.map { it.meta?.title })
    }
}
