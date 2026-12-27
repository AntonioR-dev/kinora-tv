package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.plex.FakeNet
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.concurrent.thread
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SERVER_ID = "secret-server-id"

private fun ip(text: String) = InetAddress.getByName(text)

private fun info(id: String = SERVER_ID) = """{"Id":"$id","ServerName":"Secret Server","Version":"10.11.9"}"""

private fun answer(address: String, id: String = SERVER_ID, sender: String = "192.168.7.7") =
    DiscoveryAnswer(ip(sender), """{"Address":"$address","Id":"$id","Name":"Secret Server","EndpointAddress":null}""")

/** All values are invented. Datagrams stay on loopback: nothing is sent to the network. */
class JellyfinDiscoveryTest {
    private val net = FakeNet { FakeNet.Reply(200, info()) }
    private val http = JellyfinHttp(fake = net)
    private var answers = emptyList<DiscoveryAnswer>()
    private var listening = emptyList<String>()
    private val scanned = mutableListOf<List<String>>()
    private val discovery = JellyfinDiscovery(http, { answers }, { asked -> scanned += asked; listening.filter { it in asked } }, ::isHomeAddress)

    private fun JellyfinSearch.addresses() = servers.map { it.address.value }

    @Test fun malformedAnswersAreDropped() = runTest {
        answers = listOf(
            "", "not json", "[]", "null", """{"Id":""}""", """{"Address":"http://192.168.7.7:8096"}""",
            """{"Id":{},"Address":1}""", "[".repeat(4000),
        ).map { DiscoveryAnswer(ip("192.168.7.7"), it) }
        assertTrue(discovery.find(null).servers.isEmpty())
        assertTrue(net.requests.isEmpty())
    }

    @Test fun nullAddressAndNameAreReplacedByTheSender() = runTest {
        answers = listOf(
            DiscoveryAnswer(ip("192.168.7.7"), """{"Id":"$SERVER_ID","Address":null,"Name":null}"""),
        )
        assertEquals(listOf("http://192.168.7.7:8096/"), discovery.find(null).addresses())
    }

    @Test fun refusedHostIsNotScannedEvenWhenAnotherHostAnnouncedIt() = runTest {
        net.answer = { if (it.url.isHttps) throw SSLPeerUnverifiedException("x") else FakeNet.Reply(200, info()) }
        answers = listOf(answer("https://192.168.7.7:8920", sender = "192.168.7.8"))
        listening = listOf("192.168.7.7")
        assertTrue(discovery.find("192.168.7.20").servers.isEmpty())
        assertTrue(net.requests.all { it.url.isHttps })
    }

    @Test fun senderOutsideTheHomeNetworkIsIgnored() = runTest {
        answers = listOf(answer("http://192.168.7.7:8096", sender = "8.8.8.8"))
        assertTrue(discovery.find(null).servers.isEmpty())
        assertTrue(net.requests.isEmpty())
    }

    @Test fun duplicateAnswersGiveOneServer() = runTest {
        answers = List(3) { answer("http://192.168.7.7:8096") }
        assertEquals(listOf("http://192.168.7.7:8096/"), discovery.find(null).addresses())
    }

    @Test fun unusableAddressIsReplacedByTheSender() = runTest {
        for (given in listOf("http://8.8.8.8:8096/base", "http://172.99.0.1/base", "ftp://x", "", "http://u@192.168.7.9")) {
            answers = listOf(answer(given))
            val path = if (given.endsWith("/base")) "base" else ""
            assertEquals(given, listOf("http://192.168.7.7:8096/$path"), discovery.find(null).addresses())
        }
        assertTrue(net.requests.all { it.url.host == "192.168.7.7" && it.header("Authorization") == null })
    }

    @Test fun addressThatDoesNotAnswerIsReplacedByTheSender() = runTest {
        net.answer = { if (it.url.host == "192.168.7.7") FakeNet.Reply(200, info()) else throw IOException("refused") }
        answers = listOf(answer("http://172.17.0.2:8096"))
        assertEquals(listOf("http://192.168.7.7:8096/"), discovery.find(null).addresses())
    }

    @Test fun serverWithAnotherIdIsNotListed() = runTest {
        answers = listOf(answer("http://192.168.7.7:8096", id = "claimed"))
        assertTrue(discovery.find(null).servers.isEmpty())
    }

    @Test fun answerCopyingTheIdDoesNotHideTheServer() = runTest {
        answers = listOf(
            answer("http://192.168.7.66:8096", sender = "192.168.7.66"),
            answer("http://192.168.7.7:8096"),
        )
        assertEquals(
            listOf("http://192.168.7.66:8096/", "http://192.168.7.7:8096/"),
            discovery.find(null).addresses(),
        )
    }

    @Test fun untrustedCertificateIsSaidAndNeverStepsDownToHttp() = runTest {
        net.answer = { if (it.url.isHttps) throw SSLPeerUnverifiedException("x") else FakeNet.Reply(200, info()) }
        answers = listOf(answer("https://192.168.7.7:8920"))
        listening = listOf("192.168.7.7")
        val result = discovery.find("192.168.7.20")
        assertTrue(result.servers.isEmpty())
        assertEquals(JellyfinException.Kind.CERTIFICATE, result.refused.single().kind)
        assertTrue(net.requests.all { it.url.isHttps })
        assertFalse("192.168.7.7" in scanned.single())
        assertFalse(result.refused.single().toString().contains("192.168"))
    }

