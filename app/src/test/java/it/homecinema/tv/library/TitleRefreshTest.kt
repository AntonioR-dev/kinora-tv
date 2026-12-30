package it.homecinema.tv.library

import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.CachedShow
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaCacheFile
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.store.MetaCacheStorage
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.library.tmdb.ShowDetails
import it.homecinema.tv.library.tmdb.TmdbApi
import it.homecinema.tv.library.tmdb.TmdbCandidate
import it.homecinema.tv.library.tmdb.TmdbException
import it.homecinema.tv.source.SmbScanAccess
import it.homecinema.tv.source.SmbSource
import it.homecinema.tv.source.sourceIdOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The refresh of one title ([LibraryRepository.refreshTitle]). */
@OptIn(ExperimentalCoroutinesApi::class)
class TitleRefreshTest {
    private val server = SmbServer("TEST-PC", "Video", "Movies", "testuser", "", "testpass")
    private val source = SmbSource(server)
    private val other = SmbSource(SmbServer("OTHER-PC", "Video", "Movies", "testuser", "", "testpass"))
    private val sourceId = sourceIdOf(server)

    private class FakeStore(var saved: Library? = null) : LibraryStore {
        var saveCount = 0
        override suspend fun load(): Library? = saved
        override suspend fun save(library: Library) {
            saveCount++
            saved = library
        }
        override suspend fun clear() {
            saved = null
        }
    }

    private class FakeCache : MetaCacheStorage {
        val saved = HashMap<String, MetaCacheFile>()
        override suspend fun load(language: String) = saved[language]
        override suspend fun update(language: String, transform: (MetaCacheFile?) -> MetaCacheFile) {
            saved[language] = transform(saved[language])
        }
        override suspend fun clear() = saved.clear()
    }

    private class FakeApi : TmdbApi {
        var text = "New"
        var error: Exception? = null
        /** Calls for these ids (or searches for these titles) wait here. */
        var gates = HashMap<Any, CompletableDeferred<Unit>>()
        var results: Map<String, Int> = emptyMap()
        val calls = ArrayList<String>()

        private suspend fun search(query: String): List<TmdbCandidate> {
            calls += "search:$query"
            gates[query]?.await()
            error?.let { throw it }
            val id = results[query] ?: return emptyList()
            return listOf(TmdbCandidate(id, query, query, null, 10.0))
        }

        override suspend fun searchMovies(query: String, year: Int?) = search(query)
        override suspend fun searchShows(query: String, year: Int?) = search(query)

