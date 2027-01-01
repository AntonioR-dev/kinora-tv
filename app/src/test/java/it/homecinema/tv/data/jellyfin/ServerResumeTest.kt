@file:OptIn(ExperimentalCoroutinesApi::class)

package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.data.server.ServerResume
import it.homecinema.tv.data.server.kinoraAtMs
import it.homecinema.tv.data.server.resumeByTitle
import it.homecinema.tv.data.server.withOneRetry
import it.homecinema.tv.data.server.withServer
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.serverIdsOf
import it.homecinema.tv.ui.catalog.CatalogMapper
import it.homecinema.tv.ui.catalog.ContinueItem
import it.homecinema.tv.ui.catalog.EN_FORMATS
import it.homecinema.tv.ui.explorer.libraryRefs
import it.homecinema.tv.user.UserStateIndex
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val MINUTE = 60_000L
private const val LENGTH = 100 * MINUTE

/** All names and ids are invented. */
class ServerResumeTest {
    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("2", "1"))
    private val queries = ArrayList<Map<String, String>>()

    private fun entry(id: String, minutes: Long = 5, ticks: Long? = LENGTH) =
        """{"Id":"$id"${ticks?.let { ",\"RunTimeTicks\":${it * 10_000}" }.orEmpty()},"UserData":""" +
            """{"PlaybackPositionTicks":${minutes * MINUTE * 10_000},"LastPlayedDate":"2026-01-01T10:00:00Z"}}"""

    private fun reader(answer: suspend (section: String) -> JellyfinResponse) = JellyfinPositions({ _, path, query ->
        assertEquals(listOf("UserItems", "Resume"), path)
        queries += query
        answer(query.getValue("parentId"))
    })

    private fun ok(vararg entries: String) = JellyfinResponse(200, """{"Items":[${entries.joinToString(",")}]}""")

    @Test fun everyChosenLibraryIsAskedWhatThereIsToResume() = runTest {
        val read = reader { ok(entry("i$it", it.toLong())) }.resumable(source)!!
        val expected = listOf("1", "2").map {
            mapOf(
                "parentId" to it,
                "includeItemTypes" to "Movie,Episode",
                "enableUserData" to "true",
                "enableImages" to "false",
                "enableTotalRecordCount" to "false",
                "limit" to "25",
            )
        }
        assertEquals(expected, queries)
        assertEquals(setOf("i1", "i2"), read.keys)
        assertEquals(2 * MINUTE, read.getValue("i2").position.positionMs)
        assertEquals(LENGTH, read.getValue("i2").durationMs)
    }

    @Test fun aPartOfTheListIsNoList() = runTest {
        assertNull(reader { if (it == "2") JellyfinResponse(500, "") else ok(entry("i1")) }.resumable(source))
        assertNull(
            reader { if (it == "2") throw JellyfinException(JellyfinException.Kind.NETWORK) else ok(entry("i1")) }
                .resumable(source),
        )
    }

    @Test fun nothingToResumeIsAnEmptyList() = runTest {
        assertEquals(emptyMap<String, SeenPosition>(), reader { ok() }.resumable(source))
    }

    @Test fun aListNotReadInTimeIsNoList() = runTest {
        assertNull(reader { if (it == "2") awaitCancellation() else ok(entry("i1")) }.resumable(source))
        assertEquals(10_000L, currentTime)
    }

    @Test fun itemsWithoutADurationAreLeftOut() = runTest {
        val read = reader { ok(entry("a", ticks = null), entry("b", ticks = 0), entry("c")) }.resumable(source)!!
        assertEquals(setOf("c"), read.keys)
    }

    @Test fun cancellingTheReadIsNotSwallowed() = runTest {
        try {
            reader { throw CancellationException("left Home") }.resumable(source)
            fail("expected the cancellation")
        } catch (e: CancellationException) {
            assertEquals("left Home", e.message)
        }
    }

    // --- Matching and overlay ---

    private fun movie(key: String, vararg paths: String, tmdbId: Int? = null) = MovieItem(
        key = key, localTitle = "Invented $key", year = null, files = paths.map { FileRef(it, 1L, 1L) }, addedMs = 0L,
        meta = tmdbId?.let {
            MovieMeta(
                tmdbId = it, title = "Invented $key", originalTitle = null, overview = null, releaseDate = null,
                runtimeMin = null, genres = emptyList(), posterPath = null, backdropPath = null, cast = emptyList(),
                voteAverage = null, fetchedMs = 0L,
            )
        },
    )

    private fun show(key: String, episodes: Int = 3) = ShowItem(
        key = key, localTitle = "Invented $key", year = null, addedMs = 0L, meta = null,
        episodes = (1..episodes).map { EpisodeItem(FileRef("jellyfin/$key$it/$key$it/e.mkv", 1L, 1L), 1, it, null) },
    )

    private val library = Library(
        sourceId = "x",
        movies = listOf(
            movie("m", "jellyfin/item/item/a.mkv", "jellyfin/item/alternate/b.mkv"),
            movie("n", "jellyfin/other/other/c.mkv", tmdbId = 7),
            movie("local", "folder/d.mkv"),
        ),
        shows = listOf(show("s"), show("t")),
    )

    private fun seen(minutes: Long, playedAt: Long? = 1_000L) =
        SeenPosition(ServerPosition(minutes * MINUTE, playedAt), LENGTH)

    private fun matched(vararg byId: Pair<String, SeenPosition>) =
        resumeByTitle(libraryRefs(library), byId.toMap(), ::positionIdsOf)

    private fun matchedByKey(vararg byId: Pair<String, SeenPosition>) =
        matched(*byId).entries.associate { it.key.mediaKey to it.value.position.positionMs / MINUTE }

    @Test fun aTitleIsFoundByItsItemOrByAnyVersion() {
        assertEquals(mapOf("m" to 10L), matchedByKey("item" to seen(10)))
        assertEquals(mapOf("m" to 20L), matchedByKey("alternate" to seen(20)))
        val episode = matched("s2" to seen(30)).keys.single()
        assertEquals(MediaKeys.episode("s", 1, 2, ""), episode.mediaKey)
        assertEquals("s" to 2, episode.itemKey to episode.episode)
        assertEquals(emptyMap<String, Long>(), matchedByKey("unknown" to seen(10)))
    }

    @Test fun ofTwoIdsOfATitleTheNewestAndOfTheSameDateNotTheItems() {
        assertEquals(mapOf("m" to 10L), matchedByKey("item" to seen(10, 2_000L), "alternate" to seen(20, 1_000L)))
        assertEquals(mapOf("m" to 20L), matchedByKey("item" to seen(10, null), "alternate" to seen(20, 1_000L)))
        assertEquals(mapOf("m" to 20L), matchedByKey("item" to seen(10), "alternate" to seen(20)))
    }

    private fun own(key: String, at: Long, minutes: Long = 50, tmdbId: Int? = null, itemKey: String = key) =
        key to Progress(UserMediaType.MOVIE, itemKey, tmdbId, null, null, minutes * MINUTE, LENGTH, at)

    private fun episodeKey(show: String, number: Int) = MediaKeys.episode(show, 1, number, "")

    private fun ownEpisode(show: String, number: Int, at: Long) = episodeKey(show, number) to
        Progress(UserMediaType.EPISODE, show, null, 1, number, 50 * MINUTE, LENGTH, at)

    private fun watched(show: String, number: Int, at: Long) =
        episodeKey(show, number) to Watched(UserMediaType.EPISODE, null, 1, number, at)

    private fun overlaid(
        user: UserState,
        vararg byId: Pair<String, SeenPosition>,
        cleared: Map<String, Long> = emptyMap(),
    ): UserState {
        val history = UserStateIndex(user)
        return user.withServer(matched(*byId)) {
            kinoraAtMs(history.progress(it)?.updatedMs, history.watchedAt(it), cleared[it.mediaKey])
        }
    }

    @Test fun theServersPositionIsAddedWhereKinoraHasNothingOrSomethingOlder() {
        val added = overlaid(UserState(), "item" to seen(10)).progress.getValue("m")
        assertEquals(Progress(UserMediaType.MOVIE, "m", null, null, null, 10 * MINUTE, LENGTH, 1_000L), added)
        val older = UserState(progress = mapOf(own("m", 500L)))
        assertEquals(10 * MINUTE, overlaid(older, "item" to seen(10)).progress.getValue("m").positionMs)
        assertEquals(0L, overlaid(UserState(), "item" to seen(10, null)).progress.getValue("m").updatedMs)
    }

    @Test fun otherwiseTheHistoryIsTheSameInstance() {
        val newer = UserState(progress = mapOf(own("m", 2_000L)))
        assertSame(newer, overlaid(newer, "item" to seen(10)))
        assertSame(newer, overlaid(newer, "item" to seen(10, null)))
        val marked = UserState(watched = mapOf("m" to Watched(UserMediaType.MOVIE, atMs = 2_000L)))
        assertSame(marked, overlaid(marked, "item" to seen(10)))
        val empty = UserState()
        assertSame(empty, overlaid(empty, "item" to seen(10), cleared = mapOf("m" to 2_000L)))
        assertSame(empty, overlaid(empty, "item" to seen(0)))
        assertSame(empty, overlaid(empty, "item" to seen(90)))
        assertSame(empty, overlaid(empty, "unknown" to seen(10)))
    }

    @Test fun aTitleChangedByHandDuringTheReadIsLeftOut() {
        val read = ServerResume(mapOf("item" to seen(10), "other" to seen(20), "s1" to seen(30)), mapOf("n" to 1))
        val found = resumeByTitle(libraryRefs(library), read.byId, ::positionIdsOf)
        val valid = read.stillValid(found, mapOf("m" to 1, "n" to 1))
        assertEquals(setOf("n", episodeKey("s", 1)), valid.keys.map { it.mediaKey }.toSet())
    }

    @Test fun twoReadingsSayingTheSameAreEqual() {
        fun read(minutes: Long, changes: Int = 0) = ServerResume(mapOf("item" to seen(minutes)), mapOf("m" to changes))
        assertEquals(read(10), read(10))
        assertEquals(read(10).hashCode(), read(10).hashCode())
        assertNotEquals(read(10), read(11))
        assertNotEquals(read(10), read(10, changes = 1))
    }

    @Test fun aFailedReadIsTriedOnceMoreAfterTenSeconds() = runTest {
        var reads = 0
        assertEquals("second", withOneRetry { if (++reads == 1) null else "second" })
        assertEquals(10_000L, currentTime)
        reads = 0
        assertNull(withOneRetry<String> { reads++; null })
        assertEquals(2, reads)
    }

    @Test fun aGoodReadIsNotRepeated() = runTest {
        var reads = 0
        assertEquals("first", withOneRetry { reads++; "first" })
        assertEquals(1, reads)
        assertEquals(0L, currentTime)
    }

    @Test fun thePathsIdsAreTheItemsThenTheVersions() {
        assertEquals(listOf("i", "v"), positionIdsOf("jellyfin/i/v/a.mkv"))
        assertEquals(listOf("i"), positionIdsOf("jellyfin/i/../a.mkv"))
        assertEquals(emptyList<String>(), positionIdsOf("jellyfin/../v/a.mkv"))
        assertEquals(emptyList<String>(), positionIdsOf("folder/i/v/a.mkv"))
    }

    // --- Through Home ---

    private fun home(user: UserState, vararg byId: Pair<String, SeenPosition>): List<ContinueItem> =
        CatalogMapper.home(library, overlaid(user, *byId), 0L, EN_FORMATS).continueWatching

    @Test fun serverAndKinoraTitlesAreOrderedByTime() {
        val user = UserState(progress = mapOf(own("n", 2_000L, tmdbId = 7)))
        val tiles = home(user, "item" to seen(10, 3_000L), "s1" to seen(10, 1_000L), "t1" to seen(10, null))
        assertEquals(listOf("m", "n", "s", "t"), tiles.map { it.itemKey })
        assertEquals(0.1f, tiles.first().fraction!!, 0.001f)
    }

    @Test fun thereIsOneTilePerSeries() {
        val tile = home(UserState(), "s1" to seen(10, 1_000L), "s2" to seen(20, 2_000L)).single()
        assertEquals(2, tile.ref.episode)
        assertEquals(0.2f, tile.fraction!!, 0.001f)
    }

    @Test fun aNewerWatchedEpisodeWinsOverTheServersEpisode() {
        val user = UserState(watched = mapOf(watched("s", 2, 2_000L)))
        val tile = home(user, "s1" to seen(10, 1_000L)).single()
        assertEquals(3, tile.ref.episode)
        assertTrue(tile.upNext)
    }

    @Test fun anUndatedServerEpisodeDoesNotWinOverKinorasHistory() {
        val user = UserState(progress = mapOf(ownEpisode("s", 1, 500L)))
        assertEquals(1, home(user, "s3" to seen(10, null)).single().ref.episode)
    }

    @Test fun progressKeptUnderAnOldKeyGivesOneTile() {
        val older = UserState(progress = mapOf(own("old", 500L, tmdbId = 7)))
        assertEquals(0.1f, home(older, "other" to seen(10)).single().fraction!!, 0.001f)
        val newer = UserState(progress = mapOf(own("old", 2_000L, tmdbId = 7)))
        assertEquals(0.5f, home(newer, "other" to seen(10)).single().fraction!!, 0.001f)
    }

    @Test fun theRowStaysAtTwentyTiles() {
        val many = Library(sourceId = "x", movies = (1..25).map { movie("m$it", "jellyfin/i$it/i$it/a.mkv") })
        val byId = (1..25).associate { "i$it" to seen(10, it.toLong()) }
        val user = UserState().withServer(resumeByTitle(libraryRefs(many), byId, ::positionIdsOf)) { null }
        val tiles = CatalogMapper.home(many, user, 0L, EN_FORMATS).continueWatching
        assertEquals(20, tiles.size)
        assertEquals("m25", tiles.first().itemKey)
    }

    @Test fun ofTwoItemsOfAPlexTitleTheOneSavedLastIsShown() {
        fun seen(minutes: Long, at: Long) = SeenPosition(ServerPosition(minutes * MINUTE, at), LENGTH)
        val library = Library(
            sourceId = "plex",
            movies = listOf(
                MovieItem(
                    "m", "M", null,
                    files = listOf(FileRef("plex/1/10/a.mkv", 1, 0), FileRef("plex/2/20/b.mkv", 2, 0)),
                    addedMs = 0,
                ),
            ),
            shows = emptyList(),
        )
        val found = resumeByTitle(libraryRefs(library), mapOf("1" to seen(10, 5), "2" to seen(20, 9)), ::serverIdsOf)
        assertEquals(listOf(seen(20, 9)), found.values.toList())
    }
}
