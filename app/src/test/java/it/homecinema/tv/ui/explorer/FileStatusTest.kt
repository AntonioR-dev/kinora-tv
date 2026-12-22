package it.homecinema.tv.ui.explorer

import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.model.FileProgress
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileStatusTest {
    private val path = "Film/One.mkv"
    private val library = Library(
        sourceId = "l-x",
        movies = listOf(MovieItem("m:one:", "One", null, files = listOf(FileRef(path, 1L, 1L)), addedMs = 1)),
        shows = emptyList(),
    )
    private val fileKey = MediaKeys.file("v", path)
    private val user = UserState(
        progress = mapOf("m:one:" to Progress(UserMediaType.MOVIE, "m:one:", positionMs = 200_000, durationMs = 900_000, updatedMs = 1)),
        files = mapOf(fileKey to FileProgress(500_000, 900_000, 2, watched = true)),
    )

    private fun status(ref: MediaRef?, key: String?) = fileStatus(user, UserStateIndex(user), ref, key)

    @Test fun libraryFileUsesLibraryHistory() {
        val ref = libraryRefs(library)[path]
        assertEquals("m:one:", ref?.mediaKey)
        assertEquals(FileStatus(200_000, 900_000, false), status(ref, fileKey))
    }

    @Test fun outsideFileUsesFileHistory() {
        assertNull(libraryRefs(library)["Other/Two.mkv"])
        assertEquals(FileStatus(500_000, 900_000, true), status(null, fileKey))
    }

    @Test fun nothingWithoutAKey() = assertEquals(FileStatus(), status(null, null))
}
