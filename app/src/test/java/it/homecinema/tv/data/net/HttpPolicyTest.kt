package it.homecinema.tv.data.net

import it.homecinema.tv.data.plex.PlexHttp
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownServiceException
import javax.xml.parsers.DocumentBuilderFactory
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.w3c.dom.Element

/** Plain HTTP is allowed by the manifest for home servers only: everything else refuses it in the code. */
class HttpPolicyTest {
    private fun assertRefusesHttp(client: OkHttpClient) {
        assertEquals(listOf(ConnectionSpec.MODERN_TLS), client.connectionSpecs)
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { socket ->
            val request = Request.Builder().url("http://127.0.0.1:${socket.localPort}/").build()
            assertThrows(UnknownServiceException::class.java) { client.newCall(request).execute().close() }
            socket.soTimeout = 200
            assertThrows(SocketTimeoutException::class.java) { socket.accept().close() }
        }
    }

    @Test fun sharedClientRefusesPlainHttp() {
        assertRefusesHttp(HttpClients.okHttp)
    }

    @Test fun everyPlexClientRefusesPlainHttp() {
        val plex = PlexHttp()
        // The LAN clients resolve plex.direct names only, but a literal address is not resolved at all.
        listOf(plex.cloudClient, plex.lanClient, plex.probeClient).forEach(::assertRefusesHttp)
    }

    @Test fun securityConfigForbidsPlainHttpToTheServicesAndTrustsTheSystemOnly() {
        val file = File("src/main/res/xml/network_security_config.xml")
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        fun all(name: String): List<Element> =
            xml.getElementsByTagName(name).let { list -> (0 until list.length).map { list.item(it) as Element } }
        assertEquals(listOf("system"), all("certificates").map { it.getAttribute("src") })
        val closed = all("domain-config").single()
        assertEquals("false", closed.getAttribute("cleartextTrafficPermitted"))
        val domains = all("domain")
        assertEquals(
            listOf("themoviedb.org", "tmdb.org", "plex.tv", "plex.direct", "theintrodb.org", "github.com"),
            domains.map { it.textContent.trim() },
        )
        assertEquals(listOf("true"), domains.map { it.getAttribute("includeSubdomains") }.distinct())
    }
}
