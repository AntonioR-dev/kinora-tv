package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.source.JellyfinSource
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** All names and ids are invented. */
class JellyfinPlaybackTest {
    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("1"))
    private val asked = ArrayList<String>()
    private var status = 200
    private var body = info(version("v1", 100), version("v2", 200))
    private var error: Exception? = null

    private val playback = JellyfinPlayback { _, path, query ->
        asked += path.joinToString("/")
        assertEquals(emptyMap<String, String>(), query) // no device profile, no user id
        error?.let { throw it }
        JellyfinResponse(status, body)
    }

    private fun version(id: String, size: Long?, ticks: Long? = null) =
        """{"Id":"$id"${size?.let { ",\"Size\":$it" }.orEmpty()}${ticks?.let { ",\"RunTimeTicks\":$it" }.orEmpty()}}"""

    private fun info(vararg versions: String) = """{"MediaSources":[${versions.joinToString()}],"PlaySessionId":"s"}"""

    private fun resolve(path: String = "jellyfin/item/v2/Film.mkv") = runBlocking { playback.resolve(source, path) }

    private fun file(path: String) = (resolve(path) as JellyfinResolved.Ready).file

    private fun failure(path: String = "jellyfin/item/v2/Film.mkv") = (resolve(path) as JellyfinResolved.Failed).failure

    @Test fun theVersionOfThePathIsChosen() {
        val file = file("jellyfin/item/v2/Film.mkv")
        assertEquals("v2", file.id)
        assertEquals(200L, file.size)
        assertEquals(listOf("Items/item/PlaybackInfo"), asked)
    }

    @Test fun eachEpisodeAsksForItsOwnFile() {
        body = info(version("e1", null))
        assertEquals("e1", file("jellyfin/e1/e1/One.mkv").id)
        body = info(version("e2", 5))
        assertEquals("e2", file("jellyfin/e2/e2/Two.mkv").id)
        assertEquals(listOf("Items/e1/PlaybackInfo", "Items/e2/PlaybackInfo"), asked)
    }

    @Test fun aVersionNotListedIsGoneNeverAnother() {
        assertEquals(PlayFailure.GONE, failure("jellyfin/item/v3/Film.mkv"))
        body = info()
        assertEquals(PlayFailure.GONE, failure())
    }

    @Test fun statuses() {
        val expected = mapOf(
            404 to PlayFailure.GONE,
            403 to PlayFailure.NOT_ALLOWED,
            502 to PlayFailure.UNREACHABLE,
            503 to PlayFailure.UNREACHABLE,
            504 to PlayFailure.UNREACHABLE,
            500 to PlayFailure.OTHER,
        )
        for ((code, failure) in expected) {
            status = code
            assertEquals(failure, failure())
        }
    }

    @Test fun failuresOfTheSession() {
        for (kind in JellyfinException.Kind.entries) {
            error = JellyfinException(kind)
            val expected = when (kind) {
                JellyfinException.Kind.SIGN_IN -> PlayFailure.SIGN_IN
                JellyfinException.Kind.NOT_AVAILABLE -> PlayFailure.NOT_ALLOWED
                JellyfinException.Kind.INVALID_REQUEST -> PlayFailure.OTHER
                else -> PlayFailure.UNREACHABLE
            }
            assertEquals(kind.name, expected, failure())
        }
        error = IOException("accounts file")
        assertEquals(PlayFailure.OTHER, failure())
    }

    @Test fun anAnswerThatCannotBeUsedIsNotAMissingFile() {
        for (unusable in listOf("{}", "<html>", "")) {
            body = unusable
            assertEquals(PlayFailure.OTHER, failure())
        }
    }

    @Test fun aPathThatCouldChangeTheRequestSendsNothing() {
        for (path in listOf(
            "jellyfin/../v/Film.mkv", "jellyfin/./v/Film.mkv", "jellyfin/item/../Film.mkv",
            "jellyfin//v/Film.mkv", "jellyfin/item/v", "plex/item/v/Film.mkv",
        )) {
            assertEquals(path, PlayFailure.GONE, failure(path))
        }
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun reportsNeedTheServerToKnowTheDuration() {
        body = info(version("item", 1, ticks = 10), version("v2", 200, ticks = 10))
        val details = file("jellyfin/item/v2/Film.mkv").reports!!
        assertEquals("v2", details.versionKey)
        assertEquals("s", details.sessionId)

        for (ticks in listOf(null, 0L)) {
            body = info(version("item", 1, ticks = 10), version("v2", 200, ticks = ticks))
            assertNull(file("jellyfin/item/v2/Film.mkv").reports)
        }
    }

    @Test fun theDurationAndEveryVersionAreKept() {
        body = info(version("item", 1, ticks = 10), version("v2", 200, ticks = 600_000_000))
        val file = file("jellyfin/item/v2/Film.mkv")
        assertEquals(60_000L, file.durationMs)
        assertEquals(listOf("item", "v2"), file.versionIds)
    }

    @Test fun reportsNeedTheDurationOfTheItemsOwnVersionToo() {
        body = info(version("item", 1, ticks = null), version("v2", 200, ticks = 10))
        assertNull(file("jellyfin/item/v2/Film.mkv").reports)
        body = info(version("v2", 200, ticks = 10))
        assertNull(file("jellyfin/item/v2/Film.mkv").reports)
    }

    @Test fun cancellationIsNotAFailure() {
        error = CancellationException()
        assertThrows(CancellationException::class.java) { resolve() }
    }
}
