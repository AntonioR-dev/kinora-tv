package it.homecinema.tv.library.tmdb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class TmdbKeyManagerTest {
    private val validKey = "0123456789abcdef0123456789abcdef"

    private class FakeStorage(var stored: String? = null, var failLoad: Boolean = false, var failSave: Boolean = false) :
        TmdbKeyStorage {
        var saves = 0
        var clears = 0
        override suspend fun load(): String? {
            if (failLoad) throw IOException("cannot decrypt")
            return stored
        }

        override suspend fun save(key: String) {
            if (failSave) throw IOException("disk full")
            saves++
            stored = key
        }

        override suspend fun clear() {
            clears++
            stored = null
        }
    }

    private fun manager(
        storage: FakeStorage = FakeStorage(),
        buildKey: String = "",
        verifier: suspend (TmdbCredential) -> KeyCheck = { KeyCheck.VALID },
    ) = TmdbKeyManager(storage, buildKey, verifier)

    @Test
    fun submitSavesOnlyWhenValidOrUnreachable() = runTest {
        val storage = FakeStorage()
        var answer = KeyCheck.VALID
        val m = manager(storage, verifier = { answer })
        m.load()

        assertEquals(SubmitResult.Saved(KeyCheck.VALID), m.submit(validKey))
        assertEquals(validKey, storage.stored)
        assertEquals(KeySource.USER, m.state.value.source)

        answer = KeyCheck.UNREACHABLE
        val other = "fedcba9876543210fedcba9876543210"
        assertEquals(SubmitResult.Saved(KeyCheck.UNREACHABLE), m.submit(" $other "))
        assertEquals(other, storage.stored)
        assertEquals(2, storage.saves)
    }

    @Test
    fun submitRejectedDoesNotPersist() = runTest {
        val storage = FakeStorage()
        val m = manager(storage, verifier = { KeyCheck.INVALID })
        m.load()
        assertEquals(SubmitResult.Rejected, m.submit(validKey))
        assertNull(storage.stored)
        assertEquals(0, storage.saves)
        assertEquals(KeySource.NONE, m.state.value.source)
    }

    @Test
    fun badFormatNeverReachesTheVerifier() = runTest {
        var calls = 0
        val m = manager(verifier = { calls++; KeyCheck.VALID })
        m.load()
        assertEquals(SubmitResult.BadFormat, m.submit("abc"))
        assertEquals(0, calls)
    }

    @Test
    fun saveFailureIsReportedAndStateUnchanged() = runTest {
        val m = manager(FakeStorage(failSave = true), buildKey = "build")
        m.load()
        assertEquals(SubmitResult.SaveFailed, m.submit(validKey))
        assertEquals(KeySource.BUILD, m.state.value.source)
    }

    @Test
    fun removeClearsAndFallsBackToBuild() = runTest {
        val storage = FakeStorage(stored = validKey)
        val m = manager(storage, buildKey = "build-key")
        m.load()
        assertEquals(KeySource.USER, m.state.value.source)

        assertTrue(m.remove())
        assertNull(storage.stored)
        assertEquals(KeySource.BUILD, m.state.value.source)
    }

    @Test
    fun removeWithoutBuildKeyGivesNone() = runTest {
        val m = manager(FakeStorage(stored = validKey))
        m.load()
        assertTrue(m.remove())
        assertEquals(KeySource.NONE, m.state.value.source)
    }

    @Test
    fun awaitLoadedSuspendsUntilLoad() = runTest {
        val m = manager(FakeStorage(stored = validKey), buildKey = "build-key")
        var result: EffectiveKey? = null
        backgroundScope.launch { result = m.awaitLoaded() }
        runCurrent()
        assertNull(result)
        // Until the stored key is read, the state only knows the build key.
        assertEquals(KeySource.BUILD, m.state.value.source)

        m.load()
        runCurrent()
        assertEquals(KeySource.USER, result?.source)
    }

    @Test
    fun undecryptableStoredKeyTreatedAsNone() = runTest {
        val storage = FakeStorage(stored = validKey, failLoad = true)
        val m = manager(storage)
        m.load()
        assertEquals(KeySource.NONE, m.state.value.source)
        assertEquals(KeySource.NONE, m.awaitLoaded().source)
        // The manager does not delete: storage drops an undecryptable entry itself, and a transient read
        // error must not erase a good key.
        assertEquals(0, storage.clears)
    }

    @Test
    fun submitCancelledWhileSavingStillPublishesTheKey() = runTest {
        val gate = CompletableDeferred<Unit>()
        var saved: String? = null
        val storage = object : TmdbKeyStorage {
            override suspend fun load(): String? = null
            override suspend fun save(key: String) {
                gate.await()
                saved = key
            }

            override suspend fun clear() {}
        }
        val m = TmdbKeyManager(storage, "") { KeyCheck.VALID }
        m.load()

        val job = launch { m.submit(validKey) }
        runCurrent()
        job.cancel()
        gate.complete(Unit)
        runCurrent()

        assertEquals(validKey, saved)
        assertEquals("disk and state agree", KeySource.USER, m.state.value.source)
    }

    @Test
    fun loadIsIdempotent() = runTest {
        val storage = FakeStorage(stored = validKey)
        val m = manager(storage)
        m.load()
        storage.stored = "changed-behind-our-back"
        m.load()
        assertEquals(KeySource.USER, m.state.value.source)
        assertFalse(m.state.value.credential == null)
    }

    @Test
    fun verifyCurrentIsNullWithoutKeyAndUsesVerifierOtherwise() = runTest {
        val none = manager()
        assertNull(none.verifyCurrent())

        val seen = mutableListOf<TmdbCredential>()
        val withKey = manager(buildKey = "build-key", verifier = { seen += it; KeyCheck.UNREACHABLE })
        assertEquals(KeyCheck.UNREACHABLE, withKey.verifyCurrent())
        assertEquals(1, seen.size)
    }
}
