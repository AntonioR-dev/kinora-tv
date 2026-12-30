package it.homecinema.tv.user

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryAlignTest {
    private fun movie(key: String, id: Int?, vararg absorbed: String) = MovieItem(
        key, key, 1999, files = listOf(FileRef(key, 1, 1)), addedMs = 1,
        meta = id?.let {
            MovieMeta(it, key, null, null, null, null, emptyList(), null, null, emptyList(), null, 1)
        },
        match = MatchState(if (id != null) MatchStatus.MATCHED else MatchStatus.PENDING),
        absorbed = absorbed.map { AbsorbedTitle(it, it) },
    )

    private val library = Library(
        sourceId = "s",
        movies = listOf(movie("m:a", 2, "m:old"), movie("m:pending", null)),
        shows = listOf(
            ShowItem(
                "s:dark", "Dark", null, episodes = emptyList(), addedMs = 1,
                meta = ShowMeta(70, "Dark", null, null, null, emptyList(), null, null, emptyList(), emptyList(), 1),
                match = MatchState(MatchStatus.MATCHED),
            ),
        ),
    )

    private val state = UserState(
        favorites = mapOf("m:old" to Favorite(UserMediaType.MOVIE, null, 1), "s:dark" to Favorite(UserMediaType.SHOW, 7, 1)),
        watched = mapOf(
            "m:a" to Watched(UserMediaType.MOVIE, 1, atMs = 1),
            "e:s:dark#1:1" to Watched(UserMediaType.EPISODE, 7, 1, 1, 1),
            "m:pending" to Watched(UserMediaType.MOVIE, 9, atMs = 1),
            "m:gone" to Watched(UserMediaType.MOVIE, 8, atMs = 1),
        ),
        progress = mapOf("m:old" to Progress(UserMediaType.MOVIE, "m:old", 1, null, null, 10, 100, 1)),
        tracks = mapOf("m:old" to TrackChoice(textOff = true)),
    )

    @Test
    fun `ids follow the library, nothing is removed, and again changes nothing`() {
        val next = state.alignedWith(library)
        assertEquals(listOf(2, 70), next.favorites.values.map { it.tmdbId })
        assertEquals(listOf(2, 70, 9, 8), next.watched.values.map { it.tmdbId })
        assertEquals(2, next.progress.getValue("m:old").tmdbId)
        assertEquals(setOf("m:old", "m:a"), next.tracks.keys)
        assertSame(next, next.alignedWith(library))
        // The title that really has the old id is not watched.
        assertFalse(UserStateIndex(next).isWatched(MediaRef("m:real", "m:real", UserMediaType.MOVIE, 1)))
        assertTrue(UserStateIndex(next).isWatched(MediaRef("m:x", "m:x", UserMediaType.MOVIE, 2)))
    }

    @Test
    fun `a choice of tracks already made is not replaced`() {
        val own = TrackChoice(textDelayMs = 5)
        val next = state.copy(tracks = state.tracks + ("m:a" to own)).alignedWith(library)
        assertEquals(own, next.tracks["m:a"])
    }

    @Test
    fun `a doubtful match writes no id`() {
        val doubtful = movie("m:low", 2).copy(match = MatchState(MatchStatus.LOW_CONFIDENCE))
        val saved = UserState(
            watched = mapOf("m:low" to Watched(UserMediaType.MOVIE, 9, atMs = 1), "m:a" to Watched(UserMediaType.MOVIE, 2, atMs = 1)),
        )
        val next = saved.alignedWith(library.copy(movies = listOf(movie("m:a", 2), doubtful)))
        assertSame(saved, next)
    }

    @Test
    fun `an id removed by a reset is cleared from its keys only`() {
        val unmatched = library.copy(
            movies = listOf(movie("m:a", null), movie("m:pending", null)),
            shows = emptyList(),
            droppedIds = mapOf("m:a" to setOf(1)),
        )
        val next = state.alignedWith(unmatched)
        assertEquals(null, next.watched.getValue("m:a").tmdbId)
        assertEquals(9, next.watched.getValue("m:pending").tmdbId)
        assertEquals(state.watched.keys, next.watched.keys)
        assertSame(state.progress.getValue("m:old"), next.progress.getValue("m:old"))
        val real = MediaRef("m:real", "m:real", UserMediaType.MOVIE, 1)
        assertFalse(UserStateIndex(next.copy(progress = emptyMap())).isWatched(real))
    }

    private class Store(var saved: UserState?) : UserStateStore {
        var saves = 0
        override suspend fun load() = saved
        override suspend fun save(state: UserState) {
            saves++
            saved = state
        }
    }

    @Test
    fun `the state is aligned once loaded, and saved only if it changes`() = runTest {
        val store = Store(state)
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val repo = UserStateRepository(store, scope)
        repo.align(library)
        repo.start()
        advanceUntilIdle()
        assertEquals(state.alignedWith(library), store.saved)
        assertEquals(1, store.saves)

        val again = UserStateRepository(store, scope)
        again.align(library)
        again.start()
        advanceUntilIdle()
        again.align(library)
        advanceUntilIdle()
        again.flush()
        assertEquals(1, store.saves)
    }
}
