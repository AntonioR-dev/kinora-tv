package it.homecinema.tv.source

import it.homecinema.tv.data.smb.SmbServer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The source id is stored inside every saved library: a changed value would make users lose theirs.
 * These literals must never be updated to follow the code.
 */
class SourceIdTest {
    private fun server(host: String, share: String, folder: String) = SmbServer(host, share, folder, "u", "", "p")

    private val pinned = listOf(
        server("TEST-PC", "Video", "Movies") to "2195b143ceb32cd7",
        SmbServer("test-pc", "VIDEO", "movies", "otheruser", "DOMAIN", "two") to "2195b143ceb32cd7",
        SmbServer("Test-Pc", "video", "MOVIES", "", "", "", guest = true) to "2195b143ceb32cd7",
        server("TEST-PC", "Video", "") to "e681ecc0679ce11f",
        server("NAS", "Media", "Films\\2020\\4K") to "c9dba1f1cdd5642d",
        server("PC", "Film", "CITTÀ È") to "a417f8a25ba0bf15",
    )

    @Test
    fun `source ids are pinned`() {
        for ((server, id) in pinned) {
            val label = server.toString() + "/" + server.folder
            val source = SmbSource(server)
            assertEquals(label, id, sourceIdOf(server))
            assertEquals(label, id, source.id)
            assertEquals(label, server.folder, source.rootPath)
        }
    }

    @Test
    fun `source id does not depend on the default locale`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("2195b143ceb32cd7", sourceIdOf(server("TEST-PC", "VIDEO", "MOVIES")))
        } finally {
            Locale.setDefault(before)
        }
    }
}
