package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.smb.RawShare
import it.homecinema.tv.data.smb.SmbServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorerLogicTest {
    private fun server(host: String = "pc", share: String = "Video", folder: String = "Film", guest: Boolean = false) =
        SmbServer(host, share, folder, if (guest) "" else "u", "", if (guest) "" else "p", guest)

    @Test
    fun `stale requests are discarded`() {
        val ids = RequestIds()
        val first = ids.next()
        assertTrue(ids.isCurrent(first))
        val second = ids.next()
        assertFalse(ids.isCurrent(first))
        assertTrue(ids.isCurrent(second))
        ids.invalidate()
        assertFalse(ids.isCurrent(second))
    }

    private fun cand(share: String = "Video", folder: String = "Film", host: String = "pc", user: String = "u", pass: String = "p", guest: Boolean = false) =
        SmbServer(host, share, folder, if (guest) "" else user, "", if (guest) "" else pass, guest)

    @Test
    fun `first save needs no confirmation`() {
        assertEquals(UseFolderAction.SAVE, useFolderAction(null, cand()))
    }

    @Test
    fun `the saved folder with the same login is the current library folder`() {
        assertEquals(UseFolderAction.NONE, useFolderAction(server(), cand(folder = "film")))
        assertEquals(UseFolderAction.NONE, useFolderAction(server(folder = ""), cand(folder = "")))
    }

    @Test
    fun `same folder with changed credentials is saved without asking`() {
        assertEquals(UseFolderAction.SAVE, useFolderAction(server(), cand(pass = "other")))
        assertEquals(UseFolderAction.SAVE, useFolderAction(server(), cand(user = "x")))
        assertEquals(UseFolderAction.SAVE, useFolderAction(server(), cand(guest = true)))
    }

    @Test
    fun `a different folder asks before replacing`() {
        assertEquals(UseFolderAction.CONFIRM_REPLACE, useFolderAction(server(), cand(folder = "Serie")))
        assertEquals(UseFolderAction.CONFIRM_REPLACE, useFolderAction(server(), cand(host = "other")))
        assertEquals(UseFolderAction.CONFIRM_REPLACE, useFolderAction(server(), cand(share = "Musica")))
    }

    @Test
    fun `no folder action on the share list`() {
        assertEquals(UseFolderAction.NONE, useFolderAction(null, null))
    }

    @Test
    fun `rescan when the source or the credentials change or the library is busy`() {
        val s = server()
        assertTrue(needsRescan(null, s, false, false))
        assertTrue(needsRescan(s, s, true, false))
        assertTrue(needsRescan(s, cand(pass = "new"), false, false))
        assertTrue(needsRescan(s, cand(), false, true))
        assertFalse(needsRescan(s, cand(), false, false))
    }

    @Test
    fun `focus goes back to the child we came from`() {
        val names = listOf("A", "B", "C")
        assertEquals(2, focusIndex(names, "C"))
        assertEquals(0, focusIndex(names, null))
        assertEquals(0, focusIndex(names, "gone"))
        assertNull(focusIndex(emptyList(), "A"))
    }

    @Test
    fun `shares are in natural order`() {
        val sorted = sortedShares(listOf(RawShare("Disk10", 0, ""), RawShare("disk2", 0, ""), RawShare("Video", 0, "x")))
        assertEquals(listOf("disk2", "Disk10", "Video"), sorted.map { it.name })
    }

    @Test
    fun `typed share names are cleaned`() {
        assertEquals("Video", cleanShareName(" \\\\Video/ "))
        assertEquals("", cleanShareName(" / "))
    }

    @Test
    fun `login fields start from the saved login of the same PC only`() {
        val saved = server(host = "pc", guest = false)
        val same = LoginFields.forHost("pc", saved)
        assertEquals("u", same.username)
        assertEquals("", same.password)
        val other = LoginFields.forHost("other", saved)
        assertEquals("", other.username)
        assertFalse(other.guest)
        assertTrue(LoginFields.forHost("pc", server(guest = true)).guest)
    }
}
