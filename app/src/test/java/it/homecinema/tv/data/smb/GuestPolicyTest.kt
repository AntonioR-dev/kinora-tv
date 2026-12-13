package it.homecinema.tv.data.smb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPolicyTest {
    @Test
    fun `guest session rejected only when not chosen`() {
        assertTrue(GuestPolicy.reject(false, true, false))
        assertTrue(GuestPolicy.reject(false, false, true))
        assertFalse(GuestPolicy.reject(false, false, false))
        assertFalse(GuestPolicy.reject(true, true, false))
        assertFalse(GuestPolicy.reject(true, false, true))
        assertFalse(GuestPolicy.reject(true, false, false))
    }

    @Test
    fun `sameAs includes guest`() {
        val a = SmbServer("h", "s", "", "", "", "", guest = true)
        val b = SmbServer("h", "s", "", "", "", "")
        assertFalse(a.sameAs(b))
        assertTrue(a.sameAs(SmbServer("h", "s", "x", "", "", "", guest = true)))
    }

    @Test
    fun `a user named Guest without the guest option is still rejected as a guest session`() {
        // smbj treats the user name "Guest" as a guest login: the guard uses the user's choice, not the name.
        assertTrue(SmbBrowser.credentials(false, "Guest", "", "").isGuest)
        assertTrue(GuestPolicy.reject(chosenGuest = false, sessionGuest = true, sessionAnon = false))
    }

    @Test
    fun `guest fallback only for a chosen guest and the refusal statuses`() {
        assertTrue(GuestFallback.shouldTryAnonymous(true, 0xC000006DL))
        assertTrue(GuestFallback.shouldTryAnonymous(true, 0xC0000072L))
        assertFalse(GuestFallback.shouldTryAnonymous(true, 0xC0000022L))
        assertFalse(GuestFallback.shouldTryAnonymous(false, 0xC000006DL))
        assertFalse(GuestFallback.shouldTryAnonymous(false, 0xC0000072L))
    }
}
