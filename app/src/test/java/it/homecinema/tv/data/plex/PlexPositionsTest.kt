@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.plex

import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.source.PlexSource
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val MINUTE = 60_000L
private const val LENGTH = 100 * MINUTE

/** All names and ids are invented. */
class PlexPositionsTest {
    private val source = PlexSource("machine-a", "account-a", "Test server", setOf("2", "1"))
    private val asked = ArrayList<String>()
    private val pages = ArrayList<PlexPage?>()

    /** The answer for each path. */
    private var answer: suspend (List<String>) -> PlexResponse = { response() }
    private val positions = PlexPositions({ _, path, query, page ->
        assertEquals(emptyMap<String, String>(), query)
        asked += path.joinToString("/")
        pages += page
        answer(path)
    })

    private fun response(vararg items: String, code: Int = 200) = PlexResponse(
        code,
        """{"MediaContainer":{"size":${items.size},"Metadata":[${items.joinToString(",")}]}}""",
        null,
    )

    private fun item(
        id: String,
        offset: Long? = null,
        at: Long? = null,
        duration: Long? = LENGTH,
        type: String = "movie",
    ) = listOfNotNull(
        "\"ratingKey\":\"$id\"",
        "\"type\":\"$type\"",
        offset?.let { "\"viewOffset\":$it" },
        at?.let { "\"lastViewedAt\":$it" },
        duration?.let { "\"duration\":$it" },
    ).joinToString(",", "{", "}")

    private fun seen(offset: Long, at: Long? = null, duration: Long = LENGTH) =
        SeenPosition(ServerPosition(offset, at?.times(1000)), duration)

    private fun title(key: String, vararg ids: String) = PositionTitle(key, ids.first(), ids.first(), ids.toList())

    private fun PlexResponse.seen() = seenOf(positionItems().single())

    @Test fun datesAreInSecondsAndMayBeMissing() {
        assertEquals(seen(5, at = 7), response(item("1", 5, at = 7)).seen())
        assertEquals(seen(5), response(item("1", 5)).seen())
        assertEquals(seen(5), response(item("1", 5, at = 0)).seen())
        assertEquals(seen(0), response(item("1")).seen())
        assertEquals(seen(0), response(item("1", -5)).seen())
    }

    @Test fun aPositionWithoutADurationIsNotRead() {
        assertNull(response(item("1", 5, duration = null)).seen())
        assertNull(response(item("1", 5, duration = 0)).seen())
        assertEquals(seen(0, duration = 0), response(item("1", duration = null)).seen())
    }

    @Test fun onlyAnAnswerThatSaysItIsEmptyIsAnEmptyOne() {
        assertEquals(0, PlexResponse(200, """{"MediaContainer":{"size":0}}""", null).positionItems().size)
        for (bad in listOf(
            PlexResponse(200, """{"MediaContainer":{"size":1}}""", null),
            PlexResponse(200, """{"MediaContainer":{}}""", null),
            PlexResponse(200, "<html>", null),
            response(code = 500),
        )) {
            assertTrue(runCatching { bad.positionItems() }.exceptionOrNull() is PlexException)
        }
    }

    private suspend fun others(own: SeenPosition, vararg others: String) =
        positions.readOthers(source, own, "1", others.toList())

