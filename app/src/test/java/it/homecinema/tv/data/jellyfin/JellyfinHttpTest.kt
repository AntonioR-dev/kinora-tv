package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.plex.FakeNet
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECRET_HOST = "secret-nas.example"
private const val SECRET_TOKEN = "secret-token-qqq"
private const val SERVER_ID = "secret-server-id"

private fun info(id: String = SERVER_ID) =
    """{"Id":"$id","ServerName":"Secret Server","Version":"10.11.9","ProductName":"Jellyfin Server"}"""

/** All values are invented. Sockets are on loopback: no request leaves the machine. */
class JellyfinHttpTest {
    private val net = FakeNet { FakeNet.Reply(200, info()) }
    private val http = JellyfinHttp(fake = net)
    private val device = JellyfinDevice("Test TV", "secret-device-id")
    private val home = JellyfinAddress.parse("http://192.168.7.7:8096/base")!!

    private fun addresses(input: String) = JellyfinAddress.typed(input)

    /** HTTPS first and HTTP last, as for a server given by name. */
    private fun allWays() = listOf("https://192.168.7.7", "https://192.168.7.7:8920", "http://192.168.7.7:8096")
        .flatMap(::addresses)

    private fun failure(block: suspend () -> Unit): JellyfinException {
        val error = runBlocking { runCatching { block() }.exceptionOrNull() }
        assertTrue("$error", error is JellyfinException)
        return error as JellyfinException
    }

    private fun assertNoSecret(value: Any?) {
        val texts = mutableListOf(value.toString())
        if (value is Throwable) {
            texts += value.stackTraceToString()
            assertNull(value.cause)
        }
        for (text in texts) {
            for (secret in listOf(SECRET_HOST, SECRET_TOKEN, SERVER_ID, "Secret Server", "secret-device-id", "192.168.7.7")) {
                assertFalse("leaks $secret", text.contains(secret))
            }
        }
    }

    @Test fun findAsksWithoutTokenOrDevice() = runTest {
        val found = http.find(listOf(home))
        assertEquals(SERVER_ID, found.serverId)
        assertEquals("Secret Server", found.serverName)
        assertEquals("10.11.9", found.version)
        assertEquals(home, found.address)
        val sent = net.requests.single()
        assertEquals("/base/System/Info/Public", sent.url.encodedPath)
        assertNull(sent.header("Authorization"))
        assertTrue(sent.header("User-Agent")!!.startsWith("Kinora/"))
    }

    @Test fun candidatesAreTriedInOrderUntilOneAnswers() = runTest {
        net.answer = { if (it.url.scheme == "http") FakeNet.Reply(200, info()) else throw IOException("refused") }
        assertEquals("http://192.168.7.7:8096/", http.find(allWays()).address.value)
        assertEquals(
            listOf("https:443", "https:8920", "http:8096"),
            net.requests.map { "${it.url.scheme}:${it.url.port}" },
        )
    }

    @Test fun somethingElseAtAnAddressIsSkipped() = runTest {
        net.answer = {
            when (it.url.port) {
                443 -> FakeNet.Reply(200, "<html>router</html>")
                8920 -> FakeNet.Reply(302, headers = mapOf("Location" to "http://192.168.7.8/"))
                else -> FakeNet.Reply(200, info())
            }
        }
        assertEquals(8096, http.find(allWays()).address.url.port)
        net.answer = { FakeNet.Reply(200, """{"Id":""}""") }
        assertEquals(JellyfinException.Kind.NOT_JELLYFIN, failure { http.find(listOf(home)) }.kind)
    }

    @Test fun anotherServerIsNotAccepted() = runTest {
        net.answer = { FakeNet.Reply(200, info("someone-else")) }
        assertEquals(JellyfinException.Kind.OTHER_SERVER, failure { http.find(listOf(home), SERVER_ID) }.kind)
        assertNull(http.connect(home, SERVER_ID, SECRET_TOKEN))
        assertTrue(net.requests.all { it.header("Authorization") == null })
    }

    @Test fun publicLiteralsGetNothing() {
        for (input in listOf("8.8.8.8", "134744072", "192.168.1", "127.0.0.1", "169.254.1.1", "100.64.0.1", "[2001:db8::1]")) {
            assertEquals(input, JellyfinException.Kind.NOT_PRIVATE, failure { http.find(addresses(input)) }.kind)
            val address = addresses("http://$input").first()
            assertEquals(JellyfinException.Kind.NOT_PRIVATE, failure { http.anonymous(address, device, listOf("x")) }.kind)
            assertEquals(JellyfinException.Kind.NOT_PRIVATE, failure { http.connect(address, SERVER_ID, SECRET_TOKEN) }.kind)
        }
        assertTrue(net.requests.isEmpty())
    }

