package it.homecinema.tv.library.store

import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.LibraryRepository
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
import it.homecinema.tv.library.model.TitleFix
import it.homecinema.tv.library.model.TitleFixes
import it.homecinema.tv.library.tmdb.MetaLanguageCache
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.SmbScanAccess
import it.homecinema.tv.source.SmbSource
import it.homecinema.tv.source.localIdOf
import it.homecinema.tv.source.plexIdOf
import it.homecinema.tv.user.JsonUserStateStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The files of each source, on a real folder. */
class SourceStoresTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val a = SmbSource(SmbServer("TEST-PC", "Video", "A", "testuser", "", "testpass"))
    private val b = SmbSource(SmbServer("TEST-PC", "Video", "B", "testuser", "", "testpass"))

    private val dir by lazy { File(folder.root, "library") }

    private fun movie(title: String, id: Int) = MovieItem(
        key = "m:${title.lowercase()}:1999", localTitle = title, year = 1999,
        files = listOf(FileRef("A\\$title (1999).mkv", 1, 1)), addedMs = 1,
        meta = MovieMeta(
            id, title, null, null, null, null, emptyList(), null, null, emptyList(), null, 1,
            metaSchema = MetaSchema.CURRENT, metaLanguage = "it-IT",
        ),
        match = MatchState(MatchStatus.MATCHED, 1, 1),
    )

    /** What version 0.9.0 left behind for [a]. */
    private fun writeLegacy() = runBlocking {
        val library = Library(sourceId = a.id, lastScanMs = 1, movies = listOf(movie("Matrix", 603)))
        JsonLibraryStore(File(dir, "library.json")).save(library)
        JsonMetaCacheStore(dir).update("it-IT") { MetaLanguageCache.snapshot(library, "it-IT") }
        library
    }

    private fun legacyFiles(): Map<String, String> =
        listOf("library.json", "meta-it-IT.json").associateWith { File(dir, it).readText() }

    private fun repository(stores: SourceStores, listed: MutableList<String> = ArrayList()): LibraryRepository {
        val lister = object : RemoteLister {
            override fun list(path: String): List<RemoteEntry> {
                listed += path
                return listOf(RemoteEntry("Contact (1997).mkv", "$path\\Contact (1997).mkv", false, 3L shl 30, 5))
            }
        }
        return LibraryRepository(
            storeFor = stores::storeFor,
            accessFor = { SmbScanAccess { lister } },
            enricherFor = { MetadataEnricher({ null }, { 1L }, languageProvider = { "it-IT" }, metaCache = stores.cacheFor(it)) },
            scope = CoroutineScope(Dispatchers.Default),
            currentYear = { 2026 },
        )
    }

    @Test
    fun `the library saved before the upgrade is read where it is`() = runBlocking {
        val saved = writeLegacy()
        val stores = SourceStores(dir)

        assertEquals(saved, stores.storeFor(a.id).load())
        assertEquals(603, stores.cacheFor(a.id).load("it-IT")!!.movies.keys.single())
        assertFalse(File(dir, "sources").exists())
    }

    @Test
    fun `scanning another source leaves the legacy library and caches intact`() = runBlocking {
        writeLegacy()
        val before = legacyFiles()
        val repo = repository(SourceStores(dir))

        repo.activate(b).join()

        assertEquals(before, legacyFiles())
        assertEquals(listOf("Contact"), repo.library.value!!.movies.map { it.localTitle })
        assertEquals(b.id, JsonLibraryStore(File(dir, "sources/${b.id}/library.json")).load()!!.sourceId)
    }

    @Test
    fun `removing another source leaves the legacy library and caches intact`() = runBlocking {
        writeLegacy()
        val before = legacyFiles()
        val stores = SourceStores(dir)

        stores.storeFor(b.id).clear()
        stores.cacheFor(b.id).clear()

        assertEquals(before, legacyFiles())
    }

    @Test
    fun `after removing the current folder a restart does not bring back another one`() = runBlocking {
        writeLegacy()
        val repo = repository(SourceStores(dir))
        repo.activate(b).join()
        repo.clear().join()

        val restarted = repository(SourceStores(dir))
        restarted.activate(null).join()

        assertNull(restarted.library.value)
        assertTrue(File(dir, "library.json").isFile)
    }

    @Test
    fun `a sweep removes the top files only when their written owner is gone`() = runBlocking {
        writeLegacy()
        val before = legacyFiles()

        // No owner written yet: nothing is decided or deleted.
        SourceStores(dir).sweep(emptySet())
        assertEquals(before, legacyFiles())
        assertFalse(File(dir, "legacy-owner").exists())

        SourceStores(dir).storeFor(a.id)
        SourceStores(dir).sweep(setOf(a.id, b.id))
        assertEquals(before, legacyFiles())

        SourceStores(dir).sweep(setOf(b.id))
        assertFalse(File(dir, "library.json").exists())
        assertFalse(File(dir, "meta-it-IT.json").exists())
        assertEquals(a.id, File(dir, "legacy-owner").readText())
    }

    @Test
    fun `a sweep keeps a top library that belongs to a kept source whatever the owner file says`() = runBlocking {
        writeLegacy()
        val before = legacyFiles()
        File(dir, "legacy-owner").writeText(b.id)

        SourceStores(dir).sweep(setOf(a.id))

        assertEquals(before, legacyFiles())
    }

    @Test
    fun `each source has its own metadata cache`() = runBlocking {
        val stores = SourceStores(dir)
        val library = Library(sourceId = a.id, movies = listOf(movie("Matrix", 603)))
        val cache = MetaLanguageCache.snapshot(library, "it-IT")
        stores.cacheFor(a.id).update("it-IT") { cache }
        stores.cacheFor(b.id).update("it-IT") { MetaLanguageCache.merge(it, MetaLanguageCache.snapshot(library.copy(movies = emptyList()), "it-IT"), library) }

        stores.cacheFor(b.id).clear()

        assertEquals(cache, stores.cacheFor(a.id).load("it-IT"))
    }

    @Test
    fun `with no legacy library the first source gets the top files and keeps them`() = runBlocking {
        val first = SourceStores(dir)
        first.storeFor(a.id)
        first.storeFor(b.id).save(Library(sourceId = b.id))
        assertFalse(File(dir, "library.json").exists())

        // After a restart, and even with the owner's library removed, b does not move onto the top files.
        val again = SourceStores(dir)
        again.storeFor(a.id).clear()
        assertEquals(b.id, again.storeFor(b.id).load()!!.sourceId)
        again.storeFor(a.id).save(Library(sourceId = a.id))
        assertEquals(a.id, JsonLibraryStore(File(dir, "library.json")).load()!!.sourceId)
    }

    @Test
    fun `a first source that is not a network one never owns the top files`() = runBlocking {
        val stores = SourceStores(dir)
        val others = listOf(localIdOf("volume", "Films"), plexIdOf("machine", "account"), "x-0123456789abcdef", "anything")

        for (id in others) {
            assertFalse(id, stores.isLegacy(id))
            stores.storeFor(id).save(Library(sourceId = id))
            assertTrue(id, File(dir, "sources/$id/library.json").isFile)
        }
        assertFalse(File(dir, "legacy-owner").exists())
        assertFalse(File(dir, "library.json").exists())

        assertTrue(stores.isLegacy(a.id))
        assertEquals(a.id, File(dir, "legacy-owner").readText())
    }

    @Test
    fun `the owner stays after its library is removed`() = runBlocking {
        writeLegacy()
        val stores = SourceStores(dir)
        stores.storeFor(a.id).clear()
        stores.cacheFor(a.id).clear()

        SourceStores(dir).storeFor(b.id).save(Library(sourceId = b.id))

        assertNull(SourceStores(dir).legacyLibrary.load())
        assertTrue(File(dir, "sources/${b.id}/library.json").isFile)
    }

    // ---- fixes ----

    private val fixes = TitleFixes().with(TitleFix(FixType.MOVIE, listOf("m:matrix:1999"), emptyList(), 603, 1))

    @Test
    fun `the fixes of each source are beside its library, and go with it`() = runBlocking {
        writeLegacy()
        val stores = SourceStores(dir)
        stores.fixesFor(a.id).save(fixes)
        stores.fixesFor(b.id).save(fixes)
        assertTrue(File(dir, "fixes.json").isFile)
        assertTrue(File(dir, "sources/${b.id}/fixes.json").isFile)
        assertEquals(fixes, SourceStores(dir).fixesFor(a.id).load())

        val repository = LibraryRepository(
            storeFor = stores::storeFor,
            accessFor = { SmbScanAccess { error("not read") } },
            enricherFor = { MetadataEnricher({ null }, { 1L }, metaCache = stores.cacheFor(it)) },
            scope = CoroutineScope(Dispatchers.Default),
            currentYear = { 2026 },
            fixesFor = stores::fixesFor,
        )
        repository.clearById(b.id).join()
        assertFalse(File(dir, "sources/${b.id}/fixes.json").exists())
        repository.clearById(a.id).join()
        assertFalse(File(dir, "fixes.json").exists())
    }

    @Test
    fun `sweep deletes the fixes of the legacy folder`() = runBlocking {
        writeLegacy()
        val stores = SourceStores(dir)
        stores.fixesFor(a.id).save(fixes)
        stores.sweep(setOf(b.id))
        assertFalse(File(dir, "fixes.json").exists())
    }

    @Test
    fun `an invalid fixes file is set aside`() = runBlocking {
        val file = File(dir, "fixes.json").apply { parentFile!!.mkdirs() }
        file.writeText("{ nonsense")
        assertEquals(TitleFixes(), JsonFixStore(file).load())
        assertTrue(File(dir, "fixes.json.bad").isFile)
        file.writeText("{\"version\":99}")
        assertEquals(TitleFixes(), JsonFixStore(file).load())
    }

    @Test
    fun `files written by 0_13_0 load unchanged`() = runBlocking {
        val library = File(dir, "library.json").apply { parentFile!!.mkdirs() }
        library.writeText(
            """{"version":1,"sourceId":"x","lastScanMs":1,"movies":[{"key":"m:matrix:1999","localTitle":"Matrix",
            "year":1999,"altTitles":[],"files":[{"path":"A","size":1,"modifiedMs":1}],"addedMs":1,
            "match":{"status":"MATCHED","attempts":1,"candidateIds":[]}}],"shows":[{"key":"s:dark","localTitle":"Dark",
            "altTitles":[],"episodes":[],"addedMs":1,"match":{"status":"PENDING","attempts":0,"candidateIds":[]}}],
            "searchCache":{},"partialScan":false,"leftOut":0}""",
        )
        val loaded = JsonLibraryStore(library).load()!!
        assertEquals("m:matrix:1999", loaded.movies.single().key)
        assertTrue(loaded.movies.single().absorbed.isEmpty() && loaded.shows.single().absorbed.isEmpty())

        val state = File(dir, "state.json")
        state.writeText(
            """{"version":1,"profileId":"default","favorites":{"m:matrix:1999":{"type":"MOVIE","tmdbId":603,"atMs":1}},
            "watched":{},"progress":{},"tracks":{},"files":{}}""",
        )
        val user = JsonUserStateStore(state).load()!!
        assertEquals(603, user.favorites.getValue("m:matrix:1999").tmdbId)
        assertFalse(File(dir, "library.json.bad").exists() || File(dir, "state.json.bad").exists())
    }
}