        override suspend fun movie(id: Int, nowMs: Long): MovieMeta {
            calls += "movie:$id"
            gates[id]?.await()
            error?.let { throw it }
            return movieMeta(id, "$text $id", nowMs)
        }

        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
            calls += "show:$id"
            gates[id]?.await()
            error?.let { throw it }
            // Episode 2 has no text on TMDb.
            val episodes = seasons.flatMap { s -> listOf(1, 3).map { EpisodeMeta(s, it, "$text S${s}E$it", null, null, null) } }
            return ShowDetails(showMeta(id, "$text $id", nowMs), episodes)
        }
    }

    private companion object {
        fun movieMeta(id: Int, title: String, fetched: Long = 5) = MovieMeta(
            id, title, null, null, null, null, emptyList(), null, null, emptyList(), null, fetched,
            metaSchema = MetaSchema.CURRENT, metaLanguage = "it-IT",
        )

        fun showMeta(id: Int, title: String, fetched: Long = 5) = ShowMeta(
            id, title, null, null, null, emptyList(), null, null, emptyList(), emptyList(), fetched,
            metaSchema = MetaSchema.CURRENT, metaLanguage = "it-IT",
        )

        val MATCHED = MatchState(MatchStatus.MATCHED, 1, 5)
    }

    private fun file(name: String) = FileRef("Movies\\$name", 3L * 1024 * 1024 * 1024, 5)

    private fun movie(title: String, id: Int?, files: List<FileRef> = listOf(file("$title (1999).mkv"))) = MovieItem(
        key = "m:${title.lowercase()}:1999", localTitle = title, year = 1999, files = files, addedMs = 1,
        meta = id?.let { movieMeta(it, "Old $it") },
        match = if (id != null) MATCHED else MatchState(MatchStatus.NOT_FOUND, 1, 1_000_000L),
    )

    private val matrix = movie("Matrix", 603)
    private val alien = movie("Alien", 348)

    private fun library(vararg movies: MovieItem, shows: List<ShowItem> = emptyList()) =
        Library(sourceId = sourceId, lastScanMs = 1, movies = movies.toList(), shows = shows)

    private class Env(
        val repo: LibraryRepository,
        val store: FakeStore,
        val api: FakeApi,
        val cache: FakeCache,
    )

    private fun TestScope.env(
        saved: Library,
        files: List<String> = saved.movies.flatMap { m -> m.files.map { it.path.substringAfter('\\') } },
        language: suspend () -> String = { "it-IT" },
        noKey: Boolean = false,
    ): Env {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeStore(saved)
        val api = FakeApi()
        val cache = FakeCache()
        val enricher = MetadataEnricher(
            { if (noKey) null else api }, { 1_000_000L }, languageProvider = language, metaCache = cache,
        )
        val lister = object : RemoteLister {
            override fun list(path: String) =
                files.map { RemoteEntry(it, "$path\\$it", false, 3L * 1024 * 1024 * 1024, 5) }
        }
        val repo = LibraryRepository(
            storeFor = { if (it == sourceId) store else FakeStore() },
            accessFor = { SmbScanAccess { lister } },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            clock = { 1_000_000L },
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )
        return Env(repo, store, api, cache)
    }

    /** Activates the source and lets the scan finish, with no calls for an already matched library. */
    private fun TestScope.ready(saved: Library): Env = env(saved).also {
        it.repo.activate(source)
        advanceUntilIdle()
        it.api.calls.clear()
    }

    private fun Env.titles() = repo.library.value!!.movies.map { it.meta?.title }

    @Test
    fun `refresh updates one title only and ignores what is already known`() = runTest {
        // Two items with cached metadata: only the asked one is downloaded again.
        val e = ready(library(matrix, alien))
        e.cache.saved["en-US"] = MetaCacheFile(
            language = "en-US", movies = mapOf(603 to movieMeta(603, "Stale"), 348 to movieMeta(348, "Kept")),
        )

        val result = e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(matrix.key), result.await())
        assertEquals(listOf("movie:603"), e.api.calls)
        assertEquals(listOf("New 603", "Old 348"), e.titles())
        assertEquals(e.repo.library.value, e.store.saved)
        assertEquals(setOf(348), e.cache.saved["en-US"]!!.movies.keys)
        assertEquals("New 603", e.cache.saved["it-IT"]!!.movies[603]!!.title)
        assertEquals(TitleRefresh.Finished(result.await()), e.repo.titleRefresh.value[TitleId(TitleType.MOVIE, matrix.key)])
        e.repo.dismissRefresh(TitleType.MOVIE, matrix.key)
        assertTrue(e.repo.titleRefresh.value.isEmpty())
    }

    @Test
    fun `an error changes nothing`() = runTest {
        val e = ready(library(matrix))
        val before = e.repo.library.value
        val saves = e.store.saveCount
        val cases = listOf(
            TmdbException.Network("x") to TitleResult.Unreachable,
            TmdbException.Server(500) to TitleResult.Unreachable,
            TmdbException.Unauthorized() to TitleResult.InvalidKey,
            TmdbException.NotFound() to TitleResult.NotFound,
        )
        for ((error, expected) in cases) {
            e.api.error = error
            val result = e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
            advanceUntilIdle()
            assertEquals(expected, result.await())
        }
        assertEquals(before, e.repo.library.value)
        assertEquals(saves, e.store.saveCount)
    }

    @Test
    fun `no key, and a title that is not there`() = runTest {
        val e = env(library(matrix), noKey = true)
        e.repo.activate(source)
        advanceUntilIdle()
        val noKey = e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
        val gone = e.repo.refreshTitle(TitleType.SHOW, "s:nothing")
        advanceUntilIdle()
        assertEquals(TitleResult.NoKey, noKey.await())
        assertEquals(TitleResult.Gone, gone.await())
    }

    @Test
    fun `an unmatched title is searched again, ignoring the cached search`() = runTest {
        val unknown = movie("Heat", null)
        val saved = library(unknown).copy(searchCache = mapOf("movie|heat|1999" to CachedSearch(listOf(1), 999_999L)))
        val e = ready(saved)
        e.api.results = mapOf("Heat" to 949)

        val result = e.repo.refreshTitle(TitleType.MOVIE, unknown.key)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(unknown.key), result.await())
        assertEquals(listOf("search:Heat", "movie:949"), e.api.calls)
        assertEquals(MatchStatus.MATCHED, e.repo.library.value!!.movies.single().match.status)
        assertEquals(listOf(949), e.repo.library.value!!.searchCache["movie|heat|1999"]!!.ids)
    }

    @Test
    fun `an unmatched title still not found`() = runTest {
        val unknown = movie("Heat", null)
        val e = ready(library(unknown))
        val before = e.repo.library.value
        val result = e.repo.refreshTitle(TitleType.MOVIE, unknown.key)
        advanceUntilIdle()
        assertEquals(TitleResult.NotFound, result.await())
        assertEquals(before, e.repo.library.value)
    }

    @Test
    fun `a title merged into another one returns the surviving key`() = runTest {
        val unknown = movie("Matrice", null)
        val e = ready(library(matrix, unknown))
        e.api.results = mapOf("Matrice" to 603)

        val result = e.repo.refreshTitle(TitleType.MOVIE, unknown.key)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(matrix.key), result.await())
        val merged = e.repo.library.value!!.movies.single()
        assertEquals(matrix.key, merged.key)
        assertEquals(2, merged.files.size)
        assertEquals("New 603", merged.meta!!.title)
        assertEquals(e.repo.library.value, e.store.saved)
    }

    @Test
    fun `a refresh during a scan is not overwritten`() = runTest {
        // Six titles to match, so that the scan publishes in the middle too; the last one holds it.
        val pending = (1..6).map { movie("Film$it", null).copy(match = MatchState()) }
        val saved = library(matrix, *pending.toTypedArray())
        val e = env(saved)
        e.api.results = (1..6).associate { "Film$it" to it }
        e.api.gates["Film6"] = CompletableDeferred()
        e.repo.activate(source)
        advanceUntilIdle()
        // The intermediate publish has happened and the scan is still running.
        assertTrue(e.repo.library.value!!.movies.any { it.meta?.tmdbId == 1 })

        val result = e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
        advanceUntilIdle()
        assertEquals(TitleResult.Done(matrix.key), result.await())
        assertEquals("New 603", e.repo.library.value!!.movies.first().meta!!.title)

        e.api.gates.getValue("Film6").complete(Unit)
        advanceUntilIdle()

        assertEquals("New 603", e.repo.library.value!!.movies.first().meta!!.title)
        assertEquals("New 6", e.repo.library.value!!.movies.last().meta!!.title)
        assertEquals("New 603", e.store.saved!!.movies.first().meta!!.title)
        assertEquals("New 603", e.cache.saved["it-IT"]!!.movies[603]!!.title)
    }

    @Test
    fun `a file found by the scan and the refreshed metadata both survive`() = runTest {
        // The scan has taken its library, and waits before reading the folder.
        val gate = CompletableDeferred<Unit>()
        var hold = false
        val e = env(
            library(matrix),
            files = listOf("Matrix (1999).mkv", "Matrix (1999) 4K.mkv"),
            language = {
                if (hold) {
                    hold = false
                    gate.await()
                }
                "it-IT"
            },
        )
        e.repo.activate(source)
        advanceUntilIdle()
        e.store.saved = library(matrix)
        hold = true
        e.repo.refresh(source, restart = true)
        advanceUntilIdle()

        val result = e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
        advanceUntilIdle()
        assertEquals(TitleResult.Done(matrix.key), result.await())
        gate.complete(Unit)
        advanceUntilIdle()

        for (library in listOf(e.repo.library.value!!, e.store.saved!!)) {
            val movie = library.movies.single()
            assertEquals(2, movie.files.size)
            assertEquals("New 603", movie.meta!!.title)
        }
    }

    @Test
    fun `it goes on when the caller is cancelled, and a second request joins it`() = runTest {
        val e = ready(library(matrix))
        e.api.gates[603] = CompletableDeferred()
        val caller = launch { e.repo.refreshTitle(TitleType.MOVIE, matrix.key).await() }
        advanceUntilIdle()
        assertEquals(TitleRefresh.Running, e.repo.titleRefresh.value[TitleId(TitleType.MOVIE, matrix.key)])
        e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
        caller.cancel()
        e.api.gates.getValue(603).complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("movie:603"), e.api.calls)
        assertEquals("New 603", e.store.saved!!.movies.single().meta!!.title)
    }

    @Test
    fun `a change of source discards it`() = runTest {
        val e = ready(library(matrix))
        e.api.gates[603] = CompletableDeferred()
        val result = e.repo.refreshTitle(TitleType.MOVIE, matrix.key)
        advanceUntilIdle()
        e.repo.activate(other)
        advanceUntilIdle()
        e.api.gates.getValue(603).complete(Unit)
        advanceUntilIdle()

        assertEquals(TitleResult.Gone, result.await())
        assertEquals("Old 603", e.store.saved!!.movies.single().meta!!.title)
        assertTrue(e.repo.titleRefresh.value.isEmpty())
    }

    @Test
    fun `a show takes the new text of every episode, and loses the one TMDb no longer has`() = runTest {
        val show = ShowItem(
            "s:dark", "Dark", null, addedMs = 1,
            episodes = listOf(1, 2).map {
                EpisodeItem(
                    file("Dark S01E0$it.mkv"), 1, it, null,
                    EpisodeMeta(1, it, "Old E$it", null, null, null),
                )
            },
            meta = showMeta(70523, "Old"), match = MATCHED,
        )
        val saved = library(shows = listOf(show))
        val e = env(saved, files = listOf("Dark S01E01.mkv", "Dark S01E02.mkv"))
        e.repo.activate(source)
        advanceUntilIdle()
        e.cache.saved["en-US"] = MetaCacheFile(language = "en-US", shows = mapOf(70523 to CachedShow(showMeta(70523, "x"), emptyList())))
        val key = e.repo.library.value!!.shows.single().key

        // A failed season: nothing changes.
        e.api.error = TmdbException.Server(503)
        val before = e.repo.library.value
        val failed = e.repo.refreshTitle(TitleType.SHOW, key)
        advanceUntilIdle()
        assertEquals(TitleResult.Unreachable, failed.await())
        assertEquals(before, e.repo.library.value)

        e.api.error = null
        val result = e.repo.refreshTitle(TitleType.SHOW, key)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(key), result.await())
        val updated = e.repo.library.value!!.shows.single()
        assertEquals("New 70523", updated.meta!!.title)
        val episodes = updated.episodes.sortedBy { it.episode }
        assertEquals("New S1E1", episodes[0].meta!!.title)
        assertNull(episodes[1].meta)
        assertTrue(70523 !in e.cache.saved["en-US"]!!.shows)
    }

    private fun show(key: String, episodes: List<Int>, id: Int?) = ShowItem(
        key, key.removePrefix("s:"), null, addedMs = 1,
        episodes = episodes.map {
            EpisodeItem(
                file("${key.removePrefix("s:")} S01E0$it.mkv"), 1, it, null,
                id?.let { _ -> EpisodeMeta(1, it, "Old E$it", null, null, null) },
            )
        },
        meta = id?.let { showMeta(it, "Old") },
        match = if (id != null) MATCHED else MatchState(MatchStatus.NOT_FOUND, 1, 1_000_000L),
    )

    private suspend fun TestScope.refreshFolder(api: FakeApi.() -> Unit): Env {
        val saved = library(shows = listOf(show("s:dark", listOf(1, 3), 70523), show("s:buio", listOf(3), null)))
        val e = env(saved, files = listOf("Dark S01E01.mkv", "Dark S01E03.mkv", "Buio S01E03.mkv"))
        e.store.saved = saved
        e.repo.activate(source)
        advanceUntilIdle()
        e.api.api()
        val key = e.repo.library.value!!.shows.first { it.match.status != MatchStatus.MATCHED }.key
        e.repo.refreshTitle(TitleType.SHOW, key)
        advanceUntilIdle()
        return e
    }

    @Test
    fun `an unmatched folder merged into a show keeps the text of its episodes`() = runTest {
        val e = refreshFolder { results = mapOf("Buio" to 70523, "buio" to 70523) }

        val merged = e.repo.library.value!!.shows.single()
        assertEquals(3, merged.episodes.size)
        assertEquals(
            listOf("New S1E1", "New S1E3", "New S1E3"),
            merged.episodes.map { it.meta?.title }.sortedBy { it },
        )
    }

    @Test
    fun `a doubtful match does not lower the state of another title with the same id`() {
        val unknown = movie("Matrice", null)
        val low = MatchState(MatchStatus.LOW_CONFIDENCE, 2, 9, listOf(603, 604))
        val patched = TitlePatch.Movie(unknown.key, movieMeta(603, "New"), low)
            .applyTo(library(matrix, unknown))!!

        assertEquals(listOf(MATCHED, low), patched.movies.map { it.match })
        assertEquals(listOf("New", "New"), patched.movies.map { it.meta!!.title })
    }
}
