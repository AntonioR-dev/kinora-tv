package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.source.JellyfinSource
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val SERVER = "secret-server-id"
private const val USER = "secret-user-id"
private const val TOKEN = "secret-token"
private const val INFO = "/System/Info/Public"
private const val ME = "/Users/Me"
private const val LOGOUT = "/Sessions/Logout"

/** All values are invented. No request leaves the machine. */
class JellyfinSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private var serverId = SERVER
    private var version = "12.4.0"
    private var accepted = TOKEN
    private var itemsStatus = 200
    private var meStatus: Int? = null
    private var drops = 0

    /** Run while the server is answering a request for items. */
    private var whileAsked: (() -> Unit)? = null

    private val net = FakeNet(::reply)
    private val http = JellyfinHttp(fake = net)
    private val file by lazy { File(folder.root, "jellyfin/accounts.json") }
    private val store by lazy { JellyfinAccountStore(file, Box) }
    private val session by lazy { JellyfinSession(http, JellyfinAuth(http), store) { "Test TV" } }
    private val source = JellyfinSource(SERVER, USER, "Secret Server", setOf("1"))
    private val old = address("http://192.168.7.7:8096")

    private fun address(value: String) = JellyfinAddress.parse(value)!!

    private fun account(
        token: String = TOKEN,
        device: String = "device-a",
        at: JellyfinAddress = old,
    ) = JellyfinAccount(SERVER, USER, device, JellyfinToken(token), listOf(at))

    private fun reply(request: Request): FakeNet.Reply {
        val path = request.url.encodedPath
        if (path == INFO) return FakeNet.Reply(200, """{"Id":"$serverId","Version":"$version"}""")
        if (drops > 0) {
            drops--
            throw IOException("failed to connect to ${request.url.host}")
        }
        if (path == LOGOUT) return FakeNet.Reply(204)
        whileAsked?.also { whileAsked = null }?.invoke()
        val good = request.header("Authorization")!!.contains("Token=\"$accepted\"")
        if (path == ME) return FakeNet.Reply(meStatus ?: if (good) 200 else 401)
        return FakeNet.Reply(if (good) itemsStatus else 401, "{}")
    }

    @Before fun signIn() {
        runBlocking { store.save(account()) }
    }

    private suspend fun items(method: JellyfinMethod = JellyfinMethod.GET) =
        session.request(source, listOf("Items"), method = method)

    private fun failure(kind: JellyfinException.Kind, block: suspend () -> Unit = { items() }) {
        val error = runBlocking { runCatching { block() }.exceptionOrNull() }
        assertEquals(kind, (error as? JellyfinException)?.kind)
        assertNull(error!!.cause)
        for (secret in listOf(SERVER, USER, TOKEN, "192.168", "Secret Server")) {
            assertFalse("leaks $secret", error.stackTraceToString().contains(secret))
        }
    }

    private fun count(path: String) = net.requests.count { it.url.encodedPath == path }

    private fun withToken() = net.requests.filter { it.header("Authorization")?.contains("Token=") == true }

    @Test fun anOutdatedServerIsToldWithoutTheTokenAndTheSignInIsKept() = runBlocking {
        assertNull(session.outdatedServer(source))
        version = "10.11.6"

        assertEquals("10.11.6", session.outdatedServer(source)?.version)
        assertTrue(withToken().isEmpty())
        assertEquals(TOKEN, store.load().single().token?.value)
    }

    @Test fun withoutASignInTheVersionIsNotAsked() = runBlocking {
        // Another device identifier: with the same one the saved token would be kept.
        store.save(JellyfinAccount(SERVER, USER, "device-b", null, listOf(old)))

        assertNull(session.outdatedServer(source))
        assertTrue(net.requests.isEmpty())
    }

    @Test fun theServerIsCheckedOnceBeforeTheTokenIsSent() = runBlocking {
        items()
        items()

        assertEquals(listOf(INFO, "/Items", "/Items"), net.requests.map { it.url.encodedPath })
        assertNull(net.requests.first().header("Authorization"))
        assertTrue(withToken().all { it.header("Authorization")!!.contains("DeviceId=\"device-a\"") })
    }

    @Test fun anotherServerAtTheAddressGetsNoToken() {
        serverId = "someone-else"
        failure(JellyfinException.Kind.OTHER_SERVER)
        assertTrue(withToken().isEmpty())
    }

    @Test fun aRefusalIsConfirmedOnceThenAsksToSignIn() {
        accepted = "another"
        failure(JellyfinException.Kind.SIGN_IN)
        assertEquals(1, count("/Items"))
        assertEquals(1, count(ME))
    }

    @Test fun aRefusalWithAGoodSignInIsNotASignInProblem() {
        itemsStatus = 401
        failure(JellyfinException.Kind.NOT_AVAILABLE)
        assertEquals(1, count("/Items"))
        assertEquals(1, count(ME))
    }

    @Test fun aForbiddenAnswerIsReturnedAndKeepsTheSignIn() = runBlocking {
        itemsStatus = 403
        assertEquals(403, items().code)
        assertEquals(0, count(ME))
        assertEquals(TOKEN, store.load().single().token?.value)
    }

    @Test fun whatElseTheConfirmationSaysIsReportedAsItself() = runBlocking {
        itemsStatus = 401
        for (status in listOf(403, 503)) {
            meStatus = status
            assertEquals(status, items().code)
        }
    }

    @Test fun aServerThatChangedSinceTheConnectionIsNotAnExpiredSignIn() = runBlocking {
        items()
        serverId = "someone-else"
        accepted = "another"
        failure(JellyfinException.Kind.OTHER_SERVER)
        assertEquals(0, count(ME))
    }

    @Test fun signingInAgainWhileARequestIsOutRetriesItWithTheNewToken() = runBlocking {
        items()
        whileAsked = {
            runBlocking { session.save(account(token = "new-token")) }
            accepted = "new-token"
        }
        assertEquals(200, items().code)
        assertEquals(0, count(ME))
    }

    @Test fun aGetThatDoesNotGetThroughIsRepeatedOnceOnACheckedConnection() = runBlocking {
        drops = 1
        assertEquals(200, items().code)
        assertEquals(2, count(INFO))
        drops = 2
        failure(JellyfinException.Kind.NETWORK)
    }

    @Test fun aPostIsNotRepeated() {
        drops = 1
        failure(JellyfinException.Kind.NETWORK) { items(JellyfinMethod.POST) }
        assertEquals(1, count("/Items"))
    }

    @Test fun withoutASignInNothingIsAsked() = runBlocking {
        store.remove(account().key)
        failure(JellyfinException.Kind.SIGN_IN)
        assertTrue(net.requests.isEmpty())
    }

    @Test fun aChangeOfTheAccountsDropsTheConnection() = runBlocking {
        items()
        session.forgetting { store.remove(account().key) }
        failure(JellyfinException.Kind.SIGN_IN)
    }

    @Test fun aSignInWithAnotherDeviceLogsOutTheOneItReplaces() = runBlocking {
        session.save(account(token = "new-token", device = "device-b"))

        val logout = net.requests.single { it.url.encodedPath == LOGOUT }
        assertTrue(logout.header("Authorization")!!.contains("Token=\"$TOKEN\""))
        assertEquals("new-token", store.load().single().token?.value)
    }

    @Test fun aSignInThatCannotBeSavedIsLoggedOut() = runBlocking {
        File(file.path + ".tmp").mkdirs()

        val error = runCatching { session.save(account(token = "new-token", device = "device-b")) }

        assertTrue(error.exceptionOrNull() is IOException)
        val logout = net.requests.single { it.url.encodedPath == LOGOUT }
        assertTrue(logout.header("Authorization")!!.contains("Token=\"new-token\""))
    }

    @Test fun aNewAddressIsUsedOnlyAfterItIsConfirmed() = runBlocking {
        val move = session.findAddress(source, "http://192.168.7.9:8096")

        assertTrue(withToken().isEmpty())
        items()
        assertEquals("192.168.7.7", withToken().last().url.host)

        assertTrue(session.confirm(move))
        items()
        assertEquals("192.168.7.9", withToken().last().url.host)
        assertEquals(TOKEN, store.load().single().token?.value)
        assertEquals("device-a", store.load().single().deviceId)
    }

    @Test fun anotherServerIsNotOfferedAsANewAddress() {
        serverId = "someone-else"
        failure(JellyfinException.Kind.OTHER_SERVER) { session.findAddress(source, "http://192.168.7.9:8096") }
        assertTrue(withToken().isEmpty())
    }

    @Test fun aSourceOnHttpsIsLookedForOverHttpOnlyWhenTheTextSaysSo() = runBlocking {
        store.save(account(at = address("https://192.168.7.7:8920")))

        session.findAddress(source, "192.168.7.9:8096")
        assertTrue(net.requests.all { it.url.isHttps })

        failure(JellyfinException.Kind.NOT_SECURE) {
            session.findAddress(source, listOf(address("http://192.168.7.9:8096")))
        }
        assertFalse(session.findAddress(source, "http://192.168.7.9:8096").found.address.isHttps)
    }

    @Test fun aConfirmationThatComesAfterARemovalBringsNothingBack() = runBlocking {
        val move = session.findAddress(source, "http://192.168.7.9:8096")
        session.forgetting { store.remove(account().key) }

        assertFalse(session.confirm(move))
        assertTrue(store.load().isEmpty())
    }

    @Test fun aConfirmationThatComesAfterANewSignInLeavesItAlone() = runBlocking {
        val move = session.findAddress(source, "http://192.168.7.9:8096")
        session.save(account(token = "new-token", device = "device-b"))

        assertFalse(session.confirm(move))
        val saved = store.load().single()
        assertEquals("new-token", saved.token?.value)
        assertEquals(listOf(old), saved.addresses)
    }
}
