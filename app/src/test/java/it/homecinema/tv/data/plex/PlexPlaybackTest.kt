package it.homecinema.tv.data.plex

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.data.server.RangeReadException
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.segments.SkipKind
import it.homecinema.tv.segments.SkipRange
import it.homecinema.tv.segments.offeredSkips
import it.homecinema.tv.source.PlexSource
import java.io.File
import java.io.InterruptedIOException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlexPlaybackTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private val content = ByteArray(100) { it.toByte() }
    private var partKey = "/library/parts/7/111/Secret%20Film.mkv"
    private var partId = "7"
    private var decision = """"generalDecisionCode":1000,"directPlayDecisionCode":1000"""
    private var accepted = SERVER_TOKEN
    private var listed = SERVER_TOKEN
    private var serverDown = false
    private var ignoreRange = false
    private var fileStatus: Int? = null
    private var decisionStatus = 200
    private var cutShort = false
    private var cloudDown = false
    private var resumePoint = ""

    private val net = FakeNet { answer(it) }
    private val http = PlexHttp(fake = net)
    private val store by lazy { PlexAccountStore(File(folder.root, "accounts.json"), Box) }
    private val session by lazy { PlexSession(http, PlexAuth(http), store) }
    private val source = PlexSource(MACHINE, ACCOUNT, "Secret Server", setOf("1"))
    private val playback by lazy { PlexPlayback { s, p, q, page -> session.get(s, p, q, page) } }
    private val path = "plex/42/7/Secret Film.mkv"

    private fun answer(request: Request): FakeNet.Reply {
        val where = request.url.encodedPath
        return when {
            request.url.host == "clients.plex.tv" -> if (cloudDown) offline() else
                FakeNet.Reply(200, resources(connection(ADDRESS), token = listed))
            serverDown -> offline()
            where == "/identity" -> FakeNet.Reply(200, identity())
            request.header("X-Plex-Token") != accepted -> FakeNet.Reply(401)
            where == "/library/metadata/42" -> FakeNet.Reply(
                200,
                """{"MediaContainer":{"Metadata":[{"ratingKey":"42",$resumePoint"Media":[
                    {"Part":[{"id":1,"key":"/library/parts/1/1/a.mkv"},{"id":2,"key":"/library/parts/2/1/b.mkv"}]},
                    {"Part":[{"id":$partId,"key":"$partKey","size":100}]}]}]}}""",
            )
            where.endsWith("/decision") -> FakeNet.Reply(decisionStatus, """{"MediaContainer":{$decision}}""")
            where.startsWith("/library/parts/") -> file(request)
            else -> FakeNet.Reply(404)
        }
    }

    private fun file(request: Request): FakeNet.Reply {
        fileStatus?.let { return FakeNet.Reply(it) }
        if (request.url.encodedPath != partKey) return FakeNet.Reply(404)
        if (ignoreRange) return FakeNet.Reply(200, bytes = content)
        val (first, last) = Regex("bytes=(\\d+)-(\\d*)").matchEntire(request.header("Range")!!)!!.destructured
        val from = first.toInt()
        if (from >= content.size) return FakeNet.Reply(416, headers = mapOf("Content-Range" to "bytes */100"))
        val to = minOf(last.toIntOrNull() ?: 99, 99)
        if (cutShort) {
            return FakeNet.Reply(206, headers = mapOf("Content-Range" to "bytes $from-$to/100"), bytes = ByteArray(2))
        }
        return FakeNet.Reply(
            206,
            headers = mapOf("Content-Range" to "bytes $from-$to/100"),
            bytes = content.copyOfRange(from, to + 1),
        )
    }

    @Before fun signIn() = runBlocking {
        store.save(PlexAccount(ACCOUNT, CLIENT, AccountToken(TOKEN), emptyList()))
    }

    private fun resolve() = runBlocking { playback.resolve(source, path, "profile+here") }

    private fun failure() = (resolve() as PlexResolved.Failed).failure

    private fun reader(findAgain: suspend () -> String? = { playback.find(source, path)?.partKey }) =
        plexFileReader(session, source, partKey, findAgain)

    private fun readError(block: () -> Unit): RangeReadException.Reason {
        val error = runCatching(block).exceptionOrNull() as RangeReadException
        assertNoSecret(error)
        assertEquals(null, error.message)
        assertEquals(null, error.cause)
        return error.reason
    }

    private fun fileRequests() = net.requests.filter { it.url.encodedPath.startsWith("/library/parts/") }

    @Test fun theKeyIsReadAtEveryPlayback() {
        assertEquals(partKey, (resolve() as PlexResolved.Ready).file.partKey)
        partKey = "/library/parts/7/222/Secret%20Film.mkv"
        assertEquals(partKey, (resolve() as PlexResolved.Ready).file.partKey)
    }

    private fun ready() = (resolve() as PlexResolved.Ready).file

    @Test fun thePositionComesWithTheFile() {
        resumePoint = """"viewOffset":5000,"lastViewedAt":1700000000,"duration":100000,"""
        val file = ready()
        assertEquals(SeenPosition(ServerPosition(5_000, 1_700_000_000_000), 100_000), file.seen)
        assertEquals("42", file.reports?.versionKey) // the item's id, never the part's
        assertNull(file.reports?.sessionId)
        assertEquals(1, net.requests.count { it.url.encodedPath == "/library/metadata/42" })
    }

    @Test fun aPositionThatCannotBeReadDoesNotStopPlayback() {
        for (odd in listOf(""""viewOffset":"soon",""", """"viewOffset":5000,""")) {
            resumePoint = odd
            val file = ready()
            assertNull(file.seen)
            assertNotNull(file.reports)
        }
    }

    @Test fun theDecisionCarriesTheProfileAndTheTokenOnlyInAHeader() {
        resolve()
        val asked = net.requests.single { it.url.encodedPath.endsWith("/decision") }
        assertEquals("profile+here", asked.url.queryParameter("X-Plex-Client-Profile-Extra"))
        assertEquals("1", asked.url.queryParameter("mediaIndex"))
        assertEquals("1", asked.url.queryParameter("directPlay"))
        assertEquals("0", asked.url.queryParameter("directStream"))
        assertEquals(SERVER_TOKEN, asked.header("X-Plex-Token"))
        net.requests.forEach { assertFalse(it.url.toString().contains("secret-server-token")) }
    }

    @Test fun aPartThatIsGoneIsNotAsked() {
        partId = "8"
        assertEquals(PlayFailure.GONE, failure())
        assertTrue(net.requests.none { it.url.encodedPath.endsWith("/decision") })
    }

    @Test fun refusals() {
        decision = """"generalDecisionCode":2000,"directPlayDecisionCode":3000"""
        assertEquals(PlayFailure.NOT_ALLOWED, failure())
        decision = """"generalDecisionCode":1001"""
        assertEquals(PlayFailure.NOT_ALLOWED, failure())
    }

    @Test fun anUnusableDecisionDoesNotStopPlayback() {
        decision = """"size":0"""
        assertTrue(resolve() is PlexResolved.Ready)
        decision = """"size":""" // not JSON
        assertTrue(resolve() is PlexResolved.Ready)
        for (status in listOf(400, 404, 500)) {
            decisionStatus = status
            assertTrue(resolve() is PlexResolved.Ready)
        }
        decisionStatus = 403
        assertEquals(PlayFailure.NOT_ALLOWED, failure())
    }

    @Test fun aRefusedTokenThatCannotBeRenewedIsNotALostServer() {
        val reader = reader()
        reader.readFully(0, 1)
        accepted = "another"
        cloudDown = true
        assertEquals(RangeReadException.Reason.UNAUTHORIZED, readError { reader.open(0, -1) })
        assertFalse(reader.serverLost)
    }

    @Test fun aReadCutShortLosesTheServerUntilTheNextOpen() {
        val reader = reader()
        cutShort = true
        assertEquals(RangeReadException.Reason.NETWORK, readError { reader.readFully(0, 10) })
        assertTrue(reader.serverLost)
        val probes = net.requests.count { it.url.encodedPath == "/identity" }
        cutShort = false
        reader.readFully(0, 1)
        assertFalse(reader.serverLost)
        assertEquals(probes + 1, net.requests.count { it.url.encodedPath == "/identity" })
    }

    @Test fun noServerAndExpiredSignIn() {
        accepted = "another"
        assertEquals(PlayFailure.SIGN_IN, failure())
        serverDown = true
        assertEquals(PlayFailure.UNREACHABLE, failure())
    }

    @Test fun rangesAndSeek() {
        val reader = reader()
        assertArrayEquals(content.copyOfRange(10, 30), reader.readFully(10, 20))
        assertArrayEquals(content.copyOfRange(90, 100), reader.readFully(90, 50))
        reader.open(60, -1).use { assertEquals(40L, it.length) }
        reader.open(100, -1).use { assertEquals(0L, it.length) }
        assertEquals(RangeReadException.Reason.OUT_OF_RANGE, readError { reader.open(101, -1) })
        val first = fileRequests().first()
        assertEquals("bytes=10-29", first.header("Range"))
        assertEquals("identity", first.header("Accept-Encoding"))
        assertEquals(partKey, first.url.encodedPath)
    }

    @Test fun aServerThatIgnoresTheRangeIsUsedFromTheStartOnly() {
        ignoreRange = true
        assertArrayEquals(content.copyOfRange(0, 5), reader().readFully(0, 5))
        assertEquals(RangeReadException.Reason.OTHER, readError { reader().open(5, -1) })
    }

    @Test fun aChangedKeyIsReadOnceMore() {
        val reader = reader()
        partKey = "/library/parts/7/333/Secret%20Film.mkv"
        assertArrayEquals(content.copyOfRange(0, 4), reader.readFully(0, 4))
        partId = "8"
        partKey = "/library/parts/8/1/x.mkv"
        assertEquals(RangeReadException.Reason.GONE, readError { reader.open(0, -1) })
    }

    @Test fun a401IsRenewedOnce() {
        val reader = reader()
        reader.readFully(0, 1)
        listed = "secret-server-token-new"
        accepted = listed
        assertArrayEquals(content.copyOfRange(0, 4), reader.readFully(0, 4))
        accepted = "another"
        assertEquals(RangeReadException.Reason.UNAUTHORIZED, readError { reader.open(0, -1) })
        assertFalse(reader.serverLost)
    }

    @Test fun aServerThatGoesAwayIsNoticedAndFoundAgain() {
        val reader = reader()
        reader.readFully(0, 1)
        serverDown = true
        assertEquals(RangeReadException.Reason.NETWORK, readError { reader.open(0, -1) })
        assertTrue(reader.serverLost)
        serverDown = false
        reader.readFully(0, 1)
        assertFalse(reader.serverLost)
    }

    @Test fun anInterruptedReadIsNotALostServer() {
        val reader = reader()
        reader.readFully(0, 1)
        val probes = net.requests.count { it.url.encodedPath == "/identity" }
        Thread.currentThread().interrupt()
        val error = runCatching { reader.open(0, -1) }.exceptionOrNull()
        Thread.interrupted()
        assertTrue(error is InterruptedIOException)
        assertFalse(reader.serverLost)
        reader.readFully(0, 1)
        assertEquals(probes, net.requests.count { it.url.encodedPath == "/identity" })
    }

    @Test fun aKeyThatLeavesThePartsIsNeverSent() {
        for (key in listOf("https://evil.example/x", "//evil.example/x", "/library/parts/../../accounts",
            "/library/parts/%2E%2e/x", "/library/parts/1?X=1", "/myplex/account")) {
            partKey = key
            assertEquals(RangeReadException.Reason.OTHER, readError { reader { null }.open(0, -1) })
        }
        assertTrue(net.requests.none { it.header("Range") != null })
    }

    @Test fun aClosedReaderAsksNothing() {
        val reader = reader()
        reader.close()
        assertEquals(RangeReadException.Reason.OTHER, readError { reader.open(0, -1) })
        assertTrue(net.requests.isEmpty())
    }

    @Test fun theProfileDeclaresOnlyWhatIsDecoded() {
        val profile = plexClientProfile(video = { it == "video/hevc" }, audio = { it == "audio/ac3" })
        val directive = Regex(
            """add-direct-play-profile\(type=videoProfile&container=(\w+)""" +
                """&videoCodec=hevc&audioCodec=ac3,pcm&subtitleCodec=\*\)""",
        )
        val containers = profile.split('+').map { directive.matchEntire(it)!!.groupValues[1] }
        assertEquals(listOf("mkv", "mp4", "mov", "avi", "mpegts", "mpeg"), containers)
        assertFalse("protocol" in profile)
        assertFalse("h264" in profile)
        assertEquals("", plexClientProfile(video = { false }, audio = { true }))
    }

    @Test fun noSkipIntroOrRecapWhereTheyAreOff() {
        val ranges = listOf(SkipRange(SkipKind.INTRO, 0, 10), SkipRange(SkipKind.RECAP, 20, 30))
        assertEquals(emptyList<SkipRange>(), offeredSkips(false, ranges))
        assertEquals(ranges, offeredSkips(true, ranges))
    }
}
