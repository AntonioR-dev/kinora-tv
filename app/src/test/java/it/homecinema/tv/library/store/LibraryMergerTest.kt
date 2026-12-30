package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.RecognizedEpisode
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryMergerTest {
    private val src = "src1"
    private val now = 1_000_000L

    private fun sf(path: String, size: Long = 100, mod: Long = 1) =
        ScannedFile(path, path.substringAfterLast('\\'), size, mod, emptyList())

    private fun movie(title: String, year: Int?, vararg files: ScannedFile, alts: List<String> = emptyList(), tmdb: Int? = null) =
        Recognized.Movie(LibraryKeys.movie(title, year, tmdb), title, year, alts, tmdb, files.toList())

    private fun show(title: String, vararg eps: RecognizedEpisode, alts: List<String> = emptyList()) =
        Recognized.Show(LibraryKeys.show(title), title, null, alts, null, eps.toList())

    private fun ep(file: ScannedFile, season: Int, episode: Int?, end: Int? = null) = RecognizedEpisode(file, season, episode, end)

    private fun walk(failed: List<String> = emptyList()) = failed

    private fun movieMeta(id: Int) = MovieMeta(id, "T$id", null, null, null, null, emptyList(), "/p.jpg", null, emptyList(), null, 9)
    private fun showMeta(id: Int) = ShowMeta(id, "S$id", null, null, null, emptyList(), null, null, emptyList(), emptyList(), 9)
    private fun epMeta(s: Int, e: Int) = EpisodeMeta(s, e, "Title $s x $e", null, null, null)

    private fun prevMovie(key: String, vararg files: FileRef, added: Long = 5, meta: MovieMeta? = null, match: MatchState = MatchState()) =
        MovieItem(key, "old", 2000, listOf("alt"), files.toList(), added, meta, match)

    private fun lib(movies: List<MovieItem> = emptyList(), shows: List<ShowItem> = emptyList(), source: String = src,
                    cache: Map<String, CachedSearch> = emptyMap()) =
        Library(sourceId = source, lastScanMs = 7, movies = movies, shows = shows, searchCache = cache)

    @Test fun `a partial scan keeps the merged titles whose folder was not read`() {
        val key = LibraryKeys.movie("Contact", 1997)
        val old = prevMovie(key, FileRef("a\\x.mkv", 1, 1), FileRef("b\\y.mkv", 1, 1)).copy(
            absorbed = listOf(AbsorbedTitle("m:other:", "Other", paths = listOf("b\\y.mkv"))),
        )
        val recognized = listOf(movie("Contact", 1997, sf("a\\x.mkv")))
        val partial = LibraryMerger.merge(lib(listOf(old)), src, walk(listOf("b")), recognized, now)
        assertEquals(old.absorbed, partial.library.movies.single().absorbed)
        // A full scan builds the list again.
        val full = LibraryMerger.merge(lib(listOf(old)), src, walk(), recognized, now)
        assertTrue(full.library.movies.single().absorbed.isEmpty())
    }

    @Test fun `first scan without a previous library`() {
        val r = LibraryMerger.merge(
            null, src, walk(),
            listOf(movie("Contact", 1997, sf("Contact\\contact.mkv")), show("Series", ep(sf("Series\\a.mkv"), 1, 1))),
            now,
        )
        assertEquals(2, r.added)
        assertEquals(0, r.removed)
        assertEquals(src, r.library.sourceId)
        assertEquals(now, r.library.lastScanMs)
        val m = r.library.movies.single()
        assertEquals(now, m.addedMs)
        assertEquals(MatchStatus.PENDING, m.match.status)
        assertNull(m.meta)
        assertEquals(listOf(FileRef("Contact\\contact.mkv", 100, 1)), m.files)
        val s = r.library.shows.single()
        assertEquals(now, s.addedMs)
        assertEquals(MatchStatus.PENDING, s.match.status)
    }

    @Test fun `same key keeps meta, match and addedMs`() {
        val key = LibraryKeys.movie("Contact", 1997)
        val match = MatchState(MatchStatus.MATCHED, 2, 55L, listOf(1))
        val old = prevMovie(key, FileRef("a\\x.mkv", 1, 1), added = 42, meta = movieMeta(686), match = match)
        val r = LibraryMerger.merge(
            lib(listOf(old)), src, walk(),
            listOf(movie("Contact", 1997, sf("a\\x.mkv", 100, 1), sf("b\\y.mkv"), alts = listOf("Other"))), now,
        )
        val m = r.library.movies.single()
        assertEquals(42L, m.addedMs)
        assertEquals(movieMeta(686), m.meta)
        assertEquals(match, m.match)
        assertEquals(listOf("a\\x.mkv", "b\\y.mkv"), m.files.map { it.path }) // the files are updated
        assertEquals(listOf("Other"), m.altTitles) // titles and alternatives come from the scan
        assertEquals("Contact", m.localTitle)
        assertEquals(0, r.added)
        assertEquals(0, r.removed)
    }

    @Test fun `same path with different size and date updates the FileRef and keeps the metadata`() {
        val key = LibraryKeys.movie("Contact", 1997)
        val old = prevMovie(key, FileRef("a\\x.mkv", 1, 1), meta = movieMeta(1))
        val r = LibraryMerger.merge(lib(listOf(old)), src, walk(), listOf(movie("Contact", 1997, sf("a\\x.mkv", 999, 888))), now)
        val m = r.library.movies.single()
        assertEquals(listOf(FileRef("a\\x.mkv", 999, 888)), m.files)
        assertEquals(movieMeta(1), m.meta)
    }

    @Test fun `episode with the same season and episode pair keeps the meta even if the file changes`() {
        val key = LibraryKeys.show("Series")
        val old = ShowItem(
            key, "Series", null, emptyList(),
            listOf(
                EpisodeItem(FileRef("Series\\old.mkv", 1, 1), 1, 1, null, epMeta(1, 1)),
                EpisodeItem(FileRef("Series\\e2.mkv", 1, 1), 1, 2, null, epMeta(1, 2)),
                EpisodeItem(FileRef("Series\\e3.mkv", 1, 1), 1, 3, null, epMeta(1, 3)),
            ),
            addedMs = 9, meta = showMeta(5), match = MatchState(MatchStatus.MATCHED, 1, 1),
        )
        val r = LibraryMerger.merge(
            lib(shows = listOf(old)), src, walk(),
            listOf(
                show(
                    "Series",
                    ep(sf("Series\\new-name.mkv", 7, 7), 1, 1), // same pair, different file
                    ep(sf("Series\\e2.mkv", 500, 600), 1, 2),     // same path, different size
                    ep(sf("Series\\e4.mkv"), 1, 4),               // new
                    ep(sf("Series\\s2e1.mkv"), 2, 1),             // same episode number but another season
                    ep(sf("Series\\unnumbered.mkv"), 1, null),         // without number
                ),
            ),
            now,
        )
        val s = r.library.shows.single()
        assertEquals(9L, s.addedMs)
        assertEquals(showMeta(5), s.meta)
        assertEquals(MatchStatus.MATCHED, s.match.status)
        val byFile = s.episodes.associateBy { it.file.path }
        assertEquals(epMeta(1, 1), byFile.getValue("Series\\new-name.mkv").meta)
        assertEquals(FileRef("Series\\e2.mkv", 500, 600), byFile.getValue("Series\\e2.mkv").file)
        assertEquals(epMeta(1, 2), byFile.getValue("Series\\e2.mkv").meta)
        assertNull(byFile.getValue("Series\\e4.mkv").meta)
        assertNull(byFile.getValue("Series\\s2e1.mkv").meta)
        assertNull(byFile.getValue("Series\\unnumbered.mkv").meta)
        // episode 3 is gone: it disappears
        assertTrue("Series\\e3.mkv" !in byFile)
        assertEquals(5, s.episodes.size)
        assertEquals(0, r.added)
        assertEquals(0, r.removed)
    }

    @Test fun `item with no files left is removed and counted`() {
        val old1 = prevMovie("m:a:", FileRef("a.mkv", 1, 1))
        val old2 = prevMovie("m:b:", FileRef("b.mkv", 1, 1))
        val oldShow = ShowItem("s:x", "X", null, emptyList(), listOf(EpisodeItem(FileRef("x.mkv", 1, 1), 1, 1, null)), 1)
        val r = LibraryMerger.merge(
            lib(listOf(old1, old2), listOf(oldShow)), src, walk(),
            listOf(Recognized.Movie("m:a:", "A", null, emptyList(), null, listOf(sf("a.mkv")))), now,
        )
        assertEquals(listOf("m:a:"), r.library.movies.map { it.key })
        assertTrue(r.library.shows.isEmpty())
        assertEquals(2, r.removed)
        assertEquals(0, r.added)
    }

    @Test fun `recognized item without files is not added`() {
        val r = LibraryMerger.merge(null, src, walk(), listOf(Recognized.Movie("m:a:", "A", null, emptyList(), null, emptyList())), now)
        assertTrue(r.library.movies.isEmpty())
        assertEquals(0, r.added)
    }

    @Test fun `new item has addedMs equal to nowMs and PENDING state while old ones stay`() {
        val old = prevMovie("m:a:", FileRef("a.mkv", 1, 1), added = 3, match = MatchState(MatchStatus.NOT_FOUND, 4, 9))
        val r = LibraryMerger.merge(
            lib(listOf(old)), src, walk(),
            listOf(
                Recognized.Movie("m:a:", "A", null, emptyList(), null, listOf(sf("a.mkv"))),
                Recognized.Movie("m:n:", "N", null, emptyList(), null, listOf(sf("n.mkv"))),
            ),
            now,
        )
        val byKey = r.library.movies.associateBy { it.key }
        assertEquals(now, byKey.getValue("m:n:").addedMs)
        assertEquals(MatchState(), byKey.getValue("m:n:").match)
        assertEquals(3L, byKey.getValue("m:a:").addedMs)
        assertEquals(MatchStatus.NOT_FOUND, byKey.getValue("m:a:").match.status)
        assertEquals(1, r.added)
    }

    @Test fun `files under a failed folder stay and do not count as removed`() {
        val m = prevMovie("m:a:", FileRef("Movies\\A\\a.mkv", 1, 1), meta = movieMeta(1))
        val other = prevMovie("m:b:", FileRef("Movies\\B\\b.mkv", 1, 1))
        val show = ShowItem(
            "s:x", "X", null, emptyList(),
            listOf(EpisodeItem(FileRef("Series\\X\\Season 1\\e1.mkv", 1, 1), 1, 1, null, epMeta(1, 1))), 8, showMeta(2),
        )
        val r = LibraryMerger.merge(
            lib(listOf(m, other), listOf(show)), src,
            walk(failed = listOf("Movies\\A", "Series/X/Season 1/")), // mixed separators and trailing one
            emptyList(), now,
        )
        assertEquals(listOf(m), r.library.movies) // identical to how it was; B (a folder that was read) is gone
        assertEquals(listOf(show), r.library.shows)
        assertEquals(1, r.removed) // only B
        assertEquals(0, r.added)
    }

    @Test fun `matching against the failed folder is by whole folder and case-insensitive`() {
        val a = prevMovie("m:a:", FileRef("Movies\\A\\a.mkv", 1, 1))
        val sib = prevMovie("m:sib:", FileRef("Movies\\A2\\s.mkv", 1, 1)) // "Movies\A2" is not under "Movies\A"
        val r = LibraryMerger.merge(lib(listOf(a, sib)), src, walk(failed = listOf("movies\\a")), emptyList(), now)
        assertEquals(listOf("m:a:"), r.library.movies.map { it.key })
        assertEquals(1, r.removed)
    }

    @Test fun `item partly under a failed folder merges new files and unread files`() {
        val old = prevMovie("m:a:", FileRef("A\\cd1.mkv", 1, 1), FileRef("A\\Extra\\cd2.mkv", 2, 2), meta = movieMeta(1), added = 11)
        val r = LibraryMerger.merge(
            lib(listOf(old)), src, walk(failed = listOf("A\\Extra")),
            listOf(Recognized.Movie("m:a:", "A", null, emptyList(), null, listOf(sf("A\\cd1.mkv", 50, 60)))), now,
        )
        val m = r.library.movies.single()
        assertEquals(listOf(FileRef("A\\cd1.mkv", 50, 60), FileRef("A\\Extra\\cd2.mkv", 2, 2)), m.files)
        assertEquals(11L, m.addedMs)
        assertEquals(0, r.removed)
    }

    @Test fun `show with episodes in a failed folder keeps them with their meta`() {
        val old = ShowItem(
            "s:series", "Series", null, emptyList(),
            listOf(
                EpisodeItem(FileRef("Series\\S1\\e1.mkv", 1, 1), 1, 1, null, epMeta(1, 1)),
                EpisodeItem(FileRef("Series\\S2\\e1.mkv", 1, 1), 2, 1, null, epMeta(2, 1)),
            ),
            3,
        )
        val r = LibraryMerger.merge(
            lib(shows = listOf(old)), src, walk(failed = listOf("Series\\S2")),
            listOf(show("Series", ep(sf("Series\\S1\\e1.mkv"), 1, 1), ep(sf("Series\\S1\\e2.mkv"), 1, 2))), now,
        )
        val eps = r.library.shows.single().episodes
        assertEquals(3, eps.size)
        assertEquals(epMeta(2, 1), eps.single { it.season == 2 }.meta)
        assertEquals(epMeta(1, 1), eps.single { it.episode == 1 && it.season == 1 }.meta)
        assertEquals(0, r.removed)
    }

    @Test fun `only the failed folders given to the merge keep what was saved`() {
        val kept = prevMovie("m:a:", FileRef("A\\a.mkv", 1, 1))
        val gone = prevMovie("m:b:", FileRef("B\\b.mkv", 1, 1))
        val r = LibraryMerger.merge(lib(listOf(kept, gone)), src, listOf("A"), emptyList(), now)
        assertEquals(listOf(kept), r.library.movies)
        assertTrue(r.library.partialScan)
        assertEquals(1, r.removed)

        val complete = LibraryMerger.merge(r.library, src, emptyList(), emptyList(), now)
        assertTrue(complete.library.movies.isEmpty())
        assertFalse(complete.library.partialScan)
    }

    @Test fun `different sourceId starts from scratch`() {
        val old = prevMovie("m:a:", FileRef("a.mkv", 1, 1), added = 3, meta = movieMeta(1), match = MatchState(MatchStatus.MATCHED, 1, 1))
        val oldOnly = prevMovie("m:old-only:", FileRef("v.mkv", 1, 1))
        val r = LibraryMerger.merge(
            lib(listOf(old, oldOnly), cache = mapOf("k" to CachedSearch(listOf(1), 1))).copy(sourceId = "another"),
            src, walk(failed = listOf("a")), // not even failed folders keep anything from another folder
            listOf(Recognized.Movie("m:a:", "A", null, emptyList(), null, listOf(sf("a.mkv")))), now,
        )
        val m = r.library.movies.single()
        assertEquals(now, m.addedMs)
        assertNull(m.meta)
        assertEquals(MatchStatus.PENDING, m.match.status)
        assertTrue(r.library.searchCache.isEmpty())
        assertEquals(src, r.library.sourceId)
        assertEquals(1, r.added)
        assertEquals(0, r.removed) // the library of another folder is not "removed", it is replaced
    }

    @Test fun `the search cache stays with the same sourceId`() {
        val cache = mapOf("movie|it|a|" to CachedSearch(listOf(1), 5))
        val r = LibraryMerger.merge(lib(cache = cache), src, walk(), emptyList(), now)
        assertEquals(cache, r.library.searchCache)
    }

    @Test fun `duplicate keys in the list are merged into a single item`() {
        val r = LibraryMerger.merge(
            null, src, walk(),
            listOf(
                Recognized.Movie("m:a:", "A", null, listOf("One"), null, listOf(sf("v1\\a.mkv"), sf("v1\\a.mkv"))),
                Recognized.Movie("m:a:", "A bis", 1999, listOf("One", "Two"), null, listOf(sf("v2\\a.mkv"), sf("v1\\a.mkv"))),
                Recognized.Show("s:x", "X", null, emptyList(), null, listOf(ep(sf("x\\1.mkv"), 1, 1))),
                Recognized.Show("s:x", "X", 2020, emptyList(), null, listOf(ep(sf("y\\1.mkv"), 1, 1), ep(sf("x\\1.mkv"), 1, 1))),
            ),
            now,
        )
        val m = r.library.movies.single()
        assertEquals("A", m.localTitle)
        assertEquals(1999, m.year)
        assertEquals(listOf("A bis", "One", "Two"), m.altTitles)
        assertEquals(listOf("v1\\a.mkv", "v2\\a.mkv"), m.files.map { it.path })
        val s = r.library.shows.single()
        assertEquals(2020, s.year)
        assertEquals(listOf("x\\1.mkv", "y\\1.mkv"), s.episodes.map { it.file.path })
        assertEquals(2, r.added)
    }

    @Test fun `movies and shows with similar keys stay separate`() {
        val prevM = prevMovie("m:x:", FileRef("x.mkv", 1, 1))
        val r = LibraryMerger.merge(
            lib(listOf(prevM)), src, walk(),
            listOf(Recognized.Show("s:x", "X", null, emptyList(), null, listOf(ep(sf("x.mkv"), 1, 1)))), now,
        )
        assertTrue(r.library.movies.isEmpty())
        assertEquals(1, r.library.shows.size)
        assertEquals(1, r.added)
        assertEquals(1, r.removed)
    }

    @Test fun `a scan with unread folders marks the library as partial until a complete one`() {
        val partial = LibraryMerger.merge(null, src, walk(failed = listOf("Films")), emptyList(), now).library
        assertTrue(partial.partialScan)
        assertFalse(LibraryMerger.merge(partial, src, walk(), emptyList(), now).library.partialScan)
    }
}