    /** The real client, no fake: the name is refused when it is resolved, before any connection. */
    @Test fun nameWithAPublicAnswerIsRefused() {
        val resolver = object : Dns {
            override fun lookup(hostname: String) =
                listOf(InetAddress.getByName("192.168.7.7"), InetAddress.getByName("8.8.8.8"))
        }
        val real = JellyfinHttp(resolver = resolver)
        val error = failure { real.find(addresses(SECRET_HOST)) }
        assertEquals(JellyfinException.Kind.NOT_PRIVATE, error.kind)
        assertNoSecret(error)
    }

    @Test fun tokenGoesOnlyWhereTheConnectionPoints() = runTest {
        val connection = http.connect(home, SERVER_ID, SECRET_TOKEN)!!
        http.server(connection, device, listOf("//evil.example/x", "@evil.example"), mapOf("q" to "a&b"))
        val sent = net.requests.last()
        assertEquals("192.168.7.7", sent.url.host)
        assertTrue(sent.url.encodedPath.startsWith("/base/"))
        assertTrue(sent.header("Authorization")!!.startsWith("MediaBrowser Token=\"$SECRET_TOKEN\", Client=\"Kinora\""))
        assertFalse(sent.url.toString().contains(SECRET_TOKEN))
    }

    @Test fun headerValuesAreEncoded() = runTest {
        val odd = JellyfinDevice("Salon \"Zoë\" + città,\n", "id=1")
        http.anonymous(home, odd, listOf("QuickConnect", "Initiate"), method = JellyfinMethod.POST)
        val sent = net.requests.single()
        assertEquals("POST", sent.method)
        val header = sent.header("Authorization")!!
        assertFalse(header.contains("Token"))
        assertTrue(header, header.contains("Device=\"Salon%20%22Zo%C3%AB%22%20%2B%20citt%C3%A0%2C%0A\""))
        assertTrue(header.contains("DeviceId=\"id%3D1\""))
        assertTrue(header.contains("Version=\""))
    }

    @Test fun failuresAndTextsCarryNoSecret() = runTest {
        val address = JellyfinAddress.parse("https://$SECRET_HOST")!!
        val connection = http.connect(address, SERVER_ID, SECRET_TOKEN)!!
        listOf(connection, address, device, http.find(listOf(address))).forEach(::assertNoSecret)
        net.answer = { FakeNet.Reply(401, SECRET_TOKEN) }
        assertNoSecret(http.server(connection, device, listOf("Users", "Me")))
        net.answer = { throw IOException("failed to connect to $SECRET_HOST with $SECRET_TOKEN") }
        assertNoSecret(failure { http.server(connection, device, listOf("Users", "Me")) })
    }

    @Test fun briefRequestsAreBoundedAndOthersAreNot() = runTest {
        net.answer = { FakeNet.Reply(200, "x".repeat(70_000)) }
        assertEquals(70_000, http.anonymous(home, device, listOf("Items")).body.length)
        val error = failure { http.anonymous(home, device, listOf("Items"), brief = true) }
        assertEquals(JellyfinException.Kind.NOT_JELLYFIN, error.kind)
        assertEquals(20_000, http.briefClient.callTimeoutMillis)
        assertEquals(0, http.client.callTimeoutMillis)
    }

    @Test fun certificateFailuresOfJvmAndAndroidStopTheSearch() {
        val shapes = listOf(
            SSLHandshakeException("x").apply { initCause(CertificateException("x")) },
            SSLHandshakeException("x").apply {
                initCause(CertificateException(CertPathValidatorException("Trust anchor not found")))
            },
            SSLPeerUnverifiedException("x"),
            IOException("x").apply { addSuppressed(SSLHandshakeException("x").apply { initCause(CertificateException()) }) },
        )
        for (shape in shapes) {
            net.requests.clear()
            net.answer = { if (it.url.isHttps) throw shape else FakeNet.Reply(200, info()) }
            val error = failure { http.find(allWays()) }
            assertEquals(JellyfinException.Kind.CERTIFICATE, error.kind)
            assertTrue(net.requests.all { it.url.isHttps })
            assertEquals(1, net.requests.size)
        }
        assertEquals(JellyfinException.Kind.NETWORK, kindOf(SSLException("Unrecognized SSL message")))
        assertEquals(JellyfinException.Kind.NETWORK, kindOf(SSLHandshakeException("connection closed")))
        assertEquals(JellyfinException.Kind.NETWORK, kindOf(SSLException("error:100000f7:SSL routines:WRONG_VERSION_NUMBER")))
        assertEquals(JellyfinException.Kind.NETWORK, kindOf(SSLException("something else")))
    }

