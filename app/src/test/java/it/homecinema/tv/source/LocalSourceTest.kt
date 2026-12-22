package it.homecinema.tv.source

import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.library.store.SourceStores
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalSourceTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val movies = LocalSource("AAAA-BBBB", "USB", "Video/Movies")

    @Test
    fun `the id is stable and does not depend on the label or on slashes`() {
        // SHA-256 of "local|AAAA-BBBB|Video/Movies".
        assertEquals("l-03d89526474781de", movies.id)
        assertEquals(movies.id, LocalSource("AAAA-BBBB", "Other name", "/Video//Movies/").id)
        assertTrue(movies.sameAccess(LocalSource("AAAA-BBBB", "Other name", "Video/Movies")))
        assertNotEquals(movies.id, LocalSource("primary", "USB", "Video/Movies").id)
        assertNotEquals(movies.id, LocalSource("AAAA-BBBB", "USB", "video/movies").id)
    }

    @Test
    fun `a local source is saved and read back by a new process`() = runBlocking {
        val stores = SourceStores(temp.newFolder("library"))
        fun repository() = SourceRepository(
            store = JsonSourceStore(JsonSourceStore.fileFor(temp.root)),
            legacy = object : LegacySmb {
                override suspend fun read(): LegacyFolder? = null
                override suspend fun clear() = Unit
            },
            choices = object : SourceChoices {
                override fun get(profileId: String): String? = null
                override fun set(profileId: String, sourceId: String) = Unit
            },
            box = object : SecretBox {
                override fun encrypt(plain: String) = error("no password")
                override fun decrypt(stored: String) = error("no password")
            },
            isLegacy = stores::isLegacy,
            sweep = stores::sweep,
            profile = { "default" },
            isGuest = { false },
        )
        repository().chooseLocal(movies)

        val read = repository()
        val current = (read.resolve() as CurrentSource.Known).source as LocalSource
        assertEquals(movies.id, current.id)
        assertEquals("AAAA-BBBB", current.volumeId)
        assertEquals("USB", current.volumeLabel)
        assertEquals("Video/Movies", current.folder)
        val saved = read.saved.value.single()
        assertEquals(SourceEntry.TYPE_LOCAL, saved.type)
        assertFalse(JsonSourceStore(JsonSourceStore.fileFor(temp.root)).load()!!.sources.single().legacyStore)
    }

    @Test
    fun `a local source never takes the library files of the versions without sources`() = runBlocking {
        val stores = SourceStores(temp.newFolder("library"))
        assertFalse(stores.isLegacy(movies.id))
        assertTrue("the first network source still does", stores.isLegacy("0123456789abcdef"))
    }
}
