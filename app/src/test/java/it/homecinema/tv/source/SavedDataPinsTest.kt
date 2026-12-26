package it.homecinema.tv.source

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.plex.PlexAccountStore
import it.homecinema.tv.ui.settings.plexReportKey
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * What users already have on disk, as literal text: these values must never be changed to follow the code.
 * All names are invented.
 */
class SavedDataPinsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private object NoLegacy : LegacySmb {
        override suspend fun read(): LegacyFolder? = null
        override suspend fun clear() = Unit
    }

    private class Choices : SourceChoices {
        val map = HashMap<String, String>()
        override fun get(profileId: String) = map[profileId]
        override fun set(profileId: String, sourceId: String) {
            map[profileId] = sourceId
        }
    }

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private val choices = Choices()
    private val file by lazy { File(folder.root, "sources/sources.json") }

    private fun repository() = SourceRepository(
        store = JsonSourceStore(JsonSourceStore.fileFor(folder.root)),
        legacy = NoLegacy,
        choices = choices,
        box = Box,
        isLegacy = { false },
        sweep = {},
        profile = { "default" },
        isGuest = { false },
        clock = { 42L },
    )

    private fun write(text: String) {
        file.parentFile!!.mkdirs()
        file.writeText(text)
    }

    private val entry = """{"id":"p-d54cfe52407c6546","type":"plex","fields":{"machineId":"machine-a",""" +
        """"accountId":"account-a","serverName":"Test server","sections":"1,2"},"legacyStore":false,"addedMs":42}"""

    private val named = entry.replace(
        """"sections":"1,2"""",
        """"sections":"1,2","sectionNames":"[\"Films\",\"Shows, HD\"]"""",
    )

    @Test
    fun `a server entry is written as this exact text`() = runBlocking {
        repository().choosePlex(PlexSource("machine-a", "account-a", "Test server", setOf("2", "1")))
        assertEquals("""{"version":1,"sources":[$entry]}""", file.readText())
        assertEquals("p-d54cfe52407c6546", choices.map["default"])
    }

    @Test
    fun `a server entry with library names is written as this exact text`() = runBlocking {
        val names = listOf("Films", "Shows, HD")
        repository().choosePlex(PlexSource("machine-a", "account-a", "Test server", setOf("2", "1"), names))
        assertEquals("""{"version":1,"sources":[$named]}""", file.readText())
    }

    @Test
    fun `saved server entries load`() = runBlocking {
        for ((text, names) in listOf(entry to emptyList(), named to listOf("Films", "Shows, HD"))) {
            write("""{"version":1,"sources":[$text]}""")
            val source = repository().source("p-d54cfe52407c6546") as PlexSource
            assertEquals("machine-a", source.machineId)
            assertEquals("account-a", source.accountId)
            assertEquals("Test server", source.serverName)
            assertEquals(setOf("1", "2"), source.sections)
            assertEquals(names, source.sectionNames)
            assertEquals("p-d54cfe52407c6546:plex/7/70/a.mkv", mediaKeyOf(source, "plex/7/70/a.mkv"))
        }
    }

    @Test
    fun `an entry of an unknown type is kept, listed as unusable and never replaced`() = runBlocking {
        val unknown = """{"id":"z-1","type":"zzz","fields":{"sections":"1"},"legacyStore":false,"addedMs":1}"""
        val text = """{"version":1,"defaultId":"z-1","sources":[$unknown,$entry]}"""
        write(text)
        choices.map["default"] = "z-1"

        val repo = repository()

        assertNull((repo.resolve() as CurrentSource.Known).source)
        val listed = repo.saved.value.first()
        assertEquals("zzz", listed.type)
        assertNull(listed.server)
        assertNull(listed.local)
        assertNull(listed.plex)
        assertEquals(text, file.readText())
    }

    @Test
    fun `the accounts file and the report keys keep their names`() {
        assertEquals(File(folder.root, "plex/accounts.json"), PlexAccountStore.fileFor(folder.root))
        assertEquals("report:p-d54cfe52407c6546", plexReportKey("p-d54cfe52407c6546", "default"))
        assertEquals("report:p-d54cfe52407c6546@p2", plexReportKey("p-d54cfe52407c6546", "p2"))
    }

    @Test
    fun `a saved accounts file loads`() = runBlocking {
        val accounts = File(folder.root, "plex/accounts.json")
        accounts.parentFile!!.mkdirs()
        accounts.writeText(
            """{"version":1,"accounts":[{"accountId":"account-a","clientId":"client-a","token":"xa-nekot",""" +
                """"servers":[{"machineId":"machine-a","token":"xb-nekot",""" +
                """"address":"x00423:tcerid.xelp.cba.2-0-0-01//:sptth"}]}]}""",
        )
        val read = PlexAccountStore(accounts, Box).load().single()
        assertEquals("account-a", read.accountId)
        assertEquals("client-a", read.clientId)
        assertEquals("machine-a", read.servers.single().machineId)
        assertEquals("https://10-0-0-2.abc.plex.direct:32400/", read.servers.single().address.toString())
    }
}
