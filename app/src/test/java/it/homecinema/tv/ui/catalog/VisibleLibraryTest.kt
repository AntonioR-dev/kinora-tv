package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.ui.TestResources
import it.homecinema.tv.user.JsonUserStateStore
import it.homecinema.tv.user.alignedWith
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.Hidden
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VisibleLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fmt = formatStringsFrom(File(TestResources.resDir, "values/strings_catalog.xml"))

    private fun movie(
        key: String,
        id: Int?,
        status: MatchStatus = MatchStatus.MATCHED,
        collection: Int? = null,
        absorbed: List<String> = emptyList(),
    ) = MovieItem(
        key, "local $key", 1999, files = listOf(FileRef("$key.mkv", 1, 1)), addedMs = 1,
        meta = id?.let {
            MovieMeta(
                it, "title $key", null, null, "2021-01-01", 90, emptyList(), "/p.jpg", "/b.jpg", emptyList(), null, 1,
                collection = collection?.let { c -> CollectionRef(c, "Saga", null) },
            )
        },
        match = MatchState(if (id == null) MatchStatus.PENDING else status),
        absorbed = absorbed.map { AbsorbedTitle(it, it) },
    )

    private fun show(key: String, id: Int) = ShowItem(
        key, "local $key", null,
        episodes = listOf(EpisodeItem(FileRef("$key-1.mkv", 1, 1), 1, 1, null)), addedMs = 1,
        meta = ShowMeta(id, "title $key", null, null, null, emptyList(), null, "/b.jpg", emptyList(), emptyList(), 1),
        match = MatchState(MatchStatus.MATCHED),
    )

    private fun library(vararg movies: MovieItem, shows: List<ShowItem> = emptyList()) =
        Library(sourceId = "s", movies = movies.toList(), shows = shows)

    private fun hidden(vararg entries: Pair<String, Int?>, at: Long = 1) = entries.associate { (key, id) ->
        val type = if (key.startsWith("s:")) UserMediaType.SHOW else UserMediaType.MOVIE
        key to Hidden(type, id, "saved $key", 2000, at)
    }

    private fun Library.visibleKeys(hidden: Map<String, Hidden>) =
        visibleTo(hidden).let { l -> l.movies.map { it.key } + l.shows.map { it.key } }

    @Test
    fun `hidden by key and by id, a movie and a show of the same id apart`() {
        val lib = library(movie("m:a", 1), movie("m:b", 2), shows = listOf(show("s:x", 1)))
        assertEquals(listOf("m:b", "s:x"), lib.visibleKeys(hidden("m:a" to null)))
        assertEquals(listOf("m:b", "s:x"), lib.visibleKeys(hidden("m:renamed" to 1)))
        assertEquals(listOf("m:a", "m:b"), lib.visibleKeys(hidden("s:x" to 1)))
        assertSame(lib, lib.visibleTo(emptyMap()))
        assertSame(lib, lib.visibleTo(hidden("m:elsewhere" to 99)))
    }

    @Test
    fun `absent from every row of Home, also with a position from the server`() {
        val lib = library(movie("m:a", 1), movie("m:b", 2), shows = listOf(show("s:x", 7)))
        val episode = MediaKeys.episode("s:x", 1, 1, "")
        val user = UserState(
            favorites = mapOf("m:a" to Favorite(UserMediaType.MOVIE, 1, 1), "s:x" to Favorite(UserMediaType.SHOW, 7, 1)),
            progress = mapOf("m:a" to Progress(UserMediaType.MOVIE, "m:a", 1, null, null, 10, 100, 5)),
            watched = mapOf(episode to Watched(UserMediaType.EPISODE, 7, 1, 1, 5)),
            hidden = hidden("m:a" to 1, "s:x" to 7),
        )
        // As Home does with a Jellyfin resume entry: a position of the whole library added to the history.
        val ref = CatalogMapper.movieDetail(lib, "m:a", user)!!.ref
        val withServer = user.copy(
            progress = user.progress + (ref.mediaKey to Progress(UserMediaType.MOVIE, "m:a", 1, null, null, 50, 100, 9)),
        )
        val home = CatalogMapper.home(lib.visibleTo(user.hidden), withServer, 0, fmt)
        assertTrue(home.continueWatching.isEmpty())
        assertEquals(listOf("m:b"), home.movies.map { it.key })
        assertTrue(home.shows.isEmpty())
        assertTrue(home.favorites.isEmpty())
        assertEquals(listOf("m:b"), home.heroPool.map { it.key })
    }

    @Test
    fun `the history and favorites of a hidden title do not pass to a doubtful copy of it`() {
        val doubtShow = show("s:doubt", 7).copy(match = MatchState(MatchStatus.LOW_CONFIDENCE))
        val lib = library(
            movie("m:a", 1, absorbed = listOf("m:old")), movie("m:doubt", 1, MatchStatus.LOW_CONFIDENCE),
            shows = listOf(show("s:x", 7), doubtShow),
        )
        val user = UserState(
            progress = mapOf(
                "m:a" to Progress(UserMediaType.MOVIE, "m:a", 1, null, null, 10, 100, 5),
                "m:old" to Progress(UserMediaType.MOVIE, "m:old", 1, null, null, 10, 100, 4),
                MediaKeys.episode("s:x", 1, 1, "") to
                    Progress(UserMediaType.EPISODE, "s:x", 7, 1, 1, 10, 100, 3),
            ),
            watched = mapOf(MediaKeys.episode("s:x", 1, 1, "") to Watched(UserMediaType.EPISODE, 7, 1, 1, 6)),
            favorites = mapOf(
                "m:old" to Favorite(UserMediaType.MOVIE, 1, 1),
                "s:x" to Favorite(UserMediaType.SHOW, 7, 1),
            ),
            hidden = hidden("m:a" to 1, "s:x" to 7),
        )
        val visible = lib.visibleTo(user.hidden)
        assertEquals(listOf("m:doubt", "s:doubt"), visible.movies.map { it.key } + visible.shows.map { it.key })
        val keys = lib.keysLeftOutOf(visible)
        assertEquals(setOf("m:a", "m:old", "s:x"), keys)
        val home = CatalogMapper.home(visible, user, 0, fmt, keys)
        assertTrue(home.continueWatching.isEmpty())
        assertTrue(home.favorites.isEmpty())
        assertTrue(CatalogMapper.favoriteShowKeys(CatalogMapper.shows(visible), user, keys).isEmpty())
    }

    @Test
    fun `a collection left with one movie becomes that movie`() {
        val lib = library(movie("m:a", 1, collection = 5), movie("m:b", 2, collection = 5))
        val entries = CollectionGrouper.group(CatalogMapper.movies(lib.visibleTo(hidden("m:a" to 1))))
        assertEquals(listOf("m:b"), entries.map { (it as GridEntry.Single).key })
    }

    @Test
    fun `a fix keeps the title hidden and frees the owner of the old id, before the history is aligned`() {
        val fixed = library(movie("m:a", 2), movie("m:real", 1))
        val entry = hidden("m:a" to 1)
        assertEquals(listOf("m:real"), fixed.visibleKeys(entry))
        assertEquals(2, entry.alignedWith(fixed).getValue("m:a").tmdbId)
        assertEquals(2, UserState(hidden = entry).alignedWith(fixed).hidden.getValue("m:a").tmdbId)
        // A reset leaves it unmatched: the id goes, the key still hides it.
        val reset = library(movie("m:a", null), movie("m:real", 2)).copy(droppedIds = mapOf("m:a" to setOf(2)))
        val after = entry.alignedWith(fixed).alignedWith(reset)
        assertEquals(null, after.getValue("m:a").tmdbId)
        assertEquals(listOf("m:real"), reset.visibleKeys(after))
    }

    @Test
    fun `a hidden title merged into another stays hidden, and is shown again in one step`() {
        val merged = library(movie("m:keep", 2, absorbed = listOf("m:old")), movie("m:b", 3))
        val entries = hidden("m:old" to 1, "m:keep" to 2)
        assertEquals(listOf("m:b"), merged.visibleKeys(hidden("m:old" to 1)))
        val rows = hiddenRows(entries, merged)
        assertEquals(listOf(setOf("m:old", "m:keep")), rows.map { it.keys })
        assertEquals(listOf("m:keep", "m:b"), merged.visibleKeys(entries - rows.single().keys))
    }

    @Test
    fun `a doubtful match says nothing about the owner of its id`() {
        val lib = library(movie("m:doubt", 1, MatchStatus.LOW_CONFIDENCE), movie("m:real", 1))
        assertEquals(listOf("m:real"), lib.visibleKeys(hidden("m:doubt" to null)))
        assertEquals(listOf("m:doubt"), lib.visibleKeys(hidden("m:real" to 1)))
    }

    @Test
    fun `the list is last hidden first, with the names of the library and the saved ones for the rest`() {
        val lib = library(movie("m:a", 1), shows = listOf(show("s:x", 7)))
        val entries = hidden("m:a" to 1, at = 1) + hidden("s:x" to 7, at = 3) + hidden("m:gone" to 9, at = 2)
        val rows = hiddenRows(entries, lib)
        assertEquals(listOf("title s:x", "saved m:gone", "title m:a"), rows.map { it.title })
        assertEquals(listOf(true, false, true), rows.map { it.inLibrary })
        assertEquals(2021, rows.last().year)
        // The same title hidden under two keys, with no library that has it: one row.
        val other = hiddenRows(hidden("m:x" to 4, "m:y" to 4), null)
        assertEquals(listOf(setOf("m:x", "m:y")), other.map { it.keys })
    }

    @Test
    fun `hidden by one profile only`() = runBlocking {
        val first = JsonUserStateStore(JsonUserStateStore.fileFor(tmp.root, "p1"))
        val second = JsonUserStateStore(JsonUserStateStore.fileFor(tmp.root, "p2"))
        second.save(UserState(profileId = "p2"))
        first.save(UserState(profileId = "p1", hidden = hidden("m:a" to 1)))
        val lib = library(movie("m:a", 1))
        assertTrue(lib.visibleTo(first.load()!!.hidden).movies.isEmpty())
        assertSame(lib, lib.visibleTo(second.load()!!.hidden))
    }

    @Test
    fun `hiding changes nothing else of the library or of the history`() {
        val entry = hidden("m:a" to 1)
        val state = UserState(hidden = entry)
        val lib = library(movie("m:a", 1))
        assertSame(state, state.alignedWith(lib))
        assertSame(entry, entry.alignedWith(lib))
    }
}
