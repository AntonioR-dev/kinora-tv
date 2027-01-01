package it.homecinema.tv.source

import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.data.server.resumeByTitle
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.ui.explorer.libraryRefs
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Test

/** All names and ids are invented. */
class ServerPositionAccessTest {
    private val library = Library(
        sourceId = "plex",
        movies = listOf(
            MovieItem("m", "M", null, files = listOf(FileRef("plex/1/10/a.mkv", 1, 0)), addedMs = 0),
        ),
        shows = emptyList(),
    )
    private val movie = MediaRef(MediaKeys.movie("m"), "m", UserMediaType.MOVIE)

    @Test fun thePartOfAPlexPathIsNoIdOfAPosition() {
        assertEquals(listOf("1"), serverIdsOf("plex/1/10/a.mkv"))
        val seen = SeenPosition(ServerPosition(1, 1), 100)
        val found = resumeByTitle(libraryRefs(library), mapOf("10" to seen), ::serverIdsOf)
        assertEquals(emptyMap<MediaRef, SeenPosition>(), found)
    }

    @Test fun jellyfinPathsKeepTheirIds() {
        assertEquals(listOf("item", "version"), serverIdsOf("jellyfin/item/version/a.mkv"))
        assertEquals(emptyList<String>(), serverIdsOf("Films/a.mkv"))
    }

    @Test fun theIdsAreThoseOfTheSource() {
        val plex = PlexSource("machine-a", "account-a", "Test server", setOf("1"))
        assertEquals(listOf("1"), positionIds(plex, library, listOf(movie)))
    }
}
