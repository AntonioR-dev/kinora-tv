package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.store.JsonMetaCacheStore
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MetaLanguageCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private val matched = MatchState(MatchStatus.MATCHED, 1, 5)

    private fun movie(id: Int, language: String?, schema: Int = MetaSchema.CURRENT) = MovieItem(
        "m$id", "Movie $id", null, emptyList(), listOf(FileRef("/$id.mkv", 1, 1)), 100,
        meta = MovieMeta(id, "$language $id", null, null, null, null, emptyList(), null, null, emptyList(), null, 1,
            metaSchema = schema, metaLanguage = language),
        match = matched,
    )

    private fun show(id: Int, language: String, episodes: Int) = ShowItem(
        "s$id", "Show $id", null, emptyList(),
        (1..episodes).map { e ->
            EpisodeItem(FileRef("/$id/$e.mkv", 1, 1), 1, e, null, EpisodeMeta(1, e, "$language E$e", null, null, null))
        },
        100,
        meta = ShowMeta(id, "$language $id", null, null, null, emptyList(), null, null, emptyList(), emptyList(), 1,
            metaSchema = MetaSchema.CURRENT, metaLanguage = language),
        match = matched,
    )

    private fun lib(movies: List<MovieItem> = emptyList(), shows: List<ShowItem> = emptyList()) =
        Library(sourceId = "src", movies = movies, shows = shows)

    @Test fun `snapshot keeps only the language and the current schema`() {
        val library = lib(listOf(movie(1, "en-US"), movie(2, "it-IT"), movie(3, "en-US", schema = 1), movie(4, null)))
        assertEquals(setOf(1), MetaLanguageCache.snapshot(library, "en-US").movies.keys)
        // Unlabelled metadata predate the setting: Italian.
        assertEquals(setOf(2, 4), MetaLanguageCache.snapshot(library, "it-IT").movies.keys)
    }

    @Test fun `swap changes only the metadata`() {
        val italian = lib(listOf(movie(1, "it-IT")), listOf(show(5, "it-IT", 2)))
        val english = lib(listOf(movie(1, "en-US")), listOf(show(5, "en-US", 2)))
        val swapped = MetaLanguageCache.swap(italian, MetaLanguageCache.snapshot(english, "en-US"))
        assertEquals(english, swapped)
    }

    @Test fun `a show with an episode the cache never saw is left whole`() {
        val cache = MetaLanguageCache.snapshot(lib(shows = listOf(show(5, "en-US", 2))), "en-US")
        val library = lib(shows = listOf(show(5, "it-IT", 3)))
        assertEquals(library, MetaLanguageCache.swap(library, cache))
    }

    @Test fun `merge keeps older titles and drops those no longer in the library`() {
        val both = lib(listOf(movie(1, "en-US"), movie(2, "en-US")), listOf(show(5, "en-US", 2)))
        val old = MetaLanguageCache.snapshot(both, "en-US")
        val now = lib(listOf(movie(1, "en-US")), listOf(show(5, "en-US", 1)))
        val merged = MetaLanguageCache.merge(old, MetaLanguageCache.snapshot(now, "en-US"), now)
        assertEquals(setOf(1), merged.movies.keys)
        assertEquals(2, merged.shows[5]!!.episodes.size)
    }

    @Test fun `the store round trips and ignores what it cannot use`() = runTest {
        val dir = File(folder.root, "library")
        val store = JsonMetaCacheStore(dir)
        val cache = MetaLanguageCache.snapshot(lib(listOf(movie(1, "en-US")), listOf(show(5, "en-US", 1))), "en-US")
        assertNull(store.load("en-US"))
        store.update("en-US") { cache }
        assertEquals(cache, store.load("en-US"))
        assertEquals(listOf("meta-en-US.json"), dir.list()!!.toList())

        File(dir, "meta-it-IT.json").writeText(File(dir, "meta-en-US.json").readText())
        assertNull("another language", store.load("it-IT"))
        File(dir, "meta-en-US.json").writeText("{")
        assertNull("corrupt", store.load("en-US"))
        store.update("../x") { cache }
        store.clear()
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }
}
