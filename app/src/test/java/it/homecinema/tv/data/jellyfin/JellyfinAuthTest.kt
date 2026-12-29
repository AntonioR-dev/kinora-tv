package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.plex.FakeNet
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SERVER_ID = "secret-server-id"
private const val USER_ID = "secret-user-id"
private const val USER_NAME = "Secret User"
private const val SECRET = "secret-quick-connect"
private const val CODE = "987654"
private const val TOKEN = "secret-token-qqq"

private const val INITIATE = "/QuickConnect/Initiate"
private const val CONNECT = "/QuickConnect/Connect"
private const val EXCHANGE = "/Users/AuthenticateWithQuickConnect"
private const val LOGOUT = "/Sessions/Logout"
private const val INFO = "/System/Info/Public"

/** All values are invented. No request leaves the machine. */
class JellyfinAuthTest {
    private var now = 0L
    private var approved = true
    private var user = USER_ID
    private var serverId = SERVER_ID
    private val overrides = mutableMapOf<String, () -> FakeNet.Reply>()
    private val net = FakeNet(::reply)
    private val auth = JellyfinAuth(JellyfinHttp(fake = net), { "secret-device-id" }, { now })
    private val address = JellyfinAddress.parse("http://192.168.7.7:8096")!!

    private fun reply(request: Request): FakeNet.Reply {
        val path = request.url.encodedPath
        overrides[path]?.let { return it() }
        return when (path) {
            INITIATE -> FakeNet.Reply(200, """{"Code":"$CODE","Secret":"$SECRET","Authenticated":false}""")
            CONNECT -> FakeNet.Reply(200, """{"Authenticated":$approved}""")
            EXCHANGE -> FakeNet.Reply(
                200,
                """{"AccessToken":"$TOKEN","ServerId":"$serverId","User":{"Id":"$user","Name":"$USER_NAME"}}""",
            )
            INFO -> FakeNet.Reply(200, """{"Id":"$SERVER_ID","Version":"12.4.0"}""")
            LOGOUT -> FakeNet.Reply(204)
            else -> FakeNet.Reply(404)
        }
    }

    private fun server(version: String = "12.4.0") = JellyfinFound(address, SERVER_ID, "Secret Server", version)

    private suspend fun code(again: JellyfinAccount? = null) =
        (auth.start(server(), "Test TV", again) as JellyfinSignInStart.Code).pending

    private fun account() =
        JellyfinAccount(SERVER_ID, USER_ID, "old-device-id", JellyfinToken("old-token"), listOf(address))

    private fun paths() = net.requests.map { it.url.encodedPath }

    private fun assertLoggedOutTheNewToken() {
        val sent = net.requests.single { it.url.encodedPath == LOGOUT }
        assertEquals("POST", sent.method)
        assertTrue(sent.header("Authorization")!!.contains("Token=\"$TOKEN\""))
    }

    private fun assertNoSecret(value: Any) {
        for (secret in listOf(SERVER_ID, USER_ID, USER_NAME, SECRET, CODE, TOKEN, "Secret Server", "192.168", "device-id")) {
            assertFalse("leaks $secret", value.toString().contains(secret))
        }
    }

    @Test fun serverTooOldGetsNoRequest() = runTest {
        for (version in listOf("10.11.6", "11.0.0", "9.11", "", "abc", "12", "v12.4", "12.x")) {
            assertEquals(version, JellyfinSignInStart.TooOld, auth.start(server(version), "Test TV"))
        }
        assertTrue(net.requests.isEmpty())
        for (version in listOf("12.0.0", "12.0.0-rc1", "12.4", "12.4.0", "13.0.0")) {
            assertTrue(version, auth.start(server(version), "Test TV") is JellyfinSignInStart.Code)
        }
    }

