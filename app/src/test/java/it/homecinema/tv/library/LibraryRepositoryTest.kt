package it.homecinema.tv.library

import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MetaCacheFile
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.store.MetaCacheStorage
import it.homecinema.tv.library.tmdb.MetaLanguageCache
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.library.tmdb.ShowDetails
import it.homecinema.tv.library.tmdb.TmdbApi
import it.homecinema.tv.library.tmdb.TmdbCandidate
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.ScanAccess
import it.homecinema.tv.source.SmbScanAccess
import it.homecinema.tv.source.SmbSource
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SourceUnavailable
import it.homecinema.tv.source.sourceIdOf
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryRepositoryTest {
    private val gb = 1024L * 1024 * 1024
    private val server = SmbServer("TEST-PC", "Video", "Movies", "testuser", "", "testpass")

    private val source = SmbSource(server)

    /** The real SMB backend over a fake lister. */
    private fun access(lister: RemoteLister): ScanAccess = SmbScanAccess { lister }

    private class FakeStore(var saved: Library? = null) : LibraryStore {
        var saveCount = 0
        var clearCount = 0
        override suspend fun load(): Library? = saved
        override suspend fun save(library: Library) {
            saveCount++
            saved = library
        }
        override suspend fun clear() {
            clearCount++
            saved = null
        }
    }

    /** Fake tree: the root contains the given files; [onList] is called on every listing. */
    private class FakeLister(
        private val rootFiles: List<String>,
        private val failRoot: Boolean = false,
        private val onList: () -> Unit = {},
    ) : RemoteLister {
        var calls = 0
        override fun list(path: String): List<RemoteEntry> {
            calls++
            onList()
            if (failRoot) throw IOException("unreachable")
            return rootFiles.map { RemoteEntry(it, "$path\\$it", false, 3L * 1024 * 1024 * 1024, 5) }
        }
    }

    private fun oldMovie() = MovieItem(
        key = "m:oldmovie:1990", localTitle = "OldMovie", year = 1990,
        files = listOf(FileRef("Movies\\OldMovie (1990).mkv", 100, 1)), addedMs = 1,
    )

    private class Env(
        val repo: LibraryRepository,
        val store: FakeStore,
        val lister: FakeLister,
        val clock: LongArray,
        val hookCalls: IntArray,
    )

    private fun TestScope.env(
        saved: Library? = null,
        lister: FakeLister = FakeLister(listOf("Matrix (1999).mkv")),
        scanAccess: ScanAccess = access(lister),
        initialTmdb: TmdbAvailability = TmdbAvailability.NO_KEY,
        apiProvider: suspend () -> TmdbApi? = { null },
    ): Env {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeStore(saved)
        val clock = longArrayOf(1_000_000L)
        val hook = intArrayOf(0)
        val enricher = MetadataEnricher(apiProvider, { clock[0] })
        val repo = LibraryRepository(
            storeFor = { store },
            accessFor = { scanAccess },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            clock = { clock[0] },
            currentYear = { 2026 },
            initialTmdb = initialTmdb,
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
            afterFirstSuccess = { hook[0]++ },
        )
        return Env(repo, store, lister, clock, hook)
    }

    @Test
    fun `saved library first then the refreshed one`() = runTest {
        val saved = Library(sourceId = sourceIdOf(server), lastScanMs = 1, movies = listOf(oldMovie()))
        val e = env(saved)
        val seen = ArrayList<Library?>()
        val statuses = ArrayList<ScanStatus>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { e.repo.library.collect { seen += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { e.repo.status.collect { statuses += it } }

        e.repo.activate(source)
        // Scanning before reading from disk: no flash of "no movies".
        assertTrue(e.repo.status.value is ScanStatus.Scanning)
        assertNull(e.repo.library.value)
        advanceUntilIdle()

        val firstWithData = seen.filterNotNull().first()
        assertEquals(listOf("m:oldmovie:1990"), firstWithData.movies.map { it.key })
        val last = e.repo.library.value!!
        assertEquals(listOf("m:matrix:1999"), last.movies.map { it.key })
        assertEquals(last, e.store.saved)
        assertTrue(statuses.first() is ScanStatus.Idle)
        assertTrue(statuses[1] is ScanStatus.Scanning)
        val done = e.repo.status.value as ScanStatus.Done
        assertEquals(1, done.added)
        assertEquals(1, done.removed)
    }

    @Test
    fun `unreachable root leads to Offline and leaves the library intact`() = runTest {
        val saved = Library(sourceId = sourceIdOf(server), lastScanMs = 1, movies = listOf(oldMovie()))
        val e = env(saved, FakeLister(emptyList(), failRoot = true))

        e.repo.activate(source)
        advanceUntilIdle()

        val status = e.repo.status.value as ScanStatus.Offline
        assertEquals(R.string.error_generic, status.message)
        assertEquals(SourceProblem.Kind.SERVER, status.kind)
        assertEquals(saved, e.repo.library.value)
        assertEquals(saved, e.store.saved)
        assertEquals(0, e.store.saveCount)
        assertEquals(0, e.hookCalls[0])
    }

    @Test
    fun `unavailable source leads to Offline without listing and leaves the library intact`() = runTest {
        val saved = Library(sourceId = sourceIdOf(server), lastScanMs = 1, movies = listOf(oldMovie()))
        val lister = FakeLister(listOf("Matrix (1999).mkv"))
        val reason = SourceProblem(SourceProblem.Kind.DRIVE_MISSING, R.string.error_folder)
        val unavailable = object : ScanAccess by access(lister) {
            override fun ensureAvailable(source: LibrarySource) = throw SourceUnavailable(reason)
        }
        val e = env(saved, lister, scanAccess = unavailable)

        e.repo.activate(source)
        advanceUntilIdle()

        val status = e.repo.status.value as ScanStatus.Offline
        assertEquals(reason, SourceProblem(status.kind, status.message))
        assertEquals(0, lister.calls)
        assertEquals(saved, e.repo.library.value)
        assertEquals(saved, e.store.saved)
        assertEquals(0, e.store.saveCount)
    }

    @Test
    fun `two refreshes at once only start one`() = runTest {
        val e = env()
        val first = e.repo.refresh(source)
        val second = e.repo.refresh(source, force = true)
        assertTrue(second.isCompleted)
        assertFalse(first.isCompleted)
        advanceUntilIdle()
        assertEquals(1, e.lister.calls)
        assertTrue(e.repo.status.value is ScanStatus.Done)

        // Once the first has finished another one can be started.
        e.repo.refresh(source)
        advanceUntilIdle()
        assertEquals(2, e.lister.calls)
    }

    @Test
    fun `changed sourceId resets the library`() = runTest {
        val other = Library(sourceId = "otherfolder00000", lastScanMs = 1, movies = listOf(oldMovie()))
        val e = env(other)

        e.repo.activate(source)
        advanceUntilIdle()

        val lib = e.repo.library.value!!
        assertEquals(sourceIdOf(server), lib.sourceId)
        assertEquals(listOf("m:matrix:1999"), lib.movies.map { it.key })
        assertEquals(1, (e.repo.status.value as ScanStatus.Done).added)
        assertEquals(0, (e.repo.status.value as ScanStatus.Done).removed)
        assertEquals(lib, e.store.saved)
    }

    @Test
    fun `clear empties the store and the status`() = runTest {
        val e = env()
        e.repo.refresh(source)
        advanceUntilIdle()
        assertNotNull(e.store.saved)
        assertNotNull(e.repo.library.value)

        e.repo.clear()
        advanceUntilIdle()

        assertNull(e.store.saved)
        assertEquals(1, e.store.clearCount)
        assertNull(e.repo.library.value)
        assertEquals(ScanStatus.Idle, e.repo.status.value)
    }

    @Test
    fun `clear during a refresh leaves nothing on disk`() = runTest {
        lateinit var repoRef: LibraryRepository
        val lister = FakeLister(listOf("Matrix (1999).mkv"), onList = { repoRef.clear() })
        val e = env(lister = lister)
        repoRef = e.repo

        e.repo.refresh(source)
        advanceUntilIdle()

        assertNull(e.store.saved)
        assertNull(e.repo.library.value)
        assertEquals(ScanStatus.Idle, e.repo.status.value)
        assertEquals(0, e.store.saveCount)

        // After the clear it is possible to start again with a new folder.
        val again = e.repo.refresh(source)
        assertFalse(again.isCompleted)
    }

    @Test
    fun `cached text of the profile's language shows even when the folder is unreachable, and clear drops it`() = runTest {
        fun matrix(language: String) = MovieItem(
            key = "m:matrix:1999", localTitle = "Matrix", year = 1999,
            files = listOf(FileRef("Movies\\Matrix (1999).mkv", 1, 1)), addedMs = 1,
            meta = MovieMeta(603, "Title $language", null, null, null, null, emptyList(), null, null, emptyList(),
                null, 1, metaSchema = MetaSchema.CURRENT, metaLanguage = language),
            match = MatchState(MatchStatus.MATCHED, 1, 1),
        )
        val italian = Library(sourceId = sourceIdOf(server), movies = listOf(matrix("it-IT")))
        val english = Library(sourceId = sourceIdOf(server), movies = listOf(matrix("en-US")))
        var cleared = false
        val cache = object : MetaCacheStorage {
            override suspend fun load(language: String) =
                if (language == "it-IT") MetaLanguageCache.snapshot(italian, "it-IT") else null
            override suspend fun update(language: String, transform: (MetaCacheFile?) -> MetaCacheFile) = Unit
            override suspend fun clear() {
                cleared = true
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeStore(english)
        val enricher = MetadataEnricher({ null }, { 1L }, languageProvider = { "it-IT" }, metaCache = cache)
        val repo = LibraryRepository(
            storeFor = { store },
            accessFor = { access(FakeLister(emptyList(), failRoot = true)) },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )
        repo.activate(source)
        advanceUntilIdle()
        assertTrue(repo.status.value is ScanStatus.Offline)
        assertEquals("Title it-IT", repo.library.value!!.movies.single().meta!!.title)

        repo.clear()
        advanceUntilIdle()
        assertTrue(cleared)
    }

    @Test
    fun `without a key the library is published with the names and tmdb is NO_KEY`() = runTest {
        val e = env(lister = FakeLister(listOf("Matrix (1999).mkv", "Contact.1997.1080p.mkv")))

        e.repo.activate(source)
        advanceUntilIdle()

        val lib = e.repo.library.value!!
        assertEquals(setOf("Matrix", "Contact"), lib.movies.map { it.localTitle }.toSet())
        assertTrue(lib.movies.all { it.match.status == MatchStatus.NO_KEY && it.meta == null })
        assertEquals(TmdbAvailability.NO_KEY, e.repo.tmdb.value)
        assertTrue(e.repo.status.value is ScanStatus.Done)
        assertEquals(lib, e.store.saved)
    }

    @Test
    fun `activating no folder shows no library and stays Idle`() = runTest {
        val saved = Library(sourceId = "x", movies = listOf(oldMovie()))
        val e = env(saved)

        e.repo.activate(null)
        advanceUntilIdle()

        assertNull(e.repo.library.value)
        assertEquals(saved, e.store.saved)
        assertEquals(ScanStatus.Idle, e.repo.status.value)
        assertEquals(0, e.lister.calls)
    }

    @Test
    fun `activating the active folder again does nothing`() = runTest {
        val e = env()
        e.repo.activate(source)
        advanceUntilIdle()
        e.repo.activate(source)
        advanceUntilIdle()
        assertEquals(1, e.lister.calls)
    }

    @Test
    fun `the debug diagnostics run only once after the first successful refresh`() = runTest {
        val e = env()
        e.repo.refresh(source)
        advanceUntilIdle()
        e.repo.refresh(source)
        advanceUntilIdle()
        assertEquals(1, e.hookCalls[0])
    }

    @Test
    fun `refreshIfStale does not run at first launch nor before 15 minutes`() = runTest {
        val e = env()
        assertNull(e.repo.refreshIfStale()) // no folder started yet

        e.repo.activate(source)
        advanceUntilIdle()
        assertEquals(1, e.lister.calls)

        e.clock[0] += 14 * 60_000L
        assertNull(e.repo.refreshIfStale())

        e.clock[0] += 2 * 60_000L
        val job = e.repo.refreshIfStale()
        assertNotNull(job)
        advanceUntilIdle()
        assertEquals(2, e.lister.calls)
        // Just finished: not chained.
        assertNull(e.repo.refreshIfStale())
    }

    @Test
    fun `sourceId is stable and does not depend on the user`() {
        val a = SmbServer("TEST-PC", "Video", "Movies", "testuser", "", "one")
        val b = SmbServer("test-pc", "VIDEO", "movies", "otheruser", "DOMAIN", "two")
        val c = SmbServer("TEST-PC", "Video", "Shows", "testuser", "", "one")
        assertEquals(16, sourceIdOf(a).length)
        assertTrue(sourceIdOf(a).all { it in "0123456789abcdef" })
        assertEquals(sourceIdOf(a), sourceIdOf(b))
        assertNotEquals(sourceIdOf(a), sourceIdOf(c))
    }

    /** Finds "Matrix" for any movie search. */
    private class MatrixApi : TmdbApi {
        override suspend fun searchMovies(query: String, year: Int?) =
            listOf(TmdbCandidate(603, query, query, year, 50.0))

        override suspend fun searchShows(query: String, year: Int?) = emptyList<TmdbCandidate>()

        override suspend fun movie(id: Int, nowMs: Long) =
            MovieMeta(id, "Matrix", null, null, null, null, emptyList(), null, null, emptyList(), null, nowMs)

        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails = error("no shows")
    }

    @Test
    fun rematchMatchesNoKeyItemsWithoutRescan() = runTest {
        var api: TmdbApi? = null
        val e = env(apiProvider = { api })
        e.repo.activate(source)
        advanceUntilIdle()
        assertEquals(MatchStatus.NO_KEY, e.repo.library.value!!.movies.single().match.status)
        assertEquals(TmdbAvailability.NO_KEY, e.repo.tmdb.value)
        val scanCalls = e.lister.calls

        api = MatrixApi()
        e.repo.setTmdbAvailability(TmdbAvailability.AVAILABLE)
        e.repo.rematch()
        advanceUntilIdle()

        assertEquals(MatchStatus.MATCHED, e.repo.library.value!!.movies.single().match.status)
        assertEquals(e.repo.library.value, e.store.saved)
        assertEquals(TmdbAvailability.AVAILABLE, e.repo.tmdb.value)
        assertTrue(e.repo.status.value is ScanStatus.Done)
        assertEquals("the SMB share must not be visited again", scanCalls, e.lister.calls)
    }

    @Test
    fun rematchQueuedDuringRefreshIsNotLost() = runTest {
        var reads = 0
        val api = MatrixApi()
        // Reads: 1 = first refresh, 2 = second refresh (both without a key), 3 = the queued rematch (key arrived).
        val e = env(apiProvider = { if (++reads <= 2) null else api })
        e.repo.activate(source)
        advanceUntilIdle()
        val callsPerScan = e.lister.calls

        val refresh = e.repo.refresh(source)
        val queued = e.repo.rematch()
        assertTrue("a running job is returned, not dropped", queued === refresh)
        advanceUntilIdle()

        assertEquals(3, reads)
        assertEquals(MatchStatus.MATCHED, e.repo.library.value!!.movies.single().match.status)
        assertEquals("only the refresh scans SMB", callsPerScan * 2, e.lister.calls)
    }

    @Test
    fun rematchRequestedTwiceWhileBusyRunsOnce() = runTest {
        var reads = 0
        val e = env(apiProvider = { reads++; MatrixApi() })
        e.repo.activate(source)
        advanceUntilIdle()
        assertEquals(1, reads)

        e.repo.refresh(source)
        e.repo.rematch()
        e.repo.rematch()
        advanceUntilIdle()
        assertEquals("refresh + one queued rematch", 3, reads)
    }

    @Test
    fun rematchAfterClearIsDiscarded() = runTest {
        var reads = 0
        val e = env(apiProvider = { reads++; MatrixApi() })
        e.repo.activate(source)
        advanceUntilIdle()
        val readsAfterStart = reads

        // Queued behind a refresh, then the folder is removed.
        e.repo.refresh(source)
        e.repo.rematch()
        e.repo.clear()
        advanceUntilIdle()
        assertNull(e.repo.library.value)
        assertNull(e.store.saved)
        assertTrue(e.repo.status.value is ScanStatus.Idle)
        assertEquals(readsAfterStart, reads)

    }

    @Test
    fun rematchRunningWhenClearIsCalledIsDiscarded() = runTest {
        var reads = 0
        val gate = CompletableDeferred<Unit>()
        // Reads: 1 = first refresh, 2 = the rematch, which waits here for its api (as if TMDb were slow).
        val e = env(apiProvider = { if (++reads == 2) gate.await(); MatrixApi() })
        e.repo.activate(source)
        advanceUntilIdle()

        e.repo.rematch()
        runCurrent()
        e.repo.clear()
        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(e.repo.library.value)
        assertNull(e.store.saved)
        assertTrue(e.repo.status.value is ScanStatus.Idle)
    }

    @Test
    fun refreshDuringRematchIsNotDropped() = runTest {
        var reads = 0
        val gate = CompletableDeferred<Unit>()
        // Reads: 1 = first refresh, 2 = a rematch stuck waiting for its api, 3 = the refresh that replaces it.
        val e = env(apiProvider = { if (++reads == 2) gate.await(); if (reads == 1) null else MatrixApi() })
        e.repo.activate(source)
        advanceUntilIdle()
        val callsPerScan = e.lister.calls

        e.repo.rematch()
        runCurrent()
        val refresh = e.repo.refresh(source)
        advanceUntilIdle()

        assertTrue("the refresh really ran", refresh.isCompleted && !refresh.isCancelled)
        assertEquals("the share was scanned again", callsPerScan * 2, e.lister.calls)
        assertEquals(3, reads)
        assertEquals(MatchStatus.MATCHED, e.repo.library.value!!.movies.single().match.status)
        assertTrue(e.repo.status.value is ScanStatus.Done)
    }

    @Test
    fun rematchWithCancelRunningReplacesTheRunningRematch() = runTest {
        var reads = 0
        val gate = CompletableDeferred<Unit>() // never completed: the first rematch can only end by cancellation
        // Reads: 1 = first refresh, 2 = a rematch stuck waiting for its api, 3 = the rematch that replaces it.
        val e = env(apiProvider = { if (++reads == 2) gate.await(); MatrixApi() })
        e.repo.activate(source)
        advanceUntilIdle()

        val first = e.repo.rematch()
        runCurrent()
        val second = e.repo.rematch(cancelRunning = true)
        advanceUntilIdle()

        assertTrue("the old rematch was cancelled", first.isCancelled)
        assertTrue("the new one really ran", second !== first && second.isCompleted && !second.isCancelled)
        assertEquals(3, reads)
        assertTrue(e.repo.status.value is ScanStatus.Done)
    }

    @Test
    fun rematchWithCancelRunningStillWaitsForARunningRefresh() = runTest {
        var reads = 0
        val e = env(apiProvider = { reads++; MatrixApi() })
        e.repo.activate(source)
        advanceUntilIdle()

        val refresh = e.repo.refresh(source)
        val queued = e.repo.rematch(cancelRunning = true)
        assertTrue("the refresh is not cancelled", queued === refresh)
        advanceUntilIdle()
        assertFalse(refresh.isCancelled)
        assertEquals("refresh + one queued rematch", 3, reads)
    }

    @Test
    fun rematchWithoutLibraryDoesNothing() = runTest {
        val e = env(apiProvider = { MatrixApi() })
        e.repo.rematch()
        advanceUntilIdle()
        assertNull(e.repo.library.value)
        assertTrue(e.repo.status.value is ScanStatus.Idle)
        assertEquals(0, e.store.saveCount)
    }

    @Test
    fun setTmdbAvailabilityIsPublished() = runTest {
        val e = env()
        e.repo.setTmdbAvailability(TmdbAvailability.INVALID_KEY)
        assertEquals(TmdbAvailability.INVALID_KEY, e.repo.tmdb.value)
    }
}
