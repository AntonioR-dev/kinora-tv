package it.homecinema.tv.library.model

import it.homecinema.tv.library.store.JsonLibraryStore
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Files saved in F2 (without the F4/F5 fields) must stay readable with the new classes. */
class LibraryCompatTest {
    @get:Rule val tmp = TemporaryFolder()

    private val f2Text: String =
        checkNotNull(javaClass.getResourceAsStream("/library/library_f2.json")) { "library_f2.json is missing" }
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun decode(text: String): Library = JsonLibraryStore.json.decodeFromString(Library.serializer(), text)

    @Test
    fun `the F2 file reads with the default values of the new fields`() {
        val lib = decode(f2Text)
        assertEquals(1, lib.version)
        assertEquals(2, lib.movies.size)
        assertEquals(0, lib.leftOut)

        val movie = checkNotNull(lib.movies.first { it.key == "m:tmdb:105" }.meta)
        assertEquals(1, movie.metaSchema)
        assertNull(movie.logoPath)
        assertNull(movie.certification)
        assertNull(movie.collection)
        assertEquals(116, movie.runtimeMin)
        assertNull(lib.movies.first { it.key == "m:film sconosciuto:" }.meta)

        val show = lib.shows.single()
        val showMeta = checkNotNull(show.meta)
        assertEquals(1, showMeta.metaSchema)
        assertNull(showMeta.logoPath)
        assertNull(showMeta.certification)
        assertNull(showMeta.voteAverage)
        assertNull(showMeta.numberOfSeasons)
        assertEquals(listOf(0, 1), showMeta.seasons.map { it.number })

        val episodeMeta = checkNotNull(show.episodes.first { it.episode == 1 }.meta)
        assertNull(episodeMeta.runtimeMin)
        assertEquals("L'inverno sta arrivando", episodeMeta.title)
        assertNull(show.episodes.first { it.episode == null }.meta)
    }

    @Test
    fun `JsonLibraryStore loads the F2 file without setting it aside`() = runTest {
        val file = File(tmp.root, "library.json").apply { writeText(f2Text, Charsets.UTF_8) }
        val lib = JsonLibraryStore(file).load()
        assertNotNull(lib)
        assertFalse(File(file.path + ".bad").exists())
        assertEquals(1, lib!!.movies.first().meta!!.metaSchema)
    }

    @Test
    fun `MovieMeta with all the new fields stays identical after saving and reading back`() {
        val meta = MovieMeta(
            tmdbId = 105, title = "Ritorno al futuro", originalTitle = "Back to the Future", overview = "Trama",
            releaseDate = "1985-07-03", runtimeMin = 116, genres = listOf("Avventura"),
            posterPath = "/p.jpg", backdropPath = "/b.jpg", cast = listOf(CastMember("Michael J. Fox", "Marty", "/m.jpg")),
            voteAverage = 8.3, fetchedMs = 1_764_400_000_000,
            logoPath = "/logo.png", certification = "T",
            collection = CollectionRef(id = 264, name = "Ritorno al futuro - Collezione", posterPath = "/cp.jpg", backdropPath = "/cb.jpg"),
            metaSchema = MetaSchema.CURRENT, textlessBackdropPath = "/t.jpg", textlessPosterPath = "/tp.jpg",
        )
        val showMeta = ShowMeta(
            tmdbId = 1399, title = "Il Trono di Spade", originalTitle = null, overview = null, firstAirYear = 2011,
            genres = emptyList(), posterPath = null, backdropPath = null, cast = emptyList(), seasons = emptyList(),
            fetchedMs = 7, logoPath = "/l.png", certification = "VM14", voteAverage = 8.5, numberOfSeasons = 8,
            metaSchema = MetaSchema.CURRENT, textlessBackdropPath = "/ts.jpg", textlessPosterPath = "/tsp.jpg",
        )
        val episodeMeta = EpisodeMeta(1, 1, "Titolo", null, null, null, runtimeMin = 62)
        val lib = Library(
            sourceId = "abcd",
            movies = listOf(MovieItem(key = "m:tmdb:105", localTitle = "Ritorno al futuro", year = 1985, files = emptyList(), addedMs = 1, meta = meta)),
            shows = listOf(
                ShowItem(
                    key = "s:tmdb:1399", localTitle = "Il Trono di Spade", year = 2011, addedMs = 2, meta = showMeta,
                    episodes = listOf(EpisodeItem(FileRef("a.mkv", 1, 1), 1, 1, null, episodeMeta)),
                ),
            ),
        )
        val text = JsonLibraryStore.json.encodeToString(Library.serializer(), lib)
        val back = decode(text)
        assertEquals(lib, back)
        assertEquals(meta, back.movies.single().meta)
        assertEquals(MetaSchema.CURRENT, back.movies.single().meta!!.metaSchema)
        assertEquals("/t.jpg", back.movies.single().meta!!.textlessBackdropPath)
        assertEquals("/ts.jpg", back.shows.single().meta!!.textlessBackdropPath)
        assertEquals("/tp.jpg", back.movies.single().meta!!.textlessPosterPath)
        assertEquals("/tsp.jpg", back.shows.single().meta!!.textlessPosterPath)
    }

