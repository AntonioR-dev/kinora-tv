@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.jellyfin

import androidx.media3.common.C
import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.data.server.PlaybackReporter
import it.homecinema.tv.data.server.ReportDetails
import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val PLAYING = "/Sessions/Playing"
private const val PROGRESS = "/Sessions/Playing/Progress"
private const val STOPPED = "/Sessions/Playing/Stopped"
private const val INFO = "/System/Info/Public"

/** All names and ids are invented. No request leaves the machine. */
class JellyfinReporterTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("1"))
    private val sent = ArrayList<String>()
    private val bodies = ArrayList<String?>()
    private var behave: suspend () -> Int = { 204 }
    private val once = ArrayList<Boolean>()
    private val sink = JellyfinServerSink { _, path, method, json, single ->
        sent += "$method /${path.joinToString("/")}"
        once += single
        bodies += json
        behave()
    }
    private val on = mutableSetOf("anna")
    private var now = 0L

    private fun TestScope.reporter() =
        PlaybackReporter({ sink }, backgroundScope, { _, profile -> profile in on }, { now }, 1_000, 3_000)

    private fun PlaybackReporter.play(
        item: String = "item",
        version: String = "version",
        profile: String = "anna",
        session: String? = "session",
    ) = playback(source, "jellyfin/$item/$version/film.mkv", profile, ReportDetails(version, session))

    private fun posts(vararg paths: String) = paths.map { "POST $it" }

    @Test fun playingThenProgressThenStoppedWithTicks() = runTest {
        val report = reporter().play()!!
        report.update(ReportState.PLAYING, 0, 100_000)
        runCurrent()
        report.update(ReportState.PAUSED, 1_234, 100_000)
        runCurrent()
        report.seek(50_000, 100_000)
        runCurrent()
        report.update(ReportState.STOPPED, 60_000, 100_000)
        runCurrent()

        assertEquals(posts(PLAYING, PROGRESS, PROGRESS, STOPPED), sent)
        fun body(ticks: Long, paused: Boolean) =
            """{"ItemId":"item","MediaSourceId":"version","PlaySessionId":"session",""" +
                """"PositionTicks":$ticks,"IsPaused":$paused,"PlayMethod":"DirectPlay","CanSeek":true}"""
        assertEquals(
            listOf(body(0, false), body(12_340_000, true), body(500_000_000, true), body(600_000_000, false)),
            bodies,
        )
    }

    @Test fun onlyTheStartAndTheProgressAreSentOnce() = runTest {
        val reporter = reporter()
        val report = reporter.play()!!
        for (state in listOf(ReportState.PLAYING, ReportState.PAUSED, ReportState.STOPPED)) {
            report.update(state, 10, 100_000)
            runCurrent()
        }
        reporter.setWatched(source, "anna", listOf("a"), true)
        reporter.setWatched(source, "anna", listOf("b"), false)
        runCurrent()
        assertEquals(listOf(true, true, false, false, false), once)
    }

    @Test fun reportsGoOnWhilePaused() = runTest {
        val report = reporter().play()!!
        for (second in 0..25) {
            now = second * 1_000L
            report.update(ReportState.PAUSED, 5_000, 100_000)
            runCurrent()
        }
        assertEquals(posts(PLAYING, PROGRESS, PROGRESS), sent)
        assertTrue(bodies.all { "\"IsPaused\":true" in it!! })
    }

    @Test fun aStopWithNoKnownPositionSaysFailedAndGivesNone() = runTest {
        for (unknown in listOf(-1L, C.TIME_UNSET)) {
            sent.clear()
            bodies.clear()
            val report = reporter().play()!!
            report.update(ReportState.PLAYING, 10, 100_000)
            runCurrent()
            report.update(ReportState.STOPPED, unknown, 100_000)
            runCurrent()

            assertEquals(posts(PLAYING, STOPPED), sent)
            assertTrue(bodies.last()!!.endsWith(""""CanSeek":true,"Failed":true}"""))
            assertFalse("PositionTicks" in bodies.last()!!)
        }
    }

    @Test fun progressWithNoKnownPositionIsNotSent() = runTest {
        val report = reporter().play()!!
        report.update(ReportState.PLAYING, C.TIME_UNSET, 100_000)
        runCurrent()
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun theFirstRequestIsPlayingEvenIfAWaitingOneWasReplaced() = runTest {
        val report = reporter().play()!!
        report.update(ReportState.PLAYING, 0, 100_000)
        report.update(ReportState.PAUSED, 10, 100_000)
        runCurrent()
        assertEquals(posts(PLAYING), sent)
        assertTrue("\"IsPaused\":true" in bodies.single()!!)
    }

    @Test fun playingAgainAfterAStopStartsAgain() = runTest {
        val report = reporter().play()!!
        for (state in listOf(ReportState.PLAYING, ReportState.STOPPED, ReportState.PLAYING, ReportState.PAUSED)) {
            report.update(state, 10, 100_000)
            runCurrent()
        }
        assertEquals(posts(PLAYING, STOPPED, PLAYING, PROGRESS), sent)
    }

    @Test fun aFailedFirstRequestIsNotRepeated() = runTest {
        behave = { throw JellyfinException(JellyfinException.Kind.NETWORK) }
        val report = reporter().play()!!
        report.update(ReportState.PLAYING, 0, 100_000)
        runCurrent()
        behave = { 204 }
        report.update(ReportState.PAUSED, 5, 100_000)
        runCurrent()
        assertEquals(posts(PLAYING, PROGRESS), sent)
    }

    @Test fun anExpiredSignInEndsThatPlaybackOnly() = runTest {
        val reporter = reporter()
        behave = { throw JellyfinException(JellyfinException.Kind.SIGN_IN) }
        val report = reporter.play()!!
        report.update(ReportState.PLAYING, 0, 100_000)
        runCurrent()
        report.update(ReportState.STOPPED, 5, 100_000)
        runCurrent()
        assertEquals(posts(PLAYING), sent)

        behave = { 204 }
        reporter.play()!!.update(ReportState.PLAYING, 0, 100_000)
        runCurrent()
        assertEquals(posts(PLAYING, PLAYING), sent)
    }

    @Test fun aFileWithNoDetailsIsNotReportedButCanBeMarked() = runTest {
        val reporter = reporter()
        assertNull(reporter.playback(source, "jellyfin/item/version/film.mkv", "anna"))
        reporter.setWatched(source, "anna", listOf("item"), true)
        runCurrent()
        assertEquals(listOf("POST /UserPlayedItems/item"), sent)
    }

    @Test fun aSwitchedOffProfileSendsNothing() = runTest {
        val reporter = reporter()
        assertNull(reporter.play(profile = "bruno"))
        reporter.setWatched(source, "bruno", listOf("item"), true)
        runCurrent()

        val report = reporter.play()!!
        on.clear()
        report.update(ReportState.PLAYING, 0, 100_000)
        runCurrent()
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun marksUsePostAndDeleteWithNoBody() = runTest {
        val reporter = reporter()
        reporter.setWatched(source, "anna", listOf("a"), true)
        reporter.setWatched(source, "anna", listOf("b"), false)
        runCurrent()
        assertEquals(listOf("POST /UserPlayedItems/a", "DELETE /UserPlayedItems/b"), sent)
        assertEquals(listOf(null, null), bodies)
    }

    @Test fun aWaitingShowMarkGoesBeforeThePlaybackOfItsEpisode() = runTest {
        val reporter = reporter()
        val gate = CompletableDeferred<Unit>()
        behave = { gate.await(); 204 }
        reporter.setWatched(source, "anna", listOf("e1", "e2", "e3"), true)
        runCurrent()
        reporter.play(item = "e3", version = "other").let { it!!.update(ReportState.PLAYING, 0, 100_000) }
        gate.complete(Unit)
        runCurrent()

        val playing = sent.indexOf("POST $PLAYING")
        assertTrue(sent.indexOf("POST /UserPlayedItems/e3") in 0 until playing)
    }

    @Test fun removedProgressIsSetToZeroOnEveryId() = runTest {
        val reporter = reporter()
        reporter.clearPositions(source, "anna", listOf("a", "a2"))
        runCurrent()
        assertEquals(listOf("POST /UserItems/a/UserData", "POST /UserItems/a2/UserData"), sent)
        assertEquals(List(2) { """{"PlaybackPositionTicks":0}""" }, bodies)
        assertEquals(listOf(false, false), once)
    }

    @Test fun aClearGoesAfterAWaitingStopAndDropsNoMark() = runTest {
        val reporter = reporter()
        val gate = CompletableDeferred<Unit>()
        behave = { gate.await(); 204 }
        val report = reporter.play()!!
        report.update(ReportState.PLAYING, 0, 100_000)
        runCurrent()
        report.update(ReportState.STOPPED, 50, 100_000)
        reporter.setWatched(source, "anna", listOf("item"), true)
        reporter.clearPositions(source, "anna", listOf("item"))
        gate.complete(Unit)
        runCurrent()

        assertEquals(
            listOf(
                "POST $PLAYING", "POST $STOPPED", "POST /UserPlayedItems/item", "POST /UserItems/item/UserData",
            ),
            sent,
        )
    }

    @Test fun aWholeShowMarkedUnwatchedIsNotCutShort() = runTest {
        val reporter = reporter()
        val ids = (1..100).map { "e$it" }
        reporter.setWatched(source, "anna", ids, false)
        reporter.clearPositions(source, "anna", ids)
        runCurrent()

        assertEquals(100, sent.count { it.startsWith("DELETE /UserPlayedItems/") })
        assertEquals(100, sent.count { it.startsWith("POST /UserItems/") })
    }

    @Test fun aWaitingClearGoesBeforeThePlaybackOfItsTitle() = runTest {
        val reporter = reporter()
        val gate = CompletableDeferred<Unit>()
        behave = { gate.await(); 204 }
        reporter.clearPositions(source, "anna", listOf("e1", "e2", "e3", "other"))
        runCurrent()
        reporter.play(item = "e3", version = "other").let { it!!.update(ReportState.PLAYING, 0, 100_000) }
        gate.complete(Unit)
        runCurrent()

        val playing = sent.indexOf("POST $PLAYING")
        for (id in listOf("e3", "other")) {
            assertTrue(id, sent.indexOf("POST /UserItems/$id/UserData") in 0 until playing)
        }
        assertEquals(4, sent.count { it.startsWith("POST /UserItems/") })
    }

    @Test fun aProfileThatDoesNotReportClearsNothing() = runTest {
        val reporter = reporter()
        reporter.clearPositions(source, "bruno", listOf("a"))
        runCurrent()
        assertEquals(emptyList<String>(), sent)
        assertFalse(reporter.reports(source.id, "bruno"))
        assertTrue(reporter.reports(source.id, "anna"))
    }

    @Test fun paths() {
        assertEquals("item", jellyfinItemId("jellyfin/item/version/a.mkv"))
        for (path in listOf("jellyfin/../v/a", "jellyfin/./v/a", "jellyfin//v/a", "jellyfin/i/v", "plex/i/v/a")) {
            assertNull(path, jellyfinItemId(path))
        }
    }

    @Test fun marksCoverEveryVersion() {
        fun file(path: String) = FileRef(path, 1, 0)
        val library = Library(
            sourceId = source.id,
            movies = listOf(
                MovieItem(
                    "m", "M", null,
                    files = listOf(file("jellyfin/a/a/a.mkv"), file("jellyfin/a/a2/b.mkv"), file("jellyfin/b/b/c.mkv")),
                    addedMs = 0,
                ),
            ),
            shows = listOf(
                ShowItem("s", "S", null, episodes = listOf(EpisodeItem(file("jellyfin/e/e/d.mkv"), 1, 1, null)), addedMs = 0),
            ),
        )
        val refs = listOf(
            MediaRef(MediaKeys.movie("m"), "m", UserMediaType.MOVIE),
            MediaRef(MediaKeys.episode("s", 1, 1, ""), "s", UserMediaType.EPISODE),
        )
        assertEquals(listOf("a", "b", "e"), jellyfinItemIds(library, refs))
        assertEquals(listOf("a", "a2", "b", "e"), jellyfinPositionIds(library, refs))
    }

    // Through the real session: what goes on the wire.

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    /** A signed-in session whose server answers its public info, and then as [reply] says. */
    private fun session(reply: (Request) -> FakeNet.Reply): Pair<JellyfinSession, FakeNet> {
        val net = FakeNet { request ->
            if (request.url.encodedPath == INFO) {
                FakeNet.Reply(200, """{"Id":"server-a","Version":"12.4.0"}""")
            } else {
                reply(request)
            }
        }
        val http = JellyfinHttp(fake = net)
        val store = JellyfinAccountStore(File(folder.root, "jellyfin/accounts.json"), Box)
        val address = JellyfinAddress.parse("http://192.168.7.7:8096")!!
        runBlocking {
            store.save(JellyfinAccount("server-a", "user-a", "device-a", JellyfinToken("secret-token"), listOf(address)))
        }
        return JellyfinSession(http, JellyfinAuth(http), store) { "Test TV" } to net
    }

    private fun FakeNet.asked() = requests.map { "${it.method} ${it.url.encodedPath}" }

    @Test fun theEndAndTheMarksAreTriedTwiceTheRestOnceWithTheTokenInTheHeaderOnly() = runBlocking {
        val (session, net) = session { throw IOException("lost") }
        val sink = JellyfinServerSink(JellyfinSessionSend { session })
        suspend fun progress(first: Boolean, state: ReportState) = runCatching {
            sink.progress(source, "item", "version", "session", first, state, 1, 100_000)
        }

        progress(true, ReportState.PLAYING)
        progress(false, ReportState.PLAYING)
        progress(false, ReportState.STOPPED)
        runCatching { sink.mark(source, "a", true) }
        runCatching { sink.mark(source, "b", false) }

        assertEquals(
            listOf(
                "POST $PLAYING", "POST $PROGRESS", "POST $STOPPED", "POST $STOPPED",
                "POST /UserPlayedItems/a", "POST /UserPlayedItems/a",
                "DELETE /UserPlayedItems/b", "DELETE /UserPlayedItems/b",
            ),
            net.asked().filterNot { it.endsWith(INFO) },
        )
        for (request in net.requests.filter { it.url.encodedPath != INFO }) {
            assertTrue(request.header("Authorization")!!.contains("Token=\"secret-token\""))
            assertFalse("secret-token" in request.url.toString())
            assertFalse("secret-token" in request.text())
        }
    }

    @Test fun aLostOrRefusedProgressLeavesTheConnectionOfThePlayback() = runBlocking {
        var lost = true
        val (session, net) = session { request ->
            when {
                request.url.encodedPath != PROGRESS -> FakeNet.Reply(200, "{}")
                lost -> throw IOException("lost")
                else -> FakeNet.Reply(401)
            }
        }
        val sink = JellyfinServerSink(JellyfinSessionSend { session })
        suspend fun progress() = sink.progress(source, "item", "version", "s", false, ReportState.PLAYING, 1, 100)

        session.request(source, listOf("Items"))
        assertTrue(runCatching { progress() }.isFailure)
        lost = false
        assertEquals(401, progress())
        session.request(source, listOf("Items"))

        // The server was checked once only, and the refusal was not looked into.
        assertEquals(
            listOf("GET $INFO", "GET /Items", "POST $PROGRESS", "POST $PROGRESS", "GET /Items"),
            net.asked(),
        )
    }

    private fun Request.text(): String = body?.let { body -> Buffer().also { body.writeTo(it) }.readUtf8() }.orEmpty()
}
