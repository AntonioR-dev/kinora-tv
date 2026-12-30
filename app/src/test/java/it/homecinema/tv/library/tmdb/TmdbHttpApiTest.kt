package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.library.model.MetaSchema
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class TmdbHttpApiTest {
    private fun res(name: String) =
        checkNotNull(javaClass.classLoader!!.getResource("tmdb/$name")) { "missing $name" }.readText()

    private fun ok(body: String) = HttpResult(200, body, null)

    /** Fake transport: responses in sequence (or based on the URL), records the requests. */
    private class FakeTransport(private val handler: (HttpUrl, Int) -> HttpResult) : HttpTransport {
        val urls = mutableListOf<HttpUrl>()
        val headers = mutableListOf<Map<String, String>>()
        override suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult {
            urls += url
            this.headers += headers
            return handler(url, urls.size - 1)
        }
    }

    private val v3 = TmdbCredential.from("v3key")!!
    private val sleeps = mutableListOf<Long>()
    private val noLimit = RateLimiter(1000)

    private fun api(t: HttpTransport, cred: TmdbCredential = v3) =
        TmdbHttpApi(cred, t, noLimit, sleeper = { sleeps += it })

    // ---- conversions -----------------------------------------------------------------------

    @Test
    fun movieSearch() = runTest {
        val t = FakeTransport { _, _ -> ok(res("search_movie.json")) }
        val r = api(t).searchMovies("Contact", 1997)
        assertEquals(2, r.size)
        assertEquals(TmdbCandidate(686, "Contact", "Contact", 1997, 40.5, overview = "Ellie Arroway..."), r[0])
        assertEquals(TmdbCandidate(9999, "Il Contatto", "Contact Zero", null, 1.25), r[1])
        val u = t.urls.single()
        assertEquals("/3/search/movie", u.encodedPath)
        assertEquals("Contact", u.queryParameter("query"))
        assertEquals("1997", u.queryParameter("year"))
        assertEquals("it-IT", u.queryParameter("language"))
        assertEquals("false", u.queryParameter("include_adult"))
        assertEquals("v3key", u.queryParameter("api_key"))
    }

    @Test
    fun movieSearchWithoutYearDoesNotSendYear() = runTest {
        val t = FakeTransport { _, _ -> ok(res("search_movie.json")) }
        api(t).searchMovies("Contact", null)
        assertNull(t.urls.single().queryParameter("year"))
    }

    @Test
    fun searchKeepsPlotAndPoster() = runTest {
        val body = """{"results":[{"id":1,"title":"A","overview":"Plot","poster_path":"/a.jpg"},
            {"id":2,"title":"B","overview":"","poster_path":null}]}"""
        val r = api(FakeTransport { _, _ -> ok(body) }).searchMovies("A", null)
        assertEquals(listOf("Plot", null), r.map { it.overview })
        assertEquals(listOf("/a.jpg", null), r.map { it.posterPath })
    }

    @Test
    fun showSearch() = runTest {
        val t = FakeTransport { _, _ -> ok(res("search_tv.json")) }
        val r = api(t).searchShows("Silo", 2023)
        assertEquals(listOf(TmdbCandidate(125988, "Silo", "Silo", 2023, 120.7, listOf("US"))), r)
        val u = t.urls.single()
        assertEquals("/3/search/tv", u.encodedPath)
        assertEquals("2023", u.queryParameter("first_air_date_year"))
        assertEquals("it-IT", u.queryParameter("language"))
    }

    @Test
    fun movieDetails() = runTest {
        val t = FakeTransport { _, _ -> ok(res("movie_detail.json")) }
        val m = api(t).movie(686, nowMs = 42)
        assertEquals(686, m.tmdbId)
        assertEquals("Contact", m.title)
        assertEquals("Una giovane astronoma capta un segnale dallo spazio.", m.overview)
        assertEquals("1997-07-11", m.releaseDate)
        assertEquals(150, m.runtimeMin)
        assertEquals(listOf("Drammatico", "Fantascienza"), m.genres)
        assertEquals("/poster686.jpg", m.posterPath)
        assertEquals("/back686.jpg", m.backdropPath)
        assertEquals(7.4, m.voteAverage!!, 0.0)
        assertEquals(42L, m.fetchedMs)
        assertEquals(15, m.cast.size) // 17 in the file, first 15
        assertEquals("Jodie Foster", m.cast[0].name)
        assertEquals("Ellie Arroway", m.cast[0].character)
        assertEquals("/jf.jpg", m.cast[0].profilePath)
        assertNull(m.cast[1].profilePath)
        assertNull(m.cast[2].character) // empty string -> null
        assertEquals("Comparsa 14", m.cast[14].name)
        val u = t.urls.single()
        assertEquals("/3/movie/686", u.encodedPath)
        assertEquals("credits,translations,images,release_dates", u.queryParameter("append_to_response"))
        assertEquals("it,en,null,xx", u.queryParameter("include_image_language"))
        assertEquals("it-IT", u.queryParameter("language"))
        // Response without images/release_dates/collection: new fields empty, schema still updated.
        assertNull(m.logoPath)
        assertNull(m.certification)
        assertNull(m.collection)
        assertNull(m.textlessBackdropPath)
        assertNull(m.textlessPosterPath)
        assertNull(m.originalLanguage) // not in this response: unknown
        assertEquals(MetaSchema.CURRENT, m.metaSchema)
    }

    @Test
    fun originalLanguageIsKept() = runTest {
        fun respond(body: String) = FakeTransport { _, _ -> ok(body) }
        assertEquals("ja", api(respond("""{"id":1,"original_language":"ja"}""")).movie(1, 0).originalLanguage)
        assertNull(api(respond("""{"id":1,"original_language":"xx"}""")).movie(1, 0).originalLanguage)
        val show = api(respond("""{"id":2,"original_language":"de"}""")).show(2, emptySet(), 0)
        assertEquals("de", show.meta.originalLanguage)
    }

    @Test
    fun fullMovieDetailsLogoRatingCollection() = runTest {
        val t = FakeTransport { _, _ -> ok(res("movie_detail_full.json")) }
        val m = api(t).movie(105, nowMs = 1)
        // svg, fr and vertical discarded; between the two it logos with the same vote the wider wins.
        assertEquals("/it_best.png", m.logoPath)
        // Italy: empty ones ignored, type 3 preferred over type 5 even if it comes later.
        assertEquals("T", m.certification)
        assertEquals(CollectionRef(264, "Ritorno al futuro - Collezione", "/coll264_poster.jpg", "/coll264_back.jpg"), m.collection)
        // English primary, square and small ones discarded; with equal vote between null and "xx" the vote count wins.
        assertEquals("/back105.jpg", m.backdropPath)
        assertEquals("/xx_many.jpg", m.textlessBackdropPath)
        // The Italian poster has the best vote but a title on it: between null and "xx" the vote count wins.
        assertEquals("/xx_poster.jpg", m.textlessPosterPath)
        assertEquals(MetaSchema.CURRENT, m.metaSchema)
        assertEquals(116, m.runtimeMin)
        assertEquals("Marty McFly", m.cast.single().character)
    }

    @Test
    fun emptyItalianOverviewFallsBackToEnglish() = runTest {
        val t = FakeTransport { _, _ -> ok(res("movie_detail_no_it_overview.json")) }
        val m = api(t).movie(4242, 0)
        assertEquals("A rare film overview.", m.overview) // skips fr and the empty en
        assertNull(m.runtimeMin)
        assertNull(m.voteAverage)
        assertNull(m.posterPath)
        assertTrue(m.cast.isEmpty())
    }

    @Test
    fun showDetailsOnlyRequestedSeasons() = runTest {
        val t = FakeTransport { _, _ -> ok(res("tv_detail.json")) }
        val d = api(t).show(125988, setOf(3, 1), nowMs = 7)
        assertEquals(1, t.urls.size)
        val u = t.urls.single()
        assertEquals("/3/tv/125988", u.encodedPath)
        assertEquals(
            "credits,translations,images,content_ratings,season/1,season/3",
            u.queryParameter("append_to_response"),
        )
        assertEquals("it,en,null,xx", u.queryParameter("include_image_language"))
        assertEquals("it-IT", u.queryParameter("language"))

        val m = d.meta
        assertEquals("Silo", m.title)
        assertEquals("In a ruined world, people live in a silo.", m.overview)
        assertEquals(2023, m.firstAirYear)
        assertEquals(listOf("Sci-Fi & Fantasy", "Drammatico"), m.genres)
        assertEquals(7L, m.fetchedMs)
        assertEquals(2, m.cast.size)
        assertEquals(listOf(0, 1, 2, 3), m.seasons.map { it.number })
        assertEquals("Stagione 1", m.seasons[1].name)
        assertNull(m.seasons[0].overview) // empty -> null
        assertNull(m.seasons[3].episodeCount)

        assertEquals(listOf(1 to 1, 1 to 2, 3 to 1), d.episodes.map { it.season to it.episode })
        val e = d.episodes[0]
        assertEquals("Libertà", e.title)
        assertEquals("/e1.jpg", e.stillPath)
        assertEquals("2023-05-05", e.airDate)
        assertNull(d.episodes[1].overview)
        assertNull(d.episodes[1].stillPath)
        assertNull(d.episodes[1].airDate)
        assertEquals(3, d.episodes[2].season) // season_number missing: the requested one is used
        assertNull(e.runtimeMin)
        assertNull(m.logoPath)
        assertNull(m.certification)
        assertNull(m.voteAverage)
        assertNull(m.numberOfSeasons)
        assertNull(m.textlessBackdropPath)
        assertNull(m.textlessPosterPath)
        assertEquals(MetaSchema.CURRENT, m.metaSchema)
    }

    @Test
    fun fullShowDetailsLogoRatingVoteRuntime() = runTest {
        val t = FakeTransport { _, _ -> ok(res("tv_detail_full.json")) }
        val d = api(t).show(4242, setOf(1), nowMs = 3)
        val m = d.meta
        assertEquals("/en_logo.png", m.logoPath) // de excluded, en before "no language"
        assertEquals("TV-MA", m.certification) // Italy empty -> United States
        assertEquals(8.4, m.voteAverage!!, 0.0)
        assertEquals(3, m.numberOfSeasons)
        // The primary backdrop has no language and is eligible: it wins even with fewer votes.
        assertEquals("/show_back.jpg", m.textlessBackdropPath)
        assertEquals("/show_textless_poster.jpg", m.textlessPosterPath)
        assertEquals(MetaSchema.CURRENT, m.metaSchema)
        assertEquals(listOf(57, null), d.episodes.map { it.runtimeMin }) // 0 -> null
    }

    @Test
    fun seasonNotReturnedByAppendUsesDedicatedCall() = runTest {
        val t = FakeTransport { url, _ ->
            if (url.encodedPath.endsWith("/season/2")) ok(res("season_2.json")) else ok(res("tv_detail.json"))
        }
        val d = api(t).show(125988, setOf(1, 2), 0)
        assertEquals(2, t.urls.size)
        assertEquals("/3/tv/125988/season/2", t.urls[1].encodedPath)
        assertEquals("it-IT", t.urls[1].queryParameter("language"))
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), d.episodes.map { it.season to it.episode })
    }

    @Test
    fun seasonMissingOnTmdbDoesNotFailTheShow() = runTest {
        val t = FakeTransport { url, _ ->
            if (url.encodedPath.contains("/season/")) HttpResult(404, "{}", null) else ok(res("tv_detail.json"))
        }
        val d = api(t).show(125988, setOf(1, 9), 0)
        assertEquals(listOf(1 to 1, 1 to 2), d.episodes.map { it.season to it.episode })
    }

    @Test
    fun noSeasonsMeansNoSeasonsRequested() = runTest {
        val t = FakeTransport { _, _ -> ok(res("tv_detail.json")) }
        val d = api(t).show(125988, emptySet(), 0)
        assertEquals("credits,translations,images,content_ratings", t.urls.single().queryParameter("append_to_response"))
        assertTrue(d.episodes.isEmpty())
    }

    @Test
    fun atMostTwentyAppendsPerCall() = runTest {
        val t = FakeTransport { _, _ -> ok("""{"id":1,"name":"X"}""") }
        api(t).show(1, (1..25).toSet(), 0)
        // 16 seasons + credits, translations, images, content_ratings = 20 in the first call; the remaining 9 in the
        // second; then the fallback calls the missing seasons one by one (the fake does not return them).
        val appended = t.urls.mapNotNull { it.queryParameter("append_to_response") }
        assertEquals(2, appended.size)
        assertEquals(20, appended[0].split(",").size)
        assertEquals((1..16).map { "season/$it" }, appended[0].split(",").drop(4))
        assertEquals((17..25).map { "season/$it" }, appended[1].split(","))
        assertTrue(appended.all { it.split(",").size <= 20 })
    }

    // ---- errors and retries ----------------------------------------------------------------

    @Test
    fun errorCodes() = runTest {
        fun errorOf(code: Int): Throwable {
            val t = FakeTransport { _, _ -> HttpResult(code, "{}", null) }
            return try {
                kotlinx.coroutines.runBlocking { api(t).movie(1, 0) }
                fail("expected an error for $code")
                error("unreachable")
            } catch (e: TmdbException) {
                e
            }
        }
        assertTrue(errorOf(401) is TmdbException.Unauthorized)
        assertTrue(errorOf(404) is TmdbException.NotFound)
        assertTrue(errorOf(403).let { it is TmdbException.Server && it.code == 403 })
        assertTrue(errorOf(500).let { it is TmdbException.Server && it.code == 500 })
        assertTrue(errorOf(429) is TmdbException.RateLimited)
    }

    @Test
    fun responses401And404AreNotRetried() = runTest {
        val t = FakeTransport { _, _ -> HttpResult(401, "", null) }
        try { api(t).movie(1, 0); fail() } catch (_: TmdbException.Unauthorized) {}
        assertEquals(1, t.urls.size)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun error429WaitsRetryAfterThenSucceeds() = runTest {
        val t = FakeTransport { _, n -> if (n == 0) HttpResult(429, "", 5) else ok(res("movie_detail.json")) }
        val m = api(t).movie(686, 0)
        assertEquals(686, m.tmdbId)
        assertEquals(2, t.urls.size)
        assertEquals(listOf(5000L), sleeps)
    }

    @Test
    fun error429WithoutHeaderUsesTwoSecondsAndGivesUpAfterTwoRetries() = runTest {
        val t = FakeTransport { _, _ -> HttpResult(429, "", null) }
        try { api(t).movie(1, 0); fail() } catch (e: TmdbException.RateLimited) {
            assertEquals(2, e.retryAfterS)
        }
        assertEquals(3, t.urls.size) // 1 + 2 retries
        assertEquals(listOf(2000L, 2000L), sleeps)
    }

    @Test
    fun excessiveRetryAfterIsCapped() = runTest {
        val t = FakeTransport { _, n -> if (n == 0) HttpResult(429, "", 100000) else ok(res("movie_detail.json")) }
        api(t).movie(686, 0)
        assertEquals(listOf(30_000L), sleeps)
    }

    @Test
    fun error5xxOneRetryAfterOneSecond() = runTest {
        val t = FakeTransport { _, n -> if (n == 0) HttpResult(503, "", null) else ok(res("movie_detail.json")) }
        api(t).movie(686, 0)
        assertEquals(2, t.urls.size)
        assertEquals(listOf(1000L), sleeps)
    }

    @Test
    fun persistent5xxErrorAfterOneRetry() = runTest {
        val t = FakeTransport { _, _ -> HttpResult(500, "", null) }
        try { api(t).movie(1, 0); fail() } catch (e: TmdbException.Server) {
            assertEquals(500, e.code)
        }
        assertEquals(2, t.urls.size)
        assertEquals(listOf(1000L), sleeps)
    }

    @Test
    fun waitInVirtualTimeWithTheDefaultDelay() = runTest {
        val t = FakeTransport { _, n -> if (n == 0) HttpResult(429, "", 3) else ok(res("movie_detail.json")) }
        TmdbHttpApi(v3, t, noLimit).movie(686, 0) // default sleeper = delay(), virtual here
        assertEquals(3000L, currentTime)
    }

    @Test
    fun nonJsonBodyBecomesNetworkError() = runTest {
        val t = FakeTransport { _, _ -> ok("<html>not json v3key</html>") }
        try { api(t).movie(1, 0); fail() } catch (e: TmdbException.Network) {
            assertTrue(e.message!!.startsWith("tmdb network "))
            assertFalse(e.message!!.contains("html"))
            assertNull(e.cause)
        }
    }

    // ---- authentication ------------------------------------------------------------------------

    @Test
    fun v4TokenGoesInTheHeaderNotTheQuery() = runTest {
        val bearer = TmdbCredential.from("eyJhbGciOi.PAYLOAD.sig")!!
        val t = FakeTransport { _, _ -> ok(res("search_movie.json")) }
        api(t, bearer).searchMovies("x", null)
        assertEquals("Bearer eyJhbGciOi.PAYLOAD.sig", t.headers.single()["Authorization"])
        assertNull(t.urls.single().queryParameter("api_key"))
        assertFalse(t.urls.single().toString().contains("PAYLOAD"))
    }

    @Test
    fun v3KeyGoesInTheQueryNotTheHeaders() = runTest {
        val t = FakeTransport { _, _ -> ok(res("search_movie.json")) }
        api(t).searchMovies("x", null)
        assertEquals("v3key", t.urls.single().queryParameter("api_key"))
        assertFalse(t.headers.single().containsKey("Authorization"))
    }

    // ---- security: the key does not leak -------------------------------------------------------

    private fun assertNoSecret(e: Throwable, secret: String) {
        var cur: Throwable? = e
        while (cur != null) {
            assertFalse("message", cur.message.orEmpty().contains(secret))
            assertFalse("toString", cur.toString().contains(secret))
            assertFalse("stack", cur.stackTraceToString().contains(secret))
            cur = cur.cause
        }
        assertNull("no cause propagated", e.cause)
        assertTrue(e.suppressed.isEmpty())
    }

    @Test
    fun keyDoesNotLeakFromAnIOException() = runTest {
        val secret = "SECRET"
        val cred = TmdbCredential.from(secret)!!
        val t = HttpTransport { url, _ ->
            throw IOException("failed to connect to $url ...api_key=SECRET...", IOException("cause api_key=SECRET"))
        }
        val calls = listOf<suspend (TmdbApi) -> Unit>(
            { it.searchMovies("x", null) },
            { it.searchShows("x", 2000) },
            { it.movie(1, 0) },
            { it.show(1, setOf(1), 0) },
        )
        for (call in calls) {
            try {
                call(TmdbHttpApi(cred, t, noLimit, sleeper = { }))
                fail("expected an error")
            } catch (e: TmdbException.Network) {
                assertEquals("tmdb network IOException", e.message)
                assertNoSecret(e, secret)
            }
        }
    }

    @Test
    fun keyDoesNotLeakFromAnyException() = runTest {
        val cred = TmdbCredential.from("SECRET")!!
        val t = HttpTransport { _, _ -> throw IllegalStateException("boom api_key=SECRET") }
        try {
            TmdbHttpApi(cred, t, noLimit).movie(1, 0)
            fail()
        } catch (e: TmdbException.Network) {
            assertEquals("tmdb network IllegalStateException", e.message)
            assertNoSecret(e, "SECRET")
        }
    }

    @Test
    fun bearerTokenDoesNotLeakEither() = runTest {
        val cred = TmdbCredential.from("eyJ.SECRET.x")!!
        val t = HttpTransport { _, h -> throw IOException("headers=$h") }
        try {
            TmdbHttpApi(cred, t, noLimit).movie(1, 0)
            fail()
        } catch (e: TmdbException.Network) {
            assertNoSecret(e, "SECRET")
        }
    }

    @Test
    fun errorCodesDoNotContainTheKey() = runTest {
        val cred = TmdbCredential.from("SECRET")!!
        for (code in listOf(401, 404, 429, 500)) {
            val t = HttpTransport { _, _ -> HttpResult(code, "api_key=SECRET", null) }
            try {
                TmdbHttpApi(cred, t, noLimit, sleeper = { }).movie(1, 0)
                fail()
            } catch (e: TmdbException) {
                assertNoSecret(e, "SECRET")
            }
        }
    }

    // ---- key check (ping) -----------------------------------------------------------------

    @Test
    fun pingHitsConfigurationOnce() = runTest {
        val t = FakeTransport { _, _ -> ok("""{"images":{"base_url":"http://image.tmdb.org/t/p/"}}""") }
        api(t).ping()
        val u = t.urls.single()
        assertEquals("/3/configuration", u.encodedPath)
        assertEquals("v3key", u.queryParameter("api_key"))
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun pingDoesNotRetryOn429() = runTest {
        val t = FakeTransport { _, _ -> HttpResult(429, "", 3) }
        try {
            api(t).ping()
            fail()
        } catch (e: TmdbException.RateLimited) {
            assertEquals(3, e.retryAfterS)
        }
        assertEquals(1, t.urls.size)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun pingDoesNotRetryOn5xx() = runTest {
        val t = FakeTransport { _, _ -> HttpResult(503, "", null) }
        try {
            api(t).ping()
            fail()
        } catch (e: TmdbException.Server) {
            assertEquals(503, e.code)
        }
        assertEquals(1, t.urls.size)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun ping401ThrowsUnauthorized() = runTest {
        val t = FakeTransport { _, _ -> HttpResult(401, "", null) }
        try {
            api(t).ping()
            fail()
        } catch (_: TmdbException.Unauthorized) {
        }
        assertEquals(1, t.urls.size)
    }

    @Test
    fun pingWithGarbageBodyIsANetworkFailure() = runTest {
        val t = FakeTransport { _, _ -> ok("not json") }
        try {
            api(t).ping()
            fail()
        } catch (_: TmdbException.Network) {
        }
    }

    @Test
    fun pingSendsBearerForV4AndQueryForV3() = runTest {
        val t = FakeTransport { _, _ -> ok("{}") }
        api(t).ping()
        assertEquals("v3key", t.urls.single().queryParameter("api_key"))
        assertNull(t.headers.single()["Authorization"])

        val t4 = FakeTransport { _, _ -> ok("{}") }
        api(t4, TmdbCredential.from("eyJ.TOKEN.sig")!!).ping()
        assertNull(t4.urls.single().queryParameter("api_key"))
        assertEquals("Bearer eyJ.TOKEN.sig", t4.headers.single()["Authorization"])
    }

    @Test
    fun exceptionMessagesNeverContainKey() = runTest {
        val secret = "SECRETKEY0123456789"
        for (cred in listOf(TmdbCredential.from(secret)!!, TmdbCredential.from("eyJ.$secret.sig")!!)) {
            val transports = listOf(
                HttpTransport { _, _ -> HttpResult(401, "api_key=$secret", null) },
                HttpTransport { _, _ -> HttpResult(404, "api_key=$secret", null) },
                HttpTransport { _, _ -> HttpResult(429, "api_key=$secret", 1) },
                HttpTransport { _, _ -> HttpResult(500, "api_key=$secret", null) },
                HttpTransport { _, _ -> HttpResult(302, "api_key=$secret", null) },
                HttpTransport { _, _ -> HttpResult(200, "api_key=$secret", null) },
                HttpTransport { _, _ -> throw IOException("GET https://x/?api_key=$secret failed") },
                HttpTransport { _, h -> throw IllegalStateException("headers=$h", RuntimeException(secret)) },
            )
            for (transport in transports) {
                val api = TmdbHttpApi(cred, transport, noLimit, sleeper = { })
                for (call in listOf<suspend () -> Unit>({ api.ping() }, { api.movie(1, 0) }, { api.searchShows("x", null) })) {
                    try {
                        call()
                        fail("expected a TmdbException")
                    } catch (e: TmdbException) {
                        assertNoSecret(e, secret)
                    }
                }
            }
        }
    }
}
