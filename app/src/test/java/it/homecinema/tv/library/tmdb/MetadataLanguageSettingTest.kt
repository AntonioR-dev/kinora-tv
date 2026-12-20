package it.homecinema.tv.library.tmdb

import java.util.Locale
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The metadata language of each profile. */
class MetadataLanguageSettingTest {
    private class Storage(vararg saved: Pair<String, String>) : MetadataLanguageStorage {
        val values = hashMapOf(*saved)
        var writes = 0
        override suspend fun load(profileId: String) = values[profileId]
        override suspend fun save(profileId: String, value: String) {
            writes++
            values[profileId] = value
        }
    }

    private var legacyChecks = 0

    private fun setting(storage: Storage, initial: String = "default") = MetadataLanguageSetting(
        storage, { Locale.ITALIAN }, hasLegacyLibrary = { legacyChecks++; true }, initialProfile = { initial },
    )

    @Test fun `reload reads the choice of the other profile and set writes only it`() = runTest {
        val storage = Storage("default" to "it-IT", "p1" to "en-US")
        val s = setting(storage)
        assertEquals("it-IT", s.effective())
        s.reloadFor("p1")
        assertEquals("en-US", s.effective())
        assertTrue(s.set("fr-FR"))
        assertEquals(mapOf("default" to "it-IT", "p1" to "fr-FR"), storage.values)
        s.reloadFor("default")
        assertEquals("it-IT", s.effective())
    }

    @Test fun `the legacy decision is only for the default profile`() = runTest {
        val storage = Storage()
        val s = setting(storage, initial = "p1")
        s.load()
        assertEquals(MetadataLanguage.SYSTEM, s.choice.value)
        assertEquals(0, legacyChecks)
        assertEquals(0, storage.writes)
        s.reloadFor("default")
        assertEquals(MetadataLanguage.LEGACY, s.choice.value)
        assertEquals(1, legacyChecks)
        assertEquals(MetadataLanguage.LEGACY, storage.values["default"])
        s.reloadFor("p2")
        assertEquals(MetadataLanguage.SYSTEM, s.choice.value)
        assertEquals(1, storage.writes)
    }

    @Test fun `read only shows the choice and never writes`() = runTest {
        val storage = Storage("p1" to "en-US")
        val s = setting(storage, initial = "p1")
        s.readOnly = true
        assertEquals("en-US", s.effective())
        assertFalse(s.set("fr-FR"))
        s.reloadFor("default")
        assertEquals(0, storage.writes)
    }

    @Test fun `reset goes back to the default without reading or writing`() = runTest {
        val storage = Storage("default" to "en-US")
        val s = setting(storage)
        s.load()
        s.reset()
        s.load()
        assertEquals(MetadataLanguage.SYSTEM, s.choice.value)
        assertEquals(0, storage.writes)
    }
}
