package it.homecinema.tv.library

import it.homecinema.tv.R
import it.homecinema.tv.data.SecretBox
import it.homecinema.tv.data.jellyfin.JellyfinAccount
import it.homecinema.tv.data.jellyfin.JellyfinAccountStore
import it.homecinema.tv.data.jellyfin.JellyfinAddress
import it.homecinema.tv.data.jellyfin.JellyfinAnswerException
import it.homecinema.tv.data.jellyfin.JellyfinAuth
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinGet
import it.homecinema.tv.data.jellyfin.JellyfinHttp
import it.homecinema.tv.data.jellyfin.JellyfinResponse
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.jellyfin.JellyfinToken
import it.homecinema.tv.data.jellyfin.NewerJellyfinAccountsException
import it.homecinema.tv.data.plex.FakeNet
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.store.LibraryStore
import it.homecinema.tv.library.tmdb.MetadataEnricher
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.source.SourceProblem
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** All names and ids are invented. No request leaves the machine. */
@OptIn(ExperimentalCoroutinesApi::class)
class JellyfinLibraryReaderTest {
    @get:Rule val folder = TemporaryFolder()

    /** A server with items as JSON objects, by library and type. */
    private class FakeServer : JellyfinGet {
        val views = linkedMapOf<String, String?>("m" to "movies")
        val items = HashMap<Pair<String, String>, List<String>>()
        var cap = Int.MAX_VALUE
        var fail: (path: String, query: Map<String, String>) -> Int? = { _, _ -> null }
        /** A total to report instead of the true one. */
        var totalOf: (query: Map<String, String>) -> Int? = { null }
        /** What `/Items/{id}` knows, by id; anything else is not found. */
        val single = HashMap<String, String>()
        /** A body to answer instead of the true one. */
        var bodyOf: (path: String) -> String? = { null }
        val calls = ArrayList<Pair<String, Map<String, String>>>()

        override suspend fun get(source: JellyfinSource, path: List<String>, query: Map<String, String>): JellyfinResponse {
            val name = path.joinToString("/")
            calls += name to query
            fail(name, query)?.let { return JellyfinResponse(it, "Secret Title") }
            if (path.size == 2 && path[0] == "Items") {
                val item = single[path[1]] ?: return JellyfinResponse(404, "")
                return JellyfinResponse(200, item)
            }
            return JellyfinResponse(200, bodyOf(name) ?: body(name, query))
        }

        fun body(name: String, query: Map<String, String>): String {
            if (name == "UserViews") {
                val list = views.entries.joinToString {
                    """{"Id":"${it.key}"${it.value?.let { type -> ",\"CollectionType\":\"$type\"" }.orEmpty()}}"""
                }
                return """{"Items":[$list]}"""
            }
            val all = items[query.getValue("parentId") to query.getValue("includeItemTypes")].orEmpty()
            val start = query.getValue("startIndex").toInt()
            val some = all.drop(start).take(minOf(cap, query.getValue("limit").toInt()))
            return """{"Items":[${some.joinToString()}],"TotalRecordCount":${totalOf(query) ?: all.size},"StartIndex":$start}"""
        }
    }

    private val server = FakeServer()
    private val source = JellyfinSource("server-a", "user-a", "Test server", setOf("m"))
    private val progress = ArrayList<Int>()

    private fun version(id: String, path: String? = "/srv/films/Name $id.mkv", extra: String = "") =
        """{"Id":"$id",${path?.let { "\"Path\":\"$it\"," }.orEmpty()}"Size":100,"Container":"mkv","Protocol":"File","VideoType":"VideoFile"$extra}"""

