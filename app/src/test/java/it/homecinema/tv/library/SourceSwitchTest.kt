package it.homecinema.tv.library

import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.library.tmdb.ShowDetails
import it.homecinema.tv.library.tmdb.TmdbApi
import it.homecinema.tv.library.tmdb.TmdbCandidate
import it.homecinema.tv.source.SmbScanAccess
import it.homecinema.tv.source.SmbSource
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changing source, with one store per source. */
@OptIn(ExperimentalCoroutinesApi::class)
class SourceSwitchTest {
    private fun smb(folder: String, password: String = "testpass") =
        SmbSource(SmbServer("TEST-PC", "Video", folder, "testuser", "", password))

    private val a = smb("A")
    private val b = smb("B")

    private class FakeStore : LibraryStore {
        var saved: Library? = null
        var saveCount = 0
        /** Held inside [save] until completed. */
        var saveGate: CompletableDeferred<Unit>? = null
        override suspend fun load(): Library? = saved
        override suspend fun save(library: Library) {
            // Like a real write under way: cancelling the run does not interrupt it.
            withContext(NonCancellable) { saveGate?.await() }
            saveCount++
            saved = library
        }
        override suspend fun clear() {
            saved = null
        }
    }

    private class MatrixApi : TmdbApi {
        override suspend fun searchMovies(query: String, year: Int?) = listOf(TmdbCandidate(603, query, query, year, 50.0))
        override suspend fun searchShows(query: String, year: Int?) = emptyList<TmdbCandidate>()
        override suspend fun movie(id: Int, nowMs: Long) =
            MovieMeta(id, "Matrix", null, null, null, null, emptyList(), null, null, emptyList(), null, nowMs)
        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails = error("no shows")
    }

    private inner class Env(scope: TestScope, apiProvider: suspend () -> TmdbApi?) {
        val stores = HashMap<String, FakeStore>()
        /** Root folder listings per source folder. */
        val scans = HashMap<String, Int>()
        var onList: (String) -> Unit = {}
        var unreachable = false
        val clock = longArrayOf(1_000_000L)
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private val enricher = MetadataEnricher(apiProvider, { clock[0] })

        private val lister = object : RemoteLister {
            override fun list(path: String): List<RemoteEntry> {
                scans[path] = (scans[path] ?: 0) + 1
                onList(path)
                if (unreachable) throw IOException("unreachable")
                val file = if (path == "A") "Matrix (1999).mkv" else "Contact (1997).mkv"
                return listOf(RemoteEntry(file, "$path\\$file", false, 3L * 1024 * 1024 * 1024, 5))
            }
        }

        val repo = LibraryRepository(
            storeFor = { store(it) },
            accessFor = { SmbScanAccess { lister } },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            clock = { clock[0] },
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )

        fun store(id: String) = stores.getOrPut(id) { FakeStore() }

        fun titles() = repo.library.value?.movies?.map { it.localTitle }
        fun savedTitles(source: SmbSource) = store(source.id).saved?.movies?.map { it.localTitle }
    }

    private fun TestScope.env(apiProvider: suspend () -> TmdbApi? = { null }) = Env(this, apiProvider)

