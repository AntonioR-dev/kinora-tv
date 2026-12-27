package it.homecinema.tv.data.plex

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexHttpTest {
    private val net = FakeNet { request ->
        if (request.url.encodedPath == "/identity") FakeNet.Reply(200, identity()) else FakeNet.Reply(200, "{}")
    }
    private val http = PlexHttp(fake = net)

    private fun server(vararg addresses: String, token: String = SERVER_TOKEN) =
        PlexServer(MACHINE, "Secret Server", ServerToken(token), addresses.map { it.toHttpUrl() })

    private fun Request.token() = header("X-Plex-Token")

    @Test fun accountTokenGoesToPlexTvOnlyOverHttps() = runTest {
        http.plexTv(listOf("api", "v2", "user"), CLIENT, AccountToken(TOKEN))
        val sent = net.requests.single()
        assertEquals("clients.plex.tv", sent.url.host)
        assertTrue(sent.url.isHttps)
        assertEquals(TOKEN, sent.token())
        assertFalse(sent.url.toString().contains(TOKEN))
    }

    @Test fun serverGetsItsOwnTokenAfterItsIdentityOnly() = runTest {
        // Equal values, as on an owned server: the type decides, not the string.
        val connected = http.connect(server(ADDRESS, token = TOKEN), CLIENT)!!
        assertNull(net.requests.single().token())
        http.server(connected, listOf("library", "sections"), CLIENT)
        val sent = net.requests.last()
        assertEquals(HOST, sent.url.host)
        assertTrue(sent.url.isHttps)
        assertEquals("/library/sections", sent.url.encodedPath)
        assertEquals(TOKEN, sent.token())
    }

    @Test fun pathCannotChangeTheHost() = runTest {
        val connected = http.connect(server(ADDRESS), CLIENT)!!
        http.server(connected, listOf("//evil.example/x", "@evil.example"), CLIENT)
        assertEquals(HOST, net.requests.last().url.host)
    }

    @Test fun anotherServerAtTheAddressGetsNothing() = runTest {
        net.answer = { FakeNet.Reply(200, identity("someone-else")) }
        assertNull(http.connect(server(ADDRESS), CLIENT))
        assertTrue(net.requests.all { it.token() == null })
    }

    @Test fun addressesThatAreNotHttpsPlexDirectAreNeverAsked() = runTest {
        val bad = server(
            "http://$HOST:32400", "https://192.168.9.9:32400", "https://evilplex.direct",
            "https://plex.direct.evil.example", "https://user:pw@$HOST:32400",
        )
        assertNull(http.connect(bad, CLIENT))
        assertTrue(net.requests.isEmpty())
    }

    @Test fun nextAddressIsTried() = runTest {
        val other = "https://10-0-0-1.secrethash.plex.direct:32400"
        net.answer = { if (it.url.host == HOST) FakeNet.Reply(200, identity()) else offline() }
        assertEquals(ADDRESS.toHttpUrl(), http.connect(server(other, ADDRESS), CLIENT)!!.address)
    }

    @Test fun headersNameTheProductOnly() = runTest {
        http.plexTv(listOf("api", "v2", "pins"), CLIENT, post = true)
        val sent = net.requests.single()
        assertEquals("Kinora", sent.header("X-Plex-Product"))
        assertEquals("Kinora", sent.header("X-Plex-Device-Name"))
        assertTrue(sent.header("User-Agent")!!.startsWith("Kinora/"))
        assertEquals("application/json", sent.header("Accept"))
        assertEquals(CLIENT, sent.header("X-Plex-Client-Identifier"))
        assertNull(sent.token())
    }

    @Test fun clientsFollowNoRedirectKeepTlsChecksAndSkipTheProxyOnTheLan() {
        val real = PlexHttp()
        val stock = OkHttpClient()
        for (client in listOf(real.cloudClient, real.lanClient, real.probeClient)) {
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertSame(stock.hostnameVerifier, client.hostnameVerifier)
            assertEquals(stock.certificatePinner, client.certificatePinner)
            assertEquals(stock.x509TrustManager!!.javaClass, client.x509TrustManager!!.javaClass)
            assertTrue(client.networkInterceptors.isEmpty())
            assertEquals(1, client.interceptors.size)
        }
        assertEquals(Proxy.NO_PROXY, real.lanClient.proxy)
        assertSame(PlexDirectDns, real.lanClient.dns)
        assertSame(PlexDirectDns, real.probeClient.dns)
        assertSame(stock.dns, real.cloudClient.dns)
        assertEquals(8_000, real.cloudClient.callTimeoutMillis)
        assertEquals(0, real.lanClient.callTimeoutMillis)
        assertEquals(3_000, real.probeClient.connectTimeoutMillis)
        assertEquals(5_000, real.probeClient.callTimeoutMillis)
    }

    /** A plain loopback socket: no request leaves the machine. A followed redirect would reach `/next`. */
    @Test fun redirectIsReturnedNotFollowed() {
        // A base that speaks plain HTTP, which the app's does not.
        val real = PlexHttp(base = OkHttpClient())
        for (client in listOf(real.cloudClient, real.lanClient)) {
            val asked = CopyOnWriteArrayList<String>()
            ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { socket ->
                val answering = thread {
                    runCatching {
                        while (true) socket.accept().use { peer ->
                            val input = peer.getInputStream().bufferedReader()
                            val line = input.readLine()
                            asked += line
                            while (!input.readLine().isNullOrEmpty()) {}
                            val status = if (line.startsWith("GET /next")) "200 OK" else
                                "302 Found\r\nLocation: http://127.0.0.1:${socket.localPort}/next"
                            peer.getOutputStream().write(
                                "HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
                            )
                        }
                    }
                }
                val request = Request.Builder().url("http://127.0.0.1:${socket.localPort}/")
                    .header("X-Plex-Token", TOKEN).build()
                client.newCall(request).execute().use { assertEquals(302, it.code) }
                socket.close()
                answering.join()
            }
            assertEquals(listOf("GET / HTTP/1.1"), asked.toList())
        }
    }

    /** Holds every request until it is cancelled. */
    private class Hanging : Interceptor {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()

        override fun intercept(chain: Interceptor.Chain): Response {
            started.complete(Unit)
            val limit = System.nanoTime() + 5_000_000_000
            while (!chain.call().isCanceled() && System.nanoTime() < limit) Thread.sleep(5)
            if (chain.call().isCanceled()) cancelled.complete(Unit)
            throw IOException("cancelled")
        }
    }

    private fun cancelling(block: suspend (PlexHttp) -> Unit) = runBlocking<Unit> {
        val net = Hanging()
        var returned = false
        val job = launch(Dispatchers.Default) {
            block(PlexHttp(fake = net))
            returned = true
        }
        withTimeout(5_000) { net.started.await() }
        job.cancelAndJoin()
        withTimeout(5_000) { net.cancelled.await() }
        assertFalse(returned)
    }

    @Test fun cancellingARequestCancelsTheCall() {
        cancelling { it.plexTv(listOf("x"), CLIENT) }
    }

    @Test fun cancellingAPollIsNotANetworkError() {
        cancelling { PlexAuth(it).poll(PlexPin(1, CODE, CLIENT, 900, Long.MAX_VALUE)) }
    }

    /** One after the other, the second address would wait for the first one's timeout. */
    @Test fun addressesAreAskedAtOnceAndTheOthersCancelled() = runBlocking<Unit> {
        val hanging = Hanging()
        val first = Interceptor { chain ->
            if (chain.request().url.host == HOST) {
                hanging.intercept(chain)
            } else {
                // Answers once the first request is under way.
                runBlocking { hanging.started.await() }
                FakeNet { FakeNet.Reply(200, identity()) }.intercept(chain)
            }
        }
        val other = "https://10-0-0-1.secrethash.plex.direct:32400"
        val connected = withTimeout(3_000) { PlexHttp(fake = first).connect(server(ADDRESS, other), CLIENT) }
        assertEquals(other.toHttpUrl(), connected!!.address)
        withTimeout(1_000) { hanging.cancelled.await() }
    }

    @Test fun cancellingAConnectionReturnsNothing() {
        val other = "https://10-0-0-1.secrethash.plex.direct:32400"
        cancelling { it.connect(server(ADDRESS, other), CLIENT) }
    }

    @Test fun failuresCarryNoSecret() = runTest {
        net.answer = { offline() }
        val network = runCatching { http.plexTv(listOf("x"), CLIENT, AccountToken(TOKEN)) }.exceptionOrNull()!!
        assertEquals(PlexException.Kind.NETWORK, (network as PlexException).kind)
        assertNoSecret(network)

        // OkHttp would quote a header value with a line break.
        val bad = runCatching { http.plexTv(listOf("x"), CLIENT, AccountToken("$TOKEN\n")) }.exceptionOrNull()!!
        assertEquals(PlexException.Kind.INVALID_REQUEST, (bad as PlexException).kind)
        assertNoSecret(bad)
    }

    @Test fun textNeverShowsSecrets() = runTest {
        val connected = http.connect(server(ADDRESS), CLIENT)
        net.answer = { FakeNet.Reply(200, TOKEN) }
        listOf(
            AccountToken(TOKEN), ServerToken(SERVER_TOKEN), server(ADDRESS), connected,
            http.plexTv(listOf("x"), CLIENT),
        ).forEach(::assertNoSecret)
    }
}
