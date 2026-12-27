package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.smb.LoginValidation
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.profile.ProfileSweep
import it.homecinema.tv.profile.ProfilesFile
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SavedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceLogicTest {
    private fun server(folder: String) = SmbServer("PC", "Video", folder, "me@example.com", "", "secret", false)

    @Test
    fun `a folder is named after its last part, the share's root after the share`() {
        assertEquals("Cinema", folderName(server("Film\\Cinema")))
        assertEquals("Video", folderName(server("")))
    }

    @Test
    fun `labels hold neither the user nor the password`() {
        val path = sourcePath(server("Film\\Cinema"))
        assertEquals("smb://PC/Video/Film/Cinema", path)
        assertEquals("Cinema · PC", sourceLabel(server("Film\\Cinema")))
        assertFalse(path.contains("me@") || path.contains("secret"))
        assertEquals("smb://PC/Video", sourcePath(server("")))
    }

    @Test
    fun `the list focuses the opened row, else the source in use, else the first`() {
        val ids = listOf("a", "b", "c")
        assertEquals(2, sourceListFocus(ids, "c", "b"))
        assertEquals(1, sourceListFocus(ids, null, "b"))
        assertEquals(1, sourceListFocus(ids, "removed", "b"))
        assertEquals(0, sourceListFocus(ids, null, null))
        assertEquals(3, sourceListFocus(ids, ADD_LOCAL, "b"))
        assertEquals(4, sourceListFocus(ids, ADD_SOURCE, "b"))
        assertEquals(1, sourceListFocus(emptyList(), ADD_SOURCE, null))
        // No source: only the two "Add" rows, the local one first.
        assertEquals(0, sourceListFocus(emptyList(), null, null))
    }

    @Test
    fun `the rows of a source depend on who looks and from where`() {
        val all = listOf(SourceAction.USE, SourceAction.CHANGE_FOLDER, SourceAction.VERIFY, SourceAction.REMOVE)
        assertEquals(all, sourceActions(usable = true, guest = false, browsable = false))
        assertEquals(all - SourceAction.REMOVE, sourceActions(usable = true, guest = true, browsable = false))
        assertEquals(all + SourceAction.OPEN, sourceActions(usable = true, guest = false, browsable = true))
        // An entry this version cannot read can still be removed.
        assertEquals(listOf(SourceAction.REMOVE), sourceActions(usable = false, guest = false, browsable = true))
        assertEquals(emptyList<SourceAction>(), sourceActions(usable = false, guest = true, browsable = false))
    }

    @Test
    fun `focus starts on Use, or on Change folder for the source in use`() {
        val actions = sourceActions(usable = true, guest = false, browsable = false)
        assertEquals(SourceAction.USE, sourceActionFocus(actions, inUse = false, last = null))
        assertEquals(SourceAction.CHANGE_FOLDER, sourceActionFocus(actions, inUse = true, last = null))
        assertEquals(SourceAction.VERIFY, sourceActionFocus(actions, inUse = true, last = SourceAction.VERIFY))
        // The "Use" row is disabled once the source is in use.
        assertEquals(SourceAction.CHANGE_FOLDER, sourceActionFocus(actions, inUse = true, last = SourceAction.USE))
        assertNull(sourceActionFocus(emptyList(), inUse = false, last = null))
    }

    private val savedOnPc = listOf(SavedSource("a", "smb", server("Film")))

    @Test
    fun `the guest never starts from a saved login`() {
        // The source in use, "Change folder" and another folder of the same PC.
        for ((sourceId, currentHost) in listOf(null to "PC", "a" to "PC", null to null)) {
            assertEquals(LoginStart.Empty, loginStart(true, "PC", sourceId, "a", currentHost, savedOnPc))
        }
        val fields = LoginFields.forHost("PC", null)
        assertEquals("PC", fields.host)
        assertEquals("", fields.username + fields.password + fields.domain)
        assertNull(LoginValidation.reusablePassword(null, "PC", "me@example.com", ""))
    }

    @Test
    fun `a profile starts from the source asked for, else the one in use, else one on that PC`() {
        assertEquals(LoginStart.Current, loginStart(false, "PC", null, "a", "PC", savedOnPc))
        assertEquals(LoginStart.Current, loginStart(false, "PC", "a", "a", "PC", savedOnPc))
        assertEquals(LoginStart.Saved("b"), loginStart(false, "PC", "b", "a", "PC", savedOnPc))
        assertEquals(LoginStart.Saved("a"), loginStart(false, "PC", null, "n", "NAS", savedOnPc))
        assertEquals(LoginStart.Empty, loginStart(false, "OTHER", null, "a", "PC", savedOnPc))
    }

    @Test
    fun `a removal drops only the removed source's own session`() {
        val removed = server("Film")
        val otherLogin = SmbServer("PC", "Video", "Serie", "someone", "", "other", false)
        assertTrue(dropsSession(removed, removed, current = null))
        assertTrue(dropsSession(removed, removed, current = otherLogin))
        // Shared with the source in use, which may be scanning on it.
        assertFalse(dropsSession(removed, removed, current = server("Serie")))
        assertFalse(dropsSession(otherLogin, removed, current = null))
    }

    @Test
    fun `names are joined as a sentence`() {
        val and = "%1\$s and %2\$s"
        assertEquals("", joinNames(emptyList(), and))
        assertEquals("Giulia", joinNames(listOf("Giulia"), and))
        assertEquals("Giulia and Marco", joinNames(listOf("Giulia", "Marco"), and))
        assertEquals("Anna, Giulia and Marco", joinNames(listOf("Anna", "Giulia", "Marco"), and))
    }

    @Test
    fun `a Plex server has no folder to change, and only a profile can report to it`() {
        val profile = sourceActions(usable = true, guest = false, browsable = false, server = ServerType.PLEX)
        assertEquals(
            listOf(SourceAction.USE, SourceAction.LIBRARIES, SourceAction.REPORT, SourceAction.VERIFY, SourceAction.REMOVE),
            profile,
        )
        val guest = sourceActions(usable = true, guest = true, browsable = false, server = ServerType.PLEX)
        assertEquals(listOf(SourceAction.USE, SourceAction.VERIFY), guest)
        // The source in use: never on the disabled "Use" row.
        assertEquals(SourceAction.LIBRARIES, sourceActionFocus(profile, inUse = true, last = null))
        assertEquals(SourceAction.VERIFY, sourceActionFocus(guest, inUse = true, last = null))
        assertEquals(SourceAction.LIBRARIES, sourceActionFocus(profile, inUse = true, last = SourceAction.CHANGE_FOLDER))
        // Choosing libraries is for profiles only, before the report switch.
        assertEquals(SourceAction.LIBRARIES, profile[profile.indexOf(SourceAction.REPORT) - 1])
        assertFalse(SourceAction.LIBRARIES in guest)
        assertEquals(SourceAction.USE, sourceActionFocus(profile, inUse = false, last = null))
    }

    @Test
    fun `the guest never reports and nothing saved means no`() {
        assertTrue(plexReporting(guest = false, stored = true))
        assertFalse(plexReporting(guest = false, stored = false))
        assertFalse(plexReporting(guest = false, stored = null))
        assertFalse(plexReporting(guest = true, stored = true))
    }

    @Test
    fun `a report setting belongs to one source and one profile`() {
        val first = plexReportKey("p-1", "default")
        val second = plexReportKey("p-1", "p2")
        val other = plexReportKey("p-2", "p2")
        assertTrue(isPlexReportOfSource(first, "p-1") && isPlexReportOfSource(second, "p-1"))
        assertFalse(isPlexReportOfSource(other, "p-1"))
        assertTrue(isPlexReportOfProfile(first, "default"))
        assertTrue(isPlexReportOfProfile(second, "p2") && isPlexReportOfProfile(other, "p2"))
        assertFalse(isPlexReportOfProfile(second, "default"))
        assertFalse(isPlexReportOfProfile(first, "p2"))
        // Seen by the cleanup of deleted profiles.
        val registry = ProfilesFile(nextId = 3)
        assertTrue("p2" in ProfileSweep.orphans(registry, emptyList(), listOf(second)))
    }

    @Test
    fun `a Plex server is shown by name and libraries`() {
        assertEquals("Plex", serverLine(ServerType.PLEX, emptyList()))
        assertEquals("Plex  ·  Films, Shows", serverLine(ServerType.PLEX, listOf("Films", "Shows")))
        assertEquals("Plex", plexName(""))
        assertEquals("Studio", plexName("Studio"))
    }

    @Test
    fun `the sign-in stays while another source uses the account`() {
        fun saved(machine: String, account: String): SavedSource {
            val plex = PlexSource(machine, account, "Server", setOf("1"))
            return SavedSource(plex.id, "plex", null, remote = plex)
        }
        val one = saved("a", "x")
        assertFalse(sharesAccount(one, listOf(one, saved("b", "y"), SavedSource("a", "smb", server("Film")))))
        assertTrue(sharesAccount(one, listOf(one, saved("b", "x"))))
        assertFalse(sharesAccount(SavedSource("a", "smb", server("Film")), listOf(one)))
    }

    @Test
    fun `the notice before using a Plex source says whether the profile reports`() {
        assertEquals(UseNotice.NOT_REPORTING, useNotice(guest = false, reporting = false))
        assertEquals(UseNotice.REPORTING, useNotice(guest = false, reporting = true))
        assertEquals(UseNotice.GUEST, useNotice(guest = true, reporting = false))
        assertEquals(UseNotice.GUEST, useNotice(guest = true, reporting = true))
    }

    @Test
    fun `back from adding plex returns to its row`() {
        assertEquals(4, sourceListFocus(listOf("a", "b"), addServerRow(ServerType.PLEX), "a"))
    }

    @Test
    fun `signing in again is offered for plex to profiles only`() {
        fun actions(guest: Boolean, server: ServerType?) =
            sourceActions(usable = true, guest = guest, browsable = false, server = server, signInExpired = true)
        assertTrue(SourceAction.SIGN_IN in actions(guest = false, server = ServerType.PLEX))
        assertFalse(SourceAction.SIGN_IN in actions(guest = true, server = ServerType.PLEX))
        assertFalse(SourceAction.SIGN_IN in actions(guest = false, server = null))
        assertEquals(SourceAction.SIGN_IN, sourceActionFocus(actions(guest = false, server = ServerType.PLEX), inUse = true, last = null))
    }

    @Test fun aNewAddressIsLookedForOnlyByAProfileForAJellyfinServerThatDoesNotAnswer() {
        fun actions(type: ServerType, guest: Boolean, unreachable: Boolean) =
            sourceActions(usable = true, guest = guest, browsable = false, server = type, unreachable = unreachable)
        assertTrue(SourceAction.ADDRESS in actions(ServerType.JELLYFIN, guest = false, unreachable = true))
        assertFalse(SourceAction.ADDRESS in actions(ServerType.JELLYFIN, guest = false, unreachable = false))
        assertFalse(SourceAction.ADDRESS in actions(ServerType.PLEX, guest = false, unreachable = true))
        assertEquals(
            listOf(SourceAction.USE, SourceAction.VERIFY),
            actions(ServerType.JELLYFIN, guest = true, unreachable = true),
        )
    }
}
