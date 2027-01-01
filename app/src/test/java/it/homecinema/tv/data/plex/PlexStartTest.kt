@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.plex

import it.homecinema.tv.data.server.ReportDetails
import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.source.PlexSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private const val MINUTE = 60_000L
private const val LENGTH = 100 * MINUTE

/** All names and ids are invented. */
class PlexStartTest {
    private val source = PlexSource("machine-a", "account-a", "Test server", setOf("1"))
    private var asked = 0
    private var other: suspend () -> PlexResponse = { PlexResponse(404, "", null) }
    private val positions = PlexPositions({ _, _, _, _ ->
        asked++
        other()
    })

    private fun file(minutes: Long?, at: Long? = null, duration: Long = LENGTH) = PlexFile(
        "/library/parts/1/1/a.mkv", null, 0, ReportDetails("1", null),
        minutes?.let { SeenPosition(ServerPosition(it * MINUTE, at), duration) },
    )

    private fun request(
        fromStart: Boolean = false,
        reports: Boolean = true,
        kinora: Long = 0,
        at: Long? = null,
        titleIds: List<String> = emptyList(),
        shown: Long = kinora,
    ) = ResumeRequest(fromStart, reports, kinora * MINUTE, at, titleIds, shown * MINUTE)

    private suspend fun start(file: PlexFile, request: ResumeRequest) = plexStart(positions, source, "1", file, request)

    @Test fun fromTheStartThePositionIsIgnoredAndReported() = runTest {
        for (file in listOf(file(30, at = 9), file(null))) {
            val start = start(file, request(fromStart = true, kinora = 10, at = 1, titleIds = listOf("1", "2")))
            assertEquals(0L, start.positionMs)
            assertNotNull(start.reports)
        }
        assertEquals(0, asked)
    }

    @Test fun withoutReportingNothingIsReadAndThePageIsFollowed() = runTest {
        val start = start(file(30), request(reports = false, kinora = 10, shown = 12, titleIds = listOf("2")))
        assertEquals(12 * MINUTE, start.positionMs)
        assertNull(start.reports)
        assertEquals(0, asked)
    }

    @Test fun anUnreadPositionIsNotReported() = runTest {
        // The item's own: unreadable, or a position in a title of unknown duration.
        val unread = start(file(null), request(kinora = 10, shown = 12))
        assertEquals(12 * MINUTE, unread.positionMs)
        assertNull(unread.reports)

        // Another copy: a failure, and an answer that takes too long.
        for (bad in listOf<suspend () -> PlexResponse>({ PlexResponse(500, "", null) }, { awaitCancellation() })) {
            other = bad
            val failed = start(file(30), request(shown = 12, titleIds = listOf("1", "2")))
            assertEquals(12 * MINUTE, failed.positionMs)
            assertNull(failed.reports)
        }
    }

    @Test fun whoWins() = runTest {
        class Row(val server: Long, val date: Long?, val kinora: Long, val at: Long?, val start: Long)
        val rows = listOf(
            Row(0, 9, 10, 1, 10),
            Row(0, null, 0, null, 0),
            Row(95, 9, 10, 1, 10),
            Row(90, 9, 0, null, 0),
            Row(30, 9, 0, null, 30),
            Row(30, null, 0, null, 30),
            Row(30, 9, 10, 5, 30),
            Row(30, 5, 10, 5, 10),
            Row(30, 1, 10, 5, 10),
            Row(30, null, 10, 5, 10),
        )
        for ((n, row) in rows.withIndex()) {
            val start = start(file(row.server, row.date), request(kinora = row.kinora, at = row.at))
            assertEquals("row $n", row.start * MINUTE, start.positionMs)
            assertNotNull("row $n", start.reports)
        }
    }
}