    @Test fun codeWaitsThenIsApproved() = runTest {
        approved = false
        val pending = code()
        assertEquals(CODE, pending.code)
        assertEquals(600, pending.expiresInS)
        assertEquals(JellyfinSignInState.Waiting, auth.poll(pending))
        approved = true
        val state = auth.poll(pending) as JellyfinSignInState.SignedIn
        assertEquals(USER_NAME, state.userName)
        assertEquals(USER_ID, state.account.userId)
        assertEquals(SERVER_ID, state.account.serverId)
        assertEquals("secret-device-id", state.account.deviceId)
        assertEquals(JellyfinToken(TOKEN), state.account.token)
        assertEquals(listOf(address), state.account.addresses)
        val exchange = net.requests.single { it.url.encodedPath == EXCHANGE }
        val body = Buffer().also { exchange.body!!.writeTo(it) }.readUtf8()
        assertEquals("""{"Secret":"$SECRET"}""", body)
        assertTrue(net.requests.all { it.header("Authorization")!!.contains("DeviceId=\"secret-device-id\"") })
        assertTrue(net.requests.none { it.header("Authorization")!!.contains("Token=") })
        assertFalse(LOGOUT in paths())
    }

    @Test fun expiredCode() = runTest {
        val pending = code()
        overrides[CONNECT] = { FakeNet.Reply(404) }
        assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
        overrides.clear()
        overrides[EXCHANGE] = { FakeNet.Reply(404) }
        assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
    }

    @Test fun codeThatRunsOutLogsOutWhatWasApprovedUnseen() = runTest {
        val pending = code()
        now = 600_000
        net.requests.clear()
        assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
        assertFalse(CONNECT in paths())
        assertEquals(1, paths().count { it == EXCHANGE })
        assertLoggedOutTheNewToken()
    }

    @Test fun codeThatRunsOutUnapprovedIsJustExpired() = runTest {
        val pending = code()
        now = 600_000
        overrides[EXCHANGE] = { FakeNet.Reply(401) }
        assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
        assertFalse(LOGOUT in paths())
        net.requests.clear()
        assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
        assertTrue(net.requests.isEmpty())
    }

    @Test fun lostAnswerToTheExchangeIsAskedAgainAndLoggedOut() = runTest {
        val usual = reply(Request.Builder().url("http://192.168.7.7:8096$EXCHANGE").build())
        for (lost in listOf<() -> FakeNet.Reply>(
            { throw IOException("x") },
            { FakeNet.Reply(502) },
            { FakeNet.Reply(200, "{\"AccessToken\":\"$TOKEN") },
            { FakeNet.Reply(200, "x".repeat(70_000)) },
        )) {
            overrides.clear()
            val pending = code()
            net.requests.clear()
            var first = true
            overrides[EXCHANGE] = {
                if (first) {
                    first = false
                    lost()
                } else {
                    usual
                }
            }
            assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
            assertEquals(2, paths().count { it == EXCHANGE })
            assertLoggedOutTheNewToken()
            net.requests.clear()
            assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
            assertTrue(net.requests.isEmpty())
        }
    }

    @Test fun codeStaysOpenWhileNoAnswerToTheExchangeArrives() = runTest {
        val pending = code()
        overrides[EXCHANGE] = { throw IOException("x") }
        assertEquals(JellyfinSignInState.Failed(JellyfinException.Kind.NETWORK), auth.poll(pending))
        overrides.clear()
        assertTrue(auth.poll(pending) is JellyfinSignInState.SignedIn)
        assertFalse(LOGOUT in paths())
    }

    @Test fun abandonAfterSigningInLeavesTheTokenAlone() = runTest {
        val pending = code()
        assertTrue(auth.poll(pending) is JellyfinSignInState.SignedIn)
        net.requests.clear()
        auth.abandon(pending)
        now = 600_000
        assertEquals(JellyfinSignInState.Expired, auth.poll(pending))
        assertTrue(net.requests.isEmpty())
    }

    @Test fun abandonDuringTheExchangeLeavesTheReturnedTokenAlone() = runBlocking {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pending = code()
        val usual = reply(Request.Builder().url("http://192.168.7.7:8096$EXCHANGE").build())
        overrides[EXCHANGE] = {
            arrived.countDown()
            release.await(10, TimeUnit.SECONDS)
            usual
        }
        val polling = async(Dispatchers.Default) { auth.poll(pending) }
        assertTrue(arrived.await(10, TimeUnit.SECONDS))
        val abandoning = async(start = CoroutineStart.UNDISPATCHED) { auth.abandon(pending) }
        release.countDown()
        assertTrue(polling.await() is JellyfinSignInState.SignedIn)
        abandoning.await()
        assertEquals(1, paths().count { it == EXCHANGE })
        assertFalse(LOGOUT in paths())
    }

