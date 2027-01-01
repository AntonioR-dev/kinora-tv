@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.plex

import androidx.media3.common.Player
import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.server.PlaybackReporter
import it.homecinema.tv.data.server.ReportDetails
import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.data.server.refsToMark
import it.homecinema.tv.data.server.reportStateOf
import it.homecinema.tv.data.server.serverStart
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlexReporterTest {
    @get:Rule val folder = TemporaryFolder()

    private object PlainBox : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    private val source = PlexSource(MACHINE, ACCOUNT, "Secret Server", setOf("1"))

    /** Records what reaches the server, and answers as [behave] says. */
    private class Sink : PlexReportSink {
        val sent = mutableListOf<String>()
        val sessions = mutableListOf<String>()
        var behave: suspend () -> Int = { 200 }

        override suspend fun timeline(source: PlexSource, query: Map<String, String>, sessionId: String, last: Boolean): Int {
            assertEquals("/library/metadata/${query["ratingKey"]}", query["key"])
            assertEquals(query["state"] == "stopped", last)
            sent += "${query["ratingKey"]} ${query["state"]} ${query["time"]}/${query["duration"]}"
            sessions += sessionId
            return behave()
        }

        override suspend fun mark(source: PlexSource, ratingKey: String, watched: Boolean): Int {
            sent += "${if (watched) "scrobble" else "unscrobble"} $ratingKey"
            return behave()
        }

        /** What the server holds of each item; an item that is not here cannot be read. */
        val states = HashMap<String, PlexPositionItem>()
        val read = mutableListOf<String>()

        override suspend fun state(source: PlexSource, ratingKey: String): PlexPositionItem {
            read += ratingKey
            return states[ratingKey] ?: throw PlexException(PlexException.Kind.BAD_RESPONSE)
        }
    }

    private val sink = Sink()
    private val on = mutableSetOf("anna")
    private var now = 0L

    private fun TestScope.reporter() =
        PlaybackReporter({ PlexServerSink(sink) }, backgroundScope, { _, profile -> profile in on }, { now }, 1_000, 3_000)

    private fun PlaybackReporter.play(ratingKey: String = "7", profile: String = "anna") =
        playback(source, "plex/$ratingKey/70/film.mkv", profile, ReportDetails(ratingKey, null))

    @Test fun eventsArriveInOrder() = runTest {
        val report = reporter().play()!!
        report.update(ReportState.PLAYING, 0, 100)
        runCurrent()
        report.update(ReportState.PAUSED, 5, 100)
        runCurrent()
        report.seek(50, 100)
        runCurrent()
        report.update(ReportState.PLAYING, 50, 100)
        runCurrent()
        report.update(ReportState.STOPPED, 60, 100)
        runCurrent()

        assertEquals(listOf("7 playing 0/100", "7 paused 5/100", "7 paused 50/100", "7 playing 50/100", "7 stopped 60/100"), sink.sent)
        assertEquals(1, sink.sessions.distinct().size)
    }

    @Test fun whilePlayingItReportsEveryTenSeconds() = runTest {
        val report = reporter().play()!!
        for (second in 0..25) {
            now = second * 1_000L
            report.update(ReportState.PLAYING, now, 100_000)
            runCurrent()
        }
        assertEquals(listOf("7 playing 0/100000", "7 playing 10000/100000", "7 playing 20000/100000"), sink.sent)
    }

    @Test fun whilePausedItReportsEveryTenSeconds() = runTest {
        val report = reporter().play()!!
        for (second in 0..25) {
            now = second * 1_000L
            report.update(ReportState.PAUSED, 1, 100)
            runCurrent()
        }
        assertEquals(List(3) { "7 paused 1/100" }, sink.sent)
    }

    @Test fun oneStopAndPlayingAgainReportsAgain() = runTest {
        val report = reporter().play()!!
        report.update(ReportState.PLAYING, 1, 100)
        runCurrent()
        report.update(ReportState.STOPPED, 2, 100) // to the background
        report.update(ReportState.STOPPED, 2, 100) // then the screen is closed
        report.seek(3, 100)
        now = 60_000
        report.update(ReportState.PAUSED, 2, 100) // back, not playing yet
        report.update(ReportState.STOPPED, 2, 100)
        runCurrent()
        assertEquals(listOf("7 playing 1/100", "7 stopped 2/100"), sink.sent)

        report.update(ReportState.PLAYING, 3, 100)
        runCurrent()
        assertEquals("7 playing 3/100", sink.sent.last())
    }

    @Test fun nothingPlayedNothingStopped() = runTest {
        reporter().play()!!.update(ReportState.STOPPED, 0, 100)
        runCurrent()
        assertTrue(sink.sent.isEmpty())
    }

    @Test fun theStopOfAnEpisodeKeepsItsItemAndPosition() = runTest {
        val reporter = reporter()
        val first = reporter.play("1")!!
        first.update(ReportState.PLAYING, 0, 100)
        first.update(ReportState.STOPPED, 100, 100)
        val second = reporter.play("2")!!
        second.update(ReportState.PLAYING, 0, 200)
        runCurrent()

        assertEquals(listOf("1 stopped 100/100", "2 playing 0/200"), sink.sent)
        assertEquals(2, sink.sessions.distinct().size)
    }

    @Test fun profilesThatDoNotReportSendNothing() = runTest {
        val reporter = reporter()
        assertNull(reporter.play(profile = "bruno"))
        reporter.setWatched(source, "bruno", listOf("7"), true)
        runCurrent()
        assertTrue(sink.sent.isEmpty())
    }

    @Test fun switchingOffDropsWhatWaits() = runTest {
        val reporter = reporter()
        val report = reporter.play()!!
        report.update(ReportState.PLAYING, 1, 100)
        reporter.setWatched(source, "anna", listOf("7"), true)
        on.clear()
        report.update(ReportState.STOPPED, 2, 100)
        runCurrent()
        assertTrue(sink.sent.isEmpty())
    }

    @Test fun eachPlaybackKeepsItsOwnProfile() = runTest {
        on += "bruno"
        val reporter = reporter()
        val anna = reporter.play("1", "anna")!!
        anna.update(ReportState.PLAYING, 1, 100)
        runCurrent()
        on -= "anna"
        anna.update(ReportState.STOPPED, 2, 100) // anna's end, after bruno has taken over
        reporter.play("2", "bruno")!!.update(ReportState.PLAYING, 0, 100)
        runCurrent()
        assertEquals(listOf("1 playing 1/100", "2 playing 0/100"), sink.sent)
    }

    @Test fun failuresAreIgnored() = runTest {
        val report = reporter().play()!!
        for (failure in listOf(IOException("x"), PlexException(PlexException.Kind.NETWORK), RuntimeException())) {
            sink.behave = { throw failure }
            report.seek(1, 100)
            report.update(ReportState.PAUSED, 1, 100)
            runCurrent()
        }
        sink.behave = { 500 }
        report.update(ReportState.PLAYING, 2, 100)
        runCurrent()
        assertEquals("7 playing 2/100", sink.sent.last())
    }

    @Test fun aRefusedAccountEndsThePlaybackReports() = runTest {
        val report = reporter().play()!!
        sink.behave = { throw PlexException(PlexException.Kind.UNAUTHORIZED, 401) }
        report.update(ReportState.PLAYING, 1, 100)
        runCurrent()
        report.update(ReportState.STOPPED, 2, 100)
        runCurrent()
        assertEquals(1, sink.sent.size)
    }

    @Test fun aServerThatHangsNeitherStopsTheWorkerNorGrowsTheQueue() = runTest {
        val report = reporter().play()!!
        sink.behave = { awaitCancellation() }
        report.update(ReportState.PLAYING, 0, 1_000)
        runCurrent()
        for (i in 1..500) report.seek(i.toLong(), 1_000)
        report.update(ReportState.STOPPED, 600, 1_000)
        advanceTimeBy(5_000)
        runCurrent()

        // Only the request in flight and the end: the seeks in between were replaced.
        assertEquals(listOf("7 playing 0/1000", "7 stopped 600/1000"), sink.sent)
    }

    @Test fun manyEndsAreBounded() = runTest {
        val reporter = reporter()
        repeat(100) {
            val report = reporter.play("$it")!!
            report.update(ReportState.PLAYING, 0, 100)
            report.update(ReportState.STOPPED, 1, 100)
        }
        runCurrent()
        assertEquals(PlaybackReporter.MAX_PENDING, sink.sent.size)
        assertEquals("99 stopped 1/100", sink.sent.last())
    }

    @Test fun marksGoInOrderAndGiveUpAfterTwoFailuresInARow() = runTest {
        val reporter = reporter()
        reporter.setWatched(source, "anna", listOf("1", "2"), true)
        reporter.setWatched(source, "anna", listOf("3"), false)
        runCurrent()
        assertEquals(setOf("scrobble 1", "scrobble 2", "unscrobble 3"), sink.sent.toSet())

        sink.sent.clear()
        var calls = 0
        sink.behave = { if (++calls in listOf(1, 3, 4)) throw PlexException(PlexException.Kind.NETWORK) else 200 }
        reporter.setWatched(source, "anna", listOf("1", "2", "3", "4", "5"), true)
        runCurrent()
        assertEquals(listOf("scrobble 1", "scrobble 2", "scrobble 3", "scrobble 4"), sink.sent)
    }

    @Test fun aSeriesMarkLetsReportsGoInBetween() = runTest {
        val reporter = reporter()
        val report = reporter.play()!!
        sink.behave = { delay(100); 200 }
        reporter.setWatched(source, "anna", listOf("1", "2", "3"), true)
        runCurrent()
        report.update(ReportState.PLAYING, 0, 100)
        advanceTimeBy(1_000)
        assertEquals(listOf("scrobble 1", "scrobble 2", "7 playing 0/100", "scrobble 3"), sink.sent)
    }

    @Test fun aWaitingMarkOfTheTitleBeingPlayedGoesBeforeItsReports() = runTest {
        val reporter = reporter()
        sink.behave = { delay(100); 200 }
        reporter.setWatched(source, "anna", listOf("1", "2", "3", "4"), true)
        runCurrent() // "1" is on its way
        val report = reporter.play("4")!!
        report.update(ReportState.PLAYING, 0, 100)
        report.update(ReportState.STOPPED, 50, 100)
        advanceTimeBy(1_000)

        assertEquals(
            listOf("scrobble 1", "scrobble 2", "scrobble 4", "4 stopped 50/100", "scrobble 3"),
            sink.sent.filter { it != "4 playing 0/100" },
        )
        assertEquals(1, sink.sent.count { it == "scrobble 4" })
    }

    @Test fun aLaterOppositeMarkWins() = runTest {
        val reporter = reporter()
        sink.behave = { delay(100); 200 }
        reporter.setWatched(source, "anna", listOf("1", "2", "3"), true)
        runCurrent() // "1" is on its way
        reporter.setWatched(source, "anna", listOf("1", "2", "3"), false)
        advanceTimeBy(1_000)
        assertEquals(listOf("scrobble 1", "unscrobble 1", "unscrobble 2", "unscrobble 3"), sink.sent)
    }

    @Test fun aFullQueueDropsMarksBeforeTheEndOfAPlayback() = runTest {
        val reporter = reporter()
        val report = reporter.play()!!
        report.update(ReportState.PLAYING, 0, 100)
        report.update(ReportState.STOPPED, 1, 100)
        repeat(100) { reporter.setWatched(source, "anna", listOf("k$it"), true) }
        runCurrent()
        assertEquals("7 stopped 1/100", sink.sent.first())
        assertEquals(PlaybackReporter.MAX_PENDING, sink.sent.size)
        assertEquals("scrobble k99", sink.sent.last())
    }

    @Test fun onlyNewlyWatchedRefsAreMarked() {
        val seen = MediaRef("e:s#1:1", "s", UserMediaType.EPISODE, season = 1, episode = 1)
        val unseen = MediaRef("e:s#1:2", "s", UserMediaType.EPISODE, season = 1, episode = 2)
        val state = UserState(watched = mapOf(seen.mediaKey to Watched(seen.type, null, 1, 1, 0)))

        assertEquals(listOf(unseen), refsToMark(state, listOf(seen, unseen), watched = true))
        assertEquals(listOf(seen, unseen), refsToMark(state, listOf(seen, unseen), watched = false))
    }

    /** Real time: the answers of the fake network come from OkHttp's threads. */
    @Test fun theEndReachesAServerThatHasMoved() = runBlocking {
        val moved = "https://10-0-0-9.secrethash.plex.direct:32400"
        var address = ADDRESS
        val net = FakeNet { request ->
            val old = request.url.host == HOST
            when {
                request.url.host == "clients.plex.tv" -> FakeNet.Reply(200, resources(connection(address)))
                old && address != ADDRESS -> {
                    Thread.sleep(600) // longer than progress is given, as a connection timeout is
                    offline()
                }
                request.url.encodedPath == "/identity" -> FakeNet.Reply(200, identity())
                else -> FakeNet.Reply(200, "{}")
            }
        }
        val store = PlexAccountStore(File(folder.root, "accounts.json"), PlainBox)
        store.save(PlexAccount(ACCOUNT, CLIENT, AccountToken(TOKEN), emptyList()))
        val http = PlexHttp(fake = net)
        val session = PlexSession(http, PlexAuth(http), store)
        session.connection(source) // cached at the address it is about to leave
        address = moved
        val scope = CoroutineScope(Dispatchers.Default)
        val reporter = PlaybackReporter({ PlexServerSink(PlexSessionSink { session }) }, scope, { _, _ -> true }, timeoutMs = 200, finalTimeoutMs = 10_000)

        val report = reporter.play()!!
        report.update(ReportState.PLAYING, 0, 100)
        report.update(ReportState.STOPPED, 50, 100)
        val arrived = withTimeoutOrNull(10_000) {
            while (net.requests.none { it.url.host != HOST && it.url.queryParameter("state") == "stopped" }) delay(20)
        }
        scope.cancel()
        assertNotNull(arrived)
    }

    private fun left(offset: Long?, views: Int? = null) =
        PlexPositionItem(viewOffset = offset, viewCount = views)

    @Test fun withoutDetailsNothingOfAPlaybackIsReported() = runTest {
        assertNull(reporter().playback(source, "plex/7/70/film.mkv", "anna"))
        assertTrue(sink.sent.isEmpty())
    }

    @Test fun afterAFailedReadingNothingOfThePlaybackIsReported() = runTest {
        val start = serverStart(ResumeRequest(false, true, 0, null, emptyList()), ReportDetails("7", null)) { null }
        assertNull(reporter().playback(source, "plex/7/70/film.mkv", "anna", start.reports))
    }

    @Test fun marksAndClearsNeedNoDetails() = runTest {
        val reporter = reporter()
        sink.states["2"] = left(5_000)
        reporter.setWatched(source, "anna", listOf("1"), true)
        reporter.setWatched(source, "anna", listOf("3"), false)
        reporter.clearPositions(source, "anna", listOf("2"))
        runCurrent()
        assertEquals(listOf("scrobble 1", "unscrobble 3", "unscrobble 2"), sink.sent)
    }

    @Test fun aPositionIsRemovedOnlyFromATitleWithoutAWatchedMark() = runTest {
        sink.states["1"] = left(0)
        sink.states["2"] = left(null)
        sink.states["3"] = left(5_000, views = 1)
        sink.states["4"] = left(5_000, views = 0)
        val reporter = reporter()
        for (key in listOf("1", "2", "3", "4")) {
            reporter.clearPositions(source, "anna", listOf(key))
            runCurrent()
        }
        assertEquals(listOf("1", "2", "3", "4"), sink.read)
        assertEquals(listOf("unscrobble 4"), sink.sent)
    }

    @Test fun nothingIsRemovedIfTheItemCannotBeRead() = runTest {
        reporter().clearPositions(source, "anna", listOf("1", "2", "3"))
        runCurrent()
        assertEquals(listOf("1", "2"), sink.read) // given up after two failures
        assertTrue(sink.sent.isEmpty())
    }

    @Test fun aWaitingClearGoesBeforeThePlaybackOfTheSameTitle() = runTest {
        val reporter = reporter()
        sink.behave = { delay(100); 200 }
        sink.states["2"] = left(5_000)
        sink.states["4"] = left(5_000)
        reporter.setWatched(source, "anna", listOf("1"), true)
        runCurrent() // "1" is on its way
        reporter.clearPositions(source, "anna", listOf("2", "4"))
        reporter.play("4").let { it!!.update(ReportState.PLAYING, 0, 100) }
        advanceTimeBy(1_000)
        assertTrue(sink.sent.indexOf("unscrobble 4") < sink.sent.indexOf("4 playing 0/100"))
        assertEquals(1, sink.sent.count { it == "unscrobble 4" })
        assertEquals(1, sink.sent.count { it == "unscrobble 2" })
    }

    @Test fun playerStates() {
        assertEquals(ReportState.PLAYING, reportStateOf(Player.STATE_READY, true, true))
        assertEquals(ReportState.PAUSED, reportStateOf(Player.STATE_READY, false, false))
        assertEquals(ReportState.PAUSED, reportStateOf(Player.STATE_READY, false, true))
        assertEquals(ReportState.PAUSED, reportStateOf(Player.STATE_BUFFERING, false, false))
        assertNull(reportStateOf(Player.STATE_BUFFERING, false, true))
        assertNull(reportStateOf(Player.STATE_IDLE, false, false))
        assertEquals(ReportState.STOPPED, reportStateOf(Player.STATE_ENDED, false, true))
    }

    @Test fun marksCoverEveryVersion() {
        fun file(path: String) = FileRef(path, 1, 0)
        val library = Library(
            sourceId = source.id,
            movies = listOf(
                MovieItem("m", "M", null, files = listOf(file("plex/1/10/a.mkv"), file("plex/2/20/b.mkv")), addedMs = 0),
                MovieItem("other", "O", null, files = listOf(file("plex/9/90/c.mkv")), addedMs = 0),
            ),
            shows = listOf(
                ShowItem(
                    "s", "S", null,
                    episodes = listOf(
                        EpisodeItem(file("plex/3/30/d.mkv"), 1, 1, null),
                        EpisodeItem(file("plex/4/40/e.mkv"), 1, 1, null),
                        EpisodeItem(file("plex/5/50/f.mkv"), 1, 2, null),
                    ),
                    addedMs = 0,
                ),
            ),
        )
        val movie = MediaRef(MediaKeys.movie("m"), "m", UserMediaType.MOVIE)
        val episode = MediaRef(MediaKeys.episode("s", 1, 1, ""), "s", UserMediaType.EPISODE)

        assertEquals(listOf("1", "2"), plexRatingKeys(library, listOf(movie)))
        assertEquals(listOf("3", "4"), plexRatingKeys(library, listOf(episode)))
        assertNull(plexRatingKey("Films/a.mkv"))
    }
}
