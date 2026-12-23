package it.homecinema.tv.library

import it.homecinema.tv.data.local.LocalLister
import it.homecinema.tv.data.local.LocalVolume
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.local.volumeChangeOf
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalBackend
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.ScanAccess
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.refreshesLibrary
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A missing drive, or less access, must never look like an empty folder. */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalScanTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val source = LocalSource("AAAA-BBBB", "USB", "Video")
    private val drive by lazy { temp.newFolder("drive") }

    private var mounted = true
    private var access = StorageAccess.FULL
    /** Run before each listing, with the path listed. */
    private var onList: (String) -> Unit = {}
    /** Run before each check of the drive, with its number (1 = before the walk, 2 = after it). */
    private var onCheck: (Int) -> Unit = {}
    private var checks = 0
    private var listings = 0
    /** Makes reading the attributes of a file of this name fail. */
    private var unreadable: String? = null
    /** Makes the drive answer each listing with nothing while this is above zero. */
    private var emptyListings = 0
    private var listingDelayMs = 0L

    private val store = object : LibraryStore {
        var saved: Library? = null
        var saves = 0
        override suspend fun load() = saved
        override suspend fun save(library: Library) {
            saves++
            saved = library
        }
        override suspend fun clear() {
            saved = null
        }
    }

    private fun video(path: String) {
        val file = File(drive, path)
        file.parentFile!!.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(2L * 1024 * 1024) }
    }

    private fun TestScope.repository(): LibraryRepository {
        val backend = LocalBackend(
            volumes = { if (mounted) listOf(LocalVolume("AAAA-BBBB", "USB", drive, true)) else emptyList() },
            access = { access },
            listerFor = { root ->
                val real = LocalLister(root) { file ->
                    if (file.name == unreadable) throw IOException("I/O error")
                    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                }
                RemoteLister { path ->
                    Thread.sleep(listingDelayMs)
                    if (emptyListings > 0) {
                        emptyListings--
                        emptyList()
                    } else {
                        real.list(path)
                    }
                }
            },
            timeoutMs = 500L,
        )
        val spied = object : ScanAccess by backend {
            override fun ensureAvailable(source: LibrarySource) {
                onCheck(++checks)
                backend.ensureAvailable(source)
            }
            override fun lister(source: LibrarySource): RemoteLister {
                val real = backend.lister(source)
                return object : RemoteLister {
                    override fun list(path: String): List<RemoteEntry> {
                        listings++
                        onList(path)
                        return real.list(path)
                    }
                }
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        return LibraryRepository(
            storeFor = { store },
            accessFor = { spied },
            enricherFor = { MetadataEnricher({ null }, { 1_000L }) },
            scope = CoroutineScope(dispatcher),
            clock = { 1_000L },
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )
    }

    private fun titles() = store.saved?.movies?.map { it.localTitle }?.sorted()

    /** A library with two films, scanned with full access; then the hooks are reset. */
    private fun TestScope.scanned(): LibraryRepository {
        video("Video/Matrix (1999)/Matrix (1999).mkv")
        video("Video/Contact (1997)/Contact (1997).mkv")
        val repo = repository()
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Matrix"), titles())
        assertEquals("FULL", store.saved!!.scanAccess)
        checks = 0
        listings = 0
        store.saves = 0
        return repo
    }

    private fun TestScope.refreshAndExpect(repo: LibraryRepository, kind: SourceProblem.Kind) {
        val before = store.saved
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(kind, (repo.status.value as ScanStatus.Offline).kind)
        assertEquals("the saved library is untouched", before, store.saved)
        assertEquals(0, store.saves)
        assertEquals(before, repo.library.value)
    }

    @Test
    fun `drive missing before the walk`() = runTest {
        val repo = scanned()
        mounted = false
        refreshAndExpect(repo, SourceProblem.Kind.DRIVE_MISSING)
        assertEquals(0, listings)
    }

    @Test
    fun `drive lost during the walk, folders left unread`() = runTest {
        val repo = scanned()
        onList = { path ->
            if (path != "Video") {
                mounted = false
                drive.resolve("Video").deleteRecursively()
            }
        }
        refreshAndExpect(repo, SourceProblem.Kind.DRIVE_MISSING)
    }

    @Test
    fun `drive lost during the walk, listings coming back empty`() = runTest {
        val repo = scanned()
        onList = { path ->
            // What a yanked drive can look like before the system notices: folders still there, nothing in them.
            if (path == "Video") drive.resolve("Video").listFiles()!!.forEach { it.deleteRecursively() }
            mounted = false
        }
        refreshAndExpect(repo, SourceProblem.Kind.DRIVE_MISSING)
    }

    @Test
    fun `drive lost right after the walk`() = runTest {
        val repo = scanned()
        onCheck = { if (it == 2) mounted = false }
        refreshAndExpect(repo, SourceProblem.Kind.DRIVE_MISSING)
    }

    /** As the app does on a broadcast. */
    private fun LibraryRepository.on(action: String): Boolean {
        val change = volumeChangeOf(action, "/storage/AAAA-BBBB")!!
        val refresh = refreshesLibrary(change, activeSource, status.value)
        if (refresh) refresh(source, restart = true)
        return refresh
    }

    @Test
    fun `ejected during a walk, the walk stops and the saved library stays`() = runTest {
        val repo = scanned()
        val before = store.saved
        onList = {
            if (mounted) {
                mounted = false
                repo.on("android.intent.action.MEDIA_EJECT")
            }
        }
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals("no folder listed after the removal", 1, listings)
        assertEquals(SourceProblem.Kind.DRIVE_MISSING, (repo.status.value as ScanStatus.Offline).kind)
        assertEquals(before, repo.library.value)
        assertEquals(0, store.saves)
        assertEquals("the next event of the same removal", false, repo.on("android.intent.action.MEDIA_REMOVED"))
    }

    @Test
    fun `ejected before the saved library was read, it still shows`() = runTest {
        scanned()
        val repo = repository()
        repo.activate(source)
        mounted = false
        repo.on("android.intent.action.MEDIA_EJECT")
        advanceUntilIdle()
        assertEquals(store.saved, repo.library.value)
        assertEquals(SourceProblem.Kind.DRIVE_MISSING, (repo.status.value as ScanStatus.Offline).kind)
    }

    @Test
    fun `plugged in again while the removal is still being handled, it is scanned`() = runTest {
        val repo = scanned()
        mounted = false
        repo.on("android.intent.action.MEDIA_EJECT")
        mounted = true
        video("Video/Heat (1995)/Heat (1995).mkv")
        repo.on("android.intent.action.MEDIA_MOUNTED")
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Heat", "Matrix"), titles())
        assertEquals(true, repo.status.value is ScanStatus.Done)
    }

    @Test
    fun `root folder gone from a mounted drive`() = runTest {
        val repo = scanned()
        drive.resolve("Video").deleteRecursively()
        refreshAndExpect(repo, SourceProblem.Kind.OTHER)
    }

    @Test
    fun `no permission`() = runTest {
        val repo = scanned()
        access = StorageAccess.ASK
        refreshAndExpect(repo, SourceProblem.Kind.PERMISSION)
        assertEquals(0, listings)
    }

    @Test
    fun `a library scanned with full access is not rescanned with limited access`() = runTest {
        val repo = scanned()
        access = StorageAccess.LIMITED
        refreshAndExpect(repo, SourceProblem.Kind.PERMISSION)
        assertEquals(0, listings)
    }

    @Test
    fun `access reduced during the walk`() = runTest {
        val repo = scanned()
        onList = { access = StorageAccess.LIMITED }
        refreshAndExpect(repo, SourceProblem.Kind.PERMISSION)
    }

    @Test
    fun `a library scanned with limited access is rescanned, and records full access once it has it`() = runTest {
        access = StorageAccess.LIMITED
        video("Video/Matrix (1999).mkv")
        val repo = repository()
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals("LIMITED", store.saved!!.scanAccess)

        video("Video/Contact (1997).mkv")
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Matrix"), titles())

        access = StorageAccess.FULL
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals("FULL", store.saved!!.scanAccess)
    }

    @Test
    fun `a large file that is not a video is not a film`() = runTest {
        video("Video/Matrix (1999).mkv")
        video("Video/Backup (2001).iso")
        video("Video/Photos (2002).zip")
        repository().refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Matrix"), titles())
    }

    @Test
    fun `a file that cannot be read keeps its folder as it was`() = runTest {
        val repo = scanned()
        unreadable = "Matrix (1999).mkv"
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Matrix"), titles())
        assertEquals(true, store.saved!!.partialScan)
    }

    @Test
    fun `a saved folder with a file that cannot be read leaves the library untouched`() = runTest {
        val repo = scanned()
        unreadable = "Matrix (1999)"
        refreshAndExpect(repo, SourceProblem.Kind.OTHER)
    }

    @Test
    fun `a whole drive listing empty once, while still mounted, loses nothing`() = runTest {
        val whole = LocalSource("AAAA-BBBB", "USB", "")
        video("Matrix (1999).mkv")
        val repo = repository()
        repo.refresh(whole)
        advanceUntilIdle()
        val before = store.saved
        emptyListings = 1
        repo.refresh(whole)
        advanceUntilIdle()
        assertEquals(listOf("Matrix"), titles())
        assertEquals(before!!.movies, store.saved!!.movies)
    }

    @Test
    fun `a whole drive listing empty and unmounted a moment later loses nothing`() = runTest {
        val whole = LocalSource("AAAA-BBBB", "USB", "")
        video("Matrix (1999).mkv")
        val repo = repository()
        repo.refresh(whole)
        advanceUntilIdle()
        store.saves = 0
        emptyListings = 100
        // Gone only after the first walk and its check: seen by the confirmation.
        checks = 0
        onCheck = { if (it == 3) mounted = false }
        val before = store.saved
        repo.refresh(whole)
        advanceUntilIdle()
        assertEquals(SourceProblem.Kind.DRIVE_MISSING, (repo.status.value as ScanStatus.Offline).kind)
        assertEquals(before, store.saved)
        assertEquals(0, store.saves)
    }

    @Test
    fun `a drive that stops answering fails the scan, and can be scanned again`() = runTest {
        val repo = scanned()
        listingDelayMs = 2_000L
        refreshAndExpect(repo, SourceProblem.Kind.OTHER)
        listingDelayMs = 0L
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(true, repo.status.value is ScanStatus.Done)
    }

    /** A library of two films scanned with limited access, on a drive whose index then lags for two listings. */
    private fun TestScope.scannedLimited(): LibraryRepository {
        access = StorageAccess.LIMITED
        video("Video/Matrix (1999).mkv")
        video("Video/Contact (1997).mkv")
        val repo = repository()
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Matrix"), titles())
        return repo
    }

    /** Two empty listings agree with each other: only the wait for the index saves the library. */
    private fun TestScope.expectKept(start: () -> Unit) {
        emptyListings = 2
        start()
        advanceTimeBy(10_000)
        assertEquals(listOf("Contact", "Matrix"), titles())
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Matrix"), titles())
        assertEquals(0, emptyListings)
    }

    @Test
    fun `with limited access, an index not ready after a mount removes nothing`() = runTest {
        val repo = scannedLimited()
        expectKept { repo.refresh(source, restart = true) }
    }

    @Test
    fun `with limited access, an index not ready on return removes nothing`() = runTest {
        val repo = scannedLimited()
        mounted = false
        repo.refresh(source)
        advanceUntilIdle()
        mounted = true
        expectKept { repo.refreshIfStale() }
    }

    @Test
    fun `with limited access, an index not ready at start removes nothing`() = runTest {
        scannedLimited()
        val repo = repository()
        expectKept { repo.activate(source) }
    }

    @Test
    fun `with limited access a deleted file goes with the later scan`() = runTest {
        val repo = scannedLimited()
        drive.resolve("Video/Contact (1997).mkv").delete()
        repo.refresh(source)
        advanceTimeBy(10_000)
        assertEquals(listOf("Contact", "Matrix"), titles())
        advanceUntilIdle()
        assertEquals(listOf("Matrix"), titles())
    }

    @Test
    fun `all files access granted during a run is followed by one more scan`() = runTest {
        val repo = scannedLimited()
        video("Video/Heat (1995).mkv")
        // Granted while the walk is going on, when asking again is ignored.
        var granted = false
        onList = {
            if (!granted) {
                granted = true
                access = StorageAccess.FULL
                repo.refreshIfStale()
                repo.refresh(source)
            }
        }
        listings = 0
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals("FULL", store.saved!!.scanAccess)
        assertEquals("one walk and one more", 2, listings)
    }

    @Test
    fun `with limited access a first scan is repeated, to find what the index did not have yet`() = runTest {
        access = StorageAccess.LIMITED
        video("Video/Matrix (1999).mkv")
        val repo = repository()
        emptyListings = 1
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Matrix"), titles())
    }

    @Test
    fun `with limited access the scan after a mount is repeated`() = runTest {
        val repo = scannedLimited()
        video("Video/Heat (1995).mkv")
        listings = 0
        repo.refresh(source, restart = true, mounted = true)
        advanceUntilIdle()
        assertEquals(2, listings)
    }

    @Test
    fun `with limited access the first scan after a start is repeated`() = runTest {
        scannedLimited()
        video("Video/Heat (1995).mkv")
        val repo = repository()
        listings = 0
        repo.activate(source)
        advanceUntilIdle()
        assertEquals(2, listings)
    }

    @Test
    fun `new files on the second look do not make it disagree about the missing ones`() = runTest {
        val repo = scanned()
        val matrix = drive.resolve("Video/Matrix (1999)/Matrix (1999).mkv")
        matrix.delete()
        var walks = 0
        onList = { path -> if (path == "Video" && ++walks == 2) video("Video/Heat (1995)/Heat (1995).mkv") }
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Heat"), titles())
    }

    @Test
    fun `a drive lost inside a folder fails the scan`() = runTest {
        val repo = scanned()
        onList = { path ->
            if (path != "Video") {
                mounted = false
                drive.resolve(path).deleteRecursively()
            }
        }
        refreshAndExpect(repo, SourceProblem.Kind.DRIVE_MISSING)
        assertEquals("nothing listed after the failure", 2, listings)
    }

    @Test
    fun `all files access granted rescans at once`() = runTest {
        val repo = scannedLimited()
        video("Video/Heat (1995).mkv")
        assertEquals(null, repo.refreshIfStale())
        access = StorageAccess.FULL
        repo.refreshIfStale()
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Heat", "Matrix"), titles())
        assertEquals("FULL", store.saved!!.scanAccess)
    }

    @Test
    fun `an offline local source is tried again on return, however recent`() = runTest {
        val repo = scanned()
        assertEquals(null, repo.refreshIfStale())
        mounted = false
        repo.refresh(source)
        advanceUntilIdle()
        mounted = true
        video("Video/Heat (1995)/Heat (1995).mkv")
        repo.refreshIfStale()
        advanceUntilIdle()
        assertEquals(listOf("Contact", "Heat", "Matrix"), titles())
    }

    @Test
    fun `a folder really emptied on a mounted drive empties the library`() = runTest {
        val repo = scanned()
        drive.resolve("Video").listFiles()!!.forEach { it.deleteRecursively() }
        repo.refresh(source)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), titles())
    }
}
