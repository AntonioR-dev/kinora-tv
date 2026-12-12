package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.CastMember
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.SeasonMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonLibraryStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var file: File
    private lateinit var store: JsonLibraryStore

    @Before fun setUp() {
        file = File(tmp.root, "library/library.json") // the folder does not exist yet
        store = JsonLibraryStore(file)
    }

    private fun sampleLibrary(): Library {
        val movieMeta = MovieMeta(
            tmdbId = 603, title = "Matrix", originalTitle = "The Matrix", overview = "Plot with \"quotes\"\nand a line break, with accents: é",
            releaseDate = "1999-03-31", runtimeMin = 136, genres = listOf("Action", "Science Fiction"),
            posterPath = "/p.jpg", backdropPath = null, cast = listOf(CastMember("Keanu Reeves", "Neo", "/k.jpg"), CastMember("No role")),
            voteAverage = 8.2, fetchedMs = 1_700_000_000_000,
        )
        val showMeta = ShowMeta(
            tmdbId = 1, title = "Show", originalTitle = null, overview = null, firstAirYear = 2020, genres = emptyList(),
            posterPath = null, backdropPath = null, cast = emptyList(),
            seasons = listOf(SeasonMeta(1, "Season 1", null, null, 8)), fetchedMs = 5,
        )
        return Library(
            sourceId = "abcd1234abcd1234",
            lastScanMs = 123456789L,
            movies = listOf(
                MovieItem(
                    key = "m:tmdb:603", localTitle = "Matrix", year = 1999, altTitles = listOf("The Matrix"),
                    files = listOf(FileRef("Movies\\Matrix\\matrix.mkv", 4_000_000_000L, 111L)),
                    addedMs = 99L, meta = movieMeta,
                    match = MatchState(MatchStatus.MATCHED, 1, 100L, listOf(603, 604)),
                ),
                MovieItem(key = "m:no meta:", localTitle = "No meta", year = null, files = listOf(FileRef("a.mkv", 1, 2)), addedMs = 1),
            ),
            shows = listOf(
                ShowItem(
                    key = "s:show", localTitle = "Show", year = 2020,
                    episodes = listOf(
                        EpisodeItem(FileRef("Show\\S01E01.mkv", 10, 20), 1, 1, 2, EpisodeMeta(1, 1, "Pilot", null, "/s.jpg", "2020-01-01")),
                        EpisodeItem(FileRef("Show\\x.mkv", 11, 21), 1, null, null),
                    ),
                    addedMs = 7, meta = showMeta, match = MatchState(MatchStatus.LOW_CONFIDENCE, 2, 3L, listOf(1, 2, 3)),
                ),
            ),
            searchCache = mapOf("movie|it|matrix|1999" to CachedSearch(listOf(603), 42L)),
        )
    }

    @Test fun `load without file returns null`() = runTest {
        assertNull(store.load())
    }

    @Test fun `save and reload are identical`() = runTest {
        val lib = sampleLibrary()
        store.save(lib)
        assertEquals(lib, store.load())
        assertTrue(file.isFile)
        assertFalse("the temporary file must not remain", File(file.path + ".tmp").exists())
    }

    @Test fun `empty library reloads identical and the version is written`() = runTest {
        val lib = Library(sourceId = "x")
        store.save(lib)
        assertEquals(lib, store.load())
        assertTrue(file.readText().contains("\"version\""))
    }

    @Test fun `a second save replaces the first`() = runTest {
        store.save(sampleLibrary())
        val second = Library(sourceId = "other", lastScanMs = 5)
        store.save(second)
        assertEquals(second, store.load())
    }

    @Test fun `a tmp file left over from an interrupted save does no harm`() = runTest {
        file.parentFile!!.mkdirs()
        File(file.path + ".tmp").writeText("{ half written")
        val lib = sampleLibrary()
        store.save(lib)
        assertEquals(lib, store.load())
    }

    @Test fun `corrupt file becomes bad and load returns null`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText("{ this is not json")
        assertNull(store.load())
        assertFalse(file.exists())
        assertEquals("{ this is not json", File(file.path + ".bad").readText())
        // and afterwards it can be saved again
        val lib = sampleLibrary()
        store.save(lib)
        assertEquals(lib, store.load())
    }

    @Test fun `empty file or file with wrong types is unreadable`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText("")
        assertNull(store.load())
        assertTrue(File(file.path + ".bad").exists())

        file.writeText("""{"version":1,"sourceId":"x","movies":"no"}""")
        assertNull(store.load())
        assertFalse(file.exists())
    }

    @Test fun `higher version becomes bad and load returns null`() = runTest {
        file.parentFile!!.mkdirs()
        val future = """{"version":${JsonLibraryStore.SUPPORTED_VERSION + 1},"sourceId":"x","movies":[]}"""
        file.writeText(future)
        assertNull(store.load())
        assertFalse(file.exists())
        assertEquals(future, File(file.path + ".bad").readText())
    }

    @Test fun `version equal to the supported one is read`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText("""{"version":${JsonLibraryStore.SUPPORTED_VERSION},"sourceId":"x"}""")
        assertEquals(Library(version = JsonLibraryStore.SUPPORTED_VERSION, sourceId = "x"), store.load())
    }

    @Test fun `unknown fields and absent null fields are ignored`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText(
            """
            {"version":1,"sourceId":"x","newField":{"a":1},"lastScanMs":9,
             "movies":[{"key":"m:a:","localTitle":"A","files":[{"path":"a.mkv","size":1,"modifiedMs":2,"extra":true}],
                        "addedMs":3,"other":[1,2],
                        "meta":{"tmdbId":1,"title":"A","genres":[],"cast":[],"fetchedMs":4,"newer":"x"}}]}
            """.trimIndent(),
        )
        val lib = store.load()
        assertNotNull(lib)
        assertEquals(1, lib!!.movies.size)
        val m = lib.movies[0]
        assertEquals("A", m.localTitle)
        assertNull(m.year)
        assertEquals(MatchState(), m.match)
        assertNull(m.meta!!.originalTitle) // missing and nullable: null, not an error
        assertTrue(file.exists())
        assertFalse(File(file.path + ".bad").exists())
    }

    @Test fun `clear deletes the library`() = runTest {
        store.save(sampleLibrary())
        File(file.path + ".tmp").writeText("x")
        store.clear()
        assertFalse(file.exists())
        assertFalse(File(file.path + ".tmp").exists())
        assertNull(store.load())
    }

    @Test fun `clear without a file does not fail`() = runTest {
        store.clear()
        assertNull(store.load())
    }
}