    @Test
    fun `going back to a source shows its library without a rescan`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        assertNull("the other source's library is gone at once", e.repo.library.value)
        advanceUntilIdle()
        assertEquals(listOf("Contact"), e.titles())

        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(listOf("Matrix"), e.titles())
        assertEquals(a.id, e.repo.library.value!!.sourceId)
        assertEquals(1, e.scans["A"])
        assertEquals(ScanStatus.Idle, e.repo.status.value)
        assertEquals(listOf("Contact"), e.savedTitles(b))
    }

    @Test
    fun `a source last scanned more than 15 minutes ago is rescanned when activated again`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        advanceUntilIdle()

        e.clock[0] += 16 * 60_000L
        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(2, e.scans["A"])
    }

    @Test
    fun `switching during a walk never writes the old source into the new one`() = runTest {
        val e = env()
        e.onList = { if (it == "A") e.repo.activate(b) }

        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(listOf("Contact"), e.titles())
        assertEquals(listOf("Contact"), e.savedTitles(b))
        assertNull(e.store(a.id).saved)
    }

    @Test
    fun `switching while a save is pending does not publish the old library`() = runTest {
        val e = env()
        val gate = CompletableDeferred<Unit>()
        e.store(a.id).saveGate = gate
        e.repo.activate(a)
        advanceUntilIdle()

        e.repo.activate(b)
        val seen = ArrayList<String?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { e.repo.library.collect { seen += it?.sourceId } }
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(seen.none { it == a.id })
        assertEquals(listOf("Contact"), e.titles())
        assertEquals(listOf("Contact"), e.savedTitles(b))
    }

    @Test
    fun `an interrupted matching is completed on return without a rescan`() = runTest {
        val gate = CompletableDeferred<Unit>() // never completed: the first matching ends by cancellation
        var reads = 0
        val e = env { if (++reads == 1) gate.await(); MatrixApi() }
        e.repo.activate(a)
        advanceUntilIdle()
        assertEquals(MatchStatus.PENDING, e.store(a.id).saved!!.movies.single().match.status)

        e.repo.activate(b)
        advanceUntilIdle()
        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(MatchStatus.MATCHED, e.repo.library.value!!.movies.single().match.status)
        assertEquals(MatchStatus.MATCHED, e.store(a.id).saved!!.movies.single().match.status)
        assertEquals(1, e.scans["A"])
        assertTrue(e.repo.status.value is ScanStatus.Done)
    }

    @Test
    fun `a folder chosen while another is being scanned is scanned`() = runTest {
        val e = env()
        e.onList = { if (it == "A") e.repo.refresh(b) }

        e.repo.refresh(a)
        advanceUntilIdle()

        assertEquals(1, e.scans["B"])
        assertEquals(listOf("Contact"), e.titles())
        assertNull(e.store(a.id).saved)
    }

    @Test
    fun `new credentials during a scan start it again`() = runTest {
        val e = env()
        var changed = false
        e.onList = {
            if (!changed) {
                changed = true
                e.repo.activate(smb("A", password = "new"))
            }
        }

        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(2, e.scans["A"])
        assertEquals(listOf("Matrix"), e.titles())
        assertEquals("only the second run saves: after the merge and after matching", 2, e.store(a.id).saveCount)
    }

    @Test
    fun `a restart refreshes even while a refresh is running`() = runTest {
        val e = env()
        e.repo.activate(a)
        val job = e.repo.refresh(a, restart = true)
        assertTrue(!job.isCompleted)
        advanceUntilIdle()
        assertTrue(e.repo.status.value is ScanStatus.Done)
        assertEquals(listOf("Matrix"), e.titles())
    }

    @Test
    fun `a rematch asked for while the library is loading is not lost`() = runTest {
        var reads = 0
        val e = env { reads++; MatrixApi() }
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        advanceUntilIdle()
        val before = reads

        e.repo.activate(a)
        e.repo.rematch()
        advanceUntilIdle()

        assertEquals("the activation's matching and the queued one", before + 2, reads)
    }

    @Test
    fun `a source whose first scan was interrupted is scanned on return`() = runTest {
        val e = env()
        e.onList = { if (it == "A") e.repo.activate(b) }
        e.repo.activate(a)
        advanceUntilIdle()
        e.onList = {}

        e.unreachable = true
        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals("never scanned, so tried again", 2, e.scans["A"])
        assertTrue(e.repo.status.value is ScanStatus.Offline)
    }

    @Test
    fun `a refresh right after removing the folder is not deleted`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()

        e.repo.clear()
        e.repo.refresh(a)
        advanceUntilIdle()

        assertEquals(listOf("Matrix"), e.savedTitles(a))
        assertEquals(listOf("Matrix"), e.titles())
    }

    /** A has three subfolders; [onList] sees every path listed. */
    private fun TestScope.nested(listed: MutableList<String>, onList: (LibraryRepository, String) -> Unit): LibraryRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val stores = HashMap<String, FakeStore>()
        val enricher = MetadataEnricher({ null }, { 1L })
        lateinit var repo: LibraryRepository
        val lister = object : RemoteLister {
            override fun list(path: String): List<RemoteEntry> {
                listed += path
                onList(repo, path)
                return if (path == "A") listOf("one", "two", "three").map { RemoteEntry(it, "A\\$it", true, 0, 0) } else emptyList()
            }
        }
        repo = LibraryRepository(
            storeFor = { stores.getOrPut(it) { FakeStore() } },
            accessFor = { SmbScanAccess { lister } },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )
        return repo
    }

    @Test
    fun `a superseded walk lists no further folder`() = runTest {
        val listed = ArrayList<String>()
        val repo = nested(listed) { r, path -> if (path == "A\\one") r.activate(b) }

        repo.activate(a)
        advanceUntilIdle()

        assertEquals(listOf("A", "A\\one", "B"), listed)
    }

    @Test
    fun `a new walk waits for the listing of the cancelled one, the saved library does not`() = runBlocking {
        val release = CountDownLatch(1)
        val listingA = CountDownLatch(1)
        val listingB = CountDownLatch(1)
        val stores = HashMap<String, FakeStore>()
        stores[b.id] = FakeStore().apply { saved = Library(sourceId = b.id) }
        val enricher = MetadataEnricher({ null }, { 1L })
        val lister = object : RemoteLister {
            override fun list(path: String): List<RemoteEntry> {
                if (path == "A") {
                    listingA.countDown()
                    release.await(10, TimeUnit.SECONDS)
                } else {
                    listingB.countDown()
                }
                return emptyList()
            }
        }
        val repo = LibraryRepository(
            storeFor = { synchronized(stores) { stores.getOrPut(it) { FakeStore() } } },
            accessFor = { SmbScanAccess { lister } },
            enricherFor = { enricher },
            scope = CoroutineScope(Dispatchers.Default),
            currentYear = { 2026 },
        )
        repo.activate(a)
        assertTrue(listingA.await(5, TimeUnit.SECONDS))

        val second = repo.activate(b)
        withTimeout(5_000) { repo.library.first { it?.sourceId == b.id } }
        assertFalse(listingB.await(300, TimeUnit.MILLISECONDS))

        release.countDown()
        withTimeout(5_000) { second.join() }
        assertEquals(0L, listingB.count)
    }

    @Test
    fun `a chosen folder is scanned even if it was scanned a moment ago`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        advanceUntilIdle()

        e.repo.choose(a, previous = b, busyOrOffline = false)
        assertNull("not the other folder's", e.repo.library.value)
        advanceUntilIdle()

        assertEquals(2, e.scans["A"])
        assertEquals(listOf("Matrix"), e.titles())
    }

    @Test
    fun `a chosen folder shows its saved library even if it cannot be read`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        advanceUntilIdle()
        e.unreachable = true

        e.repo.choose(a, previous = b, busyOrOffline = false)
        advanceUntilIdle()

        assertEquals(listOf("Matrix"), e.titles())
        assertTrue(e.repo.status.value is ScanStatus.Offline)
    }

    @Test
    fun `choosing the folder in use scans it again only if busy or offline`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()

        e.repo.choose(a, previous = a, busyOrOffline = false)
        advanceUntilIdle()
        assertEquals(1, e.scans["A"])

        e.repo.choose(a, previous = a, busyOrOffline = true)
        advanceUntilIdle()
        assertEquals(2, e.scans["A"])
    }

    @Test
    fun `a source whose last scan left folders unread is rescanned on return`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.store(a.id).saved = e.store(a.id).saved!!.copy(partialScan = true)
        e.repo.activate(b)
        advanceUntilIdle()

        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(2, e.scans["A"])
        assertFalse(e.store(a.id).saved!!.partialScan)
    }

    @Test
    fun `a source changed while not in use is rescanned on its next activation`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        advanceUntilIdle()

        e.repo.contentsChanged(a, inUse = false)
        advanceUntilIdle()
        assertEquals("nothing is scanned yet", 1, e.scans["A"])
        assertEquals(b.id, e.repo.library.value!!.sourceId)
        assertTrue("the mark outlives the process", e.store(a.id).saved!!.partialScan)

        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(2, e.scans["A"])
        assertFalse(e.store(a.id).saved!!.partialScan)
    }

    @Test
    fun `a source changed while in use stays marked until a scan completes`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        var markedAtWalk: Boolean? = null
        // The process ends, or the server goes away, during the walk: nothing more is saved.
        e.onList = {
            markedAtWalk = e.store(a.id).saved!!.partialScan
            throw IOException("gone")
        }

        e.repo.contentsChanged(a, inUse = true)
        advanceUntilIdle()

        assertEquals("saved before the walk", true, markedAtWalk)
        assertTrue(e.store(a.id).saved!!.partialScan)
        assertTrue(e.repo.library.value!!.partialScan)

        e.onList = {}
        e.repo.refresh(a)
        advanceUntilIdle()
        assertFalse(e.store(a.id).saved!!.partialScan)
    }

    @Test
    fun `a source changed while in use is rescanned at once`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()

        e.repo.contentsChanged(a, inUse = true)
        advanceUntilIdle()

        assertEquals(2, e.scans["A"])
    }

    @Test
    fun `a source whose last scan failed is rescanned on return`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.unreachable = true
        e.repo.refresh(a)
        advanceUntilIdle()
        e.unreachable = false
        e.repo.activate(b)
        advanceUntilIdle()

        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(3, e.scans["A"])
    }

    @Test
    fun `removing a source that is not active leaves the active one running`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)

        e.repo.clear(a)
        advanceUntilIdle()

        assertNull(e.store(a.id).saved)
        assertEquals(listOf("Contact"), e.titles())
        assertEquals(b, e.repo.activeSource)
    }

    @Test
    fun `removing a source leaves the others`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()
        e.repo.activate(b)
        advanceUntilIdle()

        e.repo.clear()
        advanceUntilIdle()

        assertNull(e.store(b.id).saved)
        assertEquals(listOf("Matrix"), e.savedTitles(a))
        assertNull(e.repo.library.value)
    }

    @Test
    fun `adding a folder back right after removing it keeps the new scan`() = runTest {
        val e = env()
        e.repo.activate(a)
        advanceUntilIdle()

        e.repo.clear()
        e.repo.activate(a)
        advanceUntilIdle()

        assertEquals(listOf("Matrix"), e.savedTitles(a))
        assertEquals(listOf("Matrix"), e.titles())
    }
}
