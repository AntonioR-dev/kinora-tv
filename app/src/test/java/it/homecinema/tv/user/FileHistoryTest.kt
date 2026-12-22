package it.homecinema.tv.user

import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.ui.catalog.CatalogMapper
import it.homecinema.tv.ui.catalog.FormatStrings
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.FileProgress
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val HOUR = 3_600_000L

class FileHistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = MediaKeys.file("ABCD-1234", "Film/One.mkv")

    /** `UserState` as released before `files`. */
    @Serializable
    private data class OldUserState(
        val version: Int = 1,
        val profileId: String = "default",
        val favorites: Map<String, Favorite> = emptyMap(),
        val watched: Map<String, Watched> = emptyMap(),
        val progress: Map<String, Progress> = emptyMap(),
        val tracks: Map<String, TrackChoice> = emptyMap(),
    )

    @Test fun keyHoldsVolumeAndPath() = assertEquals("f:ABCD-1234:Film/One.mkv", key)

    @Test fun positionsFollowWatchRules() {
        val start = UserState()
        assertEquals(start, start.withFilePosition(key, 60_000, HOUR, 1))
        val kept = start.withFilePosition(key, 600_000, HOUR, 2)
        assertEquals(FileProgress(600_000, HOUR, 2), kept.files[key])
        val done = kept.withFilePosition(key, HOUR * 9 / 10, HOUR, 3)
        assertEquals(FileProgress(0, HOUR, 3, watched = true), done.files[key])
        // Watching it again keeps the mark.
        assertEquals(FileProgress(300_000, HOUR, 4, true), done.withFilePosition(key, 300_000, HOUR, 4).files[key])
        assertTrue(done.progress.isEmpty() && done.watched.isEmpty())
    }

    @Test fun onlyTheMostRecentAreKeptWithTheirTracks() {
        var state = UserState()
        for (i in 1..MAX_FILES) {
            state = state.withTracks("f:v:$i", TrackChoice(textOff = true)).withFilePosition("f:v:$i", HOUR / 2, HOUR, i.toLong())
        }
        state = state.withTracks("m:tmdb:1", TrackChoice(textOff = true))
        // Written with an older clock: still not the one dropped.
        state = state.withFilePosition("f:v:new", HOUR / 2, HOUR, 0)
        assertEquals(MAX_FILES, state.files.size)
        assertTrue("f:v:new" in state.files)
        assertFalse("f:v:1" in state.files)
        assertFalse("f:v:1" in state.tracks)
        assertTrue("f:v:2" in state.tracks)
        assertTrue("m:tmdb:1" in state.tracks)
    }

    @Test fun trackChoicesOfFilesAreLimitedOnTheirOwn() {
        var state = UserState().withTracks("m:tmdb:1", TrackChoice())
        for (i in 1..MAX_FILES + 2) state = state.withTracks("f:v:$i", TrackChoice())
        assertEquals(MAX_FILES + 1, state.tracks.size)
        assertFalse("f:v:2" in state.tracks)
        assertTrue("f:v:3" in state.tracks)
        assertTrue("m:tmdb:1" in state.tracks)
    }

    @Test fun oldStateFileLoads() = runBlocking {
        val file = JsonUserStateStore.fileFor(tmp.root)
        file.parentFile?.mkdirs()
        file.writeText("""{"version":1,"profileId":"default","favorites":{},"watched":{},"progress":{},"tracks":{}}""")
        assertEquals(emptyMap<String, FileProgress>(), JsonUserStateStore(file).load()?.files)
    }

    @Test fun oldBuildReadsTheNewFile() = runBlocking {
        val state = UserState(favorites = mapOf("m:tmdb:603" to Favorite(UserMediaType.MOVIE, 603, atMs = 1)))
            .withTracks(key, TrackChoice(textOff = true))
            .withFilePosition(key, HOUR / 2, HOUR, 2)
        val file = JsonUserStateStore.fileFor(tmp.root)
        JsonUserStateStore(file).save(state)
        val old = JsonUserStateStore.json.decodeFromString<OldUserState>(file.readText())
        assertEquals(1, old.version)
        assertEquals(state.favorites, old.favorites)
        assertEquals(state.tracks, old.tracks)
    }

    @Test fun guestSavesNothing() = runBlocking {
        fun guest() = UserStateRepository(GuestUserStateStore(), CoroutineScope(Dispatchers.Default), profileId = "guest")
        val first = guest().apply { start() }
        first.reportFilePosition(key, HOUR / 2, HOUR)
        first.state.first { key in it.files }
        first.flush()
        val second = guest().apply { start() }
        second.flush()
        assertTrue(second.state.value.files.isEmpty())
        assertTrue(GuestUserStateStore().load().files.isEmpty())
    }

    @Test fun filesNeverAppearOnHome() {
        val fmt = FormatStrings("", "", "", "", "", "", "", "")
        val path = "Film/One.mkv"
        val library = Library(
            sourceId = "x",
            movies = listOf(MovieItem("m:one:", "One", null, files = listOf(FileRef(path, 1L, 1L)), addedMs = 1)),
            shows = emptyList(),
        )
        val without = UserState(
            progress = mapOf("m:one:" to Progress(UserMediaType.MOVIE, "m:one:", positionMs = HOUR / 4, durationMs = HOUR, updatedMs = 1)),
        )
        val with = without.withFilePosition(MediaKeys.file("v", path), HOUR / 2, HOUR, 5)
        val home = CatalogMapper.home(library, without, 10, fmt)
        assertNotEquals(CatalogMapper.home(library, UserState(), 10, fmt), home)
        assertEquals(home, CatalogMapper.home(library, with, 10, fmt))
    }
}
