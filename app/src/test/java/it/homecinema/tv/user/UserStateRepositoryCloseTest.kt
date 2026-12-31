package it.homecinema.tv.user

import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UserStateRepositoryCloseTest {
    private class SlowStore : UserStateStore {
        var writes = 0
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun load(): UserState? = null
        override suspend fun save(state: UserState) {
            gate?.await()
            writes++
        }
    }

    private val movie = MediaRef("m:tmdb:603", "m:tmdb:603", UserMediaType.MOVIE, tmdbId = 603)
    private val other = MediaRef("m:tmdb:604", "m:tmdb:604", UserMediaType.MOVIE, tmdbId = 604)

    @Test fun `close drops the pending save and stops later ones`() = runTest {
        val store = SlowStore()
        val repository = UserStateRepository(store, backgroundScope)
        repository.start()
        runCurrent()
        repository.toggleFavorite(movie)
        repository.close()
        repository.toggleFavorite(other)
        advanceUntilIdle()
        repository.flush()
        assertEquals(0, store.writes)
    }

    @Test fun `close waits for the write in progress`() = runTest {
        val store = SlowStore().apply { gate = CompletableDeferred() }
        val repository = UserStateRepository(store, backgroundScope)
        repository.start()
        runCurrent()
        repository.toggleFavorite(movie)
        val flushing = launch { repository.flush() }
        runCurrent()
        val closing = launch { repository.close() }
        runCurrent()
        assertFalse(closing.isCompleted)
        store.gate!!.complete(Unit)
        joinAll(flushing, closing)
        assertEquals(1, store.writes)
    }

    @Test fun `guests share one scope and leave nothing running in it`() = runBlocking {
        val job = UserGraph.guestScope.coroutineContext[Job]!!
        repeat(20) {
            UserGraph.guest().apply {
                start()
                toggleFavorite(movie) // schedules a delayed save: a job that is still alive
            }
        }
        assertTrue("guest work runs in the shared scope", job.children.any())
        while (job.children.any()) job.children.toList().joinAll()
        assertTrue(job.children.none())
    }
}
