package it.homecinema.tv.user

import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.Hidden
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.TrackSpec
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UserStateRepositoryTest {
    /** In-memory store (the real one uses Dispatchers.IO, outside virtual time). */
    private class FakeStore(var saved: UserState? = null) : UserStateStore {
        var saveCount = 0
        var failLoad = false
        var failSave = false
        var gate: CompletableDeferred<Unit>? = null
        var saveGate: CompletableDeferred<Unit>? = null
        override suspend fun load(): UserState? {
            gate?.await()
            if (failLoad) throw IllegalStateException("outside the contract")
            return saved
        }
        override suspend fun save(state: UserState) {
            saveGate?.await()
            if (failSave) throw IOException("disk full")
            saveCount++
            saved = state
        }
    }

    private val movie = MediaRef("m:tmdb:603", "m:tmdb:603", UserMediaType.MOVIE, tmdbId = 603)
    private val show = MediaRef("s:tmdb:1399", "s:tmdb:1399", UserMediaType.SHOW, tmdbId = 1399)
    private fun ep(e: Int) = MediaRef(
        MediaKeys.episode("s:tmdb:1399", 1, e, ""), "s:tmdb:1399", UserMediaType.EPISODE, 1399, 1, e,
    )

    private val longMs = 7_200_000L
    private val clock = longArrayOf(1_000L)

    private fun TestScope.repo(store: FakeStore, start: Boolean = true): UserStateRepository {
        val r = UserStateRepository(store, backgroundScope) { clock[0] }
        if (start) {
            r.start()
            runCurrent()
        }
        return r
    }

    /** advanceUntilIdle does not wait for backgroundScope: time is advanced past the write window. */
    private fun TestScope.settle() {
        advanceTimeBy(UserStateRepository.SAVE_DELAY_MS * 2)
        runCurrent()
    }

    @Test fun batchedWritesWithVirtualTime() = runTest {
        val store = FakeStore()
        val r = repo(store)
        r.toggleFavorite(movie)
        assertTrue(movie.itemKey in r.state.value.favorites) // published immediately
        advanceTimeBy(200)
        r.toggleFavorite(show)
        r.reportPosition(ep(1), 600_000, longMs)
        advanceTimeBy(299) // 499 ms after the first change
        assertEquals(0, store.saveCount)
        advanceTimeBy(2)
        assertEquals(1, store.saveCount)
        assertEquals(r.state.value, store.saved)
        assertEquals(2, store.saved!!.favorites.size)
        assertEquals(1, store.saved!!.progress.size)

        r.setWatched(listOf(ep(1)), true)
        settle()
        assertEquals(2, store.saveCount)
        assertEquals(r.state.value, store.saved)
    }

    @Test fun flushWritesImmediatelyAndCancelsPendingOne() = runTest {
        val store = FakeStore()
        val r = repo(store)
        r.flush()
        assertEquals(0, store.saveCount) // nothing to save
        r.toggleFavorite(movie)
        r.flush()
        assertEquals(1, store.saveCount)
        settle()
        assertEquals(1, store.saveCount)
        r.flush()
        assertEquals(1, store.saveCount)
    }

    @Test fun toggleFavoriteAddsAndRemovesUsingClockTime() = runTest {
        val r = repo(FakeStore())
        clock[0] = 42_000
        r.toggleFavorite(movie)
        assertEquals(Favorite(UserMediaType.MOVIE, 603, 42_000), r.state.value.favorites[movie.itemKey])
        r.toggleFavorite(movie)
        assertTrue(r.state.value.favorites.isEmpty())
    }

    @Test fun hidingIsPerEntryAndSurvivesAProgressSave() = runTest {
        val store = FakeStore()
        val r = repo(store)
        r.hide("m:a", UserMediaType.MOVIE, 1, "A", 1999)
        val hidden = r.state.value.hidden
        assertEquals(Hidden(UserMediaType.MOVIE, 1, "A", 1999, clock[0]), hidden.getValue("m:a"))
        // Not a new map: what is browsed is not filtered again while a video plays.
        r.reportPosition(movie, 600_000, longMs)
        assertSame(hidden, r.state.value.hidden)
        settle()
        assertEquals(hidden, store.saved?.hidden)
        r.unhide(setOf("m:a", "m:unknown"))
        assertTrue(r.state.value.hidden.isEmpty())
        assertEquals(1, r.state.value.progress.size)
    }

    @Test fun toggleFavoriteWithEpisodeAppliesToShow() = runTest {
        val r = repo(FakeStore())
        r.toggleFavorite(ep(2))
        assertEquals(UserMediaType.SHOW, r.state.value.favorites["s:tmdb:1399"]?.type)
        assertTrue(UserStateIndex(r.state.value).isFavorite(show))
    }

    @Test fun toggleFavoriteAlsoRemovesEntryWithOldKey() = runTest {
        val store = FakeStore(UserState(favorites = mapOf("m:matrix:1999" to Favorite(UserMediaType.MOVIE, 603, 1))))
        val r = repo(store)
        assertTrue(UserStateIndex(r.state.value).isFavorite(movie))
        r.toggleFavorite(movie)
        assertTrue(r.state.value.favorites.isEmpty())
        assertFalse(UserStateIndex(r.state.value).isFavorite(movie))
    }

    @Test fun setWatchedOnListRemovesProgressEntries() = runTest {
        val r = repo(FakeStore())
        clock[0] = 5_000
        r.reportPosition(ep(1), 600_000, longMs)
        r.reportPosition(ep(2), 900_000, longMs)
        r.reportPosition(movie, 300_000, longMs)
        assertEquals(3, r.state.value.progress.size)
        clock[0] = 9_000
        r.setWatched(listOf(ep(1), ep(2), ep(3)), true)
        val s = r.state.value
        assertEquals(setOf(movie.mediaKey), s.progress.keys)
        assertEquals(setOf(ep(1), ep(2), ep(3)).map { it.mediaKey }.toSet(), s.watched.keys)
        assertEquals(Watched(UserMediaType.EPISODE, 1399, 1, 2, 9_000), s.watched[ep(2).mediaKey])
    }

    @Test fun setWatchedFalseRemovesMarkEvenWithOldKey() = runTest {
        val store = FakeStore(UserState(watched = mapOf("m:matrix:1999" to Watched(UserMediaType.MOVIE, 603, atMs = 1))))
        val r = repo(store)
        assertTrue(UserStateIndex(r.state.value).isWatched(movie))
        r.setWatched(listOf(movie), false)
        assertTrue(r.state.value.watched.isEmpty())
        assertFalse(UserStateIndex(r.state.value).isWatched(movie))
    }

    @Test fun reportPositionAppliesTheRules() = runTest {
        val r = repo(FakeStore())
        clock[0] = 7_000
        r.reportPosition(movie, 119_000, longMs)
        assertNull(r.progressOf(movie.mediaKey))
        r.reportPosition(movie, 120_000, longMs)
        assertEquals(
            Progress(UserMediaType.MOVIE, movie.itemKey, 603, null, null, 120_000, longMs, 7_000),
            r.progressOf(movie.mediaKey),
        )
        r.reportPosition(movie, longMs * 9 / 10, longMs)
        assertNull(r.progressOf(movie.mediaKey))
        assertTrue(movie.mediaKey in r.state.value.watched)
    }

    @Test fun progressWithNewKeyReplacesOldOne() = runTest {
        val old = Progress(UserMediaType.MOVIE, "m:matrix:1999", 603, positionMs = 300_000, durationMs = longMs, updatedMs = 1)
        val r = repo(FakeStore(UserState(progress = mapOf("m:matrix:1999" to old))))
        assertEquals(300_000L, UserStateIndex(r.state.value).progress(movie)?.positionMs)
        r.reportPosition(movie, 400_000, longMs)
        assertEquals(setOf(movie.mediaKey), r.state.value.progress.keys)
    }

    @Test fun setTracksPerMovieOrShow() = runTest {
        val store = FakeStore()
        val r = repo(store)
        val choice = TrackChoice(audio = TrackSpec("it", "DTS 5.1", 6), textOff = true)
        r.setTracks(show.itemKey, choice)
        assertEquals(choice, r.state.value.tracks[show.itemKey])
        val other = TrackChoice(audio = TrackSpec("en"), text = TrackSpec("it"))
        r.setTracks(show.itemKey, other)
        r.flush()
        assertEquals(other, store.saved?.tracks?.get(show.itemKey))
        assertEquals(1, store.saved?.tracks?.size)
    }

    @Test fun clearProgress() = runTest {
        val store = FakeStore()
        val r = repo(store)
        r.reportPosition(movie, 600_000, 0)
        r.clearProgress(movie.mediaKey)
        assertNull(r.progressOf(movie.mediaKey))
        r.clearProgress("missing")
        r.flush()
        assertEquals(1, store.saveCount)
    }

    @Test fun unreadableFileEmptyState() = runTest {
        // JsonUserStateStore returns null after renaming the file to .bad.
        val store = FakeStore(saved = null)
        val r = repo(store)
        assertEquals(UserState(), r.state.value)
        r.toggleFavorite(movie)
        r.flush()
        assertEquals(1, store.saveCount)
    }

    @Test fun changesDuringLoadingAreAppliedOnTopOfLoadedState() = runTest {
        val loaded = UserState(favorites = mapOf(show.itemKey to Favorite(UserMediaType.SHOW, 1399, 1)))
        val store = FakeStore(loaded).apply { gate = CompletableDeferred() }
        val r = repo(store)
        clock[0] = 77
        r.toggleFavorite(movie)
        r.reportPosition(movie, 600_000, longMs)
        r.flush()
        advanceTimeBy(1_000)
        assertEquals(0, store.saveCount) // never write before loading
        clock[0] = 99
        store.gate!!.complete(Unit)
        runCurrent()
        val s = r.state.value
        assertEquals(setOf(show.itemKey, movie.itemKey), s.favorites.keys)
        assertEquals(77L, s.favorites[movie.itemKey]?.atMs)
        assertEquals(77L, s.progress[movie.mediaKey]?.updatedMs)
        settle()
        assertEquals(1, store.saveCount)
        assertEquals(s, store.saved)
    }

    @Test fun loadOutsideContractNeverWrites() = runTest {
        val good = UserState(favorites = mapOf(show.itemKey to Favorite(UserMediaType.SHOW, 1399, 1)))
        val store = FakeStore(good).apply { failLoad = true }
        val r = repo(store)
        r.toggleFavorite(movie)
        assertTrue(movie.itemKey in r.state.value.favorites)
        r.flush()
        settle()
        assertEquals(0, store.saveCount)
        assertEquals(good, store.saved)
    }

    @Test fun writeErrorIsRetried() = runTest {
        val store = FakeStore().apply { failSave = true }
        val r = repo(store)
        r.toggleFavorite(movie)
        settle()
        assertEquals(0, store.saveCount)
        store.failSave = false
        r.flush()
        assertEquals(1, store.saveCount)
        assertEquals(r.state.value, store.saved)
    }

    @Test fun startRunsOnlyOnce() = runTest {
        val store = FakeStore(UserState(favorites = mapOf(show.itemKey to Favorite(UserMediaType.SHOW, 1399, 1))))
        val r = repo(store)
        r.toggleFavorite(movie)
        store.saved = UserState()
        r.start()
        runCurrent()
        assertTrue(movie.itemKey in r.state.value.favorites)
        assertTrue(show.itemKey in r.state.value.favorites)
    }

    @Test fun flushCompletesEvenIfCallerIsCancelled() = runTest {
        val store = FakeStore()
        val r = repo(store)
        r.toggleFavorite(movie)
        store.saveGate = CompletableDeferred()
        val job = launch { r.flush() }
        runCurrent()
        job.cancel()
        store.saveGate!!.complete(Unit)
        runCurrent()
        assertEquals(1, store.saveCount)
        assertEquals(r.state.value, store.saved)
    }
}
