package it.homecinema.tv.data.smb

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.common.SMBRuntimeException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException

class SmbRetryPolicyTest {
    private fun smb(status: NtStatus) =
        SMBApiException(status.value, SMB2MessageCommandCode.SMB2_QUERY_DIRECTORY, "test", null)

    @Test
    fun `retries when a used session expired or dropped`() {
        listOf(
            NtStatus.STATUS_USER_SESSION_DELETED,
            NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
            NtStatus.STATUS_NETWORK_NAME_DELETED,
            NtStatus.STATUS_CONNECTION_DISCONNECTED,
        ).forEach { assertTrue(it.name, SmbRetryPolicy.shouldRetry(smb(it), true)) }
        assertTrue(SmbRetryPolicy.shouldRetry(IOException("reset"), true))
    }

    @Test
    fun `never repeats a failed login or a refusal`() {
        listOf(
            NtStatus.STATUS_LOGON_FAILURE,
            NtStatus.STATUS_ACCESS_DENIED,
            NtStatus.STATUS_BAD_NETWORK_NAME,
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
        ).forEach { assertFalse(it.name, SmbRetryPolicy.shouldRetry(smb(it), true)) }
        assertFalse(SmbRetryPolicy.shouldRetry(GuestSessionException(), true))
    }

    @Test
    fun `a new connection is never retried automatically`() {
        assertFalse(SmbRetryPolicy.shouldRetry(IOException("x"), false))
        assertFalse(SmbRetryPolicy.shouldRetry(smb(NtStatus.STATUS_USER_SESSION_DELETED), false))
    }

    @Test
    fun `a scan drops the connection only when it does not answer`() {
        val timeout = SMBRuntimeException(TransportException(TimeoutException()))
        assertTrue(SmbRetryPolicy.shouldAbortAfterScanError(timeout))
        assertTrue(SmbRetryPolicy.shouldAbortAfterScanError(TransportException("broken pipe")))
        assertFalse(SmbRetryPolicy.shouldAbortAfterScanError(smb(NtStatus.STATUS_LOGON_FAILURE)))
        assertFalse(SmbRetryPolicy.shouldAbortAfterScanError(smb(NtStatus.STATUS_ACCESS_DENIED)))
        assertFalse(SmbRetryPolicy.shouldAbortAfterScanError(GuestSessionException()))
        assertFalse(SmbRetryPolicy.shouldAbortAfterScanError(IllegalStateException()))
    }

    @Test
    fun `a cancelled request never drops the connection`() {
        val cancelled = SMBRuntimeException(TransportException(InterruptedException()))
        assertFalse(SmbRetryPolicy.shouldRetry(cancelled, true))
        assertFalse(SmbRetryPolicy.shouldAbortAfterScanError(cancelled))
        assertFalse(SmbRetryPolicy.shouldRetry(InterruptedIOException(), true))
        // A socket timeout is not a cancellation: it is retried.
        assertTrue(SmbRetryPolicy.shouldRetry(SocketTimeoutException(), true))
    }

    @Test
    fun `reconnects only after a long idle with no open file`() {
        val limit = SmbRetryPolicy.IDLE_RECONNECT_MS
        assertFalse(SmbRetryPolicy.shouldReconnectIdle(limit, openFiles = 0))
        assertTrue(SmbRetryPolicy.shouldReconnectIdle(limit + 1, openFiles = 0))
        assertFalse(SmbRetryPolicy.shouldReconnectIdle(limit * 100, openFiles = 1))
    }
}
