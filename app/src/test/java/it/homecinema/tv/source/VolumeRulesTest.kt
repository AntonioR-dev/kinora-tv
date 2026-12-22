package it.homecinema.tv.source

import android.content.Intent
import it.homecinema.tv.data.local.OpenFileGuard
import it.homecinema.tv.data.local.VolumeChange
import it.homecinema.tv.data.local.volumeChangeOf
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.library.model.ScanStatus
import java.io.Closeable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeRulesTest {
    private val drive = LocalSource("AAAA-BBBB", "USB", "Video")
    private val gone = change(Intent.ACTION_MEDIA_EJECT)
    private val back = change(Intent.ACTION_MEDIA_MOUNTED)
    private val missing = ScanStatus.Offline(0L, 0, SourceProblem.Kind.DRIVE_MISSING)

    private fun change(action: String, path: String = "/storage/AAAA-BBBB") = volumeChangeOf(action, path)!!

    @Test
    fun `every removal action means gone, mounting means mounted`() {
        for (action in listOf(
            Intent.ACTION_MEDIA_EJECT,
            Intent.ACTION_MEDIA_UNMOUNTED,
            Intent.ACTION_MEDIA_REMOVED,
            Intent.ACTION_MEDIA_BAD_REMOVAL,
        )) {
            assertEquals(action, VolumeChange.Kind.GONE, change(action).kind)
        }
        assertEquals(VolumeChange.Kind.MOUNTED, back.kind)
    }

    @Test
    fun `other broadcasts, and one that names no volume, mean nothing`() {
        assertNull(volumeChangeOf(Intent.ACTION_MEDIA_CHECKING, "/storage/AAAA-BBBB"))
        assertNull(volumeChangeOf(null, "/storage/AAAA-BBBB"))
        assertNull(volumeChangeOf(Intent.ACTION_MEDIA_EJECT, null))
    }

    @Test
    fun `a volume is recognised by id, by mount point, or as the primary one`() {
        assertTrue(gone.matches("AAAA-BBBB"))
        assertFalse(gone.matches("CCCC-DDDD"))
        assertFalse(gone.matches("primary"))
        // Without an id the key of a volume is its mount point.
        assertTrue(change(Intent.ACTION_MEDIA_EJECT, "/storage/usbdisk/").matches("/storage/usbdisk"))
        assertTrue(volumeChangeOf(Intent.ACTION_MEDIA_EJECT, null, uuid = "AAAA-BBBB")!!.matches("AAAA-BBBB"))
        val primary = volumeChangeOf(Intent.ACTION_MEDIA_UNMOUNTED, "/storage/emulated/0", primary = true)!!
        assertTrue(primary.matches("primary"))
        assertFalse(primary.matches("AAAA-BBBB"))
    }

    @Test
    fun `removal refreshes the source on that drive until it is known to be missing`() {
        assertTrue(refreshesLibrary(gone, drive, ScanStatus.Scanning(3)))
        assertTrue(refreshesLibrary(gone, drive, ScanStatus.Idle))
        assertTrue(refreshesLibrary(gone, drive, ScanStatus.Offline(0L, 0, SourceProblem.Kind.OTHER)))
        assertFalse("a repeated event", refreshesLibrary(gone, drive, missing))
    }

    @Test
    fun `mounting refreshes the source on that drive`() {
        assertTrue(refreshesLibrary(back, drive, missing))
        assertTrue(refreshesLibrary(back, drive, ScanStatus.Idle))
    }

    @Test
    fun `other sources are left alone`() {
        val network = SmbSource(SmbServer("test-pc", "video", "", "u", "", "p"))
        for (event in listOf(gone, back)) {
            assertFalse(refreshesLibrary(event, null, ScanStatus.Idle))
            assertFalse(refreshesLibrary(event, network, ScanStatus.Idle))
            assertFalse(refreshesLibrary(event, LocalSource("CCCC-DDDD", "Other", ""), ScanStatus.Idle))
        }
    }

    @Test
    fun `only the removal of its own volume closes what is being read`() {
        assertTrue(removes(gone, "AAAA-BBBB"))
        assertFalse(removes(back, "AAAA-BBBB"))
        assertFalse(removes(gone, "CCCC-DDDD"))
    }

    @Test
    fun `the drive is missing only if the volumes say so`() {
        assertFalse(driveMissing(drive, listOf("primary", "AAAA-BBBB")))
        assertTrue(driveMissing(drive, listOf("primary")))
        assertFalse("volumes unreadable", driveMissing(drive, null))
    }

    @Test
    fun `a guarded file is closed at once, and nothing is opened afterwards`() {
        var closed = 0
        val guard = OpenFileGuard()
        assertTrue(guard.hold(Closeable { closed++ }))
        guard.close()
        guard.close()
        assertEquals(1, closed)
        assertFalse(guard.hold(Closeable { closed++ }))
    }
}
