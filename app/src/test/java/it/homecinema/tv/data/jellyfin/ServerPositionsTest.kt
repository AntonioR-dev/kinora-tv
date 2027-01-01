@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.data.server.clearedAtMs
import it.homecinema.tv.data.server.kinoraAtMs
import it.homecinema.tv.data.server.serverWins
import it.homecinema.tv.data.server.unchangedSince
import it.homecinema.tv.data.server.withServer
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.catalog.MovieDetailModel
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.ui.catalog.ShowDetailModel
import it.homecinema.tv.ui.catalog.TechInfo
import it.homecinema.tv.ui.detail.DetailLogic
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val MINUTE = 60_000L
private const val LENGTH = 100 * MINUTE

/** All names and ids are invented. */
class ServerPositionsTest {
    private val item = CatalogItem(
        key = "m", type = MediaType.MOVIE, title = "Invented", sortKey = "invented", year = null, posterUrl = null,
        posterLargeUrl = null, backdropUrl = null, backdropSmallUrl = null, logoUrl = null, genres = emptyList(),
        runtimeMin = null, seasonCount = null, collection = null, tmdbId = null, addedMs = 0, unmatched = true,
        wideArtUrl = null, logoSmallUrl = null, posterCropUrl = null, metaLanguage = null,
    )
    private val movieRef = MediaRef("m", "m", UserMediaType.MOVIE)

    private fun movie(progress: Progress? = null) = MovieDetailModel(
        item, null, null, null, TechInfo.EMPTY, emptyList(), emptyList(), movieRef, false, false, progress,
    )

    private fun seen(minutes: Long, playedAt: Long? = 1_000L, length: Long = LENGTH) =
        SeenPosition(ServerPosition(minutes * MINUTE, playedAt), length)

    @Test fun theServersPositionIsShownWhereKinoraHasNoneOrAnOlderOne() {
        val alone = movie().withServer(seen(30), null)
        assertTrue(DetailLogic.canResume(alone.progress))
        assertEquals(Progress(UserMediaType.MOVIE, "m", null, null, null, 30 * MINUTE, LENGTH, 1_000L), alone.progress)

        val own = Progress(UserMediaType.MOVIE, "m", positionMs = 10 * MINUTE, durationMs = LENGTH, updatedMs = 500L)
        assertEquals(30 * MINUTE, movie(own).withServer(seen(30), 500L).progress!!.positionMs)
        assertSame(own, movie(own).withServer(seen(30), 2_000L).progress)
        assertSame(own, movie(own).withServer(seen(30, playedAt = null), 500L).progress)
        assertEquals(0L, movie().withServer(seen(30, playedAt = null), null).progress!!.updatedMs)
    }

    @Test fun nothingToResumeWithoutDurationOrInTheLastTenth() {
        assertNull(movie().withServer(seen(30, length = 0), null).progress)
        assertNull(movie().withServer(seen(90), null).progress)
        assertNull(movie().withServer(seen(0), null).progress)
        assertFalse(serverWins(null, ServerPosition(90 * MINUTE, 1L), LENGTH))
        assertTrue(serverWins(null, ServerPosition(90 * MINUTE - 1, 1L), LENGTH))
    }

    @Test fun whatWasSavedBeforeAChangeByHandIsNotShownAgain() {
        assertNull(kinoraAtMs(null, null, null))
        assertEquals(3L, kinoraAtMs(1L, 3L, 2L))
        assertEquals(5_000L, clearedAtMs(5_000L, null))
        // A server whose clock is ahead.
        assertEquals(9_000L, clearedAtMs(5_000L, 9_000L))
        val cleared = kinoraAtMs(null, null, clearedAtMs(500L, 1_000L))
        assertFalse(DetailLogic.canResume(movie().withServer(seen(30), cleared).progress))
        assertTrue(DetailLogic.canResume(movie().withServer(seen(30, playedAt = 2_000L), cleared).progress))
    }

    @Test fun onAShowOnlyBarsAndStartPositionsChange() {
        fun episode(n: Int) = EpisodeUi(
            MediaRef("e$n", "s", UserMediaType.EPISODE, season = 1, episode = n), 1, n, "E$n", null, null, null,
            FileRef("invented-$n", 1, 0), null, false,
        )
        val show = ShowDetailModel(
            item, null, null, listOf(SeasonUi(1, null, listOf(episode(1), episode(2)))), 1, "e1", emptyList(),
            MediaRef("s", "s", UserMediaType.SHOW), false, false,
        )
        val asked = ArrayList<String>()
        val shown = show.withServer(mapOf("e2" to seen(25))) { asked += it.mediaKey; null }
        val (first, second) = shown.seasons.single().episodes
        assertEquals(episode(1), first)
        assertEquals(25 * MINUTE, second.resumeMs)
        assertEquals(0.25f, second.fraction!!, 0.001f)
        assertEquals(show.startSeason, shown.startSeason)
        assertEquals(show.startEpisodeKey, shown.startEpisodeKey)
        assertEquals(listOf("e2"), asked)
    }

    @Test fun aReadingStartedBeforeAChangeByHandIsNotUsed() {
        val read = mapOf("a" to 1, "b" to 2, "c" to 3)
        assertEquals(mapOf("a" to 1), unchangedSince(read, mapOf("b" to 1), mapOf("b" to 2, "c" to 1)))
    }

