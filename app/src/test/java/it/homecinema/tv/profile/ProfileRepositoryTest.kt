package it.homecinema.tv.profile

import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRepositoryTest {
    private val store = FakeProfilesStore()
    private val repository = ProfileRepository(store) { 42L }

    @Test fun `the first profile claims the existing data in one write`() = runTest {
        val profile = repository.create("Profile 1")!!
        assertEquals(Profile("default", "Profile 1", null, "blue", 42L), profile)
        assertTrue(store.saved!!.legacyClaimed)
        assertEquals(1, store.saved!!.nextId)
        assertEquals(1, store.saveCount)
    }

    @Test fun `loads before changing the saved registry`() = runTest {
        store.saved = ProfilesFile(profiles = listOf(Profile("default", "A", color = "blue", createdMs = 1L)), legacyClaimed = true)
        assertEquals("p1", repository.create("B")!!.id)
        assertEquals(listOf("A", "B"), store.saved!!.profiles.map { it.name })
        assertEquals("green", store.saved!!.profiles.last().color)
    }

    @Test fun `invalid name or full registry creates nothing`() = runTest {
        repeat(8) { repository.create("P$it") }
        assertNull(repository.create("Ninth"))
        assertNull(ProfileRepository(FakeProfilesStore()).create("  "))
        assertEquals(8, store.saveCount)
    }

    @Test fun `a failed save leaves the registry unchanged`() = runTest {
        store.failSave = true
        val result = runCatching { repository.create("A") }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(ProfilesFile(), repository.state.value)

        store.failSave = false
        assertEquals("default", repository.create("A")!!.id)
    }

    @Test fun `an unreadable registry is never overwritten`() = runTest {
        store.failLoad = true
        assertTrue(runCatching { repository.create("A") }.isFailure)
        assertEquals(0, store.saveCount)
    }

    @Test fun `remembers the last profile, ignoring unknown ids`() = runTest {
        repository.create("A")
        repository.setLast("p9")
        assertNull(store.saved!!.lastProfileId)
        repository.setLast("default")
        repository.setLast("default")
        assertEquals("default", store.saved!!.lastProfileId)
        assertEquals(2, store.saveCount)
    }

    @Test fun `update changes only that profile and a failed save changes nothing`() = runTest {
        repository.create("A")
        repository.create("B")
        assertEquals("Z", repository.update("p1", " Z ", "fox", "pink")!!.name)
        assertEquals(listOf("A", "Z"), store.saved!!.profiles.map { it.name })
        assertNull("name taken", repository.update("p1", "a", null, "pink"))
        assertNull("unknown id", repository.update("p9", "Q", null, "pink"))

        store.failSave = true
        assertTrue(runCatching { repository.update("p1", "Y", null, "pink") }.isFailure)
        assertTrue(runCatching { repository.remove("p1") }.isFailure)
        assertEquals(listOf("A", "Z"), repository.state.value.profiles.map { it.name })
    }

    @Test fun `after deleting the last profile default is not issued again`() = runTest {
        repository.create("A")
        repository.setLast("default")
        assertTrue(repository.remove("default"))
        assertTrue(store.saved!!.profiles.isEmpty())
        assertNull(store.saved!!.lastProfileId)
        assertEquals("p1", repository.create("B")!!.id)
    }

    @Test fun `ids with data left on the device are skipped`() = runTest {
        val repo = ProfileRepository(store, idInUse = { it in setOf("default", "p1", "p2") })
        // A normal first run: "default" takes the data saved before profiles existed.
        assertEquals("default", repo.create("A")!!.id)
        assertEquals("p3", repo.create("B")!!.id)
        assertEquals(4, store.saved!!.nextId)
    }

    @Test fun `after a lost registry no existing data is adopted`() = runTest {
        store.quarantined = true
        val repo = ProfileRepository(store, idInUse = { it in setOf("default", "p1") })
        assertEquals("p2", repo.create("A")!!.id)
        assertTrue(store.saved!!.legacyClaimed)
        assertNull(repo.trusted())
    }

    @Test fun `the registry is trusted only when loaded, never lost and claimed`() = runTest {
        assertNull(repository.trusted())
        repository.create("A")
        assertEquals(store.saved, repository.trusted())
        store.failLoad = true
        assertNull(ProfileRepository(store).trusted())
    }
}
