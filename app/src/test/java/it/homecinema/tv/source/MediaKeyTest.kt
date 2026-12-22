package it.homecinema.tv.source

import it.homecinema.tv.data.smb.SmbServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MediaKeyTest {
    private fun source(folder: String) =
        SmbSource(SmbServer(host = "TEST-PC", share = "VIDEO", folder = folder, username = "u", domain = "", password = "p"))

    @Test
    fun `the same path in two sources gives two keys`() {
        assertNotEquals(mediaKeyOf(source("MOVIES"), "a\\film.mkv"), mediaKeyOf(source("OTHER"), "a\\film.mkv"))
    }

    @Test
    fun `the same source and path give the same key`() {
        assertEquals(mediaKeyOf(source("MOVIES"), "a\\film.mkv"), mediaKeyOf(source("MOVIES"), "a\\film.mkv"))
    }

    @Test
    fun `two files of one source give two keys`() {
        assertNotEquals(mediaKeyOf(source("MOVIES"), "a\\film.mkv"), mediaKeyOf(source("MOVIES"), "a\\Film.mkv"))
    }
}
