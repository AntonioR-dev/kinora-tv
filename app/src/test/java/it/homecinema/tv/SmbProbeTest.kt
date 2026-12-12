package it.homecinema.tv

import com.hierynomus.smbj.SMBClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Manual diagnostic, no credentials: it only negotiates with the server.
 * Enabled with SMB_PROBE_HOST=address ./gradlew testDebugUnitTest --rerun-tasks
 */
class SmbProbeTest {
    @Test
    fun negotiate() {
        val host = System.getenv("SMB_PROBE_HOST")
        assumeTrue(!host.isNullOrBlank())
        SMBClient().use { client ->
            client.connect(host).use { connection ->
                val context = connection.connectionContext
                val protocol = connection.negotiatedProtocol
                println("PROBE dialect=${protocol.dialect} maxRead=${protocol.maxReadSize}")
                println("PROBE serverRequiresSigning=${context.isServerRequiresSigning}")
                println("PROBE serverSigningEnabled=${context.isServerSigningEnabled}")
            }
        }
    }
}