    @Test fun tlsAlertsOfJvmAndAndroidStopTheSearch() {
        val shapes = listOf(
            SSLHandshakeException("Received fatal alert: handshake_failure"),
            SSLHandshakeException("error:10000410:SSL routines:OPENSSL_internal:SSLV3_ALERT_HANDSHAKE_FAILURE"),
            SSLHandshakeException("error:10000458:SSL routines:OPENSSL_internal:TLSV1_UNRECOGNIZED_NAME"),
            SSLHandshakeException("error:100000f0:SSL routines:OPENSSL_internal:UNSUPPORTED_PROTOCOL"),
            SSLHandshakeException("The server selected protocol version TLS10 is not accepted by client preferences [TLS12]"),
        )
        for (shape in shapes) {
            net.requests.clear()
            net.answer = { if (it.url.isHttps) throw shape else FakeNet.Reply(200, info()) }
            assertEquals(JellyfinException.Kind.TLS, failure { http.find(allWays()) }.kind)
            assertEquals(1, net.requests.size)
        }
    }

    /** A TLS server with no certificate answers the handshake with an alert. */
    @Test fun tlsAlertNeverFallsBackToHttp() {
        val context = SSLContext.getInstance("TLS").apply { init(null, null, null) }
        context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { tls ->
            val answering = thread {
                while (!tls.isClosed) runCatching { tls.accept().use { it.getInputStream().read() } }
            }
            Plain(ok(info())).use { plain ->
                val bare = addresses("127.0.0.1:${tls.localPort}")
                assertEquals(JellyfinException.Kind.TLS, failure { loopback.find(bare) }.kind)
                val candidates = addresses("https://127.0.0.1:${tls.localPort}") + addresses("http://127.0.0.1:${plain.port}")
                assertEquals(JellyfinException.Kind.TLS, failure { loopback.find(candidates) }.kind)
                assertTrue(plain.asked.isEmpty())
            }
            tls.close()
            answering.join()
        }
    }

    @Test fun clientFollowsNoRedirectKeepsTlsChecksAndSkipsTheProxy() {
        val stock = OkHttpClient()
        for (client in listOf(http.client, http.probeClient)) {
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertEquals(Proxy.NO_PROXY, client.proxy)
            assertSame(stock.hostnameVerifier, client.hostnameVerifier)
            assertEquals(stock.certificatePinner, client.certificatePinner)
            assertEquals(stock.x509TrustManager!!.javaClass, client.x509TrustManager!!.javaClass)
            assertTrue(client.networkInterceptors.isEmpty())
            assertTrue(client.dns is HomeDns)
        }
    }

    // Real sockets. The loopback address stands in for a home one.
    private val loopback = JellyfinHttp(allowed = { it.isLoopbackAddress })

    /** A server on loopback that notes the first line of each plain request and answers [reply] to it. */
    private class Plain(val reply: (String) -> String) : AutoCloseable {
        constructor(reply: String) : this({ reply })

        private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = socket.localPort
        val asked = CopyOnWriteArrayList<String>()
        private val answering = thread {
            while (!socket.isClosed) runCatching { socket.accept().use(::answer) }
        }

        private fun answer(peer: Socket) {
            peer.soTimeout = 2_000
            val input = peer.getInputStream()
            val first = input.read()
            var text = "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n"
            if (first != TLS_HANDSHAKE) {
                val line = first.toChar() + line(input)
                asked += line
                while (line(input).isNotEmpty()) {}
                text = reply(line)
            }
            peer.getOutputStream().write(text.toByteArray(Charsets.ISO_8859_1))
        }