    @Test fun abandonLogsOutAndNeverThrows() = runTest {
        val pending = code()
        auth.abandon(pending)
        assertLoggedOutTheNewToken()
        overrides[EXCHANGE] = { throw IOException("x") }
        auth.abandon(code())
    }

    @Test fun malformedAnswerWithATokenIsLoggedOut() = runTest {
        val user = "\"User\":{\"Id\":\"$USER_ID\"}"
        val server = "\"ServerId\":\"$SERVER_ID\""
        for (rest in listOf(
            "$server,\"User\":\"text\"",
            "$server,\"User\":{\"Id\":{}}",
            "$server,\"User\":{\"Id\":\"$USER_ID\",\"Name\":[]}",
            "$user,\"ServerId\":{}",
            "$user,\"ServerId\":5",
            user,
        )) {
            val pending = code()
            net.requests.clear()
            overrides[EXCHANGE] = { FakeNet.Reply(200, "{\"AccessToken\":\"$TOKEN\",$rest}") }
            assertEquals(rest, JellyfinSignInState.Failed(null), auth.poll(pending))
            assertEquals(1, paths().count { it == EXCHANGE })
            assertLoggedOutTheNewToken()
        }
    }

    @Test fun onlyASixDigitCodeIsShown() = runTest {
        for (code in listOf("12345", "1234567", "12345a", "123 456", "9".repeat(1000))) {
            overrides[INITIATE] = { FakeNet.Reply(200, """{"Code":"$code","Secret":"$SECRET"}""") }
            assertEquals(JellyfinSignInStart.Failed(null), auth.start(server(), "Test TV"))
        }
    }

    @Test fun userNameIsMadeFitToShow() = runTest {
        overrides[EXCHANGE] = {
            val name = "a\\u202Eb\\n" + "c".repeat(500)
            FakeNet.Reply(
                200,
                """{"AccessToken":"$TOKEN","ServerId":"$SERVER_ID","User":{"Id":"$USER_ID","Name":"$name"}}""",
            )
        }
        val state = auth.poll(code()) as JellyfinSignInState.SignedIn
        assertEquals("ab" + "c".repeat(98), state.userName)
    }

    @Test fun oversizedAnswersToSignInAndLogoutAreRefused() = runTest {
        overrides[LOGOUT] = { FakeNet.Reply(200, "x".repeat(70_000)) }
        assertFalse(auth.logout(account(), "Test TV"))
        overrides[INITIATE] = { FakeNet.Reply(200, "x".repeat(70_000)) }
        assertEquals(
            JellyfinSignInStart.Failed(JellyfinException.Kind.NOT_JELLYFIN),
            auth.start(server(), "Test TV"),
        )
    }

    @Test fun quickConnectTurnedOff() = runTest {
        val pending = code()
        overrides[CONNECT] = { FakeNet.Reply(401) }
        assertEquals(JellyfinSignInState.Disabled, auth.poll(pending))
        overrides[INITIATE] = { FakeNet.Reply(401) }
        assertEquals(JellyfinSignInStart.Disabled, auth.start(server(), "Test TV"))
    }

    @Test fun refusalsAndFailuresAreToldApart() = runTest {
        overrides[EXCHANGE] = { FakeNet.Reply(403) }
        assertEquals(JellyfinSignInState.NotAllowed, auth.poll(code()))
        overrides[EXCHANGE] = { FakeNet.Reply(503) }
        assertEquals(JellyfinSignInState.Failed(null), auth.poll(code()))
        overrides[EXCHANGE] = { FakeNet.Reply(200, "{$TOKEN") }
        assertEquals(JellyfinSignInState.Failed(null), auth.poll(code()))
        overrides[CONNECT] = { throw IOException("failed to connect with $SECRET") }
        val failed = auth.poll(code())
        assertEquals(JellyfinSignInState.Failed(JellyfinException.Kind.NETWORK), failed)
        assertNoSecret(failed)
        overrides[INITIATE] = { FakeNet.Reply(200, "{}") }
        assertEquals(JellyfinSignInStart.Failed(null), auth.start(server(), "Test TV"))
    }

    @Test fun answerWithoutAUserIsLoggedOut() = runTest {
        overrides[EXCHANGE] = { FakeNet.Reply(200, """{"AccessToken":"$TOKEN","ServerId":"$SERVER_ID"}""") }
        assertEquals(JellyfinSignInState.Failed(null), auth.poll(code()))
        assertLoggedOutTheNewToken()
    }

