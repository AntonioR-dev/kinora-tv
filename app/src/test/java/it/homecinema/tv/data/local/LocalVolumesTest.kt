package it.homecinema.tv.data.local

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalVolumesTest {
    private val storage = File("/storage")
    private val primaryDir = File("/storage/emulated/0")
    private val reported = File("/mnt/reported")

    private fun root(sdk: Int, primary: Boolean, uuid: String?, readable: Boolean = true, directory: File? = reported) =
        volumeRootOf(sdk, primary, uuid, { directory }, { primaryDir }, storage) { readable }

    @Test
    fun `from Android 11 the system gives the folder`() {
        assertEquals(reported, root(30, primary = false, uuid = null))
        assertNull(root(30, primary = false, uuid = "AAAA-BBBB", directory = null))
    }

    @Test
    fun `before Android 11 a drive is under storage by its uuid, only if readable`() {
        assertEquals(File("/storage/AAAA-BBBB"), root(28, primary = false, uuid = "AAAA-BBBB"))
        assertNull(root(28, primary = false, uuid = "AAAA-BBBB", readable = false))
        assertNull(root(29, primary = false, uuid = null))
        assertNull(root(29, primary = false, uuid = ".."))
        assertEquals(primaryDir, root(28, primary = true, uuid = null, readable = false))
    }

    @Test
    fun `the id is primary or the uuid, and nothing without one`() {
        assertEquals("primary", volumeIdOf(primary = true, uuid = null))
        assertEquals("AAAA-BBBB", volumeIdOf(primary = false, uuid = "AAAA-BBBB"))
        assertNull(volumeIdOf(primary = false, uuid = null))
    }
}