    @Test fun theHistoryIsNotAskedWhereTheServerHasNothingToResume() {
        val episode = EpisodeUi(
            MediaRef("e1", "s", UserMediaType.EPISODE, season = 1, episode = 1), 1, 1, "E1", null, null, null,
            FileRef("invented", 1, 0), null, false,
        )
        val show = ShowDetailModel(
            item, null, null, listOf(SeasonUi(1, null, listOf(episode))), 1, "e1", emptyList(),
            MediaRef("s", "s", UserMediaType.SHOW), false, false,
        )
        show.withServer(mapOf("e1" to seen(0))) { error("not asked") }
    }

    @Test fun theTitlesOfASeasonAreThoseOfItsShowWithEveryVersion() {
        fun file(path: String, size: Long, season: Int = 1, number: Int = 1) =
            EpisodeItem(FileRef(path, size, 0), season, number, null)
        fun show(key: String, vararg episodes: EpisodeItem) = ShowItem(key, "Invented", null, emptyList(), episodes.toList(), 0)
        val library = Library(
            sourceId = "source",
            shows = listOf(
                show(
                    "s",
                    file("jellyfin/small/v1/a.mkv", 1),
                    file("jellyfin/large/v2/b.mkv", 2),
                    file("jellyfin/other/v3/c.mkv", 1, season = 2),
                    file("folder/d.mkv", 1, number = 2),
                ),
                show("t", file("jellyfin/else/v4/e.mkv", 1)),
            ),
        )
        val title = jellyfinSeasonTitles(library, "s", 1).single()
        assertEquals(MediaKeys.episode("s", 1, 1, "jellyfin/large/v2/b.mkv"), title.key)
        assertEquals("large" to "v2", title.itemId to title.versionId)
        assertEquals(listOf("small", "v1", "large", "v2"), title.ids)
    }

    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("1"))
    private val requests = ArrayList<List<String>>()

    private fun title(n: Int) = PositionTitle("k$n", "i$n", "i$n", listOf("i$n"))

    private fun entry(id: String, minutes: Long = 5, date: String = "2026-01-01T10:00:00Z", ticks: Long? = LENGTH) =
        """{"Id":"$id"${ticks?.let { ",\"RunTimeTicks\":${it * 10_000}" }.orEmpty()},"UserData":""" +
            """{"PlaybackPositionTicks":${minutes * MINUTE * 10_000},"LastPlayedDate":"$date"}}"""

    private fun positions(answer: suspend (List<String>) -> List<String>) = JellyfinPositions({ _, path, query ->
        assertEquals(listOf("Items"), path)
        assertEquals("true", query["enableUserData"])
        assertEquals("false", query["collapseBoxSetItems"])
        val ids = query.getValue("ids").split(",")
        requests += ids
        JellyfinResponse(200, """{"Items":[${answer(ids).joinToString(",")}]}""")
    })

    @Test fun manyTitlesAreAskedTwentyFiveAtATime() = runTest {
        val read = positions { ids -> ids.map { entry(it) } }.readMany(source, (1..26).map(::title))
        assertEquals(listOf(25, 1), requests.map { it.size })
        assertEquals(26, read.size)
        assertEquals(5 * MINUTE, read.getValue("k26").position.positionMs)
        assertEquals(LENGTH, read.getValue("k26").durationMs)
    }

    @Test fun aTitleWithSomethingMissingIsLeftOut() = runTest {
        val titles = listOf(
            title(1),
            title(2),
            PositionTitle("k3", "i3", "v3", listOf("i3", "v3")),
            title(4),
            title(5),
        )
        val read = positions {
            listOf(entry("i1"), entry("i3"), """{"Id":"i4","RunTimeTicks":10}""", entry("i5", ticks = null))
        }.readMany(source, titles)
        assertEquals(setOf("k1"), read.keys)
    }

    @Test fun ofTheSameDateNotTheItemsAndOtherwiseTheNewest() = runTest {
        val titles = listOf(PositionTitle("k", "i", "v", listOf("i", "v", "o")))
        val same = positions { listOf(entry("i", 10), entry("v", 20), entry("o", 0, "2026-01-09T10:00:00Z")) }
        assertEquals(20 * MINUTE, same.readMany(source, titles).getValue("k").position.positionMs)
        val newer = positions { listOf(entry("i", 10, "2026-01-02T10:00:00Z"), entry("v", 20), entry("o", 30)) }
        assertEquals(10 * MINUTE, newer.readMany(source, titles).getValue("k").position.positionMs)
    }

    @Test fun aFailedRequestLosesOnlyItsOwnTitles() = runTest {
        val read = positions { ids -> if ("i1" in ids) throw JellyfinException(JellyfinException.Kind.NETWORK) else ids.map { entry(it) } }
            .readMany(source, (1..26).map(::title))
        assertEquals(setOf("k26"), read.keys)
    }

    @Test fun whatWasAnsweredInTimeIsKept() = runTest {
        val read = positions { ids -> if ("i26" in ids) awaitCancellation() else ids.map { entry(it) } }
            .readMany(source, (1..26).map(::title))
        assertEquals(25, read.size)
        assertEquals(10_000L, currentTime)
    }

    @Test fun cancellationIsNotSwallowed() = runTest {
        try {
            positions { throw CancellationException("left the page") }.readMany(source, listOf(title(1)))
            fail("expected the cancellation")
        } catch (e: CancellationException) {
            assertEquals("left the page", e.message)
        }
    }
}