    @Test fun portScanFindsSilentServers() = runTest {
        net.answer = {
            when (it.url.host) {
                "192.168.7.7", "192.168.7.8" -> FakeNet.Reply(200, info())
                else -> FakeNet.Reply(200, "<html>something else</html>")
            }
        }
        answers = listOf(answer("http://192.168.7.7:8096"))
        listening = listOf("192.168.7.8", "192.168.7.9")
        val result = discovery.find("192.168.7.20")
        assertEquals(listOf("http://192.168.7.7:8096/", "http://192.168.7.8:8096/"), result.addresses())
        // Neighbours only, without this device and without the host already found.
        assertEquals(252, scanned.single().size)
        assertFalse("192.168.7.7" in scanned.single() || "192.168.7.20" in scanned.single())
        assertFalse(result.toString().contains("192.168"))
    }

    @Test fun noPortScanWithoutAHomeAddress() = runTest {
        discovery.find(null)
        discovery.find("8.8.8.8")
        assertTrue(scanned.isEmpty())
    }

    @Test fun answersFromOutsideDoNotUseUpTheLimit() {
        val kept = DiscoveryAnswers(::isHomeAddress)
        repeat(UdpSearch.MAX_ANSWERS * 2) { kept.add(ip("8.8.${it % 200}.1"), "$it") }
        assertFalse(kept.isFull)
        kept.add(ip("192.168.7.7"), "home")
        assertEquals(listOf("home"), kept.toList().map { it.text })
    }

    @Test fun atMostEightAnswersAreCheckedAtOnce() = runTest {
        val running = AtomicInteger()
        val most = AtomicInteger()
        net.answer = {
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            Thread.sleep(50)
            running.decrementAndGet()
            FakeNet.Reply(200, info())
        }
        answers = (1..30).map { answer("http://192.168.7.$it:8096", sender = "192.168.7.$it") }
        assertEquals(30, discovery.find(null).servers.size)
        assertTrue("${most.get()}", most.get() in 2..8)
    }

    @Test fun refusedHostAndSenderAreNeverOfferedOverHttp() = runTest {
        net.answer = { if (it.url.isHttps) throw SSLPeerUnverifiedException("x") else FakeNet.Reply(200, info()) }
        answers = listOf(
            answer("https://192.168.7.7:8920", sender = "192.168.7.8"),
            answer("http://192.168.7.7:8096"),
            answer("http://192.168.7.8:8096", sender = "192.168.7.8"),
            // The same id elsewhere is not hidden by it.
            answer("http://192.168.7.9:8096", sender = "192.168.7.9"),
        )
        val result = discovery.find(null)
        assertEquals(listOf("http://192.168.7.9:8096/"), result.addresses())
        assertEquals(1, result.refused.size)
    }

    @Test fun serverNamesAreMadeFitToShow() = runTest {
        val odd = "a\\u202Eb\\u2066c\\u0007" + "d".repeat(500)
        net.answer = {
            if (it.url.isHttps) throw SSLPeerUnverifiedException("x")
            FakeNet.Reply(200, """{"Id":"$SERVER_ID","ServerName":"$odd","Version":"$odd"}""")
        }
        answers = listOf(
            DiscoveryAnswer(ip("192.168.7.8"), """{"Id":"$SERVER_ID","Address":"https://192.168.7.8","Name":"$odd"}"""),
            answer("http://192.168.7.7:8096"),
        )
        val result = discovery.find(null)
        val expected = "abc" + "d".repeat(97)
        assertEquals(expected, result.refused.single().serverName)
        assertEquals(expected, result.servers.single().serverName)
        assertEquals(expected, result.servers.single().version)
        assertEquals("a", serverText("a\uD83C\uDFAC", max = 2))
    }

    @Test fun searchSendsTheQuestionAndReadsTheAnswers() = runTest {
        DatagramSocket(InetSocketAddress(ip("127.0.0.1"), 0)).use { server ->
            server.soTimeout = 5000
            var question = ""
            val responder = thread {
                val packet = DatagramPacket(ByteArray(100), 100)
                server.receive(packet)
                question = String(packet.data, 0, packet.length)
                fun reply(text: String) =
                    server.send(DatagramPacket(text.toByteArray(), text.length, packet.socketAddress))
                reply("x".repeat(UdpSearch.MAX_BYTES + 100))
                reply("one")
                reply("one")
                repeat(20) { reply("flood $it") }
            }
            val to = InetSocketAddress(ip("127.0.0.1"), server.localPort)
            val found = UdpSearch(to, waitMs = 500, accepted = { true }).ask()
            responder.join()
            assertEquals("who is JellyfinServer?", question)
            assertEquals(listOf("one", "flood 0", "flood 1", "flood 2"), found.map { it.text })
        }
    }
}
