package it.homecinema.tv.profile

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonProfilesStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { JsonProfilesStore.fileFor(folder.root) }
    private val store by lazy { JsonProfilesStore(file) }
    private val bad get() = File(file.path + ".bad")

    private fun write(text: String) {
        file.parentFile!!.mkdirs()
        file.writeText(text)
    }

    @Test fun `round trip, without leftovers`() = runBlocking {
        assertNull(store.load())
        val registry = ProfilesFile(
            profiles = listOf(Profile("default", "Anna", "cat", "blue", 5L), Profile("p1", "Bo", null, "green", 6L)),
            lastProfileId = "p1",
            legacyClaimed = true,
            nextId = 2,
        )
        store.save(registry)
        assertEquals(registry, store.load())
        assertTrue(file.path.endsWith("profiles/profiles.json"))
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test fun `a quarantine is remembered, even when the file could not be renamed`() = runBlocking {
        val store = JsonProfilesStore(file) { _, _ -> throw IOException("cannot rename") }
        write("{not json")
        assertFalse(store.wasQuarantined())
        assertNull(store.load())
        assertFalse(file.exists())
        assertTrue(store.wasQuarantined())
    }

    @Test fun `corrupt file is set aside`() = runBlocking {
        write("{not json")
        assertNull(store.load())
        assertTrue(bad.exists())
        assertFalse(file.exists())
    }

    @Test fun `wrong version is set aside`() = runBlocking {
        for (version in listOf(0, 2)) {
            write("""{"version":$version}""")
            assertNull(store.load())
            assertTrue(bad.exists())
            assertFalse(file.exists())
        }
    }

    @Test fun `unknown fields are ignored`() = runBlocking {
        write("""{"version":1,"future":true,"profiles":[{"id":"default","name":"A","color":"blue","createdMs":1,"x":2}]}""")
        assertEquals("A", store.load()!!.profiles.single().name)
    }
}