        private fun line(input: InputStream): String = buildString {
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) append(c.toChar())
            }
        }

        override fun close() {
            socket.close()
            answering.join()
        }

        private companion object {
            const val TLS_HANDSHAKE = 0x16
        }
    }

    private fun ok(body: String) =
        "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"

    @Test fun tokenIsNotCarriedByARedirect() {
        Plain(ok(info())).use { other ->
            val moved = "HTTP/1.1 302 Found\r\nLocation: http://localhost:${other.port}/x\r\n" +
                "Content-Length: 0\r\nConnection: close\r\n\r\n"
            Plain({ if ("/System/Info/Public" in it) ok(info()) else moved }).use { server ->
                val address = JellyfinAddress.parse("http://127.0.0.1:${server.port}")!!
                val response = runBlocking {
                    val connection = loopback.connect(address, SERVER_ID, SECRET_TOKEN)!!
                    loopback.server(connection, device, listOf("x"))
                }
                assertEquals(302, response.code)
                assertEquals(2, server.asked.size)
                assertTrue(other.asked.isEmpty())
            }
        }
    }

    @Test fun nameThatTurnsPublicGetsNoToken() {
        var lookups = 0
        val resolver = object : Dns {
            override fun lookup(hostname: String) =
                listOf(InetAddress.getByName(if (lookups++ == 0) "127.0.0.1" else "8.8.8.8"))
        }
        val changing = JellyfinHttp(resolver = resolver, allowed = { it.isLoopbackAddress })
        Plain(ok(info())).use { server ->
            val address = JellyfinAddress.parse("http://$SECRET_HOST:${server.port}")!!
            val connection = runBlocking { changing.connect(address, SERVER_ID, SECRET_TOKEN)!! }
            val error = failure { changing.server(connection, device, listOf("x")) }
            assertEquals(JellyfinException.Kind.NOT_PRIVATE, error.kind)
            assertEquals(listOf("GET /System/Info/Public HTTP/1.1"), server.asked.toList())
            assertEquals(2, lookups)
        }
    }

    /** Real sockets: OkHttp decompresses only what comes from the network. */
    @Test fun oversizedPublicInfoIsNotJellyfin() {
        val huge = info().dropLast(1) + ",\"x\":\"" + "a".repeat(70_000) + "\"}"
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(huge.toByteArray()) } }
            .toByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(packed.length < 2_000)
        val gzip = "HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: ${packed.length}\r\n" +
            "Connection: close\r\n\r\n$packed"
        for (reply in listOf(ok(huge), gzip)) {
            Plain(reply).use { server ->
                val address = addresses("http://127.0.0.1:${server.port}")
                assertEquals(JellyfinException.Kind.NOT_JELLYFIN, failure { loopback.find(address) }.kind)
            }
        }
    }

    @Test fun serverWithAnotherIdIsSkippedForTheNext() = runTest {
        net.answer = { FakeNet.Reply(200, info(if (it.url.isHttps) "someone-else" else SERVER_ID)) }
        val found = http.find(allWays(), SERVER_ID)
        assertEquals("http://192.168.7.7:8096/", found.address.value)
        assertEquals(3, net.requests.size)
    }

    @Test fun portThatDoesNotSpeakTlsMovesOnToHttp() {
        Plain(ok(info())).use { server ->
            val found = runBlocking { loopback.find(addresses("127.0.0.1:${server.port}")) }
            assertFalse(found.address.isHttps)
            assertEquals(listOf("GET /System/Info/Public HTTP/1.1"), server.asked.toList())
        }
    }

    @Test fun redirectIsReturnedNotFollowed() {
        Plain("HTTP/1.1 302 Found\r\nLocation: /next\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").use { server ->
            val address = JellyfinAddress.parse("http://127.0.0.1:${server.port}")!!
            val response = runBlocking { loopback.anonymous(address, device, listOf("x")) }
            assertEquals(302, response.code)
            assertEquals(listOf("GET /x HTTP/1.1"), server.asked.toList())
        }
    }

    /** A real handshake with a certificate made on the spot by the JDK, which nothing trusts. */
    @Test fun untrustedCertificateNeverFallsBackToHttp() {
        val folder = File.createTempFile("tls", "").apply { delete(); mkdir() }
        try {
            val store = File(folder, "store.p12")
            val keytool = File(System.getProperty("java.home"), "bin/keytool").path
            val made = ProcessBuilder(
                keytool, "-genkeypair", "-alias", "k", "-keyalg", "EC", "-dname", "CN=localhost", "-ext",
                "SAN=ip:127.0.0.1", "-validity", "2", "-storetype", "PKCS12", "-keystore", store.path,
                "-storepass", "invented", "-keypass", "invented",
            ).redirectErrorStream(true).redirectOutput(File(folder, "log")).start()
            assertTrue(made.waitFor(30, TimeUnit.SECONDS))
            assertEquals(0, made.exitValue())
            val keys = KeyStore.getInstance("PKCS12")
            store.inputStream().use { keys.load(it, "invented".toCharArray()) }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            managers.init(keys, "invented".toCharArray())
            val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }

            context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { tls ->
                val accepted = CopyOnWriteArrayList<Unit>()
                val answering = thread {
                    while (!tls.isClosed) runCatching {
                        tls.accept().use { accepted += Unit; it.getInputStream().read() }
                    }
                }
                Plain(ok(info())).use { plain ->
                    val candidates = addresses("https://127.0.0.1:${tls.localPort}") + addresses("http://127.0.0.1:${plain.port}")
                    assertEquals(JellyfinException.Kind.CERTIFICATE, failure { loopback.find(candidates) }.kind)
                    // Without a scheme: the same port is not asked again in plain HTTP.
                    val bare = addresses("127.0.0.1:${tls.localPort}")
                    assertEquals(JellyfinException.Kind.CERTIFICATE, failure { loopback.find(bare) }.kind)
                    assertTrue(plain.asked.isEmpty())
                }
                tls.close()
                answering.join()
                assertEquals(2, accepted.size)
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
