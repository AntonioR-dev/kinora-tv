package it.homecinema.tv.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbExplorerLogicTest {
    private fun share(n: String, t: Long) = RawShare(n, t, "")

    @Test
    fun `share filter keeps only disk shares`() {
        val raw = listOf(
            share("Video", 0), share("IPC$", 0x80000003L), share("C$", 0x80000000L),
            share("Printer", 1), share("Hidden$", 0), share("Docs", 0),
        )
        assertEquals(listOf("Video", "Docs"), ShareFilter.visible(raw).map { it.name })
    }

    @Test
    fun `sort is natural and case insensitive`() {
        val sorted = listOf("Ep 10", "ep 2", "Ep 1", "alpha", "Beta", "S01E02", "S01E10").sortedWith(ExplorerSort)
        assertEquals(listOf("alpha", "Beta", "Ep 1", "ep 2", "Ep 10", "S01E02", "S01E10"), sorted)
    }

    @Test
    fun `sort normalizes accents and ties on raw name`() {
        val nfd = "éa" // decomposed
        val nfc = "éa"
        assertTrue(ExplorerSort.compare(nfd, nfc) != 0) // raw tie-break keeps a total order
        assertEquals(0, ExplorerSort.compare("a", "a"))
        assertTrue(ExplorerSort.compare("A", "a") < 0)
        assertTrue(ExplorerSort.compare("a01", "a1") != 0)
        assertTrue(ExplorerSort.compare("a2", "a10") < 0)
    }

    @Test
    fun `breadcrumb`() {
        assertEquals(listOf("PC"), Breadcrumb.of("PC", null, ""))
        assertEquals(listOf("PC", "Video"), Breadcrumb.of("PC", "Video", ""))
        assertEquals(listOf("PC", "Video", "Film", "2020"), Breadcrumb.of("PC", "Video", "Film\\2020"))
    }

    @Test
    fun `navigation`() {
        var nav = ExplorerNav()
        assertTrue(nav.isShareList); assertFalse(nav.canUseFolder)
        nav = nav.enter("Video")
        assertFalse(nav.isShareList); assertTrue(nav.canUseFolder)
        nav = nav.enter("Film").enter("2020")
        assertEquals("Film\\2020", nav.path)
        val up1 = nav.up()
        assertEquals("Film", up1.nav.path); assertEquals("2020", up1.previousChild)
        val up2 = up1.nav.up()
        assertEquals("", up2.nav.path); assertEquals("Film", up2.previousChild)
        val up3 = up2.nav.up()
        assertTrue(up3.nav.isShareList); assertEquals("Video", up3.previousChild)
        val up4 = up3.nav.up()
        assertTrue(up4.nav.isShareList); assertNull(up4.previousChild)
    }

    @Test
    fun `current source is case insensitive`() {
        val saved = SmbServer("PC", "Video", "Film\\2020", "u", "", "p")
        assertTrue(isCurrentSource(saved, "pc", "video", "film\\2020"))
        assertTrue(isCurrentSource(saved, "PC", "Video", "Film/2020"))
        assertFalse(isCurrentSource(saved, "PC", "Video", "Film"))
        assertFalse(isCurrentSource(saved, "PC", "Other", "Film\\2020"))
        assertFalse(isCurrentSource(null, "PC", "Video", ""))
    }

    @Test
    fun `folder cap`() {
        assertFalse(FolderCap.isCapped(1000)); assertTrue(FolderCap.isCapped(1001))
        assertEquals(1000, FolderCap.apply(List(1500) { it }).size)
        assertEquals(3, FolderCap.apply(listOf(1, 2, 3)).size)
    }
}
