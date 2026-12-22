package it.homecinema.tv.profile

import it.homecinema.tv.user.GuestUserStateStore
import it.homecinema.tv.user.UserRepositoryCache
import it.homecinema.tv.user.UserStateRepository
import it.homecinema.tv.user.UserStateStore
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSessionTest {
    private class FakeUserStore : UserStateStore {
        var saved: UserState? = null
        var saveCount = 0
        override suspend fun load(): UserState? = saved
        override suspend fun save(state: UserState) {
            saveCount++
            saved = state
        }
    }

    private class FakeOwner(var id: String? = null) : OwnerStorage {
        override fun owner(): String? = id
        override fun setOwner(id: String) {
            this.id = id
        }
        override fun clear() {
            id = null
        }
    }

    private class FakeData : ProfileData {
        val deleted = mutableListOf<String>()
        var files = emptyList<String>()
        override suspend fun exists(id: String) = false
        override suspend fun delete(id: String) {
            deleted += id
        }
        override suspend fun stateFileNames() = files
        var keys = emptyList<String>()
        override suspend fun prefKeys() = keys
    }

    private val store = FakeProfilesStore()
    private val owner = FakeOwner()
    private val stateStores = HashMap<String, FakeUserStore>()
    private val languages = HashMap<String, String>()
    private val guestChanges = mutableListOf<Boolean>()
    private val data = FakeData()
    private val forgotten = mutableListOf<String>()
    private val created = mutableListOf<String>()
    private val movie = MediaRef("m:tmdb:603", "m:tmdb:603", UserMediaType.MOVIE, tmdbId = 603)

    /** The metadata choice of each profile; the language shown is the choice, else the owner's interface one. */
    private val choices = HashMap<String, String>()
    private val metadata = object : ProfileMetadata {
        var id: String? = null
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun effective() = choices[id] ?: languages[owner.id ?: "default"] ?: "system"
        override suspend fun use(profileId: String?) {
            gate?.await()
            id = profileId
        }
    }

    private fun TestScope.session(): ProfileSession {
        val cache = UserRepositoryCache { id ->
            UserStateRepository(stateStores.getOrPut(id) { FakeUserStore() }, backgroundScope, id)
        }
        return ProfileSession(
            registry = ProfileRepository(store),
            owner = owner,
            repositoryFor = cache::get,
            guestRepository = {
                UserStateRepository(GuestUserStateStore(), backgroundScope, GuestUserStateStore.PROFILE_ID)
            },
            languageOf = { languages[it] ?: "system" },
            onGuestChanged = { guestChanges += it },
            data = data,
            metadata = metadata,
            onCreated = { created += it },
            forget = { id ->
                forgotten += id
                cache.forget(id)?.close()
            },
        )
    }

    /** The state saved before profiles existed. */
    private fun existingData(): FakeUserStore = FakeUserStore().also {
        it.saved = UserState(favorites = mapOf(movie.itemKey to Favorite(UserMediaType.MOVIE, 603, 1L)))
        stateStores["default"] = it
    }

    private fun user(id: String) = Active.User(Profile(id, id, color = "blue", createdMs = 0L))

    @Test fun `the first profile created on an existing install gets default and keeps the data`() = runTest {
        val existing = existingData()
        val session = session()
        session.loadProfiles()
        assertNull(session.active.value)
        assertNull(session.userRepo.value)

        val profile = session.createProfile("Anna", "fox", "blue")!!
        assertEquals("default", profile.id)
        assertNull("creating does not select", session.active.value)
        session.select(Active.User(profile))
        runCurrent()

        assertEquals(existing.saved, session.userRepo.value!!.state.value)
        assertEquals(0, existing.saveCount)
        assertEquals("default", owner.id)
        assertEquals("default", store.saved!!.lastProfileId)
    }

    @Test fun `every new profile is reported once it is in the registry`() = runTest {
        val session = session()
        session.createProfile("Anna", null, "blue")
        session.createProfile("Bruno", null, "blue")
        assertNull("refused name", session.createProfile("Anna", null, "blue"))

        assertEquals(listOf("default", "p1"), created)
    }

    @Test fun `a deletion that left only the source choice behind is swept`() = runTest {
        store.saved = ProfilesFile(profiles = emptyList(), legacyClaimed = true, nextId = 5)
        data.keys = listOf("source", "source@p3")
        session().loadProfiles()

        assertEquals(listOf("p3", "default"), data.deleted)
    }

    @Test fun `entering as guest first leaves the existing data for the first profile`() = runTest {
        val existing = existingData()
        val session = session()
        session.select(Active.Guest)
        session.userRepo.value!!.toggleFavorite(movie)
        runCurrent()
        assertNull(owner.id)

        assertEquals("default", session.createProfile("Anna", null, "blue")!!.id)
        assertEquals(0, existing.saveCount)
    }

    @Test fun `a profile with an invalid name is not created`() = runTest {
        val session = session()
        assertNull(session.createProfile("  ", null, "blue"))
        assertTrue(session.profiles.value.profiles.isEmpty())
    }

    @Test fun `every switch tells whether the guest is in use`() = runTest {
        val session = session()
        session.select(Active.Guest)
        session.select(user("default"))
        session.select(Active.Guest)
        assertEquals(listOf(true, false, true), guestChanges)
    }

    @Test fun `the old profile is flushed before the switch`() = runTest {
        val session = session()
        session.select(user("default"))
        runCurrent()
        session.userRepo.value!!.toggleFavorite(movie)
        assertNull(stateStores["default"]!!.saved)
        session.select(user("p1"))
        assertTrue(movie.itemKey in stateStores["default"]!!.saved!!.favorites)
    }

    @Test fun `switching back finds the same repository`() = runTest {
        val session = session()
        session.select(user("default"))
        val first = session.userRepo.value
        session.select(user("p1"))
        runCurrent()
        assertNotSame(first, session.userRepo.value)
        assertEquals("p1", session.userRepo.value!!.state.value.profileId)
        session.select(user("default"))
        assertSame(first, session.userRepo.value)
        assertEquals(3, session.epoch.value)
    }

    @Test fun `the guest keeps the owner, saves nothing and always starts empty`() = runTest {
        val session = session()
        session.select(user("default"))
        session.select(Active.Guest)
        runCurrent()
        val guest = session.userRepo.value!!
        guest.toggleFavorite(movie)
        assertTrue(movie.itemKey in guest.state.value.favorites)
        assertEquals("default", owner.id)
        assertEquals("guest", guest.state.value.profileId)

        session.select(user("default"))
        session.select(Active.Guest)
        runCurrent()
        assertNotSame(guest, session.userRepo.value)
        assertTrue(session.userRepo.value!!.state.value.favorites.isEmpty())
        assertEquals(setOf("default"), stateStores.keys)
        assertNull(stateStores["default"]!!.saved)
    }

    @Test fun `signing out asks again and the same profile finds its repository`() = runTest {
        val session = session()
        session.select(user("default"))
        val repo = session.userRepo.value
        val epoch = session.epoch.value

        assertSame(repo, session.signOut())
        assertNull(session.active.value)
        assertNull(session.userRepo.value)
        assertEquals(epoch + 1, session.epoch.value)
        assertEquals("default", owner.id)
        assertNull("nothing left to sign out", session.signOut())

        session.select(user("default"))
        assertSame(repo, session.userRepo.value)
    }

    @Test fun `signing out ends the guest`() = runTest {
        val session = session()
        session.select(Active.Guest)
        session.signOut()
        assertEquals(listOf(true, false), guestChanges)
    }

    @Test fun `recreate only when the interface language differs`() = runTest {
        languages["p2"] = "en"
        val session = session()
        assertFalse(session.select(user("default")).needsRecreate)
        assertFalse(session.select(user("p1")).needsRecreate)
        assertTrue(session.select(user("p2")).needsRecreate)
        // The guest keeps showing the last profile's language.
        assertFalse(session.select(Active.Guest).needsRecreate)
        assertTrue(session.select(user("default")).needsRecreate)
    }

    @Test fun `deleting signs out, never saves the pending changes and deletes the data`() = runTest {
        languages["default"] = "it"
        val session = session()
        val first = session.createProfile("Anna", null, "blue")!!
        session.createProfile("Bea", null, "green")
        session.select(Active.User(first))
        runCurrent()
        val repo = session.userRepo.value!!
        repo.toggleFavorite(movie)

        // Bea uses the system language: the picker must be redrawn in it.
        assertTrue(session.deleteActive()!!.needsRecreate)
        advanceUntilIdle()
        repo.toggleFavorite(movie) // a late command through an old reference
        repo.flush()

        assertNull(session.active.value)
        assertNull(session.userRepo.value)
        assertEquals(listOf("default"), forgotten)
        assertEquals(listOf("default"), data.deleted)
        assertEquals(0, stateStores["default"]!!.saveCount)
        assertEquals(listOf("p1"), store.saved!!.profiles.map { it.id })
        assertEquals("p1", owner.id)
    }

    @Test fun `deleting the last profile leaves an empty registry`() = runTest {
        val session = session()
        session.select(Active.User(session.createProfile("Anna", null, "blue")!!))
        assertFalse(session.deleteActive()!!.needsRecreate)
        assertTrue(store.saved!!.profiles.isEmpty())
        assertNull(owner.id)
        assertFalse(session.legacyDataAlive())
        assertEquals("p1", session.createProfile("Bea", null, "blue")!!.id)
    }

    @Test fun `nothing is deleted when the registry cannot be written`() = runTest {
        val session = session()
        val profile = session.createProfile("Anna", null, "blue")!!
        session.select(Active.User(profile))
        store.failSave = true
        assertTrue(runCatching { session.deleteActive() }.isFailure)
        assertEquals(Active.User(profile), session.active.value)
        assertTrue(data.deleted.isEmpty())
        assertTrue(forgotten.isEmpty())
    }

    @Test fun `only the profile in use can be edited or deleted, never by the guest`() = runTest {
        val session = session()
        session.createProfile("Anna", null, "blue")
        session.select(Active.Guest)
        assertNull(session.deleteActive())
        assertNull(session.updateActive("X", null, "blue"))

        session.select(Active.User(store.saved!!.profiles.single()))
        session.updateActive("Anne", "owl", "pink")
        assertEquals("Anne", (session.active.value as Active.User).profile.name)
    }

    @Test fun `a rematch is due only when the metadata language changes`() = runTest {
        choices["p1"] = "system"
        choices["p2"] = "en-US"
        val session = session()
        assertFalse(session.select(user("default")).metadataChanged)
        assertFalse(session.select(user("p1")).metadataChanged)
        assertTrue(session.select(user("p2")).metadataChanged)
        // The guest reads the last profile's language.
        assertFalse(session.select(Active.Guest).metadataChanged)
        assertFalse(session.select(user("p2")).metadataChanged)
        assertTrue(session.select(user("p1")).metadataChanged)
    }

    // "Same as the interface": the change comes from the owner's interface language alone.
    @Test fun `a different interface language also changes the metadata language`() = runTest {
        languages["p1"] = "en"
        val session = session()
        session.select(user("default"))
        assertTrue(session.select(user("p1")).metadataChanged)
    }

    @Test fun `after a deletion the library is still in the deleted profile's language`() = runTest {
        val session = session()
        val anna = session.createProfile("Anna", null, "blue")!!
        val bea = session.createProfile("Bea", null, "green")!!
        choices[anna.id] = "en-US"
        session.select(Active.User(anna))
        session.deleteActive()
        assertEquals(bea.id, metadata.id)
        assertTrue(session.select(Active.User(bea)).metadataChanged)
        assertFalse(session.select(Active.User(bea)).metadataChanged)
    }

    @Test fun `a switch cancelled half way still completes`() = runTest {
        val session = session()
        session.select(user("default"))
        val gate = CompletableDeferred<Unit>()
        metadata.gate = gate
        val job = launch { session.select(user("p1")) }
        runCurrent()
        job.cancel()
        gate.complete(Unit)
        runCurrent()

        assertEquals("p1", owner.id)
        assertEquals("p1", (session.active.value as Active.User).profile.id)
        assertEquals("p1", session.userRepo.value!!.state.value.profileId)
    }

    private val leftovers = listOf("state-default.json", "state-p1.json", "state-p2.json", "state-p9.json")

    private fun claimedRegistry() = ProfilesFile(
        profiles = listOf(Profile("p2", "B", color = "blue", createdMs = 0L)),
        legacyClaimed = true,
        nextId = 3,
    )

    @Test fun `loading finishes interrupted deletions once`() = runTest {
        store.saved = claimedRegistry()
        data.files = leftovers
        val session = session()
        session.loadProfiles()
        session.loadProfiles()
        // Not the listed p2, not p9, which this registry never issued; "default" was claimed and is not listed.
        assertEquals(listOf("p1", "default"), data.deleted)
    }

    @Test fun `loading also finds leftovers that only have preferences`() = runTest {
        store.saved = claimedRegistry().copy(
            profiles = listOf(Profile("default", "A", color = "blue", createdMs = 0L)),
        )
        data.keys = listOf("language", "size@p1", "movie_view@p2", "metadata_language@p2", "edge@p9", "a@b")
        session().loadProfiles()
        assertEquals(listOf("p1", "p2"), data.deleted)
    }

    @Test fun `nothing is swept after a lost or unreadable registry, or before the first profile`() = runTest {
        data.files = leftovers
        store.saved = claimedRegistry()
        store.quarantined = true
        session().loadProfiles()

        store.quarantined = false
        store.failLoad = true
        session().loadProfiles()

        store.failLoad = false
        store.saved = claimedRegistry().copy(legacyClaimed = false)
        session().loadProfiles()

        assertTrue(data.deleted.isEmpty())
    }
}
