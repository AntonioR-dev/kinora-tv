package it.homecinema.tv.user

import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.store.JsonLibraryStore
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.Hidden
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.TrackChoice
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonUserStateStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val full = UserState(
        favorites = mapOf("m:tmdb:603" to Favorite(UserMediaType.MOVIE, 603, atMs = 11)),
        watched = mapOf(
            "e:s:tmdb:1399#1:3" to Watched(UserMediaType.EPISODE, 1399, 1, 3, atMs = 12),
            "e:s:tmdb:1399#0:fabcdef01" to Watched(UserMediaType.EPISODE, 1399, 0, null, atMs = 13),
        ),
        progress = mapOf(
            "m:tmdb:550" to Progress(UserMediaType.MOVIE, "m:tmdb:550", 550, positionMs = 600_000, durationMs = 0, updatedMs = 14),
        ),
    )

    @Test fun profileFilePath() {
        val root = tmp.root
        assertEquals(File(root, "user/state-default.json"), JsonUserStateStore.fileFor(root))
        assertEquals(File(root, "user/state-p2.json"), JsonUserStateStore.fileFor(root, "p2"))
    }

    @Test fun saveAndReload() = runBlocking {
        val file = JsonUserStateStore.fileFor(tmp.root)
        JsonUserStateStore(file).save(full)
        assertTrue(file.isFile)
        assertFalse(File(file.path + ".tmp").exists())
        assertEquals(full, JsonUserStateStore(file).load())
        assertTrue(file.readText().contains("\"version\""))
    }

    @Test fun fileWithoutTracksIsReadable() = runBlocking {
        // File written before "tracks" existed.
        val file = JsonUserStateStore.fileFor(tmp.root)
        file.parentFile?.mkdirs()
        file.writeText("""{"version":1,"profileId":"default","favorites":{},"watched":{},"progress":{}}""")
        assertEquals(emptyMap<String, Any>(), JsonUserStateStore(file).load()?.tracks)
    }

    @Test fun trackChoiceWithoutDelayReadsZeroAndDelayRoundTrips() = runBlocking {
        val file = JsonUserStateStore.fileFor(tmp.root)
        file.parentFile?.mkdirs()
        // File written before "textDelayMs" existed.
        file.writeText("""{"version":1,"profileId":"default","favorites":{},"watched":{},"progress":{},"tracks":{"m1":{"textOff":true}}}""")
        assertEquals(0, JsonUserStateStore(file).load()?.tracks?.get("m1")?.textDelayMs)
        val state = UserState(tracks = mapOf("m1" to TrackChoice(textDelayMs = -700), "m2" to TrackChoice(textDelayMs = 2500)))
        JsonUserStateStore(file).save(state)
        assertEquals(state, JsonUserStateStore(file).load())
    }

    @Test fun missingFileReturnsNull() = runBlocking {
        assertNull(JsonUserStateStore(JsonUserStateStore.fileFor(tmp.root)).load())
    }

    @Test fun corruptFileBecomesBad() = runBlocking {
        val file = JsonUserStateStore.fileFor(tmp.root)
        file.parentFile!!.mkdirs()
        file.writeText("{ not json")
        assertNull(JsonUserStateStore(file).load())
        assertFalse(file.exists())
        val bad = File(file.path + ".bad")
        assertEquals("{ not json", bad.readText())
    }

    @Test fun futureVersionBecomesBad() = runBlocking {
        val file = JsonUserStateStore.fileFor(tmp.root)
        file.parentFile!!.mkdirs()
        file.writeText("""{"version":2,"profileId":"default"}""")
        assertNull(JsonUserStateStore(file).load())
        assertTrue(File(file.path + ".bad").isFile)
    }

    @Test fun favoritesSurviveLibraryCleanup() = runBlocking {
        val filesDir = tmp.root
        val library = JsonLibraryStore(File(filesDir, "library/library.json"))
        library.save(Library(sourceId = "smb:test"))
        val user = JsonUserStateStore(JsonUserStateStore.fileFor(filesDir))
        user.save(full)
        library.clear() // "Remove folder"
        assertNull(library.load())
        assertEquals(full.favorites, JsonUserStateStore(JsonUserStateStore.fileFor(filesDir)).load()?.favorites)
    }

    @Test fun aStateWithoutHiddenTitlesLoadsAndHidingChangesNothingElse() = runBlocking {
        val file = File(tmp.newFolder(), "state.json")
        file.writeText(
            """{"version":1,"profileId":"default","favorites":{"m:a":{"type":"MOVIE","tmdbId":1,"atMs":1}}}""",
        )
        val store = JsonUserStateStore(file)
        val old = store.load()!!
        assertTrue(old.hidden.isEmpty())
        val next = old.copy(hidden = mapOf("m:a" to Hidden(UserMediaType.MOVIE, 1, "A", 1999, 2)))
        store.save(next)
        val read = store.load()!!
        assertEquals(next, read)
        assertEquals(old, read.copy(hidden = emptyMap()))
    }
}
