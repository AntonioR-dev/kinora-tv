package it.homecinema.tv.data.plex

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.source.PlexSource
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlexSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    /** plex.tv: what it lists, or its failure. The server: the one token it accepts. */
    private var listed = resources(connection(ADDRESS))
    private var cloudStatus = 200
    private var cloudDown = false
    private var accepted = SERVER_TOKEN
    private var serverDown = false
    private var machine = MACHINE

    private val net = FakeNet { answer(it) }
    private val http = PlexHttp(fake = net)
    private val file by lazy { File(folder.root, "accounts.json") }
    private val store by lazy { PlexAccountStore(file, Box) }
    private val session by lazy { PlexSession(http, PlexAuth(http), store) }
    private val source = PlexSource(MACHINE, ACCOUNT, "Secret Server", setOf("1"))

    private fun answer(request: Request): FakeNet.Reply = when {
        request.url.host == "clients.plex.tv" -> if (cloudDown) offline() else FakeNet.Reply(cloudStatus, listed)
        serverDown -> offline()
        request.url.encodedPath == "/identity" -> FakeNet.Reply(200, identity(machine))
        request.header("X-Plex-Token") == accepted -> FakeNet.Reply(200, "{}")
        else -> FakeNet.Reply(401)
    }

    private fun account(server: SavedServer? = null, others: List<SavedServer> = emptyList()) =
        PlexAccount(ACCOUNT, CLIENT, AccountToken(TOKEN), listOfNotNull(server) + others)

    private fun saved(token: String = SERVER_TOKEN, address: String = ADDRESS) =
        SavedServer(MACHINE, ServerToken(token), address.toHttpUrl())

    @Before fun signIn() = runBlocking { store.save(account()) }

    private suspend fun savedServer() = store.load().single().servers.single { it.machineId == MACHINE }

    private fun cloudCalls() = net.requests.count { it.url.host == "clients.plex.tv" }

    private fun serverCalls() = net.requests.count { it.url.encodedPath == "/library" }

    private suspend fun get() = session.get(source, listOf("library"))

    private suspend fun failure(kind: PlexException.Kind) {
        val error = runCatching { get() }.exceptionOrNull()
        assertEquals(kind, (error as? PlexException)?.kind)
        assertNoSecret(error)
    }

    @Test fun aPageIsAskedInHeadersBesideTheToken() = runTest {
        session.get(source, listOf("library"), page = PlexPage(200, 50))

        val request = net.requests.last()
        assertEquals("200", request.header("X-Plex-Container-Start"))
        assertEquals("50", request.header("X-Plex-Container-Size"))
        assertEquals(SERVER_TOKEN, request.header("X-Plex-Token"))
    }

    @Test fun reportsAreSentWithTheTokenInAHeaderOnly() = runTest {
        val sink = PlexSessionSink { session }
        sink.timeline(source, mapOf("state" to "playing"), "session-1", last = false)
        val timeline = net.requests.last()
        sink.mark(source, "7", watched = true)
        val scrobble = net.requests.last()
        sink.mark(source, "7", watched = false)
        val unscrobble = net.requests.last()

        assertEquals("POST", timeline.method)
        assertEquals("/:/timeline", timeline.url.encodedPath)
        assertEquals("session-1", timeline.header("X-Plex-Session-Identifier"))
        assertEquals("PUT", scrobble.method)
        assertEquals("/:/scrobble", scrobble.url.encodedPath)
        assertEquals("7", scrobble.url.queryParameter("key"))
        assertEquals("com.plexapp.plugins.library", scrobble.url.queryParameter("identifier"))
        assertEquals("/:/unscrobble", unscrobble.url.encodedPath)
        for (request in listOf(timeline, scrobble, unscrobble)) {
            assertTrue(request.url.isHttps)
            assertEquals(SERVER_TOKEN, request.header("X-Plex-Token"))
            assertNoSecret(request.url.query)
        }
    }

    @Test fun aReportDuringPlaybackNeitherRenewsNorDropsTheConnection() = runTest {
        get()
        accepted = "another"
        val before = cloudCalls()

        val code = PlexSessionSink { session }.timeline(source, emptyMap(), "s", last = false)

        assertEquals(401, code)
        assertEquals(before, cloudCalls())
    }

    @Test fun aSingleReadingNeitherRetriesRenewsNorDropsTheConnection() = runTest {
        session.connection(source)
        val cloud = cloudCalls()
        val probes = net.requests.count { it.url.encodedPath == "/identity" }
        fun asked() = net.requests.count { it.url.encodedPath == "/library" }

        accepted = "another"
        val response = session.getOnce(source, listOf("library"))
        assertEquals(401, response.code)
        assertNoSecret(response)
        assertEquals(1, asked())

        serverDown = true
        val error = runCatching { session.getOnce(source, listOf("library")) }.exceptionOrNull() as PlexException
        assertEquals(PlexException.Kind.NETWORK, error.kind)
        assertNoSecret(error)
        assertEquals(2, asked())

        serverDown = false
        accepted = SERVER_TOKEN
        assertEquals(200, session.getOnce(source, listOf("library")).code)
        assertEquals(probes, net.requests.count { it.url.encodedPath == "/identity" })
        assertEquals(cloud, cloudCalls())
    }

    @Test fun connectsOnceAndSavesTokenAndAddress() = runTest {
        assertEquals(200, get().code)
        assertEquals(200, get().code)
        assertEquals(1, cloudCalls())
        assertEquals(ServerToken(SERVER_TOKEN), savedServer().token)
        assertEquals(ADDRESS.toHttpUrl(), savedServer().address)
        assertNoSecret(session)
        assertNoSecret(session.connection(source))
    }

    @Test fun plexTvDownUsesTheSavedAddress() = runTest {
        store.save(account(saved()))
        cloudDown = true
        assertEquals(200, get().code)
    }

    @Test fun plexTvFailingUsesTheSavedAddress() = runTest {
        store.save(account(saved()))
        cloudStatus = 503
        assertEquals(200, get().code)
    }

    @Test fun serverOffWithPlexTvFailingIsANetworkProblem() = runTest {
        store.save(account(saved()))
        cloudStatus = 503
        serverDown = true
        failure(PlexException.Kind.NETWORK)
    }

    @Test fun plexTvDownWithNothingSavedIsANetworkProblem() = runTest {
        cloudDown = true
        failure(PlexException.Kind.NETWORK)
        assertEquals(1, net.requests.size)
    }

    @Test fun anotherServerAtTheSavedAddressGetsNoToken() = runTest {
        store.save(account(saved()))
        cloudDown = true
        machine = "someone-else"
        failure(PlexException.Kind.NETWORK)
        assertTrue(net.requests.filter { it.url.host == HOST }.all { it.header("X-Plex-Token") == null })
    }

    @Test fun publicAddressListedAsLocalIsNeverAsked() = runTest {
        listed = resources(connection("https://8-8-8-8.secrethash.plex.direct:32400"))
        failure(PlexException.Kind.NETWORK)
        assertEquals(1, net.requests.size)
        assertEquals(ServerToken(SERVER_TOKEN), savedServer().token)
    }

    @Test fun serverNotListedIsNotASignInProblem() = runTest {
        store.save(account(saved()))
        listed = resources(connection(ADDRESS), machine = "someone-else")
        failure(PlexException.Kind.NO_SERVER)
        assertEquals(1, net.requests.size)
    }

    @Test fun refusedAccountTokenAsksToSignInAndUsesNothingSaved() = runTest {
        store.save(account(saved()))
        cloudStatus = 401
        failure(PlexException.Kind.UNAUTHORIZED)
        assertEquals(1, net.requests.size)
    }

    @Test fun missingAccountAsksToSignIn() = runTest {
        store.remove(ACCOUNT)
        failure(PlexException.Kind.UNAUTHORIZED)
        assertTrue(net.requests.isEmpty())
    }

    @Test fun newServerTokenIsReadOnceAndSaved() = runTest {
        val other = SavedServer("other-machine", ServerToken("other-token"), null)
        store.save(account(others = listOf(other)))
        get()
        accepted = "renewed"
        listed = resources(connection(ADDRESS), token = "renewed")
        assertEquals(200, get().code)
        assertEquals(2, cloudCalls())
        assertEquals(ServerToken("renewed"), savedServer().token)
        assertEquals(ServerToken("other-token"), store.load().single().servers.single { it.machineId != MACHINE }.token)
    }

    @Test fun stillRefusedAfterOneRetryAsksToSignIn() = runTest {
        get()
        accepted = "never listed"
        failure(PlexException.Kind.UNAUTHORIZED)
        assertEquals(2, cloudCalls())
        assertEquals(3, serverCalls()) // the first request, then the refused one and its single retry
    }

    @Test fun refusedTokenWithPlexTvDownIsANetworkProblem() = runTest {
        get()
        accepted = "renewed"
        cloudDown = true
        failure(PlexException.Kind.NETWORK)
        assertEquals(2, serverCalls())
    }

    @Test fun twoRefusedRequestsReadPlexTvOnce() = runBlocking {
        get()
        accepted = "renewed"
        listed = resources(connection(ADDRESS), token = "renewed")
        // Neither is answered before both have been sent with the old token.
        val both = CountDownLatch(2)
        net.answer = {
            if (it.url.encodedPath == "/library" && it.header("X-Plex-Token") == SERVER_TOKEN) {
                both.countDown()
                both.await(5, TimeUnit.SECONDS)
            }
            answer(it)
        }
        val codes = List(2) { async(Dispatchers.Default) { get().code } }.awaitAll()
        assertEquals(listOf(200, 200), codes)
        assertEquals(2, cloudCalls())
    }

    @Test fun firstRequestAfterAnAddressChangeSucceeds() = runTest {
        get()
        val other = "https://10-0-0-1.secrethash.plex.direct:32400"
        listed = resources(connection(other))
        net.answer = { if (it.url.host == HOST) offline() else answer(it) }
        assertEquals(200, get().code)
        assertEquals(other.toHttpUrl(), savedServer().address)
    }

    @Test fun unreachableServerIsTriedOnceMoreOnly() = runTest {
        get()
        net.answer = { if (it.url.encodedPath == "/library") offline() else answer(it) }
        failure(PlexException.Kind.NETWORK)
        assertEquals(3, serverCalls()) // the first request, then the failed one and its single retry
    }

    @Test fun replacementWithTheRefusedTokenDoesNotAskToSignIn() = runTest {
        get()
        accepted = "renewed"
        var replaced = false
        net.answer = {
            // While the request is refused, plex.tv goes down and the saved token is used for a new connection.
            if (it.url.encodedPath == "/library" && !replaced) {
                replaced = true
                cloudDown = true
                session.forget()
                runBlocking { session.connection(source) }
            }
            answer(it)
        }
        failure(PlexException.Kind.NETWORK)
    }

    @Test fun forgetDropsTheConnection() = runTest {
        get()
        session.forget()
        get()
        assertEquals(2, cloudCalls())
    }

    @Test fun serverRemovedWhileConnectingStaysRemoved() = runBlocking {
        val asked = CountDownLatch(1)
        val removed = CountDownLatch(1)
        net.answer = {
            if (it.url.host == "clients.plex.tv") {
                asked.countDown()
                removed.await(5, TimeUnit.SECONDS)
            }
            answer(it)
        }
        val request = async(Dispatchers.Default) { get().code }
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        session.forgetting { store.removeServer(ACCOUNT, MACHINE) }
        removed.countDown()
        assertEquals(200, request.await())
        assertTrue(store.load().single().servers.isEmpty())
        get()
        assertEquals(2, cloudCalls()) // the connection made during the removal was not kept
    }

    @Test fun signInWhileConnectingKeepsNothingOfTheOldAccount() = runBlocking {
        val asked = CountDownLatch(1)
        val signedIn = CountDownLatch(1)
        net.answer = {
            if (it.url.host == "clients.plex.tv") {
                asked.countDown()
                signedIn.await(5, TimeUnit.SECONDS)
            }
            answer(it)
        }
        val request = async(Dispatchers.Default) { get().code }
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        session.forgetting { store.save(PlexAccount(ACCOUNT, "new-client", AccountToken("new-token"))) }
        signedIn.countDown()
        assertEquals(200, request.await())
        assertTrue(store.load().single().servers.isEmpty())
        get()
        val again = net.requests.last { it.url.host == "clients.plex.tv" }
        assertEquals("new-client", again.header("X-Plex-Client-Identifier"))
        assertEquals("new-token", again.header("X-Plex-Token"))
        assertEquals(2, cloudCalls())
    }

    @Test fun unreachableServerIsChosenAgainNextTime() = runTest {
        get()
        serverDown = true
        failure(PlexException.Kind.NETWORK)
        serverDown = false
        val other = "https://10-0-0-1.secrethash.plex.direct:32400"
        listed = resources(connection(other))
        assertEquals(200, get().code)
        assertEquals(other.toHttpUrl(), savedServer().address)
    }

    @Test fun nothingConnectedDuringARemovalIsSavedOrKept() = runTest {
        session.forgetting { get() }
        assertTrue(store.load().single().servers.isEmpty())
        get()
        assertEquals(2, cloudCalls())
    }

    @Test fun failedRemovalStillDropsTheConnection() = runTest {
        get()
        assertTrue(runCatching { session.forgetting { error("disk") } }.isFailure)
        get()
        assertEquals(2, cloudCalls())
        get()
        assertEquals(2, cloudCalls()) // and connections are kept again afterwards
    }

    @Test fun cancellingWhileConnectingReleasesTheLock() = runBlocking {
        val asked = CountDownLatch(1)
        val release = CountDownLatch(1)
        net.answer = {
            if (asked.count > 0) {
                asked.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            answer(it)
        }
        val first = async(Dispatchers.Default) { get() }
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        first.cancelAndJoin()
        assertEquals(200, withTimeout(3_000) { get().code })
        release.countDown()
    }

    /** OkHttp's own timeout does not end a name lookup. */
    @Test fun blockedNameLookupStillFallsBackToTheSavedAddress() = runBlocking<Unit> {
        store.save(account(saved()))
        val release = CountDownLatch(1)
        val blocked = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                release.await(30, TimeUnit.SECONDS)
                throw UnknownHostException()
            }
        }
        // plex.tv goes on to the lookup; the server is faked.
        val lanOnly = Interceptor {
            if (it.request().url.host == "clients.plex.tv") it.proceed(it.request()) else net.intercept(it)
        }
        val base = OkHttpClient.Builder().dns(blocked).proxy(Proxy.NO_PROXY).build()
        val slow = PlexHttp(base, lanOnly, cloudTimeoutMs = 200)
        try {
            val code = withTimeout(4_000) { PlexSession(slow, PlexAuth(slow), store).get(source, listOf("library")).code }
            assertEquals(200, code)
        } finally {
            release.countDown()
        }
    }

    @Test fun failedSaveLeavesTheConnectionWorking() = runTest {
        // A folder where the temporary file goes: every write fails.
        File(file.path + ".tmp").mkdir()
        assertEquals(200, get().code)
    }
}
