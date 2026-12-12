package it.homecinema.tv.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbPathsTest {
    @Test
    fun `cleans the host`() {
        assertEquals("192.168.0.10", SmbPaths.host("  smb://192.168.0.10/share "))
        assertEquals("NAS", SmbPaths.host("\\\\NAS\\video"))
    }

    @Test
    fun `normalises folders`() {
        assertEquals("a\\b c", SmbPaths.folder("/a//b c/"))
        assertEquals("a", SmbPaths.folder("..\\a\\."))
        assertEquals("", SmbPaths.folder("  "))
    }

    @Test
    fun `joins and goes up`() {
        assertEquals("x", SmbPaths.join("", "x"))
        assertEquals("a\\x", SmbPaths.join("a", "x"))
        assertEquals("a", SmbPaths.parent("a\\x"))
        assertEquals("", SmbPaths.parent("a"))
    }

    @Test
    fun `recognises video files`() {
        assertTrue(SmbPaths.isVideo("Movie.MKV"))
        assertFalse(SmbPaths.isVideo("Movie.it.srt"))
        assertFalse(SmbPaths.isVideo("mkv"))
    }
}
