package it.homecinema.tv.source

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.jellyfin.JellyfinAccount
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinAuth
import it.homecinema.tv.data.jellyfin.JellyfinHttp
import it.homecinema.tv.data.jellyfin.JellyfinPlayback
import it.homecinema.tv.data.jellyfin.JellyfinResolved
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.jellyfin.JellyfinToken
import it.homecinema.tv.data.jellyfin.jellyfinFileReader
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.segments.Segments
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val SERVER = "secret-server-id"
private const val USER = "secret-user-id"
private const val TOKEN = "secret-token"
private const val HOST = "192.168.7.7"
private const val INFO = "/System/Info/Public"
private const val ME = "/Users/Me"
private const val FILE = "/Items/v1/File"
private const val SEGMENTS = "/MediaSegments/v1"

/** Playing a file of a Jellyfin server: the session, the reader and the data source. All values are invented. */
class JellyfinDataSourceTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private var serverId = SERVER
    private var accepted = TOKEN
    private var serverDown = false
    private var status = 206
    private var meStatus: Int? = null
    private var segmentsStatus: Int? = 200
    private var body: ResponseBody? = null
    private var closedBodies = 0

    /** Run while the server is answering a request for the file. */
    private var whileAsked: (() -> Unit)? = null

    private val net = FakeNet(::reply)
    private val http = JellyfinHttp(fake = net)
    private val store by lazy { JellyfinAccountStore(File(folder.root, "jellyfin/accounts.json"), Box) }
    private val session by lazy { JellyfinSession(http, JellyfinAuth(http), store) { "Test TV" } }
    private val source = JellyfinSource(SERVER, USER, "Secret Server", setOf("1"))
    private val reader by lazy { jellyfinFileReader(session, source, "v1") }
    private val data by lazy { ServerDataSource(reader) }
    private val buffer = ByteArray(16)

    private fun reply(request: Request): FakeNet.Reply {
        val path = request.url.encodedPath
        if (serverDown) throw IOException("failed to connect to $HOST")
        if (path.endsWith(INFO)) return FakeNet.Reply(200, """{"Id":"$serverId","Version":"12.4.0"}""")
        val asked = whileAsked
        if (path.endsWith(FILE) && asked != null) {
            whileAsked = null
            asked()
        }
        val good = request.header("Authorization")!!.contains("Token=\"$accepted\"")
        if (path.endsWith(SEGMENTS)) {
            val answer = segmentsStatus ?: throw IOException("reset by $HOST")
            return FakeNet.Reply(answer, """{"Items":[]}""")
        }
        if (path.endsWith(ME)) return FakeNet.Reply(meStatus ?: if (good) 200 else 401)
        if (path.endsWith("/PlaybackInfo")) {
            return FakeNet.Reply(200, """{"MediaSources":[{"Id":"v1","Size":4},{"Id":"v2","Size":4}]}""")
        }
        val code = if (good) status else 401
        // A 206 gives the range that was asked; for the other statuses the header is fixed.
        val asked206 = request.header("Range")?.removePrefix("bytes=")?.split('-')?.takeIf { code == 206 }
        val first = asked206?.get(0)?.toInt() ?: 0
        val last = asked206?.get(1)?.toIntOrNull() ?: 3
        return FakeNet.Reply(
            code,
            headers = mapOf("Content-Range" to "bytes $first-$last/4"),
            bytes = byteArrayOf(1, 2, 3, 4).copyOfRange(first, last + 1).takeIf { code != 401 },
            stream = body ?: counted().takeIf { code == 401 },
        )
    }

    private fun signIn(address: String = "http://$HOST:8096") = runBlocking {
        store.save(
            JellyfinAccount(SERVER, USER, "device-a", JellyfinToken(TOKEN), listOf(JellyfinAddress.parse(address)!!)),
        )
    }

    /** A body of the given bytes that says when it is closed, or fails as [onRead] does. */
    private fun bodyOf(onRead: (Buffer) -> Long, onClose: () -> Unit = {}) = object : ResponseBody() {
        private val bytes = object : Source {
            override fun read(sink: Buffer, byteCount: Long) = onRead(sink)
            override fun timeout() = Timeout.NONE
            override fun close() = onClose()
        }.buffer()

        override fun contentType(): MediaType? = null
        override fun contentLength() = 4L
        override fun source() = bytes
    }

    private fun counted() = bodyOf({ -1L }) { closedBodies++ }

    /**
     * A [DataSpec] from [position], to the end of the file. Its constructor wants an `android.net.Uri`, which JVM
     * tests do not have, so it is made without it.
     */
    private fun spec(position: Long = 0): DataSpec {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val instance = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val spec = unsafe.getMethod("allocateInstance", Class::class.java).invoke(instance, DataSpec::class.java)
        for ((name, value) in listOf("position" to position, "length" to C.LENGTH_UNSET.toLong())) {
            DataSpec::class.java.getDeclaredField(name).apply { isAccessible = true }.setLong(spec, value)
        }
        return spec as DataSpec
    }

    private fun code(block: () -> Unit = { data.open(spec()) }): Int {
        val error = runCatching(block).exceptionOrNull() as DataSourceException
        assertNull(error.message)
        assertNull(error.cause)
        for (secret in listOf(SERVER, USER, TOKEN, HOST, "Secret Server")) {
            assertFalse("leaks $secret", error.stackTraceToString().contains(secret))
        }
        data.close()
        return error.reason
    }

    private fun paths() = net.requests.map { it.url.encodedPath }

    private fun count(path: String) = paths().count { it == path }

    @Test fun readsARangeWithTheTokenInTheHeaderOnly() {
        signIn("http://$HOST:8096/base")
        assertEquals(4L, data.open(spec()))
        assertEquals(4, data.read(buffer, 0, 16))
        assertEquals(C.RESULT_END_OF_INPUT, data.read(buffer, 0, 16))
        data.close()

        assertEquals(listOf("/base$INFO", "/base$FILE"), paths())
        val file = net.requests.last()
        assertEquals("bytes=0-", file.header("Range"))
        assertEquals("identity", file.header("Accept-Encoding"))
        assertTrue(file.header("Authorization")!!.contains("Token=\"$TOKEN\""))
        assertFalse(file.url.toString().contains(TOKEN))
        assertNull(file.url.query)
    }

    @Test fun readsFromTheMiddleAndByLength() {
        signIn()
        assertEquals(2L, data.open(spec(2)))
        assertEquals(2, data.read(buffer, 0, 16))
        assertEquals(listOf<Byte>(3, 4), buffer.take(2))
        data.close()
        assertEquals("bytes=2-", net.requests.last().header("Range"))
        assertEquals(listOf<Byte>(2, 3), reader.readFully(1, 2).toList())
        assertEquals("bytes=1-2", net.requests.last().header("Range"))
    }

    @Test fun errorCodes() {
        signIn()
        val expected = mapOf(
            404 to PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            403 to PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            416 to PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            500 to PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        for ((answer, error) in expected) {
            status = answer
            assertEquals(error, code())
            assertFalse(reader.serverLost)
        }
    }

    @Test fun aServerThatIsNotThereIsLost() {
        signIn()
        for (answer in listOf(502, 503, 504)) {
            status = answer
            assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code())
            assertTrue(reader.serverLost)
        }
        status = 206
        data.open(spec())
        assertFalse(reader.serverLost)
        data.close()
        serverDown = true
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code())
        assertTrue(reader.serverLost)
    }

    @Test fun aConnectionCutWhileReadingIsALostServer() {
        signIn()
        body = bodyOf({ throw IOException("reset by $HOST") })
        data.open(spec())
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code { data.read(buffer, 0, 4) })
        assertTrue(reader.serverLost)
    }

    @Test fun anotherServerAtTheAddressGetsNoToken() {
        signIn()
        serverId = "someone-else"
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code())
        assertTrue(net.requests.all { it.header("Authorization") == null })
    }

    @Test fun anAddressOutsideTheHomeIsNeverAsked() {
        signIn("http://203.0.113.5:8096")
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code())
        assertEquals(emptyList<String>(), paths())
    }

    @Test fun anExpiredSignInIsConfirmedOnce() {
        signIn()
        accepted = "another"
        assertEquals(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, code())
        assertEquals(1, count(FILE))
        assertEquals(1, count(ME))
        assertEquals(1, closedBodies)
    }

    @Test fun aRefusalWithAGoodSignInIsNotRetried() {
        signIn()
        status = 401
        assertEquals(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, code())
        assertEquals(1, count(FILE))
        assertEquals(1, count(ME))
    }

    @Test fun whatElseTheConfirmationSaysIsReportedAsItself() {
        signIn()
        status = 401
        meStatus = 403
        assertEquals(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, code())
        assertFalse(reader.serverLost)
        meStatus = 503
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, code())
        assertTrue(reader.serverLost)
    }

    @Test fun signingInAgainWhileTheFileIsAskedRetriesWithTheNewToken() {
        signIn()
        whileAsked = {
            runBlocking {
                session.save(
                    JellyfinAccount(
                        SERVER, USER, "device-a", JellyfinToken("new-token"),
                        listOf(JellyfinAddress.parse("http://$HOST:8096")!!),
                    ),
                )
            }
            accepted = "new-token"
        }
        assertEquals(4L, data.open(spec()))
        data.close()
        assertEquals(2, count(FILE))
        assertEquals(0, count(ME))
    }

    @Test fun anHttpsSignInStaysOnHttps() {
        signIn("https://$HOST:8920")
        data.open(spec())
        data.close()
        serverDown = true
        code()
        assertTrue(net.requests.all { it.url.isHttps })
    }

    @Test fun aFailedSegmentRequestLeavesTheConnectionOfPlayback() {
        signIn()
        reader.readFully(0, 4)
        assertEquals(Segments(), runBlocking { serverSegments(session, source, "v1") })
        for (answer in listOf(500, 401, null)) {
            segmentsStatus = answer
            assertNull(runBlocking { serverSegments(session, source, "v1") })
            reader.readFully(0, 4)
        }
        // Asked once each time, and the server was not checked again.
        assertEquals(4, count(SEGMENTS))
        assertEquals(1, count(INFO))
        assertEquals(0, count(ME))
    }

    @Test fun eachFileResolvedIsTheOneStreamedAndTheServerIsToldNothing() {
        signIn()
        val playback = JellyfinPlayback { from, path, query -> session.request(from, path, query) }
        // As an episode and then the next one.
        for (path in listOf("jellyfin/item1/v1/One.mkv", "jellyfin/item2/v2/Two.mkv")) {
            val resolved = runBlocking { playback.resolve(source, path) }
            val file = (resolved as JellyfinResolved.Ready).file
            jellyfinFileReader(session, source, file.id).readFully(0, 4)
        }

        assertEquals(
            listOf(INFO, "/Items/item1/PlaybackInfo", FILE, "/Items/item2/PlaybackInfo", "/Items/v2/File"),
            paths(),
        )
        assertTrue(net.requests.all { it.method == "GET" })
    }
}