    @Test fun nothingIsAskedOfATitleWithOneItem() = runTest {
        assertEquals(seen(5), others(seen(5), "1", "", ".", "..", "a/b", "2,3"))
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun theNewestOfSeveralCopiesWinsAndATieGoesToThePlayedOne() = runTest {
        answer = { path ->
            when (path.last()) {
                "2" -> response(item("2", 20, at = 9, duration = 5))
                "3" -> response(item("3", 30, at = 4))
                else -> response(item(path.last()))
            }
        }
        assertEquals(seen(20, at = 9), others(seen(10, at = 5), "2", "3", "4"))
        assertEquals(seen(10, at = 9), others(seen(10, at = 9), "2"))
        assertEquals(seen(30, at = 4), others(seen(0, at = 50), "3"))
        assertEquals(seen(0, at = 50), others(seen(0, at = 50), "4"))
    }

    @Test fun aPositionOfACopyNeedsTheDurationOfThePlayedItem() = runTest {
        answer = { response(item("2", 20, at = 9)) }
        assertNull(others(seen(0, duration = 0), "2"))
    }

    @Test fun aCopyThatIsGoneIsLeftOutButAnyOtherFailureIsNoReading() = runTest {
        answer = { response(code = 404) }
        assertEquals(seen(10), others(seen(10), "2"))
        for (bad in listOf<suspend () -> PlexResponse>(
            { response(code = 500) },
            { response() }, // the item is not there
            { PlexResponse(200, """{"MediaContainer":{"size":1}}""", null) },
            { throw IOException("x") },
        )) {
            answer = { bad() }
            assertNull(others(seen(10), "2"))
        }
        answer = { awaitCancellation() }
        val before = currentTime
        assertNull(others(seen(10), "2"))
        assertEquals(3_000L, currentTime - before)
    }

    private fun batch(path: List<String>) = response(*path.last().split(',').map { item(it, 5, at = 1) }.toTypedArray())

    @Test fun manyTitlesAreAskedInGroupsOfTwentyFive() = runTest {
        answer = { batch(it) }
        val titles = (1..60).map { title("k$it", "$it") }
        assertEquals(60, positions.readMany(source, titles).size)
        assertEquals(listOf(25, 25, 10), asked.map { it.substringAfterLast('/').split(',').size })
        assertEquals("library/metadata/" + (51..60).joinToString(","), asked.last())
    }

    @Test fun aFailedGroupLosesOnlyItsOwnTitles() = runTest {
        answer = { if (it.last().startsWith("1,")) response(code = 500) else batch(it) }
        val read = positions.readMany(source, (1..30).map { title("k$it", "$it") })
        assertEquals((26..30).map { "k$it" }.toSet(), read.keys)
    }

    @Test fun aTitleWithAMissingIdOrNoDurationIsLeftOut() = runTest {
        answer = {
            response(
                item("1", 10, at = 5),
                item("2", 20, at = 5),
                item("3", 5, duration = null),
                item("5", duration = null),
                item("6", 40, at = 2),
                item("7"),
            )
        }
        val titles = listOf(
            title("tie", "1", "2"),
            title("untimed", "3"),
            title("missing", "1", "4"),
            title("copyOnly", "5", "6"),
            title("nothing", "7"),
        )
        assertEquals(mapOf("tie" to seen(10, at = 5), "nothing" to seen(0)), positions.readMany(source, titles))
    }

    @Test fun eachChosenLibraryIsAskedWhatThereIsToResume() = runTest {
        answer = { path ->
            val section = path[2]
            response(
                item("m$section", 3 * MINUTE, at = 1),
                item("e$section", 2 * MINUTE, type = "episode"),
                item("short$section", 2 * MINUTE - 1),
                item("next$section", type = "episode"),
                item("clip$section", 3 * MINUTE, type = "clip"),
                item("untimed$section", 3 * MINUTE, duration = null),
            )
        }
        val read = positions.resumable(source)!!
        assertEquals(setOf("m1", "e1", "m2", "e2"), read.keys)
        assertEquals(seen(3 * MINUTE, at = 1), read["m1"])
        assertEquals(listOf("1", "2").map { "hubs/sections/$it/continueWatching/items" }, asked)
        assertEquals(listOf(0 to 50, 0 to 50), pages.map { it!!.start to it.size })
    }

    @Test fun aPartOfTheListIsNoList() = runTest {
        answer = { if (it[2] == "2") response(code = 500) else response(item("m", 3 * MINUTE)) }
        assertNull(positions.resumable(source))
        answer = { if (it[2] == "2") awaitCancellation() else response(item("m", 3 * MINUTE)) }
        assertNull(positions.resumable(source))
    }

    @Test fun cancellationIsNotAFailure() = runTest {
        answer = { throw CancellationException() }
        val reads = listOf<suspend () -> Any?>(
            { others(seen(1), "2") },
            { positions.readMany(source, listOf(title("k", "1"))) },
            { positions.resumable(source) },
        )
        for (read in reads) {
            try {
                read()
                fail("swallowed")
            } catch (e: CancellationException) {
                // expected
            }
        }
    }
}
