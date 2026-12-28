package it.homecinema.tv.user

import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserStateIndexTest {
    private val oldMovieKey = "m:matrix:1999"
    private val newMovie = MediaRef("m:tmdb:603", "m:tmdb:603", UserMediaType.MOVIE, tmdbId = 603)

    private val state = UserState(
        favorites = mapOf(oldMovieKey to Favorite(UserMediaType.MOVIE, 603, atMs = 1)),
        watched = mapOf(oldMovieKey to Watched(UserMediaType.MOVIE, 603, atMs = 1)),
        progress = mapOf(
            oldMovieKey to Progress(UserMediaType.MOVIE, oldMovieKey, 603, positionMs = 300_000, durationMs = 8_000_000, updatedMs = 5),
        ),
    )

    @Test fun fallsBackToTmdbIdAfterKeyChange() {
        val index = UserStateIndex(state)
        assertTrue(index.isFavorite(newMovie))
        assertTrue(index.isWatched(newMovie))
        assertEquals(300_000L, index.progress(newMovie)?.positionMs)
    }

    @Test fun directKeyWithoutTmdbId() {
        val index = UserStateIndex(state)
        val sameKey = MediaRef(oldMovieKey, oldMovieKey, UserMediaType.MOVIE)
        assertTrue(index.isWatched(sameKey))
        assertTrue(index.isFavorite(sameKey))
        assertEquals(300_000L, index.progress(sameKey)?.positionMs)
        val other = MediaRef("m:other:2000", "m:other:2000", UserMediaType.MOVIE)
        assertFalse(index.isWatched(other))
        assertNull(index.progress(other))
    }

    @Test fun movieAndShowWithSameTmdbIdAreNotConfused() {
        val show = MediaRef("s:tmdb:603", "s:tmdb:603", UserMediaType.SHOW, tmdbId = 603)
        val index = UserStateIndex(state)
        assertFalse(index.isFavorite(show))
        assertFalse(index.isWatched(show))
        assertNull(index.progress(show))
    }

    @Test fun numberedEpisodeWithFallback() {
        val oldKey = MediaKeys.episode("s:got:2011", 1, 3, "ignored")
        assertEquals("e:s:got:2011#1:3", oldKey)
        val s = UserState(watched = mapOf(oldKey to Watched(UserMediaType.EPISODE, 1399, 1, 3, atMs = 1)))
        val index = UserStateIndex(s)
        val renamed = ep("s:tmdb:1399", 1, 3)
        assertTrue(index.isWatched(renamed))
        assertFalse(index.isWatched(ep("s:tmdb:1399", 1, 4)))
        assertFalse(index.isWatched(ep("s:tmdb:1399", 2, 3)))
    }

    @Test fun episodeWithoutNumberUsesPathKeyAndDoesNotFallBack() {
        val a = MediaKeys.episode("s:tmdb:1399", 0, null, "Series\\GoT\\Specials\\Behind the scenes.mkv")
        val b = MediaKeys.episode("s:tmdb:1399", 0, null, "Series\\GoT\\Specials\\Making of.mkv")
        assertTrue(a.matches(Regex("""e:s:tmdb:1399#0:f[0-9a-f]{8}""")))
        assertEquals(a, MediaKeys.episode("s:tmdb:1399", 0, null, "SERIES\\GOT\\SPECIALS\\BEHIND THE SCENES.MKV"))
        assertTrue(a != b)
        val s = UserState(watched = mapOf(a to Watched(UserMediaType.EPISODE, 1399, 0, null, atMs = 1)))
        val index = UserStateIndex(s)
        assertTrue(index.isWatched(MediaRef(a, "s:tmdb:1399", UserMediaType.EPISODE, 1399, 0, null)))
        assertFalse(index.isWatched(MediaRef(b, "s:tmdb:1399", UserMediaType.EPISODE, 1399, 0, null)))
    }

    @Test fun showFavoriteAppliesToItsEpisodes() {
        val s = UserState(favorites = mapOf("s:got:2011" to Favorite(UserMediaType.SHOW, 1399, atMs = 1)))
        val index = UserStateIndex(s)
        assertTrue(index.isFavorite(ep("s:tmdb:1399", 1, 1)))
        assertTrue(index.isFavorite(MediaRef("e:x", "s:got:2011", UserMediaType.EPISODE)))
    }

    @Test fun mostRecentProgressWinsInFallback() {
        val s = UserState(
            progress = mapOf(
                "a" to Progress(UserMediaType.MOVIE, "a", 7, positionMs = 200_000, durationMs = 1, updatedMs = 10),
                "b" to Progress(UserMediaType.MOVIE, "b", 7, positionMs = 400_000, durationMs = 1, updatedMs = 20),
            ),
        )
        assertEquals(400_000L, UserStateIndex(s).progress(MediaRef("c", "c", UserMediaType.MOVIE, 7))?.positionMs)
    }

    private fun ep(showKey: String, season: Int, episode: Int) =
        MediaRef(MediaKeys.episode(showKey, season, episode, ""), showKey, UserMediaType.EPISODE, 1399, season, episode)

    @Test fun whenATitleWasMarkedWatched() {
        val ref = MediaRef("m:one", "m:one", UserMediaType.MOVIE, tmdbId = 7)
        val state = UserState(watched = mapOf("m:old-key" to Watched(UserMediaType.MOVIE, 7, atMs = 42)))
        assertEquals(42L, UserStateIndex(state).watchedAt(ref))
        assertNull(UserStateIndex(UserState()).watchedAt(ref))
    }
}
