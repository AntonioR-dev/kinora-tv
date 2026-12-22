package it.homecinema.tv.ui.explorer

import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.ui.settings.UseFolderAction
import it.homecinema.tv.ui.settings.focusIndex
import it.homecinema.tv.user.model.MediaKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNavTest {

    private fun video(name: String) = RemoteEntry(name, name, false, 1, 1)
    private fun folder(name: String) = RemoteEntry(name, name, true, 0, 1)

    @Test
    fun `up goes back one level and says which child it came from`() {
        val deep = LocalNav().enter("usb").enter("Films").enter("To watch")
        assertEquals(LocalNav("usb", "Films/To watch"), deep)
        val once = deep.up()
        assertEquals(LocalNav("usb", "Films"), once.nav)
        assertEquals("To watch", once.previousChild)
        val twice = once.nav.up()
        assertEquals(LocalNav("usb", ""), twice.nav)
        assertEquals("Films", twice.previousChild)
        val top = twice.nav.up()
        assertEquals(LocalNav(), top.nav)
        assertEquals("usb", top.previousChild)
        assertTrue(top.nav.isVolumeList)
        assertNull(top.nav.up().previousChild)
    }

    @Test
    fun `the focus returns to the child, else goes to the first row`() {
        val names = localListing(listOf(folder("B"), folder("A"), video("a.mkv"))).entries.map { it.name }
        assertEquals(1, focusIndex(names, LocalNav("usb", "B").up().previousChild))
        assertEquals(2, focusIndex(names, "a.mkv"))
        assertEquals(0, focusIndex(names, "gone"))
        assertNull(focusIndex(emptyList(), "B"))
    }

    @Test
    fun `folders come first, each group in natural order`() {
        val listing = localListing(
            listOf(video("Ep 10.mkv"), folder("season 10"), video("Ep 2.mkv"), folder("Season 2")),
        )
        assertEquals(listOf("Season 2", "season 10", "Ep 2.mkv", "Ep 10.mkv"), listing.entries.map { it.name })
        assertEquals(2, listing.summary.folders)
        assertEquals(2, listing.summary.videos)
        assertFalse(listing.capped)
    }

    @Test
    fun `at most 1000 rows are shown and everything is counted`() {
        val listing = localListing((1..1200).map { video("$it.mkv") } + folder("z"))
        assertEquals(1000, listing.entries.size)
        assertEquals("z", listing.entries.first().name)
        assertTrue(listing.capped)
        assertEquals(1, listing.summary.folders)
        assertEquals(1200, listing.summary.videos)
        assertFalse(localListing((1..1000).map { video("$it.mkv") }).capped)
    }

    @Test
    fun `the top button saves, asks first, or does nothing`() {
        val films = LocalSource("usb", "USB", "Films")
        assertEquals(UseFolderAction.SAVE, useLocalFolderAction(null, films))
        assertEquals(UseFolderAction.NONE, useLocalFolderAction(LocalSource("usb", "Other label", "/Films/"), films))
        assertEquals(UseFolderAction.CONFIRM_REPLACE, useLocalFolderAction(LocalSource("usb", "USB", ""), films))
        assertEquals(UseFolderAction.CONFIRM_REPLACE, useLocalFolderAction(LocalSource("sd", "USB", "Films"), films))
        // A volume without a UUID.
        assertEquals(UseFolderAction.NONE, useLocalFolderAction(films, null))
    }

    @Test
    fun `a file is found in the active library only`() {
        fun file(path: String) = FileRef(path, 1, 1)
        val library = Library(
            sourceId = "l-1",
            movies = listOf(MovieItem("m", "M", 2000, files = listOf(file("Films/a.mkv"), file("Films/b.mkv")), addedMs = 0)),
            shows = listOf(ShowItem("s", "S", null, episodes = listOf(EpisodeItem(file("TV/S01E02.mkv"), 1, 2, null)), addedMs = 0)),
        )
        assertEquals(LibraryHit.Movie("m"), libraryHit(library, "l-1", "Films/b.mkv"))
        assertEquals(
            LibraryHit.Episode("s", MediaKeys.episode("s", 1, 2, "TV/S01E02.mkv")),
            libraryHit(library, "l-1", "TV/S01E02.mkv"),
        )
        assertNull(libraryHit(library, "l-1", "Films/c.mkv"))
        assertNull(libraryHit(library, "l-2", "Films/a.mkv"))
        assertNull(libraryHit(null, "l-1", "Films/a.mkv"))
    }

    @Test
    fun `the focused volume keeps the focus, or passes it to its neighbour`() {
        val before = listOf("primary", "A", "B")
        assertEquals("B", volumeFocus(before, listOf("primary", "B"), "B"))
        assertEquals("B", volumeFocus(before, listOf("primary", "B"), "A"))
        assertEquals("A", volumeFocus(before, listOf("primary", "A"), "B"))
        assertEquals(null, volumeFocus(before, emptyList(), "A"))
        assertEquals(null, volumeFocus(before, before, null))
    }
}