    private fun item(
        id: String,
        name: String = "Film $id",
        tmdb: Int? = 1000 + id.filter(Char::isDigit).toInt(),
        versions: List<String>? = listOf(version(id)),
        extra: String = "",
    ) = buildString {
        append("""{"Id":"$id","Name":"$name","ProductionYear":2001,"DateCreated":"1970-01-01T00:00:05.0000000Z"""")
        append(""","MediaStreams":[{"Codec":"hevc"}]""")
        if (tmdb != null) append(""","ProviderIds":{"Imdb":"tt1","Tmdb":"$tmdb"}""")
        if (versions != null) append(""","MediaSources":[${versions.joinToString()}]""")
        append(extra)
        append("}")
    }

    private fun show(id: String, tmdb: Int? = 500, name: String = "Show $id") = item(id, name, tmdb, versions = null)

    private fun episode(
        id: String,
        series: String?,
        season: Int?,
        number: Int?,
        versions: List<String>? = listOf(version(id)),
        extra: String = "",
    ) = item(
        id, "Pilot", tmdb = 999, versions = versions,
        extra = series?.let { ""","SeriesId":"$it"""" }.orEmpty() +
            season?.let { ""","ParentIndexNumber":$it""" }.orEmpty() +
            number?.let { ""","IndexNumber":$it""" }.orEmpty() + extra,
    )

    private fun films(vararg items: String) {
        server.items["m" to "Movie"] = items.toList()
    }

    private fun tv(shows: List<String>, episodes: List<String>) {
        server.views.clear()
        server.views["m"] = "tvshows"
        server.items["m" to "Series"] = shows
        server.items["m" to "Episode"] = episodes
    }

    private val reader get() = JellyfinLibraryReader(server, Dispatchers.Unconfined)

    private fun read(from: JellyfinSource = source): ReadResult =
        runBlocking { reader.read(from, null) { progress += it } }

    private fun ReadResult.movies() = recognized.filterIsInstance<Recognized.Movie>()
    private fun ReadResult.shows() = recognized.filterIsInstance<Recognized.Show>()

    private fun failure(from: JellyfinSource = source): Throwable {
        val error = runCatching { read(from) }.exceptionOrNull() ?: throw AssertionError("read did not fail")
        val text = error.stackTraceToString()
        for (secret in listOf("Secret Title", "/srv", "server-a", "user-a")) {
            assertFalse("leaks $secret", text.contains(secret))
        }
        return error
    }

    @Test fun aFilmHasAMadeUpPathAndTheServersId() {
        films(item("1", extra = ""","OriginalTitle":"Titre""""))

        val result = read()

        val film = result.movies().single()
        assertEquals("m:tmdb:1001", film.key)
        assertEquals(2001, film.year)
        assertEquals(listOf("Titre"), film.altTitles)
        val file = film.files.single()
        assertEquals("jellyfin/1/1/Name 1.mkv", file.path)
        assertEquals(100L, file.size)
        assertEquals(5000L, file.modifiedMs)
        assertTrue(result.failedDirs.isEmpty())
        assertEquals(0, result.leftOut)
    }

    @Test fun theQueryIsExactAndPagesAreAskedUntilTheTotal() {
        films(*Array(450) { item("$it") })

        assertEquals(450, read().movies().size)

        val asked = server.calls.filter { it.first == "Items" }.map { it.second }
        assertEquals(listOf("0", "200", "400"), asked.map { it["startIndex"] })
        assertEquals(
            mapOf(
                "parentId" to "m", "recursive" to "true", "includeItemTypes" to "Movie",
                "collapseBoxSetItems" to "false", "excludeLocationTypes" to "Virtual",
                "enableUserData" to "false", "enableImages" to "false", "sortBy" to "SortName,DateCreated",
                "fields" to "ProviderIds,MediaSources,OriginalTitle,DateCreated", "startIndex" to "0",
                "limit" to "200",
            ),
            asked.first(),
        )
        assertEquals(listOf(200, 400, 450), progress)
    }

    @Test fun seriesAreAskedWithoutTheirFiles() {
        tv(listOf(show("10")), listOf(episode("1", "10", 1, 1)))

        read()

        assertEquals(
            listOf("ProviderIds,OriginalTitle", "MediaSources,DateCreated"),
            server.calls.filter { it.first == "Items" }.map { it.second["fields"] },
        )
    }

    @Test fun aServerMayReturnSmallerPages() {
        films(item("1"), item("2"), item("3"))
        server.cap = 2

        assertEquals(3, read().movies().size)
    }

    @Test fun aListThatChangesOnceIsReadAgainWithoutCountingTwice() {
        films(
            item("1"), item("2", extra = ""","PartCount":2"""), item("3", versions = emptyList()),
            item("4"), item("5"), item("6"),
        )
        server.cap = 3
        var changed = false
        server.totalOf = { query ->
            if (query["startIndex"] == "3" && !changed) 7.also { changed = true } else null
        }

        val result = read()

        assertEquals(1, result.leftOut)
        assertEquals(listOf("jellyfin/3"), result.failedDirs)
        assertEquals(4, result.movies().size)
        assertEquals(2, server.calls.count { it.second["startIndex"] == "0" })
    }

    @Test fun aListThatNeverAddsUpFails() {
        films(item("1"), item("2"))
        server.totalOf = { 3 }

        failure()

        assertEquals(3, server.calls.count { it.second["startIndex"] == "0" })
    }

    @Test fun anIdListedTwiceFails() {
        films(item("1"), item("2"), item("1"))
        server.cap = 2

        failure()
    }

    @Test fun anAnswerWithoutItemsOrTotalIsNotAnEmptyLibrary() {
        films(item("1"))
        for (body in listOf("{}", """{"Items":[]}""", """{"TotalRecordCount":0}""", "Secret Title")) {
            server.bodyOf = { if (it == "Items") body else null }
            failure()
            server.bodyOf = { if (it == "UserViews") body else null }
            if (body != """{"Items":[]}""") failure()
        }
    }

    @Test fun anEmptyLibraryIsValid() {
        assertTrue(read().recognized.isEmpty())
    }

    @Test fun aMissingOrMixedLibraryFailsAndIsNotAsked() {
        for (views in listOf(mapOf("x" to "movies"), mapOf("m" to null), mapOf("m" to "music"))) {
            server.views.clear()
            server.views.putAll(views)
            server.calls.clear()

            val error = failure()

            assertEquals(R.string.plex_library_missing, reader.problem(source, error).message)
            assertTrue(server.calls.none { it.first == "Items" })
        }
    }

    @Test fun whatCannotBePlayedIsLeftOutAndCounted() {
        films(
            item("1"),
            item("2", extra = ""","PartCount":2"""),
            item("3", versions = listOf("""{"Id":"3"}"""), extra = ""","VideoType":"Dvd""""),
            item("4", versions = listOf("""{"Id":"4","VideoType":"BluRay"}""")),
            item("5", versions = listOf("""{"Id":"5","IsRemote":true}""")),
            item("6", versions = listOf("""{"Id":"6","Protocol":"Http"}""")),
            item("7", versions = listOf("""{"Id":"7","Path":"/srv/a.strm"}""")),
            item("8", versions = listOf("""{"Id":"8","Type":"Placeholder"}""")),
        )

        val result = read()

        assertEquals(listOf("m:tmdb:1001"), result.movies().map { it.key })
        assertEquals(7, result.leftOut)
        assertTrue(result.failedDirs.isEmpty())
    }

    @Test fun aDiscAsTheFirstVersionDoesNotHideAFile() {
        films(
            item("1", versions = listOf("""{"Id":"d","VideoType":"BluRay"}""", version("f")), extra = ""","VideoType":"BluRay""""),
        )

        val result = read()

        assertEquals(listOf("jellyfin/1/f/Name f.mkv"), result.movies().single().files.map { it.path })
        assertEquals(0, result.leftOut)
        assertTrue(result.failedDirs.isEmpty())
    }

    @Test fun virtualItemsAreIgnored() {
        tv(
            listOf(show("10")),
            listOf(episode("1", "10", 1, 1)) +
                (2..5).map { episode("$it", "10", 1, it, null, ""","LocationType":"Virtual"""") },
        )

        val result = read()

        assertEquals(1, result.shows().single().episodes.size)
        assertEquals(0, result.leftOut)
        assertTrue(result.failedDirs.isEmpty())
    }

    @Test fun oddItemsAreReportedAsUnreadAndTooManyFail() {
        films(item("1"), item("2"), item("3", versions = null), item("4", versions = listOf("{}", version("4"))))

        val result = read()

        assertEquals(listOf("jellyfin/3", "jellyfin/4"), result.failedDirs)
        assertEquals(3, result.movies().size)

        films(item("1"), item("2", versions = null), item("3", versions = null))
        failure()
    }

    @Test fun withoutAPathTheNameComesFromTheTitle() {
        films(
            item("1", name = "A/B", versions = listOf("""{"Id":"v","Container":"mov,mp4"}""")),
            item("2", versions = listOf(version("2", """D:\\films\\Win.mkv"""))),
        )

        assertEquals(
            listOf("jellyfin/1/v/A B.mov", "jellyfin/2/2/Win.mkv"),
            read().movies().map { it.files.single().path },
        )
    }

    @Test fun aFilmWithoutTmdbIdIsKeyedByTitleAndYear() {
        films(item("1", tmdb = null), item("2", name = "?!", tmdb = null))

        assertEquals(listOf("m:film 1:2001", "m:path:2"), read().movies().map { it.key })
    }

    @Test fun theSameFilmInTwoLibrariesIsOneTitleWithAllItsVersions() {
        server.views["k"] = "movies"
        films(item("1", versions = listOf(version("1"), version("9"))))
        server.items["k" to "Movie"] = listOf(item("2", tmdb = 1001))

        val film = read(JellyfinSource("server-a", "user-a", "Test server", setOf("m", "k"))).movies().single()

        assertEquals(3, film.files.size)
    }

    @Test fun episodesUseTheSeriesIdSeasonsAndNumbers() {
        tv(
            listOf(show("10")),
            listOf(
                episode("1", "10", 0, 1),
                episode("2", "10", 1, 1, extra = ""","IndexNumberEnd":2"""),
                episode("3", "10", 1, 3, listOf(version("3"), version("33")), ""","IndexNumberEnd":3"""),
                episode("4", "10", null, 7, extra = ""","IndexNumberEnd":8"""),
            ),
        )

        val show = read().shows().single()

        assertEquals("s:tmdb:500", show.key)
        assertEquals(
            listOf(listOf(0, 1, null), listOf(1, 1, 2), listOf(1, 3, null), listOf(1, 3, null), listOf(1, null, null)),
            show.episodes.map { listOf(it.season, it.episode, it.episodeEnd) },
        )
    }

    @Test fun aSeriesWithoutIdsIsKeyedByTitle() {
        tv(listOf(show("10", tmdb = null)), listOf(episode("1", "10", 1, 1)))

        assertEquals("s:show 10", read().shows().single().key)
    }

    @Test fun anEpisodeOfAnUnlistedSeriesKeepsWhatWasSaved() {
        tv(listOf(show("10")), listOf(episode("1", "10", 1, 1), episode("2", "77", 1, 1), episode("3", "77", 1, 2)))

        assertEquals(listOf("jellyfin/2", "jellyfin/3"), read().failedDirs)
    }

    @Test fun anUnlistedIdOfAMergedSeriesIsAskedForAndJoined() {
        tv(listOf(show("10")), listOf(episode("1", "10", 1, 1), episode("2", "11", 2, 1), episode("3", "11", 2, 2)))
        server.single["11"] = show("11", tmdb = 500)

        val result = read()

        val show = result.shows().single()
        assertEquals("s:tmdb:500", show.key)
        assertEquals(3, show.episodes.size)
        assertTrue(result.failedDirs.isEmpty())
        val asked = server.calls.single { it.first == "Items/11" }
        assertTrue(asked.second.isEmpty())
    }

    @Test fun aSeriesTheServerDoesNotGiveLeavesItsEpisodesOrphans() {
        tv(listOf(show("10")), listOf(episode("1", "10", 1, 1), episode("2", "11", 1, 2)))
        for (body in listOf(null, "Secret Title", "{}", show("12"), item("11", extra = ""","Type":"Movie""""))) {
            server.single.clear()
            if (body != null) server.single["11"] = body

            assertEquals(listOf("jellyfin/2"), read().failedDirs)
        }
    }

    @Test fun aSeriesRequestThatFailsFailsTheReading() {
        tv(listOf(show("10")), listOf(episode("1", "10", 1, 1), episode("2", "11", 1, 2)))
        for (status in listOf(403, 500, 503)) {
            server.fail = { path, _ -> if (path == "Items/11") status else null }
            assertEquals(status, (failure() as JellyfinAnswerException).code)
        }
        for (kind in listOf(JellyfinException.Kind.NETWORK, JellyfinException.Kind.SIGN_IN)) {
            server.fail = { path, _ -> if (path == "Items/11") throw JellyfinException(kind) else null }
            assertEquals(kind, (failure() as JellyfinException).kind)
        }
    }

    @Test fun theSeriesRequestsAreBounded() {
        tv(listOf(show("10")), (1..300).map { episode("$it", "10", 1, it) } + (301..450).map { episode("$it", "$it", 1, 1) })

        val result = read()

        assertEquals(100, server.calls.count { it.first.startsWith("Items/") })
        assertEquals(150, result.failedDirs.size)
    }

    @Test fun onlyTheVersionInPartsIsLeftOut() {
        films(
            item("1", versions = listOf(version("1"), version("9")), extra = ""","PartCount":2"""),
            item("2", extra = ""","PartCount":2"""),
        )

        val result = read()

        assertEquals(listOf("jellyfin/1/9/Name 9.mkv"), result.movies().single().files.map { it.path })
        assertEquals(1, result.leftOut)
        assertTrue(result.failedDirs.isEmpty())
    }

    @Test fun aVersionListedUnderTwoItemsIsTakenOnce() {
        val both = listOf(version("1"), version("2"))
        films(item("1", tmdb = 7, versions = both), item("2", tmdb = 7, versions = both))

        val result = read()

        assertEquals(listOf("jellyfin/1/1/Name 1.mkv", "jellyfin/1/2/Name 2.mkv"), result.movies().single().files.map { it.path })
        assertEquals(0, result.leftOut)
        assertTrue(result.failedDirs.isEmpty())
    }

    @Test fun problems() {
        fun check(error: Throwable, kind: SourceProblem.Kind, message: Int) =
            assertEquals(SourceProblem(kind, message), reader.problem(source, error))
        fun failed(kind: JellyfinException.Kind) = JellyfinException(kind)

        check(failed(JellyfinException.Kind.SIGN_IN), SourceProblem.Kind.SIGN_IN, R.string.jellyfin_sign_in_again)
        check(failed(JellyfinException.Kind.NOT_AVAILABLE), SourceProblem.Kind.OTHER, R.string.plex_library_missing)
        check(failed(JellyfinException.Kind.NETWORK), SourceProblem.Kind.SERVER, R.string.error_unreachable)
        check(failed(JellyfinException.Kind.OTHER_SERVER), SourceProblem.Kind.SERVER, R.string.error_unreachable)
        check(JellyfinAnswerException(503), SourceProblem.Kind.SERVER, R.string.error_unreachable)
        check(JellyfinAnswerException(403), SourceProblem.Kind.OTHER, R.string.error_generic)
        check(NewerJellyfinAccountsException(), SourceProblem.Kind.OTHER, R.string.error_generic)
        check(IOException("x"), SourceProblem.Kind.OTHER, R.string.error_generic)
    }

    @Test fun aCheckReadsOnlyTheLibraryList() = runTest {
        reader.check(source)

        assertEquals(listOf("UserViews"), server.calls.map { it.first })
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

    private fun TestScope.repository(store: Store, of: JellyfinGet = server): LibraryRepository {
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
            serverReaders = mapOf(ServerType.JELLYFIN to JellyfinLibraryReader(of, dispatcher)),
        )
    }

    @Test fun aFailedReadingKeepsTheSavedLibrary() = runTest {
        films(*Array(250) { item("$it") })
        val store = Store(null)
        val repo = repository(store)
        repo.activate(source)
        advanceUntilIdle()
        val saved = store.library!!
        assertEquals(250, saved.movies.size)

        fun kept() {
            repo.refresh(source, restart = true)
            advanceUntilIdle()
            assertTrue(repo.status.value is ScanStatus.Offline)
            assertEquals(saved, repo.library.value)
            assertEquals(saved, store.library)
        }

        server.fail = { _, query -> if (query["startIndex"] == "200") 500 else null }
        kept()
        server.fail = { _, _ -> null }
        server.bodyOf = { if (it == "Items") "{}" else null }
        kept()
        server.bodyOf = { null }
        server.views.clear()
        kept()
    }

    @Test fun anOddItemKeepsItsSavedFilesAndOneReallyGoneIsRemoved() = runTest {
        films(item("1"), item("2"), item("3"), item("4"))
        val store = Store(null)
        val repo = repository(store)
        repo.activate(source)
        advanceUntilIdle()

        films(item("1"), item("2", versions = null), item("3"))
        repo.refresh(source, restart = true)
        advanceUntilIdle()

        assertEquals(listOf("m:tmdb:1001", "m:tmdb:1002", "m:tmdb:1003"), store.library!!.movies.map { it.key }.sorted())
        assertTrue(store.library!!.partialScan)
    }

    private object Box : SecretBox {
        override fun encrypt(plain: String) = "x" + plain.reversed()
        override fun decrypt(stored: String) = stored.drop(1).reversed()
    }

    @Test fun aRefusedLibraryWithAGoodSignInKeepsTheSavedOneAndAsksForNoSignIn() = runTest {
        films(item("1"))
        var refused = false
        val net = FakeNet { request: Request ->
            when (val path = request.url.encodedPath.removePrefix("/")) {
                "System/Info/Public" -> FakeNet.Reply(200, """{"Id":"server-a"}""")
                "Users/Me" -> FakeNet.Reply(200, "{}")
                else -> if (refused && path == "Items") {
                    FakeNet.Reply(401)
                } else {
                    val query = request.url.queryParameterNames.associateWith { request.url.queryParameter(it)!! }
                    FakeNet.Reply(200, server.body(path, query))
                }
            }
        }
        val http = JellyfinHttp(fake = net)
        val accounts = JellyfinAccountStore(File(folder.root, "jellyfin/accounts.json"), Box)
        accounts.save(
            JellyfinAccount(
                "server-a", "user-a", "device-a", JellyfinToken("secret-token"),
                listOf(JellyfinAddress.parse("http://192.168.7.7:8096")!!),
            ),
        )
        val session = JellyfinSession(http, JellyfinAuth(http), accounts) { "Test TV" }
        val store = Store(null)
        // The session answers on the network's threads, which the test's virtual time does not wait for.
        val real = JellyfinLibraryReader({ s, path, query -> session.request(s, path, query) }, Dispatchers.Unconfined)
        val first = real.read(source, null) {}
        assertEquals(1, first.recognized.size)

        refused = true
        val error = runCatching { real.read(source, null) {} }.exceptionOrNull()!!

        assertEquals(JellyfinException.Kind.NOT_AVAILABLE, (error as JellyfinException).kind)
        assertEquals(SourceProblem.Kind.OTHER, real.problem(source, error).kind)
        assertEquals(1, net.requests.count { it.url.encodedPath == "/Users/Me" })
        assertEquals("secret-token", accounts.load().single().token?.value)
        // And a failure of that kind leaves a saved library as it is.
        films(item("1"))
        val repo = repository(store)
        repo.activate(source)
        advanceUntilIdle()
        val saved = store.library!!
        server.fail = { name, _ -> if (name == "Items") throw JellyfinException(JellyfinException.Kind.NOT_AVAILABLE) else null }
        repo.refresh(source, restart = true)
        advanceUntilIdle()
        val status = repo.status.value as ScanStatus.Offline
        assertEquals(SourceProblem.Kind.OTHER, status.kind)
        assertEquals(saved, store.library)
    }
}
