package it.homecinema.tv.data.smb

import com.hierynomus.mssmb2.SMB2MessageCommandCode
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.common.SMBRuntimeException
import it.homecinema.tv.R
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SmbErrorsTest {
    private fun smb(code: Long) = SMBApiException(code, SMB2MessageCommandCode.SMB2_SESSION_SETUP, "test", null)

    @Test
    fun `status mappings`() {
        assertEquals(R.string.error_login, smbErrorMessage(smb(0xC000006DL)))
        assertEquals(R.string.error_locked, smbErrorMessage(smb(0xC0000234L)))
        assertEquals(R.string.error_blank_password, smbErrorMessage(smb(0xC000006EL)))
        assertEquals(R.string.error_password_expired, smbErrorMessage(smb(0xC0000071L)))
        assertEquals(R.string.error_denied, smbErrorMessage(smb(0xC0000022L)))
        assertEquals(R.string.error_denied_folder, smbErrorMessage(smb(0xC0000022L), stage = SmbStage.FOLDER))
        assertEquals(R.string.error_share, smbErrorMessage(smb(0xC00000CCL)))
        assertEquals(R.string.error_folder, smbErrorMessage(smb(0xC0000034L)))
    }

    @Test
    fun `guest chosen turns refusals into guest refused`() {
        assertEquals(R.string.error_guest_refused, smbErrorMessage(smb(0xC000006DL), guestChosen = true))
        assertEquals(R.string.error_guest_refused, smbErrorMessage(smb(0xC0000072L), guestChosen = true))
        assertEquals(R.string.error_login, smbErrorMessage(smb(0xC0000072L)))
        assertEquals(R.string.error_guest, smbErrorMessage(GuestSessionException()))
    }

    @Test
    fun `walks the cause chain`() {
        assertEquals(R.string.error_locked, smbErrorMessage(SMBRuntimeException(IOException("x", smb(0xC0000234L)))))
        assertEquals(R.string.error_unreachable, smbErrorMessage(IOException("x", ConnectException())))
        assertEquals(R.string.error_host, smbErrorMessage(IOException("x", UnknownHostException())))
    }

    @Test
    fun `timeouts depend on the stage`() {
        assertEquals(R.string.error_unreachable, smbErrorMessage(SocketTimeoutException()))
        assertEquals(R.string.error_slow, smbErrorMessage(SocketTimeoutException(), stage = SmbStage.FOLDER))
        assertEquals(R.string.error_slow, smbErrorMessage(SocketTimeoutException(), stage = SmbStage.SHARES))
    }

    @Test
    fun `listing failures`() {
        assertEquals(R.string.error_shares, smbErrorMessage(IOException("rpc"), stage = SmbStage.SHARES))
        assertEquals(R.string.error_generic, smbErrorMessage(IOException("x")))
    }
}
