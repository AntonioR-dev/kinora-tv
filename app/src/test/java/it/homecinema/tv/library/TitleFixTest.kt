package it.homecinema.tv.library

import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.FixType
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TitleFix
import it.homecinema.tv.library.model.TitleFixes
import it.homecinema.tv.library.model.capPaths
import it.homecinema.tv.library.store.FixStore
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.store.MemoryFixStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.library.tmdb.ShowDetails
import it.homecinema.tv.library.tmdb.TmdbApi
import it.homecinema.tv.library.tmdb.TmdbCandidate
import it.homecinema.tv.library.tmdb.TmdbException
import it.homecinema.tv.segments.SegmentQuery
import it.homecinema.tv.source.SmbScanAccess
import it.homecinema.tv.source.SmbSource
import it.homecinema.tv.source.sourceIdOf
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.library.model.ownYear
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.alignedWith
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import it.homecinema.tv.user.UserStateRepository
import it.homecinema.tv.user.UserStateStore
import it.homecinema.tv.user.model.Progress
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ids chosen by the user: [LibraryRepository.fixTitle], [LibraryRepository.resetTitle] and what scans make of them. */
@OptIn(ExperimentalCoroutinesApi::class)
class TitleFixTest {
    private val server = SmbServer("TEST-PC", "Video", "Movies", "testuser", "", "testpass")
    private val source = SmbSource(server)
    private val sourceId = sourceIdOf(server)

    private class FakeStore(var saved: Library? = null) : LibraryStore {
        var failSave = false
        override suspend fun load(): Library? = saved
        override suspend fun save(library: Library) {
            if (failSave) throw IOException("full")
            saved = library
        }
        override suspend fun clear() {
            saved = null
        }
    }

    private class Fixes : FixStore {
        private val memory = MemoryFixStore()
        var failSave = false
        override suspend fun load() = memory.load()
        override suspend fun save(fixes: TitleFixes) {
            if (failSave) throw IOException("full")
            memory.save(fixes)
        }
        override suspend fun clear() = memory.clear()
    }

