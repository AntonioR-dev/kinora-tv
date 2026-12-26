package it.homecinema.tv.source

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.plex.ADDRESS
import it.homecinema.tv.data.plex.ACCOUNT
import it.homecinema.tv.data.plex.AccountToken
import it.homecinema.tv.data.plex.CLIENT
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.data.plex.MACHINE
import it.homecinema.tv.data.plex.PlexAccount
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.data.plex.PlexAuth
import it.homecinema.tv.data.plex.plexFileReader
import it.homecinema.tv.data.plex.PlexHttp
import it.homecinema.tv.data.plex.PlexSession
import it.homecinema.tv.data.plex.TOKEN
import it.homecinema.tv.data.plex.assertNoSecret
import it.homecinema.tv.data.plex.connection
import it.homecinema.tv.data.plex.identity
import it.homecinema.tv.data.plex.offline
import it.homecinema.tv.data.plex.resources
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlexDataSourceTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private var serverDown = false
    private var status = 206
    private var body: ResponseBody? = null

    private val net = FakeNet { request ->
        when {
            request.url.host == "clients.plex.tv" -> FakeNet.Reply(200, resources(connection(ADDRESS)))
            serverDown -> offline()
            request.url.encodedPath == "/identity" -> FakeNet.Reply(200, identity())
            else -> FakeNet.Reply(
                status,
                headers = mapOf("Content-Range" to "bytes 0-3/4"),
                bytes = byteArrayOf(1, 2, 3, 4),
                stream = body,
            )
        }
    }
    private val http = PlexHttp(fake = net)
    private val store by lazy { PlexAccountStore(File(folder.root, "accounts.json"), Box) }
    private val session by lazy { PlexSession(http, PlexAuth(http), store) }
    private val source = PlexSource(MACHINE, ACCOUNT, "Secret Server", setOf("1"))
    private val reader by lazy { plexFileReader(session, source, "/library/parts/1/1/a.mkv") { null } }
    private val data by lazy { ServerDataSource(reader) }
    private val buffer = ByteArray(16)

    @Before fun signIn() = runBlocking {
        store.save(PlexAccount(ACCOUNT, CLIENT, AccountToken(TOKEN), emptyList()))
    }

    /**
     * A [DataSpec] from the start of a file, to its end. Its constructor wants an `android.net.Uri`, which JVM
     * tests do not have, so it is made without it.
     */
    private fun spec(): DataSpec {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val instance = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val spec = unsafe.getMethod("allocateInstance", Class::class.java).invoke(instance, DataSpec::class.java)
        DataSpec::class.java.getDeclaredField("length").apply { isAccessible = true }
            .setLong(spec, C.LENGTH_UNSET.toLong())
        return spec as DataSpec
    }

    private fun code(block: () -> Unit): Int {
        val error = runCatching(block).exceptionOrNull() as DataSourceException
        assertNull(error.message)
        assertNull(error.cause)
        assertNoSecret(error)
        return error.reason
    }

    @Test fun readsToTheEnd() {
        assertEquals(4L, data.open(spec()))
        assertEquals(0, data.read(buffer, 0, 0))
        assertEquals(4, data.read(buffer, 0, 16))
        assertEquals(C.RESULT_END_OF_INPUT, data.read(buffer, 0, 16))
        data.close()
        data.close()
    }

    @Test fun aClosedSourceReadsNothing() {
        data.open(spec())
        data.close()
        assertEquals(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, code { data.read(buffer, 0, 1) })
    }

    @Test fun errorCodes() {
        val expected = mapOf(
            404 to PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            401 to PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            416 to PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            500 to PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        for ((answer, error) in expected) {
            status = answer
            assertEquals(error, code { data.open(spec()) })
            data.close()
        }
        serverDown = true
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code { data.open(spec()) })
        data.close()
    }

    @Test fun closedWhileReading() {
        // As a socket whose call is cancelled from another thread.
        body = object : ResponseBody() {
            private val bytes = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    reader.close()
                    throw IOException("Canceled $ADDRESS")
                }

                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }.buffer()

            override fun contentType(): MediaType? = null
            override fun contentLength() = 4L
            override fun source() = bytes
        }
        data.open(spec())
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code { data.read(buffer, 0, 4) })
        assertFalse(reader.serverLost)
        data.close()
    }
}
