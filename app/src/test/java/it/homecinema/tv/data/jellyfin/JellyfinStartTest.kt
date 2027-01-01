@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.ReportDetails
import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.source.JellyfinSource
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private const val MINUTE = 60_000L
private const val LENGTH = 100 * MINUTE

/** All names and ids are invented. */
class JellyfinStartTest {
    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("1"))
    private val asked = ArrayList<String>()

    /** The answer for each id; an id that is not here has no position. */
    private val answers = HashMap<String, suspend () -> JellyfinResponse>()
    private val positions = JellyfinPositions({ _, path, query ->
        assertEquals(listOf("UserItems", "UserData"), listOf(path.first(), path.last()))
        assertEquals(emptyMap<String, String>(), query)
        asked += path[1]
        answers[path[1]]?.invoke() ?: data(0)
    })

    private fun data(minutes: Long, date: String? = null) = JellyfinResponse(
        200,
        """{"PlaybackPositionTicks":${minutes * MINUTE * 10_000}${date?.let { ",\"LastPlayedDate\":\"$it\"" }.orEmpty()}}""",
    )

    private fun has(id: String, minutes: Long, date: String? = null) {
        answers[id] = { data(minutes, date) }
    }

    private fun day(n: Int) = "2026-01-0${n}T10:00:00Z"
    private fun at(n: Int) = millisOf(day(n))!!

    private val file = JellyfinFile("v", 1, ReportDetails("v", "s"), LENGTH, listOf("item", "v"))

    private fun request(
        fromStart: Boolean = false,
        reports: Boolean = true,
        kinora: Long = 0,
        at: Long? = null,
        titleIds: List<String> = emptyList(),
        shown: Long = kinora,
    ) = ResumeRequest(fromStart, reports, kinora * MINUTE, at, titleIds, shown * MINUTE)

    private suspend fun start(request: ResumeRequest, of: JellyfinFile = file) =
        jellyfinStart(positions, source, "item", of, request)

    @Test fun nothingIsAskedFromTheStartOrWithoutReportsOrDuration() = runTest {
        has("v", 30, day(5))

        val restart = start(request(fromStart = true, kinora = 10, at = at(1)))
        assertEquals(0L, restart.positionMs)
        assertNotNull(restart.reports)

        val off = start(request(reports = false, kinora = 10, at = at(1)))
        assertEquals(10 * MINUTE, off.positionMs)
        assertNull(off.reports)

        val untimed = start(request(kinora = 10, at = at(1)), JellyfinFile("v", 1))
        assertEquals(10 * MINUTE, untimed.positionMs)
        assertNull(untimed.reports)

        assertEquals(emptyList<String>(), asked)
    }

    @Test fun whoWins() = runTest {
        class Row(val server: Long, val date: String?, val kinora: Long, val at: Long?, val start: Long)
        val rows = listOf(
            Row(0, day(5), 0, null, 0), // nothing to resume on the server, played or not
            Row(0, day(5), 10, at(1), 10),
            Row(90, day(5), 10, at(1), 10), // the last tenth
            Row(120, day(5), 0, null, 0), // past the end
            Row(89, day(5), 10, at(1), 89),
            Row(30, day(5), 0, null, 30), // Kinora has nothing
            Row(30, null, 0, null, 30),
            Row(30, day(5), 10, at(1), 30), // newer
            Row(30, day(5), 0, at(1), 30), // newer than a watched mark
            Row(30, day(1), 10, at(1), 10), // same date
            Row(30, day(1), 10, at(5), 10), // older
            Row(30, null, 10, at(1), 10), // no date
            Row(30, day(1), 0, at(5), 0), // only watched
        )
        for ((n, row) in rows.withIndex()) {
            has("v", row.server, row.date)
            val start = start(request(kinora = row.kinora, at = row.at))
            assertEquals("row $n", row.start * MINUTE, start.positionMs)
            assertNotNull("row $n", start.reports)
        }
    }

    @Test fun theNewestPositionOfAllVersionsIsTakenAndOfTheSameDateNotTheItems() = runTest {
        has("item", 10, day(5))
        has("v", 20, day(5))
        assertEquals(20 * MINUTE, start(request()).positionMs)

        has("other", 40, day(6))
        assertEquals(40 * MINUTE, start(request(titleIds = listOf("item", "other"))).positionMs)

        has("other", 0, day(9)) // no position: its date does not count
        assertEquals(20 * MINUTE, start(request(titleIds = listOf("other"))).positionMs)
    }

    @Test fun eachIdIsAskedOnce() = runTest {
        start(request(titleIds = listOf("item", "v", "other", "..")))
        assertEquals(listOf("item", "v", "other"), asked)
    }

    @Test fun anotherVersionThatIsNotThereIsLeftOut() = runTest {
        has("v", 20, day(5))
        answers["other"] = { JellyfinResponse(404, "") }
        val start = start(request(titleIds = listOf("other")))
        assertEquals(20 * MINUTE, start.positionMs)
        assertNotNull(start.reports)
    }

    @Test fun aFailedReadingKeepsKinorasPositionAndReportsNothing() = runTest {
        val failures = listOf<Pair<String, suspend () -> JellyfinResponse>>(
            "item" to { JellyfinResponse(404, "") },
            "v" to { JellyfinResponse(404, "") },
            "other" to { JellyfinResponse(500, "") },
            "other" to { JellyfinResponse(401, "") },
            "v" to { JellyfinResponse(200, "{}") },
            "v" to { throw JellyfinException(JellyfinException.Kind.NETWORK) },
            "item" to { throw IOException("accounts file") },
            "other" to { awaitCancellation() },
        )
        for ((id, failure) in failures) {
            answers.clear()
            has("v", 20, day(5))
            answers[id] = failure
            val start = start(request(kinora = 10, at = at(1), titleIds = listOf("other")))
            assertEquals(10 * MINUTE, start.positionMs)
            assertNull(start.reports)
        }
        assertEquals("only the last one waits", 3_000L, currentTime)
    }

    @Test fun withoutAReadingThePlaybackStartsWhereThePageSaid() = runTest {
        val off = start(request(reports = false, kinora = 10, shown = 40))
        assertEquals(40 * MINUTE, off.positionMs)
        assertNull(off.reports)

        answers["v"] = { JellyfinResponse(500, "") }
        val failed = start(request(kinora = 10, at = at(1), shown = 40))
        assertEquals(40 * MINUTE, failed.positionMs)
        assertNull(failed.reports)

        assertEquals(0L, start(request(fromStart = true, kinora = 10, shown = 40)).positionMs)
    }

    @Test fun afterAReadingTheServerHasNothingKinorasOwnPositionIsUsed() = runTest {
        has("v", 0)
        val start = start(request(kinora = 10, at = at(1), shown = 40))
        assertEquals(10 * MINUTE, start.positionMs)
        assertNotNull(start.reports)
    }

    @Test fun datesWithAZoneAnOffsetOrNeither() {
        val expected = millisOf("2026-01-01T10:00:00Z")
        assertNotNull(expected)
        assertEquals(expected, millisOf("2026-01-01T11:00:00+01:00"))
        assertEquals(expected, millisOf("2026-01-01T10:00:00"))
        assertEquals(expected, millisOf("2026-01-01T10:00:00.0000000Z"))
        assertNull(millisOf(null))
        assertNull(millisOf("yesterday"))
    }
}
