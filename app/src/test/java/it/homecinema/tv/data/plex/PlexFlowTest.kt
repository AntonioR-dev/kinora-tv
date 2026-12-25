package it.homecinema.tv.data.plex

import it.homecinema.tv.data.SecretBox
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** From the server list to a server request, with two different tokens. */
class PlexFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val net = FakeNet { request ->
        when (request.url.encodedPath) {
            "/api/v2/resources" -> FakeNet.Reply(200, resources(connection(ADDRESS)))
            "/identity" -> FakeNet.Reply(200, identity())
            else -> FakeNet.Reply(200, "{}")
        }
    }
    private val http = PlexHttp(fake = net)
    private val auth = PlexAuth(http)

    @Test fun eachTokenStaysOnItsOwnSide() = runTest {
        val server = auth.servers(AccountToken(TOKEN), CLIENT).single()
        val connected = http.connect(server, CLIENT)!!
        http.server(connected, listOf("library", "sections"), CLIENT)

        val (resources, identity, sections) = net.requests
        assertEquals("clients.plex.tv", resources.url.host)
        assertEquals(TOKEN, resources.header("X-Plex-Token"))
        assertEquals(HOST, identity.url.host)
        assertNull(identity.header("X-Plex-Token"))
        assertEquals(HOST, sections.url.host)
        assertEquals(SERVER_TOKEN, sections.header("X-Plex-Token"))
    }

    @Test fun nothingSecretIsLogged() = runTest {
        val logged = StringBuffer()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                logged.append(record.message).append(record.parameters?.joinToString().orEmpty())
                    .append(record.thrown?.stackTraceToString().orEmpty()).append('\n')
            }

            override fun flush() = Unit
            override fun close() = Unit
        }
        val root = Logger.getLogger("")
        val okhttp = Logger.getLogger("okhttp3.OkHttpClient")
        val level = okhttp.level
        val out = System.out
        val err = System.err
        val printed = ByteArrayOutputStream()
        try {
            root.addHandler(handler)
            okhttp.level = Level.ALL
            System.setOut(PrintStream(printed, true))
            System.setErr(PrintStream(printed, true))

            val server = auth.servers(AccountToken(TOKEN), CLIENT).single()
            http.server(http.connect(server, CLIENT)!!, listOf("library"), CLIENT)
            net.answer = { offline() }
            runCatching { auth.servers(AccountToken(TOKEN), CLIENT) }
            http.connect(server, CLIENT)
            net.answer = { FakeNet.Reply(200, "{$TOKEN") }
            runCatching { auth.servers(AccountToken(TOKEN), CLIENT) }
            runCatching { auth.accountId(AccountToken("$TOKEN\n"), CLIENT) }

            val file = PlexAccountStore.fileFor(folder.root)
            file.parentFile!!.mkdirs()
            file.writeText("{$TOKEN")
            PlexAccountStore(file, NoBox).load()
        } finally {
            System.setOut(out)
            System.setErr(err)
            okhttp.level = level
            root.removeHandler(handler)
        }
        assertNoSecret(logged.toString() + printed.toString())
    }

    private object NoBox : SecretBox {
        override fun encrypt(plain: String): String = error("unused")
        override fun decrypt(stored: String): String = error("unused")
    }
}