    // File saved in F4/F5 (schema 2): it has logo, certification and collection, but not the backdrop without text.
    private val f4Text = """
        {
          "version": 1,
          "sourceId": "abcd",
          "lastScanMs": 1764400000000,
          "movies": [
            {
              "key": "m:tmdb:105", "localTitle": "Ritorno al futuro", "year": 1985,
              "files": [{"path": "Film/Ritorno al futuro (1985).mkv", "size": 1000, "modifiedMs": 1}],
              "addedMs": 1,
              "meta": {
                "tmdbId": 105, "title": "Ritorno al futuro", "originalTitle": "Back to the Future",
                "overview": "Trama", "releaseDate": "1985-07-03", "runtimeMin": 116, "genres": ["Avventura"],
                "posterPath": "/p.jpg", "backdropPath": "/b.jpg", "cast": [], "voteAverage": 8.3,
                "fetchedMs": 1764400000000, "logoPath": "/logo.png", "certification": "T",
                "collection": {"id": 264, "name": "Ritorno al futuro - Collezione"},
                "metaSchema": 2
              },
              "match": {"status": "MATCHED", "attempts": 1}
            }
          ],
          "shows": [
            {
              "key": "s:tmdb:1399", "localTitle": "Il Trono di Spade", "year": 2011, "addedMs": 2,
              "episodes": [{"file": {"path": "Serie/GoT/S01E01.mkv", "size": 1, "modifiedMs": 1}, "season": 1, "episode": 1}],
              "meta": {
                "tmdbId": 1399, "title": "Il Trono di Spade", "originalTitle": "Game of Thrones",
                "overview": null, "firstAirYear": 2011, "genres": [], "posterPath": "/gp.jpg",
                "backdropPath": "/gb.jpg", "cast": [], "seasons": [], "fetchedMs": 7,
                "logoPath": "/gl.png", "certification": "VM14", "voteAverage": 8.5, "numberOfSeasons": 8,
                "metaSchema": 2
              }
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `the F4 file without the textless backdrop reads with the field set to null`() {
        val lib = decode(f4Text)
        val movie = checkNotNull(lib.movies.single().meta)
        assertNull(movie.textlessBackdropPath)
        assertNull(movie.textlessPosterPath)
        assertEquals(2, movie.metaSchema)
        assertEquals("/logo.png", movie.logoPath)
        assertEquals("/b.jpg", movie.backdropPath)
        assertEquals(264, movie.collection?.id)

        val show = checkNotNull(lib.shows.single().meta)
        assertNull(show.textlessBackdropPath)
        assertNull(show.textlessPosterPath)
        assertEquals(2, show.metaSchema)
        assertEquals("/gl.png", show.logoPath)
        assertEquals(8, show.numberOfSeasons)
    }

    @Test
    fun `JsonLibraryStore loads the F4 file without setting it aside`() = runTest {
        val file = File(tmp.root, "library.json").apply { writeText(f4Text, Charsets.UTF_8) }
        val lib = JsonLibraryStore(file).load()
        assertNotNull(lib)
        assertFalse(File(file.path + ".bad").exists())
        assertNull(lib!!.movies.single().meta!!.textlessBackdropPath)
    }
}
