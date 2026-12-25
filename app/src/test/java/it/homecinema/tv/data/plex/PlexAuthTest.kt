package it.homecinema.tv.data.plex

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexAuthTest {
    private val net = FakeNet()
    private var now = 1_000L
    private val auth = PlexAuth(PlexHttp(fake = net), { CLIENT }, { now })
    private val pinBody = """{"id":77,"code":"$CODE","expiresIn":899,"authToken":null}"""

    private suspend fun pin(): PlexPin {
        net.answer = { FakeNet.Reply(201, pinBody) }
        return auth.createPin()
    }

    private suspend fun kind(block: suspend () -> Unit): PlexException =
        try {
            block()
            throw AssertionError("no error")
        } catch (e: PlexException) {
            assertNoSecret(e)
            e
        }

    @Test fun shortPinIsAskedWithoutAToken() = runTest {
        val pin = pin()
        val sent = net.requests.single()
        assertEquals("POST", sent.method)
        assertEquals("https://clients.plex.tv/api/v2/pins", sent.url.toString())
        assertNull(sent.header("X-Plex-Token"))
        assertEquals(CODE, pin.code)
        assertEquals(CLIENT, pin.clientId)
        assertEquals(899, pin.expiresInS)
        assertNoSecret(pin)
    }

    @Test fun pollSaysWaitingThenClaimed() = runTest {
        val pin = pin()
        net.answer = { FakeNet.Reply(200, pinBody) }
        assertEquals(PinState.Waiting, auth.poll(pin))
        assertEquals("/api/v2/pins/77", net.requests.last().url.encodedPath)
        net.answer = { FakeNet.Reply(200, """{"id":77,"code":"$CODE","authToken":"$TOKEN"}""") }
        val state = auth.poll(pin)
        assertEquals(AccountToken(TOKEN), (state as PinState.Claimed).token)
        assertNoSecret(state)
    }

    @Test fun pollExpires() = runTest {
        val pin = pin()
        for (code in listOf(404, 410)) {
            net.answer = { FakeNet.Reply(code) }
            assertEquals(PinState.Expired, auth.poll(pin))
        }
        val asked = net.requests.size
        now += 899_000
        assertEquals(PinState.Expired, auth.poll(pin))
        assertEquals(asked, net.requests.size)
    }

    @Test fun pollReportsRateLimitAndNetworkErrors() = runTest {
        val pin = pin()
        net.answer = { FakeNet.Reply(429, headers = mapOf("Retry-After" to "7")) }
        assertEquals(PinState.RateLimited(7), auth.poll(pin))
        net.answer = { offline() }
        assertEquals(PinState.NetworkError, auth.poll(pin))
        net.answer = { FakeNet.Reply(503) }
        assertEquals(PinState.NetworkError, auth.poll(pin))
        net.answer = { FakeNet.Reply(200, "{$TOKEN") }
        assertEquals(PinState.NetworkError, auth.poll(pin))
    }

    @Test fun redirectAnswerIsAnError() = runTest {
        net.answer = { FakeNet.Reply(302, headers = mapOf("Location" to "https://evil.example/")) }
        val e = kind { auth.accountId(AccountToken(TOKEN), CLIENT) }
        assertEquals(302, e.code)
        assertEquals(1, net.requests.size)
    }

    @Test fun accountIdIsTheUuid() = runTest {
        net.answer = { FakeNet.Reply(200, """{"id":5,"uuid":"$ACCOUNT","email":"a@b.invalid"}""") }
        assertEquals(ACCOUNT, auth.accountId(AccountToken(TOKEN), CLIENT))
        assertEquals(TOKEN, net.requests.single().header("X-Plex-Token"))
    }

    @Test fun errorsHaveAKindAndNoSecret() = runTest {
        val token = AccountToken(TOKEN)
        net.answer = { FakeNet.Reply(401, TOKEN) }
        assertEquals(PlexException.Kind.UNAUTHORIZED, kind { auth.accountId(token, CLIENT) }.kind)
        net.answer = { FakeNet.Reply(429) }
        assertEquals(PlexException.Kind.RATE_LIMITED, kind { auth.servers(token, CLIENT) }.kind)
        net.answer = { FakeNet.Reply(200, """[{"name":"$TOKEN" broken""") }
        assertEquals(PlexException.Kind.BAD_RESPONSE, kind { auth.servers(token, CLIENT) }.kind)
        net.answer = { FakeNet.Reply(200, "{}") }
        assertEquals(PlexException.Kind.BAD_RESPONSE, kind { auth.createPin() }.kind)
        net.answer = { offline() }
        assertEquals(PlexException.Kind.NETWORK, kind { auth.createPin() }.kind)
    }

    @Test fun serversKeepOnlyLocalHttpsPlexDirect() = runTest {
        val connections = listOf(
            connection(ADDRESS),
            connection("http://192.168.9.9:32400"),
            connection("http://$HOST:32400"),
            connection("https://9-9-9-9.secrethash.plex.direct:32400", local = false),
            connection("https://relay.secrethash.plex.direct:443", relay = true),
            connection("https://server.example:32400"),
            connection("not a url"),
        ).joinToString(",")
        net.answer = { FakeNet.Reply(200, resources(connections)) }
        val server = auth.servers(AccountToken(TOKEN), CLIENT).single { it.machineId == MACHINE }
        assertEquals(listOf("$ADDRESS/"), server.addresses.map { it.toString() })
        assertEquals(ServerToken(SERVER_TOKEN), server.token)
        assertEquals("1", net.requests.single().url.queryParameter("includeHttps"))
        assertNoSecret(server)
    }

    @Test fun badEntriesDoNotHideGoodOnes() = runTest {
        val good = connection(ADDRESS)
        val connections = listOf("null", "7", """{"uri":{},"local":true}""", """{"uri":"$ADDRESS","local":[]}""", good)
        val body = """[
            null, "text", [], {"name":{},"provides":"server"},
            {"provides":"server","clientIdentifier":"odd","accessToken":"x","connections":{}},
            {"provides":"server","clientIdentifier":"$MACHINE","accessToken":"$SERVER_TOKEN",
             "connections":[${connections.joinToString(",")}]}
        ]"""
        net.answer = { FakeNet.Reply(200, body) }
        val servers = auth.servers(AccountToken(TOKEN), CLIENT)
        assertEquals(listOf("odd", MACHINE), servers.map { it.machineId })
        assertTrue(servers[0].addresses.isEmpty())
        assertEquals(listOf("$ADDRESS/"), servers[1].addresses.map { it.toString() })
    }

    @Test fun aListThatIsNotAListIsABadResponse() = runTest {
        net.answer = { FakeNet.Reply(200, "{}") }
        assertEquals(PlexException.Kind.BAD_RESPONSE, kind { auth.servers(AccountToken(TOKEN), CLIENT) }.kind)
    }

    @Test fun serverWithoutItsOwnTokenIsNotListed() = runTest {
        net.answer = { FakeNet.Reply(200, resources(connection(ADDRESS), token = null)) }
        assertTrue(auth.servers(AccountToken(TOKEN), CLIENT).isEmpty())
    }

    @Test fun eachSignInHasItsOwnClientIdentifier() = runTest {
        var n = 0
        val two = PlexAuth(PlexHttp(fake = net), { "client-${n++}" }, { now })
        net.answer = { FakeNet.Reply(201, pinBody) }
        assertEquals("client-0", two.createPin().clientId)
        assertEquals("client-1", two.createPin().clientId)
    }

    @Test fun ownershipIsReadLenientlyAndNeverHidesAServer() = runBlocking {
        fun server(machine: String, owned: String) =
            """{"provides":"server","clientIdentifier":"$machine","accessToken":"t",$owned"connections":[]}"""
        val body = listOf(
            server("a", "\"owned\":true,"),
            server("b", "\"owned\":1,"),
            server("c", ""),
            server("d", "\"owned\":{},"),
        ).joinToString(",", "[", "]")
        val net = FakeNet { FakeNet.Reply(200, body) }

        val servers = PlexAuth(PlexHttp(fake = net)).servers(AccountToken(TOKEN), CLIENT)

        assertEquals(listOf("a" to true, "b" to true, "c" to false, "d" to false), servers.map { it.machineId to it.owned })
    }
}
