package it.homecinema.tv.source

import com.hierynomus.mssmb2.SMB2MessageCommandCode
import com.hierynomus.mssmb2.SMBApiException
import it.homecinema.tv.R
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.library.model.RemoteLister
import java.io.IOException
import java.net.ConnectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SmbScanAccessTest {
    private val server = SmbServer("TEST-PC", "Video", "Movies", "testuser", "", "testpass")

    private fun smb(code: Long) =
        IOException("x", SMBApiException(code, SMB2MessageCommandCode.SMB2_CREATE, "test", null))

    @Test
    fun `messages are those of the SMB errors and IO failures are server problems`() {
        val access = SmbScanAccess()
        val errors = listOf(
            smb(0xC000006DL), smb(0xC0000022L), smb(0xC00000CCL), smb(0xC0000034L),
            IOException("x", ConnectException()), IOException("x"),
        )
        for (error in errors) {
            assertEquals(SourceProblem(SourceProblem.Kind.SERVER, smbErrorMessage(error)), access.problem(error))
        }
    }

    @Test
    fun `unexpected failures are OTHER and an unavailable source keeps its reason`() {
        val access = SmbScanAccess()
        assertEquals(
            SourceProblem(SourceProblem.Kind.OTHER, R.string.error_generic),
            access.problem(IllegalStateException()),
        )
        val reason = SourceProblem(SourceProblem.Kind.PERMISSION, R.string.error_denied)
        assertSame(reason, access.problem(SourceUnavailable(reason)))
    }

    @Test
    fun `lists with the login of the source and resolves from the registry`() {
        val lister = RemoteLister { emptyList() }
        var asked: SmbServer? = null
        val access = SmbScanAccess { asked = it; lister }
        val source = SmbSource(server)

        assertSame(access, SourceBackends(LocalBackend({ emptyList() }, { StorageAccess.ASK }), access).scanAccess(source))
        assertSame(lister, access.lister(source))
        assertSame(server, asked)
    }
}
