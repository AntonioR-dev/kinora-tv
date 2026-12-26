package it.homecinema.tv.library

import it.homecinema.tv.R
import it.homecinema.tv.data.plex.NewerPlexAccountsException
import it.homecinema.tv.data.plex.PlexException
import it.homecinema.tv.data.plex.PlexGet
import it.homecinema.tv.data.plex.PlexPage
import it.homecinema.tv.data.plex.PlexResponse
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.user.model.MediaKeys
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** All names and ids are invented. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlexLibraryReaderTest {
    private class Call(val path: String, val query: Map<String, String>, val page: PlexPage?)

    /** A server with items as JSON objects, by section and type. */
    private class FakeServer : PlexGet {
        val sections = linkedMapOf("1" to "movie")
        val items = HashMap<Pair<String, Int>, List<String>>()
        /** What `/library/metadata` knows, by rating key. */
        val metadata = HashMap<String, String>()
        /** Items returned for a page, whatever was asked; null returns everything, ignoring the paging. */
        var cap: Int? = Int.MAX_VALUE
        var withTotal = true
        var fail: (Call) -> Int? = { null }
        /** A total to report instead of the true one. */
        var totalOf: (Call) -> Int? = { null }
        val calls = ArrayList<Call>()

        override suspend fun get(
            source: PlexSource,
            path: List<String>,
            query: Map<String, String>,
            page: PlexPage?,
        ): PlexResponse {
            val call = Call(path.joinToString("/"), query, page)
            calls += call
            fail(call)?.let { return PlexResponse(it, "Secret Title", null) }
            val body = when {
                call.path == "library/sections" -> {
                    val list = sections.entries.joinToString { """{"key":"${it.key}","type":"${it.value}"}""" }
                    """"Directory":[$list]"""
                }
                path[1] == "metadata" ->
                    """"Metadata":[${path[2].split(',').mapNotNull { metadata[it] }.joinToString()}]"""
                else -> {
                    val all = items[path[2] to query.getValue("type").toInt()].orEmpty()
                    val size = cap?.let { minOf(it, page!!.size) }
                    val some = if (size == null) all else all.drop(page!!.start).take(size)
                    val total = if (withTotal) """"totalSize":${totalOf(call) ?: all.size},""" else ""
                    val offset = if (size == null) 0 else page!!.start
                    """"size":${some.size},$total"offset":$offset,"Metadata":[${some.joinToString()}]"""
                }
            }
            return PlexResponse(200, """{"MediaContainer":{$body}}""", null)
        }
    }

    private val server = FakeServer()
    private val source = PlexSource("machine-a", "account-a", "Test server", setOf("1"))
    private val progress = ArrayList<Int>()

    private fun part(id: Int, file: String? = "/data/films/Name $id.mkv") =
        """{"id":$id,"key":"/library/parts/$id/1600000000/file.mkv",${file?.let { "\"file\":\"$it\"," }.orEmpty()}"size":${id * 10}}"""

    private fun version(vararg parts: String) = """{"Part":[${parts.joinToString()}]}"""

    private fun item(
        ratingKey: Int,
        title: String = "Film $ratingKey",
        tmdb: Int? = 1000 + ratingKey,
        media: List<String> = listOf(version(part(ratingKey))),
        extra: String = "",
    ) = buildString {
        append("""{"ratingKey":"$ratingKey","title":"$title","year":2001,"addedAt":5,"guid":"plex://x"""")
        if (tmdb != null) append(""","Guid":[{"id":"imdb://tt1"},{"id":"tmdb://$tmdb"}]""")
        if (media.isNotEmpty()) append(""","Media":[${media.joinToString()}]""")
        append(extra)
        append("}")
    }

    private fun episode(ratingKey: Int, show: Int, season: Int?, number: Int?) = item(
        ratingKey,
        tmdb = 999_000 + ratingKey,
        extra = ""","grandparentRatingKey":"$show"""" +
            season?.let { ""","parentIndex":$it""" }.orEmpty() + number?.let { ""","index":$it""" }.orEmpty(),
    )

    private fun show(ratingKey: Int, tmdb: Int? = 1000 + ratingKey) = item(ratingKey, "Show", tmdb, emptyList())

    private suspend fun read(from: PlexSource = source): ReadResult =
        PlexLibraryReader(server, Dispatchers.Unconfined).read(from, null) { progress += it }

    private suspend fun failure(from: PlexSource = source): Throwable {
        val error = runCatching { read(from) }.exceptionOrNull() ?: throw AssertionError("read succeeded")
        val text = error.stackTraceToString()
        assertFalse(text.contains("Secret"))
        return error
    }

    private fun ReadResult.movies() = recognized.filterIsInstance<Recognized.Movie>()

    private fun ReadResult.shows() = recognized.filterIsInstance<Recognized.Show>()

    private fun movies(vararg items: String) {
        server.items["1" to 1] = items.toList()
    }

    private fun tvSection() {
        server.sections.clear()
        server.sections["1"] = "show"
    }

    @Test fun movieWithExactPathKeyAndProgress() = runTest {
        movies(item(7, extra = ""","originalTitle":"Original""""))

        val result = read()

        val movie = result.movies().single()
        assertEquals("m:tmdb:1007", movie.key)
        assertEquals(1007, movie.tmdbId)
        assertEquals(listOf("Original"), movie.altTitles)
        val file = movie.files.single()
        assertEquals("plex/7/7/Name 7.mkv", file.path)
        assertEquals("Name 7.mkv", file.name)
        assertEquals(70L, file.size)
        assertEquals(5000L, file.modifiedMs)
        assertEquals(emptyList<String>(), result.failedDirs)
        assertEquals(null, result.access)
        assertEquals(listOf(1), progress)
        assertEquals("1", server.calls.last().query["includeGuids"])
    }

    @Test fun fileNameFromAWindowsPathOrTheKey() = runTest {
        movies(
            item(1, media = listOf(version(part(1, """C:\\films\\Win.mkv""")))),
            item(2, media = listOf(version(part(2, file = null)))),
        )

        assertEquals(
            listOf("plex/1/1/Win.mkv", "plex/2/2/file.mkv"),
            read().movies().map { it.files.single().path },
        )
    }

    @Test fun pagesAreAskedUntilTheTotal() = runTest {
        movies(*Array(450) { item(it + 1) })

        assertEquals(450, read().movies().size)
        assertEquals(listOf(0, 200, 400), server.calls.mapNotNull { it.page?.start })
        assertTrue(server.calls.mapNotNull { it.page?.size }.all { it == 200 })
    }

    @Test fun aServerReturningFewerItemsThanAsked() = runTest {
        movies(*Array(5) { item(it + 1) })
        server.cap = 2

        assertEquals(5, read().movies().size)
        assertEquals(listOf(0, 2, 4), server.calls.mapNotNull { it.page?.start })
    }

    @Test fun aServerIgnoringTheSize() = runTest {
        movies(*Array(450) { item(it + 1) })
        server.cap = null

        assertEquals(450, read().movies().size)
        server.withTotal = false
        assertEquals(450, read().movies().size)
    }

    @Test fun withoutATotalAShortAnswerIsNotBelieved() = runTest {
        movies(item(1))
        server.withTotal = false

        assertEquals(PlexException.Kind.BAD_RESPONSE, (failure() as PlexException).kind)
    }

    @Test fun aRepeatedItemAcrossPagesFails() = runTest {
        movies(item(1), item(2), item(1))
        server.cap = 2

        failure()
    }

    @Test fun aTotalNeverReachedFails() = runTest {
        movies(item(1), item(2))
        server.cap = 0

        failure()
    }

    @Test fun anEmptyLibraryIsValid() = runTest {
        assertTrue(read().recognized.isEmpty())
    }

    @Test fun aFailedPageFails() = runTest {
        movies(*Array(250) { item(it + 1) })
        server.fail = { if (it.page?.start == 200) 500 else null }

        assertEquals(500, (failure() as PlexException).code)
    }

    @Test fun aMissingOrUnusableSectionFails() = runTest {
        failure(PlexSource("machine-a", "account-a", "Test server", setOf("1", "9")))
        failure(PlexSource("machine-a", "account-a", "Test server", emptySet()))
        server.sections["1"] = "photo"
        failure()
    }

    @Test fun itemsWithoutIdsAreReadAgainInBatches() = runTest {
        movies(*Array(60) { item(it + 1, tmdb = null) })
        repeat(60) { server.metadata["${it + 1}"] = item(it + 1, tmdb = if (it == 0) null else 2000 + it, media = emptyList()) }

        val movies = read().movies()

        assertEquals("m:film 1:2001", movies.first { it.title == "Film 1" }.key)
        assertEquals("m:tmdb:2001", movies.first { it.title == "Film 2" }.key)
        assertEquals("plex/2/2/Name 2.mkv", movies.first { it.title == "Film 2" }.files.single().path)
        assertEquals(2, server.calls.count { it.path.startsWith("library/metadata/") })
    }

    @Test fun aMovieMissingFromTheBatchIsSkipped() = runTest {
        movies(item(1, tmdb = null), item(2, tmdb = null))
        server.metadata["1"] = item(1, media = emptyList())

        val result = read()

        assertEquals(listOf("m:tmdb:1001"), result.movies().map { it.key })
        assertEquals(listOf("plex/2"), result.failedDirs)
    }

    @Test fun noBatchWhenTheListingCarriesIds() = runTest {
        movies(item(1), item(2, tmdb = null))

        assertEquals("m:film 2:2001", read().movies().last().key)
        assertTrue(server.calls.none { it.path.startsWith("library/metadata/") })
    }

    @Test fun titlesThatFoldToNothingAreKeyedByRatingKey() = runTest {
        server.sections["2"] = "show"
        movies(item(1, "?", tmdb = null), item(2))
        server.items["2" to 2] = listOf(item(100, "!", tmdb = null, media = emptyList()), show(200))
        server.items["2" to 4] = listOf(episode(3, 100, 1, 1), episode(4, 200, 1, 1))

        val result = read(PlexSource("machine-a", "account-a", "Test server", setOf("1", "2")))

        assertEquals("m:path:1", result.movies().first().key)
        assertEquals("s:path:100", result.shows().first().key)
    }

    @Test fun aTotalThatChangesOnceIsReadAgain() = runTest {
        movies(*Array(250) { item(it + 1) })
        var changed = false
        server.totalOf = { call ->
            if (call.page?.start == 200 && !changed) {
                changed = true
                251
            } else {
                null
            }
        }

        assertEquals(250, read().movies().size)
        assertEquals(listOf(0, 200, 0, 200), server.calls.mapNotNull { it.page?.start })
        assertEquals(250, progress.last())
    }

    @Test fun aListThatNeverSettlesFails() = runTest {
        movies(item(1), item(2))
        server.totalOf = { 3 }

        failure()
        assertEquals(3, server.calls.count { it.page?.start == 0 })
    }

    @Test fun versionsAndTwoLibrariesMergeIntoOneTitle() = runTest {
        server.sections["2"] = "movie"
        movies(item(1, tmdb = 50, media = listOf(version(part(11)), version(part(12)))))
        server.items["2" to 1] = listOf(item(2, tmdb = 50))

        val movie = read(PlexSource("machine-a", "account-a", "Test server", setOf("1", "2"))).movies().single()

        assertEquals(listOf("plex/1/11/Name 11.mkv", "plex/1/12/Name 12.mkv", "plex/2/2/Name 2.mkv"), movie.files.map { it.path })
    }

    @Test fun versionsInSeveralPartsAreLeftOutAndCounted() = runTest {
        movies(
            item(1, media = listOf(version(part(11), part(12)))),
            item(2, media = listOf(version(part(21), part(22)), version(part(23)))),
        )

        val result = read()

        assertEquals(listOf("plex/2/23/Name 23.mkv"), result.movies().single().files.map { it.path })
        assertEquals(1, result.leftOut)
    }

    @Test fun oddItemsAreSkippedAndTheirFoldersReported() = runTest {
        movies(
            item(1),
            item(2),
            item(3, media = emptyList()),
            item(4, media = listOf(version(part(41)), version())),
            item(5, media = listOf(version("""{"size":1}"""))),
        )

        val result = read()

        assertEquals(listOf("m:tmdb:1001", "m:tmdb:1002", "m:tmdb:1004"), result.movies().map { it.key })
        assertEquals(listOf("plex/4/41/Name 41.mkv"), result.movies().last().files.map { it.path })
        assertEquals(listOf("plex/3", "plex/4", "plex/5"), result.failedDirs)
        assertEquals(0, result.leftOut)
    }

    @Test fun mostItemsOddFails() = runTest {
        movies(item(1), item(2, media = emptyList()), item(3, media = emptyList()))

        failure()
    }

    @Test fun allItemsOddFails() = runTest {
        movies(item(1, media = listOf(version())))

        failure()
    }

    @Test fun showsUseTheirOwnIdWithSpecialsAndUnnumberedEpisodes() = runTest {
        tvSection()
        server.items["1" to 2] = listOf(show(100, tmdb = 77), show(200))
        server.items["1" to 4] = listOf(
            episode(3, 100, 1, 2),
            episode(1, 100, 0, 1),
            episode(2, 100, 1, null),
            episode(4, 100, null, 5),
        )

        val result = read()

        val show = result.shows().single() // one without episodes is not listed
        assertEquals("s:tmdb:77", show.key)
        assertEquals(listOf(0 to 1, 1 to 2, 1 to null, 1 to null), show.episodes.map { it.season to it.episode })
        val numbered = show.episodes[1]
        assertEquals("e:s:tmdb:77#1:2", MediaKeys.episode(show.key, numbered.season, numbered.episode, numbered.file.path))
        val unnumbered = show.episodes[2]
        assertEquals("plex/2/2/Name 2.mkv", unnumbered.file.path)
        assertTrue(
            MediaKeys.episode(show.key, 1, null, unnumbered.file.path).startsWith("e:s:tmdb:77#1:f"),
        )
    }

    @Test fun showWithoutIdUsesItsTitle() = runTest {
        tvSection()
        server.items["1" to 2] = listOf(show(100, tmdb = null))
        server.items["1" to 4] = listOf(episode(1, 100, 1, 1))
        server.metadata["100"] = show(100, tmdb = null)

        assertEquals("s:show", read().shows().single().key)
    }

    @Test fun anEpisodeOfAnUnlistedShowIsSkipped() = runTest {
        tvSection()
        server.items["1" to 2] = listOf(show(100))
        server.items["1" to 4] = listOf(episode(1, 100, 1, 1), episode(2, 500, 1, 1))

        val result = read()

        assertEquals(1, result.shows().single().episodes.size)
        assertEquals(listOf("plex/2"), result.failedDirs)
    }

    @Test fun aMissingShowIsOneOddItemHoweverManyEpisodesItHas() = runTest {
        tvSection()
        server.items["1" to 2] = listOf(show(100))
        server.items["1" to 4] = listOf(episode(1, 100, 1, 1)) + (2..6).map { episode(it, 500, 1, it) }

        val result = read()

        assertEquals(1, result.shows().single().episodes.size)
        assertEquals((2..6).map { "plex/$it" }, result.failedDirs)
    }

    @Test fun episodesNamingNoShowFail() = runTest {
        tvSection()
        server.items["1" to 2] = listOf(show(100))
        server.items["1" to 4] = (1..3).map { item(it) }

        failure()
    }

    @Test fun aShowMissingFromTheBatchReportsItsEpisodes() = runTest {
        tvSection()
        server.items["1" to 2] = listOf(show(100, tmdb = null), show(200, tmdb = null))
        server.items["1" to 4] = listOf(episode(1, 100, 1, 1), episode(2, 100, 1, 2), episode(3, 200, 1, 1))
        server.metadata["100"] = show(100)

        val result = read()

        assertEquals("s:tmdb:1100", result.shows().single().key)
        assertEquals(listOf("plex/3"), result.failedDirs)
    }

    @Test fun problems() {
        val reader = PlexLibraryReader(server)
        fun check(error: Throwable, kind: SourceProblem.Kind, message: Int) =
            assertEquals(SourceProblem(kind, message), reader.problem(source, error))
        fun plex(kind: PlexException.Kind) = PlexException(kind)

        check(plex(PlexException.Kind.UNAUTHORIZED), SourceProblem.Kind.SIGN_IN, R.string.plex_sign_in_again)
        check(plex(PlexException.Kind.NO_SERVER), SourceProblem.Kind.SERVER, R.string.error_unreachable)
        check(plex(PlexException.Kind.NETWORK), SourceProblem.Kind.SERVER, R.string.error_unreachable)
        for (kind in listOf("HTTP", "RATE_LIMITED", "BAD_RESPONSE", "INVALID_REQUEST")) {
            check(plex(PlexException.Kind.valueOf(kind)), SourceProblem.Kind.OTHER, R.string.error_generic)
        }
        check(IOException("x"), SourceProblem.Kind.OTHER, R.string.error_generic)
        check(NewerPlexAccountsException(), SourceProblem.Kind.OTHER, R.string.error_generic)
    }

    @Test fun aCheckWantsEveryChosenLibrary() = runTest {
        val reader = PlexLibraryReader(server)
        reader.check(source)

        val missing = runCatching { reader.check(PlexSource("machine-a", "account-a", "Test server", setOf("1", "9"))) }

        assertEquals(R.string.plex_library_missing, reader.problem(source, missing.exceptionOrNull()!!).message)
        // Nothing but the list of libraries is read.
        assertTrue(server.calls.all { it.path == "library/sections" })
    }

    // ---- through the repository ----

    private class Store(var library: Library?) : LibraryStore {
        override suspend fun load() = library
        override suspend fun save(library: Library) {
            this.library = library
        }
        override suspend fun clear() {
            library = null
        }
    }

    private fun TestScope.repository(store: Store): LibraryRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val enricher = MetadataEnricher({ null }, { 2L })
        return LibraryRepository(
            storeFor = { store },
            accessFor = { error("not a folder") },
            enricherFor = { enricher },
            scope = CoroutineScope(dispatcher),
            currentYear = { 2026 },
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
            serverReaders = mapOf(ServerType.PLEX to PlexLibraryReader(server, dispatcher)),
        )
    }

    @Test fun whatIsSavedOfAnOddItemStays() = runTest {
        server.sections["2"] = "show"
        movies(item(1), item(2), item(3, media = listOf(version(part(31)), version(part(32)))))
        server.items["2" to 2] = listOf(show(100), show(200))
        server.items["2" to 4] = listOf(episode(4, 100, 1, 1), episode(5, 200, 1, 1), episode(6, 200, 1, 2))
        val both = PlexSource("machine-a", "account-a", "Test server", setOf("1", "2"))
        val store = Store(null)
        val repo = repository(store)
        repo.activate(both)
        advanceUntilIdle()
        val saved = store.library!!

        movies(item(1), item(2, media = emptyList()), item(3, media = listOf(version(part(31)), version())))
        server.items["2" to 2] = listOf(show(100)) // the other show is not listed, its episodes are
        repo.refresh(both, restart = true)
        advanceUntilIdle()

        val after = store.library!!
        assertTrue(after.partialScan)
        assertEquals(saved.movies.associate { it.key to it.files.toSet() }, after.movies.associate { it.key to it.files.toSet() })
        assertEquals(saved.shows.associate { it.key to it.episodes }, after.shows.associate { it.key to it.episodes })

        // Gone from the server: no longer kept.
        movies(item(1), item(3, media = listOf(version(part(31)))))
        server.items["2" to 4] = listOf(episode(4, 100, 1, 1))
        repo.refresh(both, restart = true)
        advanceUntilIdle()

        assertFalse(store.library!!.partialScan)
        assertEquals(listOf("m:tmdb:1001", "m:tmdb:1003"), store.library!!.movies.map { it.key })
        assertEquals(listOf("s:tmdb:1100"), store.library!!.shows.map { it.key })
        assertEquals(1, store.library!!.movies.last().files.size)
    }

    @Test fun anyFailureKeepsTheSavedLibrary() = runTest {
        movies(*Array(250) { item(it + 1) })
        val store = Store(null)
        val repo = repository(store)
        repo.activate(source)
        advanceUntilIdle()
        val saved = store.library!!
        assertEquals(250, saved.movies.size)

        suspend fun TestScope.kept(from: PlexSource = source) {
            repo.refresh(from, restart = true)
            advanceUntilIdle()
            assertTrue(repo.status.value is ScanStatus.Offline)
            assertEquals(saved, repo.library.value)
            assertEquals(saved, store.library)
        }

        server.fail = { if (it.page?.start == 200) 500 else null }
        kept()
        server.fail = { null }
        kept(PlexSource("machine-a", "account-a", "Test server", setOf("9")))
        movies(item(1, tmdb = null), item(2, tmdb = null))
        server.fail = { if (it.path.startsWith("library/metadata/")) 404 else null }
        kept()
    }

    @Test fun theCountOfWhatIsLeftOutIsSavedWithTheLibrary() = runTest {
        movies(item(1), item(2, media = listOf(version(part(21), part(22)))))
        val store = Store(null)
        val repo = repository(store)

        repo.activate(source)
        advanceUntilIdle()

        assertEquals(1, store.library!!.leftOut)
        assertEquals(1, repo.library.value!!.leftOut)

        movies(item(1))
        repo.refresh(source, restart = true)
        advanceUntilIdle()

        assertEquals(0, store.library!!.leftOut)
    }
}