    private class FakeApi : TmdbApi {
        var error: Exception? = null
        val gates = HashMap<Any, CompletableDeferred<Unit>>()
        var results = HashMap<String, Int>()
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
            return movieMeta(id)
        }

        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
            calls += "show:$id"
            gates[id]?.await()
            error?.let { throw it }
            // Only episode 1 has text on TMDb.
            return ShowDetails(showMeta(id), seasons.map { EpisodeMeta(it, 1, "New $id", null, null, null) })
        }
    }

    private companion object {
        fun movieMeta(id: Int) = MovieMeta(
            id, "Title $id", null, null, null, null, emptyList(), null, null, emptyList(), null, 5,
            metaSchema = MetaSchema.CURRENT, metaLanguage = "it-IT",
        )

        fun showMeta(id: Int) = ShowMeta(
            id, "Title $id", null, null, null, emptyList(), null, null, emptyList(), emptyList(), 5,
            metaSchema = MetaSchema.CURRENT, metaLanguage = "it-IT",
        )

        val MATCHED = MatchState(MatchStatus.MATCHED, 1, 5)
    }

    private fun path(name: String) = "Movies\\$name (1999).mkv"

    private fun file(name: String) = FileRef(path(name), 3L shl 30, 5)

    private fun movie(title: String, id: Int?) = MovieItem(
        key = "m:${title.lowercase()}:1999", localTitle = title, year = 1999, files = listOf(file(title)), addedMs = 1,
        meta = id?.let { movieMeta(it) },
        match = if (id != null) MATCHED else MatchState(MatchStatus.NOT_FOUND, 1, 1_000_000L),
    )

    private val matrix = movie("Matrix", 603)
    private val wrong = movie("Matrice", 111)

    private fun library(vararg movies: MovieItem, shows: List<ShowItem> = emptyList()) =
        Library(sourceId = sourceId, lastScanMs = 1, movies = movies.toList(), shows = shows)

    private class Env(
        val repo: LibraryRepository,
        val store: FakeStore,
        val fixes: Fixes,
        val api: FakeApi,
    ) {
        val movies get() = repo.library.value!!.movies
        fun ids() = movies.map { it.meta?.tmdbId }
        suspend fun fixList() = fixes.load().fixes
    }

    private var language = "it-IT"
    private var offline = false
    private var holdWalk = false
    private val heldWalk = ArrayList<() -> Unit>()

    private fun releaseWalk() {
        holdWalk = false
        heldWalk.toList().also { heldWalk.clear() }.forEach { it() }
    }
    private var files = emptyList<String>()
    /** Episode files, listed by their full names beside [files]. */
    private var showFiles = emptyList<String>()

    private fun TestScope.env(store: FakeStore, fixes: Fixes = Fixes()): Env {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val api = FakeApi()
        val enricher = MetadataEnricher({ api }, { 1_000_000L }, languageProvider = { language })
        val lister = object : RemoteLister {
            override fun list(path: String): List<RemoteEntry> {
                if (offline) throw IOException("offline")
                return (files.map { "$it (1999).mkv" } + showFiles).map {
                    RemoteEntry(it, "$path\\$it", false, 3L shl 30, 5)
                }
            }
        }
        val repo = LibraryRepository(
            storeFor = { store },
            accessFor = { SmbScanAccess { lister } },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            clock = { 1_000_000L },
            currentYear = { 2026 },
            // The folder is read on this one, which a test can hold back.
            ioDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    if (holdWalk) heldWalk += { dispatcher.dispatch(context, block) }
                    else dispatcher.dispatch(context, block)
                }
            },
            defaultDispatcher = dispatcher,
            fixesFor = { fixes },
        )
        return Env(repo, store, fixes, api)
    }

    /** A source already activated, with [saved] on disk and its files in the folder. */
    private fun TestScope.ready(saved: Library): Env {
        files = saved.movies.map { it.localTitle }
        return env(FakeStore(saved)).also {
            it.repo.activate(source)
            advanceUntilIdle()
            it.api.calls.clear()
        }
    }

    private fun TestScope.rescan(e: Env) {
        e.repo.refresh(source, restart = true)
        advanceUntilIdle()
    }

    private fun TestScope.fix(e: Env, key: String, id: Int): TitleResult {
        val result = e.repo.fixTitle(TitleType.MOVIE, key, id)
        advanceUntilIdle()
        return result.getCompleted()
    }

    private fun TestScope.reset(e: Env, key: String): TitleResult {
        val result = e.repo.resetTitle(TitleType.MOVIE, key)
        advanceUntilIdle()
        return result.getCompleted()
    }

    // ---- the fixes themselves ----

    @Test
    fun `a fix is found by key, else by a shared file`() {
        val fixes = TitleFixes()
            .with(TitleFix(FixType.MOVIE, listOf("a"), listOf("p1"), 1, 1))
            .with(TitleFix(FixType.MOVIE, listOf("b"), listOf("p2"), 2, 2))
        assertEquals(1, fixes.find(FixType.MOVIE, "a", listOf("p2"))!!.tmdbId)
        assertEquals(2, fixes.find(FixType.MOVIE, "c", listOf("p2"))!!.tmdbId)
        assertNull(fixes.find(FixType.SHOW, "a", listOf("p1")))
        // A new choice for the same title replaces the old one and keeps its keys.
        val again = fixes.with(TitleFix(FixType.MOVIE, listOf("c"), listOf("p1"), 3, 3))
        assertEquals(listOf("b", "c"), again.fixes.map { it.keys.first() })
        assertEquals(3, again.find(FixType.MOVIE, "a", emptyList())!!.tmdbId)
    }

    @Test
    fun `the paths kept cover every folder`() {
        val paths = (1..80).map { "A\\S1\\$it.mkv" } + (1..3).map { "B\\$it.mkv" }
        val kept = capPaths(paths)
        assertEquals(50, kept.size)
        assertEquals(3, kept.count { it.startsWith("B\\") })
    }

    @Test
    fun `a title has a fix until it is reset, and a merged key leads to the survivor`() = runTest {
        val e = ready(library(matrix, wrong))
        assertEquals(false, e.repo.hasFix(TitleType.MOVIE, wrong.key))
        assertNull(e.repo.library.value!!.survivingKey(TitleType.MOVIE, wrong.key))

        fix(e, wrong.key, 603)

        val merged = e.repo.library.value!!
        assertEquals(matrix.key, merged.survivingKey(TitleType.MOVIE, wrong.key))
        assertNull(merged.survivingKey(TitleType.MOVIE, matrix.key))
        assertNull(merged.survivingKey(TitleType.SHOW, wrong.key))
        assertNull(merged.survivingKey(TitleType.MOVIE, "m:none"))
        assertTrue(e.repo.hasFix(TitleType.MOVIE, matrix.key))
        assertTrue(e.repo.hasFix(TitleType.MOVIE, wrong.key))
        assertEquals(false, e.repo.hasFix(TitleType.SHOW, matrix.key))

        e.api.results["Matrix"] = 603
        reset(e, matrix.key)
        assertEquals(false, e.repo.hasFix(TitleType.MOVIE, matrix.key))
    }

    // ---- matching ----

    @Test
    fun `a fix wins over the id in the key, the cached search and the search`() = runTest {
        val keyed = movie("Keyed", null).copy(key = "m:tmdb:111", match = MatchState())
        val cached = movie("Cached", null).copy(match = MatchState())
        val fixes = TitleFixes()
            .with(TitleFix(FixType.MOVIE, listOf(keyed.key), emptyList(), 1, 1))
            .with(TitleFix(FixType.MOVIE, listOf(cached.key), emptyList(), 2, 1))
        val api = FakeApi()
        val enricher = MetadataEnricher(api, { 1_000_000L })
        val saved = library(keyed, cached).copy(
            searchCache = mapOf("movie|cached|1999" to CachedSearch(listOf(111), 999_999L)),
        )
        val result = enricher.enrich(saved, fixes = fixes).library
        assertEquals(listOf(1, 2), result.movies.map { it.meta!!.tmdbId })
        assertEquals(listOf("movie:1", "movie:2"), api.calls.sorted())

        // Unreachable: the item keeps what it has, is not searched, and is tried again.
        api.calls.clear()
        api.error = TmdbException.Server(503)
        val kept = enricher.enrich(library(wrong), fixes = TitleFixes().with(
            TitleFix(FixType.MOVIE, listOf(wrong.key), emptyList(), 603, 1),
        )).library.movies.single()
        assertEquals(wrong.copy(), kept)
        assertEquals(listOf("movie:603"), api.calls)
    }

    @Test
    fun `a show given another id keeps none of the old episode text`() = runTest {
        val show = ShowItem(
            "s:dark", "Dark", null, addedMs = 1,
            episodes = listOf(1, 2).map {
                EpisodeItem(file("Dark$it"), 1, it, null, EpisodeMeta(1, it, "Old $it", null, null, null))
            },
            meta = showMeta(111), match = MATCHED,
        )
        files = emptyList()
        val fixes = TitleFixes().with(TitleFix(FixType.SHOW, listOf(show.key), emptyList(), 70523, 1))
        val result = MetadataEnricher(FakeApi(), { 1_000_000L }).enrich(library(shows = listOf(show)), fixes = fixes)
        assertEquals(listOf("New 70523", null), result.library.shows.single().episodes.map { it.meta?.title })

        // The same through a change to one title, for a season that was not asked for.
        val later = show.copy(episodes = show.episodes + EpisodeItem(
            file("Dark3"), 2, 1, null, EpisodeMeta(2, 1, "Old", null, null, null),
        ))
        val patched = TitlePatch.Show(show.key, showMeta(70523), setOf(1), emptyMap()).applyTo(library(shows = listOf(later)))!!
        assertTrue(patched.shows.single().episodes.all { it.meta == null })
    }

    // ---- fix ----

    @Test
    fun `a fix is applied, saved, and survives a scan, a restart and a language change`() = runTest {
        val e = ready(library(wrong))
        assertEquals(TitleResult.Done(wrong.key), fix(e, wrong.key, 603))
        assertEquals(listOf(603), e.ids())
        assertEquals(listOf(603), e.store.saved!!.movies.map { it.meta!!.tmdbId })
        assertEquals(listOf(603), e.fixList().map { it.tmdbId })
        assertEquals(MatchStatus.MATCHED, e.movies.single().match.status)

        rescan(e)
        language = "en-US"
        e.repo.rematch()
        advanceUntilIdle()
        assertEquals(listOf(603), e.ids())

        val restarted = env(e.store, e.fixes)
        restarted.repo.activate(source)
        advanceUntilIdle()
        assertEquals(listOf(603), restarted.ids())
        assertTrue((e.api.calls + restarted.api.calls).none { it.startsWith("search") })
    }

    @Test
    fun `a title merged by its fix returns the surviving key and does not come back`() = runTest {
        val e = ready(library(matrix, wrong))
        assertEquals(TitleResult.Done(matrix.key), fix(e, wrong.key, 603))
        assertEquals(listOf(wrong.key), e.movies.single().absorbed.map { it.key })
        assertEquals(2, e.movies.single().files.size)

        e.api.results["Matrice"] = 111
        rescan(e)

        assertEquals(listOf(603), e.ids())
        assertEquals(listOf(wrong.key), e.movies.single().absorbed.map { it.key })
        assertTrue(e.api.calls.none { it == "search:Matrice" })
    }

    @Test
    fun `a title whose key changed is found by its file, and the fix takes the new key`() = runTest {
        val fixes = Fixes()
        fixes.save(TitleFixes().with(TitleFix(FixType.MOVIE, listOf("m:old:1999"), listOf(path("Matrice")), 603, 1)))
        files = listOf("Matrice")
        val e = env(FakeStore(), fixes)
        e.repo.activate(source)
        advanceUntilIdle()
        assertEquals(listOf(603), e.ids())
        assertEquals(listOf("m:old:1999", wrong.key), e.fixList().single().keys)
        assertEquals(listOf("movie:603"), e.api.calls)
    }

    @Test
    fun `an error saves nothing`() = runTest {
        val e = ready(library(wrong))
        val before = e.repo.library.value
        e.api.error = TmdbException.Server(503)
        assertEquals(TitleResult.Unreachable, fix(e, wrong.key, 603))
        e.api.error = TmdbException.NotFound()
        assertEquals(TitleResult.NotFound, fix(e, wrong.key, 603))
        e.api.error = null
        e.fixes.failSave = true
        assertEquals(TitleResult.NotSaved, fix(e, wrong.key, 603))
        assertEquals(before, e.repo.library.value)
        assertEquals(before, e.store.saved)
        assertTrue(e.fixList().isEmpty())
    }

    /** A scan that has published what it found and waits on the last title. */
    private fun TestScope.scanning(saved: Library): Env {
        val last = movie("Zz", null).copy(match = MatchState())
        files = saved.movies.map { it.localTitle } + "Zz"
        val e = env(FakeStore(saved.copy(movies = saved.movies + last)))
        e.api.gates["Zz"] = CompletableDeferred()
        e.repo.activate(source)
        advanceUntilIdle()
        return e
    }

    private fun TestScope.finishScan(e: Env) {
        e.api.gates.getValue("Zz").complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `a fix is not lost when a scan merges that title meanwhile`() = runTest {
        // The run matches the title to the id of another one, so its own result would merge them.
        val pending = wrong.copy(meta = null, match = MatchState())
        files = listOf("Matrix", "Matrice", "Zz")
        val saved = library(matrix, pending, movie("Zz", null).copy(match = MatchState()))
        val e = env(FakeStore(saved))
        e.api.results["Matrice"] = 603
        e.api.gates["Zz"] = CompletableDeferred()
        e.repo.activate(source)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(wrong.key), fix(e, wrong.key, 222))
        finishScan(e)

        assertEquals(222, e.movies.single { it.key == wrong.key }.meta!!.tmdbId)
        assertEquals(603, e.movies.single { it.key == matrix.key }.meta!!.tmdbId)
    }

    @Test
    fun `a second fix on a merged page during a scan leaves the other title alone`() = runTest {
        // The scan holds them apart; the first choice joins them on screen, the second is made on that page.
        val e = scanning(library(matrix, wrong))
        fix(e, wrong.key, 603)
        assertEquals(1, e.movies.count { it.meta?.tmdbId == 603 })
        assertEquals(TitleResult.Done(wrong.key), fix(e, matrix.key, 222))
        finishScan(e)

        fun ids() = e.movies.filter { it.meta != null }.associate { it.key to it.meta!!.tmdbId }
        assertEquals(mapOf(matrix.key to 603, wrong.key to 222), ids())
        assertEquals(1, e.fixList().size)

        rescan(e)
        assertEquals(mapOf(matrix.key to 603, wrong.key to 222), ids())
    }

    @Test
    fun `a show is fixed and reset`() = runTest {
        val name = "Dark S01E0"
        val show = ShowItem(
            "s:dark", "Dark", null, addedMs = 1,
            episodes = listOf(1, 2).map {
                EpisodeItem(FileRef("Movies\\$name$it.mkv", 3L shl 30, 5), 1, it, null,
                    EpisodeMeta(1, it, "Old $it", null, null, null))
            },
            meta = showMeta(111), match = MATCHED,
        )
        val e = env(FakeStore(library(shows = listOf(show))))
        showFiles = listOf("${name}1.mkv", "${name}2.mkv")
        e.repo.activate(source)
        advanceUntilIdle()
        fun shown() = e.repo.library.value!!.shows.single()
        fun texts() = shown().episodes.sortedBy { it.episode }.map { it.meta?.title }

        val fixed = e.repo.fixTitle(TitleType.SHOW, show.key, 70523)
        advanceUntilIdle()
        assertEquals(TitleResult.Done(show.key), fixed.getCompleted())
        assertEquals(listOf("New 70523", null), texts())

        rescan(e)
        assertEquals(70523, shown().meta!!.tmdbId)
        assertEquals(listOf("New 70523", null), texts())

        val reset = e.repo.resetTitle(TitleType.SHOW, show.key)
        advanceUntilIdle()
        assertEquals(TitleResult.Done(show.key), reset.getCompleted())
        assertNull(shown().meta)
        assertEquals(listOf(null, null), texts())
        assertEquals(MatchStatus.NOT_FOUND, shown().match.status)
        assertTrue(e.fixList().isEmpty())
    }

    @Test
    fun `a refresh started before a fix does not bring the old id back`() = runTest {
        val e = ready(library(wrong))
        e.api.gates[111] = CompletableDeferred()
        val refresh = e.repo.refreshTitle(TitleType.MOVIE, wrong.key)
        advanceUntilIdle()
        assertEquals(TitleResult.Done(wrong.key), fix(e, wrong.key, 603))
        e.api.gates.getValue(111).complete(Unit)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(wrong.key), refresh.getCompleted())
        assertEquals(listOf(603), e.ids())
        assertEquals(listOf(603), e.store.saved!!.movies.map { it.meta!!.tmdbId })

        // And a refresh asked afterwards downloads the chosen one.
        e.api.calls.clear()
        e.repo.refreshTitle(TitleType.MOVIE, wrong.key)
        advanceUntilIdle()
        assertEquals(listOf("movie:603"), e.api.calls)
    }

    @Test
    fun `fixes and resets run in the order they were asked`() = runTest {
        val e = ready(library(wrong))
        e.api.gates[603] = CompletableDeferred()
        e.repo.fixTitle(TitleType.MOVIE, wrong.key, 603)
        e.repo.fixTitle(TitleType.MOVIE, wrong.key, 222)
        advanceUntilIdle()
        assertEquals(listOf("movie:603"), e.api.calls)
        e.api.gates.getValue(603).complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(222), e.ids())
        assertEquals(listOf(222), e.fixList().map { it.tmdbId })
    }

    // ---- reset ----

    @Test
    fun `reset goes back to automatic matching, and changes nothing without TMDb`() = runTest {
        val e = ready(library(wrong))
        fix(e, wrong.key, 603)
        e.api.results["Matrice"] = 949

        e.api.error = TmdbException.Network("x")
        assertEquals(TitleResult.Unreachable, reset(e, wrong.key))
        assertEquals(listOf(603), e.ids())
        assertEquals(1, e.fixList().size)

        e.api.error = null
        assertEquals(TitleResult.Done(wrong.key), reset(e, wrong.key))
        assertEquals(listOf(949), e.ids())
        assertTrue(e.fixList().isEmpty())
        assertEquals(listOf(949), e.store.saved!!.searchCache["movie|matrice|1999"]!!.ids)
    }

    @Test
    fun `reset of a title that TMDb does not have leaves it unmatched`() = runTest {
        val e = ready(library(wrong))
        fix(e, wrong.key, 603)
        assertEquals(TitleResult.Done(wrong.key), reset(e, wrong.key))
        assertNull(e.movies.single().meta)
        assertEquals(MatchStatus.NOT_FOUND, e.movies.single().match.status)
        assertNull(e.store.saved!!.movies.single().meta)
    }

    @Test
    fun `reset during a scan does not leave a merged title with the fixed id`() = runTest {
        val e = scanning(library(matrix, wrong))
        e.api.results["Matrice"] = 949
        e.api.results["Matrix"] = 603
        // Fixed while the scan holds it apart, then reset from the page that now holds both.
        fix(e, wrong.key, 603)
        assertEquals(1, e.movies.count { it.meta?.tmdbId == 603 })
        reset(e, matrix.key)
        finishScan(e)

        assertEquals(603, e.movies.single { it.key == matrix.key }.meta!!.tmdbId)
        assertEquals(949, e.movies.single { it.key == wrong.key }.meta!!.tmdbId)
        assertTrue(e.fixList().isEmpty())
    }

    @Test
    fun `a reset that cannot be written changes nothing`() = runTest {
        val e = ready(library(wrong))
        fix(e, wrong.key, 603)
        val before = e.repo.library.value
        e.fixes.failSave = true
        assertEquals(TitleResult.NotSaved, reset(e, wrong.key))
        assertEquals(before, e.repo.library.value)
        assertEquals(1, e.fixList().size)
    }

    @Test
    fun `the removed id is recorded for history, carried by scans, and forgotten by a new fix`() = runTest {
        val e = ready(library(wrong))
        fix(e, wrong.key, 603)
        reset(e, wrong.key)
        rescan(e)
        assertEquals(mapOf(wrong.key to setOf(603)), e.store.saved!!.droppedIds)
        fix(e, wrong.key, 603)
        assertTrue(e.store.saved!!.droppedIds.isEmpty())
    }

    @Test
    fun `a reset whose library was not saved is done at the next start`() = runTest {
        val e = ready(library(wrong))
        fix(e, wrong.key, 603)
        e.store.failSave = true
        assertEquals(TitleResult.Done(wrong.key), reset(e, wrong.key))
        assertEquals(603, e.store.saved!!.movies.single().meta!!.tmdbId)
        assertEquals(1, e.fixes.load().resets.size)

        e.store.failSave = false
        val restarted = env(e.store, e.fixes)
        restarted.api.results["Matrice"] = 949
        restarted.repo.activate(source)
        advanceUntilIdle()

        assertEquals(listOf(949), restarted.ids())
        assertEquals(949, e.store.saved!!.movies.single().meta!!.tmdbId)
        assertEquals(setOf(603), e.store.saved!!.droppedIds[wrong.key])
        assertTrue(e.fixes.load().resets.isEmpty())
    }

    @Test
    fun `reset searches with the title's own names only`() = runTest {
        val merged = matrix.copy(
            altTitles = listOf("Own", "Matrice"),
            absorbed = listOf(AbsorbedTitle(wrong.key, "Matrice", 1999, listOf(path("Matrice")))),
        )
        val api = FakeApi()
        api.results["Matrice"] = 111
        val fetched = MetadataEnricher(api, { 1L }).fetchAutomatic(library(merged), TitleType.MOVIE, merged.key)
        assertTrue(fetched is MetadataEnricher.Fetched.Failed)
        assertTrue("search:Own" in api.calls)
        assertTrue("search:Matrice" !in api.calls)
    }

    /**
     * [wrong] is fixed to the id of [matrix] and the page that holds both is reset; then the folder is read
     * again, and later [matrix]'s file is renamed. The history is aligned at every step, as the app does.
     */
    private fun TestScope.resetMergedPage(e: Env, pageKey: String) {
        var user = UserState(
            watched = listOf(matrix, wrong).associate { it.key to Watched(UserMediaType.MOVIE, it.meta!!.tmdbId, atMs = 1) },
        )
        fun align() {
            user = user.alignedWith(e.repo.library.value!!)
        }
        fix(e, wrong.key, 603)
        assertEquals(pageKey, e.movies.single().key)
        align()
        e.api.results["Matrix"] = 603
        e.api.results["Matrice"] = 949
        assertEquals(TitleResult.Done(pageKey), reset(e, pageKey))
        align()
        rescan(e)
        align()
        assertEquals(603, user.watched.getValue(matrix.key).tmdbId)
        assertEquals(949, user.watched.getValue(wrong.key).tmdbId)
        assertEquals(setOf(wrong.key), e.repo.library.value!!.droppedIds.keys)

        files = listOf("Renamed", "Matrice")
        e.api.results["Renamed"] = 603
        rescan(e)
        align()
        val renamed = e.movies.single { it.meta?.tmdbId == 603 }
        assertTrue(renamed.key != matrix.key)
        val ref = MediaRef(renamed.key, renamed.key, UserMediaType.MOVIE, 603)
        assertTrue(UserStateIndex(user).isWatched(ref))
    }

    @Test
    fun `reset of a merged page held by the right title keeps its history`() = runTest {
        resetMergedPage(ready(library(matrix, wrong)), matrix.key)
    }

    @Test
    fun `reset of a merged page held by the fixed title keeps the other history`() = runTest {
        resetMergedPage(ready(library(wrong, matrix)), wrong.key)
    }

    @Test
    fun `after a reset, what is done with the page leaves the history of the merged title alone`() = runTest {
        // The fixed title holds the page; the right one has been watched and has a resume point.
        val e = ready(library(wrong, matrix))
        fix(e, wrong.key, 603)
        val right = Watched(UserMediaType.MOVIE, 603, atMs = 1)
        val resume = Progress(UserMediaType.MOVIE, matrix.key, 603, null, null, 600_000, 6_000_000, 1)
        val history = UserStateRepository(
            object : UserStateStore {
                override suspend fun load() =
                    UserState(watched = mapOf(matrix.key to right), progress = mapOf(matrix.key to resume))
                override suspend fun save(state: UserState) = Unit
            },
            CoroutineScope(StandardTestDispatcher(testScheduler)),
        )
        history.start()
        advanceUntilIdle()
        fun align() {
            history.align(e.repo.library.value!!)
            advanceUntilIdle()
        }
        fun assertKept() {
            assertEquals(603, history.state.value.watched.getValue(matrix.key).tmdbId)
            assertEquals(603, history.state.value.progress.getValue(matrix.key).tmdbId)
        }

        e.api.results["Matrice"] = 949
        reset(e, wrong.key)
        align()
        assertEquals(setOf(wrong.key, matrix.key), e.movies.map { it.key }.toSet())
        assertTrue(e.movies.all { it.absorbed.isEmpty() })
        assertKept()

        val page = MediaRef(wrong.key, wrong.key, UserMediaType.MOVIE, 949)
        history.reportPosition(page, 600_000, 6_000_000)
        history.setWatched(listOf(page), true)
        history.setWatched(listOf(page), false)
        assertKept()

        rescan(e)
        align()
        assertKept()
        val ref = MediaRef(matrix.key, matrix.key, UserMediaType.MOVIE, 603)
        assertTrue(UserStateIndex(history.state.value).isWatched(ref))
    }

    @Test
    fun `a reset lists the merged titles apart at once, with their files and history`() = runTest {
        for (order in listOf(listOf(matrix, wrong), listOf(wrong, matrix))) {
            val e = ready(library(*order.toTypedArray()))
            fix(e, wrong.key, 603)
            var user = UserState(
                watched = listOf(matrix, wrong).associate { it.key to Watched(UserMediaType.MOVIE, 603, atMs = 1) },
            )
            e.api.results["Matrix"] = 603
            e.api.results["Matrice"] = 949

            reset(e, e.movies.single().key)

            assertEquals(
                mapOf(matrix.key to listOf(path("Matrix")), wrong.key to listOf(path("Matrice"))),
                e.movies.associate { m -> m.key to m.files.map { it.path } },
            )
            assertEquals(mapOf(matrix.key to 603, wrong.key to 949), e.movies.associate { it.key to it.meta!!.tmdbId })
            assertEquals(e.repo.library.value!!.movies, e.store.saved!!.movies)
            user = user.alignedWith(e.repo.library.value!!)
            assertEquals(603, user.watched.getValue(matrix.key).tmdbId)
            assertEquals(949, user.watched.getValue(wrong.key).tmdbId)
        }
    }

    @Test
    fun `a second fix on a merged page moves only the title fixed by hand`() = runTest {
        for (order in listOf(listOf(matrix, wrong), listOf(wrong, matrix))) {
            val e = ready(library(*order.toTypedArray()))
            fix(e, wrong.key, 603)
            val page = e.movies.single().key

            assertEquals(TitleResult.Done(wrong.key), fix(e, page, 222))

            assertEquals(mapOf(matrix.key to 603, wrong.key to 222), e.movies.associate { it.key to it.meta!!.tmdbId })
            assertTrue(e.movies.all { it.absorbed.isEmpty() && it.files.size == 1 })
            val saved = e.fixList().single()
            assertEquals(listOf(wrong.key), saved.keys)
            assertEquals(listOf(path("Matrice")), saved.paths)
            assertEquals(222, saved.tmdbId)
            rescan(e)
            assertEquals(mapOf(matrix.key to 603, wrong.key to 222), e.movies.associate { it.key to it.meta!!.tmdbId })
        }
    }

    private fun show(title: String, id: Int, episodes: Int) = ShowItem(
        "s:${title.lowercase()}", title, null, addedMs = 1,
        episodes = (1..episodes).map {
            EpisodeItem(FileRef("Movies\\$title S01E${"%02d".format(it)}.mkv", 3L shl 30, 5), 1, it, null)
        },
        meta = showMeta(id), match = MATCHED,
    )

    /** A small show fixed, by mistake, to the id of one with more episodes than a merge keeps paths of. */
    private fun TestScope.mergedShows(small: ShowItem, long: ShowItem): Env {
        val saved = library(shows = listOf(small, long))
        showFiles = saved.shows.flatMap { s -> s.episodes.map { it.file.path.substringAfter('\\') } }
        val e = env(FakeStore(saved))
        e.repo.activate(source)
        advanceUntilIdle()
        e.repo.fixTitle(TitleType.SHOW, small.key, 111)
        advanceUntilIdle()
        assertEquals(listOf(small.key), e.repo.library.value!!.shows.map { it.key })
        return e
    }

    private fun Env.shows() = repo.library.value!!.shows.associate { it.key to (it.meta?.tmdbId to it.episodes.size) }

    @Test
    fun `a second fix on a merged page leaves a long show alone`() = runTest {
        val small = show("Small", 500, 2)
        val long = show("Long", 111, 60)
        val e = mergedShows(small, long)

        val second = e.repo.fixTitle(TitleType.SHOW, small.key, 222)
        advanceUntilIdle()

        assertEquals(TitleResult.Done(small.key), second.getCompleted())
        assertEquals(mapOf(small.key to (222 to 2), long.key to (111 to 60)), e.shows())
        val saved = e.fixList().single()
        assertEquals(listOf(small.key), saved.keys)
        assertEquals(small.episodes.map { it.file.path }, saved.paths)
        rescan(e)
        assertEquals(mapOf(small.key to (222 to 2), long.key to (111 to 60)), e.shows())
    }

    @Test
    fun `a reset of a merged show page lists both shows again`() = runTest {
        val small = show("Small", 500, 2)
        val long = show("Long", 111, 60)
        val e = mergedShows(small, long)
        e.api.results["Small"] = 500
        e.api.results["Long"] = 111

        e.repo.resetTitle(TitleType.SHOW, small.key)
        advanceUntilIdle()

        assertEquals(mapOf(small.key to (500 to 2), long.key to (111 to 60)), e.shows())
        assertTrue(e.fixList().isEmpty())
    }

    @Test
    fun `a chain of merges does not make an automatic title count as fixed by hand`() = runTest {
        val jay = movie("Jay", 500)
        val kay = movie("Kay", 603)
        val foo = movie("Foo", 111)
        val e = ready(library(jay, kay, foo))
        // Foo joins Kay, then Jay takes both: Kay's list of files now holds Foo's too.
        fix(e, foo.key, 603)
        fix(e, jay.key, 603)
        assertEquals(listOf(jay.key), e.movies.map { it.key })

        fix(e, jay.key, 222)

        fun ids() = e.movies.associate { it.key to (it.meta!!.tmdbId to it.files.size) }
        assertEquals(603 to 1, ids().getValue(kay.key))
        assertEquals(setOf(222), ids().filterKeys { it != kay.key }.values.map { it.first }.toSet())
        assertEquals(2, ids().filterKeys { it != kay.key }.values.sumOf { it.second })
        assertTrue(e.fixList().none { kay.key in it.keys || path("Kay") in it.paths })
        rescan(e)
        assertEquals(603 to 1, ids().getValue(kay.key))
    }

    @Test
    fun `two versions merged automatically both move when fixed while the folder is read`() = runTest {
        val merged = DuplicateMerger.movies(listOf(matrix, movie("Matrix2", 603))).items.single()
        files = listOf("Matrix", "Matrix2")
        val e = env(FakeStore(library(merged)))
        e.api.results["Matrix2"] = 603
        e.repo.activate(source)
        advanceUntilIdle()

        // The folder is being read: the fix is made before the scan publishes what it found.
        holdWalk = true
        e.repo.refresh(source, restart = true)
        advanceUntilIdle()
        assertTrue(heldWalk.isNotEmpty())
        fix(e, matrix.key, 222)
        releaseWalk()
        advanceUntilIdle()

        assertEquals(222 to 2, e.movies.single().meta!!.tmdbId to e.movies.single().files.size)
        rescan(e)
        assertEquals(222 to 2, e.movies.single().meta!!.tmdbId to e.movies.single().files.size)
    }

    @Test
    fun `a split cut at the cap is left to be read again when the source cannot be now`() = runTest {
        val small = show("Small", 500, 2)
        val long = show("Long", 111, 60)
        val e = mergedShows(small, long)
        e.api.results["Small"] = 500
        offline = true

        e.repo.resetTitle(TitleType.SHOW, small.key)
        advanceUntilIdle()

        assertTrue(e.store.saved!!.partialScan)
        offline = false
        e.api.results["Long"] = 111
        val restarted = env(e.store, e.fixes)
        restarted.api.results.putAll(e.api.results)
        restarted.repo.activate(source)
        advanceUntilIdle()
        assertEquals(mapOf(small.key to (500 to 2), long.key to (111 to 60)), restarted.shows())
        assertTrue(!e.store.saved!!.partialScan)
    }

    @Test
    fun `an id is taken back only by a sure match under its own key`() {
        val dropped = library(wrong).copy(droppedIds = mapOf(wrong.key to setOf(603)))
        val doubtful = TitlePatch.Movie(wrong.key, movieMeta(603), MatchState(MatchStatus.LOW_CONFIDENCE))
        assertEquals(dropped.droppedIds, doubtful.applyTo(dropped)!!.droppedIds)
        val sure = TitlePatch.Movie(wrong.key, movieMeta(603), MATCHED)
        assertTrue(sure.applyTo(dropped)!!.droppedIds.isEmpty())

        // A key merged into a title of that id does not count; the title itself does.
        val absorbing = matrix.copy(absorbed = listOf(AbsorbedTitle(wrong.key, "Matrice", 1999)))
        val merged = library(absorbing).copy(droppedIds = mapOf(wrong.key to setOf(603), matrix.key to setOf(603)))
        assertEquals(setOf(wrong.key), merged.withoutRegainedIds().droppedIds.keys)
    }

    @Test
    fun `reset does not search with the year of a merged title`() = runTest {
        val noYear = matrix.copy(key = "m:matrix:", year = null)
        val merged = DuplicateMerger.movies(listOf(noYear, matrix.copy(key = "m:other:1999", localTitle = "Other")))
            .items.single()
        assertEquals(1999, merged.year)
        assertNull(merged.ownYear)
        val enricher = MetadataEnricher(FakeApi(), { 1L })
        assertEquals("movie|matrix|", enricher.searchKeyFor(library(merged), TitleType.MOVIE, merged.key))
        val reset = TitlePatch.Reset(TitleType.MOVIE, merged.key, emptySet(), emptySet(), "movie|matrix|", MatchState(), null)
        assertNull(reset.applyTo(library(merged))!!.movies.single().year)
    }

    @Test
    fun `a season not asked for is downloaded at the next run`() = runTest {
        fun episode(season: Int) = EpisodeItem(file("Dark$season"), season, 1, null)
        val show = ShowItem(
            "s:dark", "Dark", null, addedMs = 1,
            episodes = listOf(episode(1), episode(2)), meta = showMeta(111), match = MATCHED,
        )
        val patched = TitlePatch.Show(
            show.key, showMeta(70523), setOf(1), mapOf((1 to 1) to EpisodeMeta(1, 1, "New", null, null, null)), MATCHED,
        ).applyTo(library(shows = listOf(show)))!!
        assertEquals(0L, patched.shows.single().meta!!.fetchedMs)

        // Kept also when the flagged item is merged into one that is not.
        val other = show.copy(key = "s:other", meta = showMeta(70523))
        assertEquals(0L, DuplicateMerger.shows(listOf(other) + patched.shows).items.single().meta!!.fetchedMs)

        val after = MetadataEnricher(FakeApi(), { 10L }).enrich(patched).library.shows.single()
        assertEquals("New 70523", after.episodes.single { it.season == 2 }.meta!!.title)
    }

    @Test
    fun `segments are asked with the new id`() = runTest {
        val show = ShowItem(
            "s:dark", "Dark", null, addedMs = 1,
            episodes = listOf(EpisodeItem(file("Dark"), 1, 1, null)), meta = showMeta(111), match = MATCHED,
        )
        val fixes = TitleFixes().with(TitleFix(FixType.SHOW, listOf(show.key), emptyList(), 70523, 1))
        val fixed = MetadataEnricher(FakeApi(), { 1L }).enrich(library(shows = listOf(show)), fixes = fixes)
            .library.shows.single()
        val ref = MediaRef("e:s:dark#1:1", fixed.key, UserMediaType.EPISODE, fixed.meta!!.tmdbId, 1, 1)
        assertEquals(70523, SegmentQuery.of(ref)!!.tmdbId)
    }
}