    @Test fun otherServerIsLoggedOut() = runTest {
        serverId = "another"
        overrides[INFO] = { FakeNet.Reply(200, """{"Id":"another"}""") }
        assertEquals(JellyfinSignInState.OtherServer, auth.poll(code()))
        assertLoggedOutTheNewToken()
        assertEquals(
            JellyfinSignInStart.OtherServer,
            auth.start(JellyfinFound(address, "another", "x", "12.4.0"), "Test TV", account()),
        )
    }

    @Test fun signingInAgainKeepsTheDeviceId() = runTest {
        val state = auth.poll(code(account())) as JellyfinSignInState.SignedIn
        assertEquals("old-device-id", state.account.deviceId)
        assertTrue(net.requests.all { it.header("Authorization")!!.contains("DeviceId=\"old-device-id\"") })
    }

    @Test fun wrongUserOnSigningInAgainIsLoggedOut() = runTest {
        user = "someone-else"
        assertTrue(auth.poll(code(account())) is JellyfinSignInState.WrongUser)
        assertLoggedOutTheNewToken()
    }

    @Test fun cancelledWhileAskingLogsOutAnApprovedCode() = assertCancelled(CONNECT) {
        assertEquals(1, paths().count { it == EXCHANGE })
        assertLoggedOutTheNewToken()
    }

    @Test fun cancelledWhileAskingAnUnapprovedCodeLeavesNothing() = assertCancelled(CONNECT, approvedLater = false) {
        assertEquals(1, paths().count { it == EXCHANGE })
        assertFalse(LOGOUT in paths())
    }

    @Test fun cancelledDuringTheExchangeLogsTheTokenOut() = assertCancelled(EXCHANGE) { assertLoggedOutTheNewToken() }

    /** The caller is cancelled while the answer to [path] is on its way. */
    private fun assertCancelled(path: String, approvedLater: Boolean = true, check: () -> Unit) = runBlocking {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pending = code()
        if (!approvedLater) overrides[EXCHANGE] = { FakeNet.Reply(401) }
        val usual = reply(Request.Builder().url("http://192.168.7.7:8096$path").build())
        overrides[path] = {
            arrived.countDown()
            release.await(10, TimeUnit.SECONDS)
            usual
        }
        val polling = async(Dispatchers.Default) { auth.poll(pending) }
        assertTrue(arrived.await(10, TimeUnit.SECONDS))
        polling.cancel()
        release.countDown()
        polling.join()
        assertTrue(polling.isCancelled)
        check()
    }

    @Test fun logoutSaysWhetherTheTokenIsGone() = runTest {
        assertTrue(auth.logout(account(), "Test TV"))
        overrides[LOGOUT] = { FakeNet.Reply(401) }
        assertTrue(auth.logout(account(), "Test TV"))
        overrides[LOGOUT] = { FakeNet.Reply(503) }
        assertFalse(auth.logout(account(), "Test TV"))
        overrides[LOGOUT] = { throw IOException("x") }
        assertFalse(auth.logout(account(), "Test TV"))
        net.requests.clear()
        overrides[INFO] = { FakeNet.Reply(200, """{"Id":"another"}""") }
        assertFalse(auth.logout(account(), "Test TV"))
        assertEquals(listOf(INFO), paths())
        overrides[INFO] = { throw IOException("x") }
        assertFalse(auth.logout(account(), "Test TV"))
    }

    @Test fun nothingToLogOutWithoutTokenOrAddress() = runTest {
        assertFalse(auth.logout(JellyfinAccount(SERVER_ID, USER_ID, "d", null, listOf(address)), "Test TV"))
        assertFalse(auth.logout(JellyfinAccount(SERVER_ID, USER_ID, "d", JellyfinToken(TOKEN)), "Test TV"))
        assertTrue(net.requests.isEmpty())
    }

    @Test fun textsCarryNoSecret() = runTest {
        val start = auth.start(server(), "Test TV") as JellyfinSignInStart.Code
        val state = auth.poll(start.pending) as JellyfinSignInState.SignedIn
        listOf(start, start.pending, state, state.account, state.account.key, state.account.token!!)
            .forEach(::assertNoSecret)
    }
}
