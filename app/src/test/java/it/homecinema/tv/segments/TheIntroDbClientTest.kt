package it.homecinema.tv.segments

import it.homecinema.tv.library.tmdb.HttpResult
import it.homecinema.tv.library.tmdb.HttpTransport
import it.homecinema.tv.library.tmdb.TmdbException
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TheIntroDbClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeTransport(private val handler: (HttpUrl, Int) -> HttpResult) : HttpTransport {
        val urls = mutableListOf<HttpUrl>()
        val headers = mutableListOf<Map<String, String>>()
        override suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult {
            urls += url
            this.headers += headers
            return handler(url, urls.size - 1)
        }
    }

    private val body = """{"intro":[{"start_ms":1000,"end_ms":50000}]}"""
    private val expected = Segments(listOf(SkipRange(SkipKind.INTRO, 1000, 50000)))
    private val q = SegmentQuery(1399, 2, 5)
    private val day = 24L * 60 * 60 * 1000
    private var now = 1_000_000L

    private fun client(t: HttpTransport) =
        TheIntroDbClient(t, SegmentCache(tmp.newFile().also { it.delete() }), { now })

    private fun status(code: Int, b: String = "") = HttpResult(code, b, null)

    @Test fun okIsParsedAndCached() = runTest {
        val t = FakeTransport { _, _ -> status(200, body) }
        val c = client(t)
        assertEquals(expected, c.lookup(q))
        assertEquals(expected, c.lookup(q))
        assertEquals(1, t.urls.size)
    }

    @Test fun notFoundIsCachedNegative() = runTest {
        val t = FakeTransport { _, _ -> status(404) }
        val c = client(t)
        assertEquals(Segments(), c.lookup(q))
        assertEquals(Segments(), c.lookup(q))
        assertEquals(1, t.urls.size)
    }

    @Test fun badRequestIsCachedNegative() = runTest {
        val t = FakeTransport { _, _ -> status(400) }
        val c = client(t)
        c.lookup(q)
        c.lookup(q)
        assertEquals(1, t.urls.size)
    }

    @Test fun emptyOkIsCachedNegative() = runTest {
        val t = FakeTransport { _, _ -> status(200, "{}") }
        val c = client(t)
        c.lookup(q)
        c.lookup(q)
        assertEquals(1, t.urls.size)
    }

    @Test fun creditsOnlyAnswerIsCachedAsPositive() = runTest {
        val t = FakeTransport { _, _ -> status(200, """{"credits":[{"start_ms":2000000,"end_ms":null}]}""") }
        val c = client(t)
        val credits = Segments(credits = listOf(CreditsMark(2_000_000, null)))
        assertEquals(credits, c.lookup(q))
        // Past the negative lifetime.
        now += 8 * day
        assertEquals(credits, c.lookup(q))
        assertEquals(1, t.urls.size)
    }

    @Test fun undecodableOkBodyIsNotCached() = runTest {
        val t = FakeTransport { _, _ -> status(200, "<html>oops</html>") }
        val c = client(t)
        assertEquals(Segments(), c.lookup(q))
        assertEquals(Segments(), c.lookup(q))
        assertEquals(2, t.urls.size)
    }

    @Test fun rateLimitNotCached() = runTest {
        val t = FakeTransport { _, _ -> status(429) }
        val c = client(t)
        assertEquals(Segments(), c.lookup(q))
        c.lookup(q)
        assertEquals(2, t.urls.size)
    }

    @Test fun serverErrorNotCached() = runTest {
        val t = FakeTransport { _, _ -> status(500) }
        val c = client(t)
        assertEquals(Segments(), c.lookup(q))
        c.lookup(q)
        assertEquals(2, t.urls.size)
    }

    @Test fun otherStatusNotCached() = runTest {
        val t = FakeTransport { _, _ -> status(403) }
        val c = client(t)
        c.lookup(q)
        c.lookup(q)
        assertEquals(2, t.urls.size)
    }

    @Test fun timeoutAndNetworkErrorsAreEmptyAndNotCached() = runTest {
        val errors = listOf<Throwable>(SocketTimeoutException(), IOException(), TmdbException.Network("X"))
        for (e in errors) {
            val t = FakeTransport { _, _ -> throw e }
            val c = client(t)
            assertEquals(Segments(), c.lookup(q))
            assertEquals(Segments(), c.lookup(q))
            assertEquals(2, t.urls.size)
        }
    }

    @Test fun positiveExpiresAfterThirtyDays() = runTest {
        val t = FakeTransport { _, _ -> status(200, body) }
        val c = client(t)
        c.lookup(q)
        now += 30 * day - 1
        c.lookup(q)
        assertEquals(1, t.urls.size)
        now += 1
        c.lookup(q)
        assertEquals(2, t.urls.size)
    }

    @Test fun negativeExpiresAfterSevenDays() = runTest {
        val t = FakeTransport { _, _ -> status(404) }
        val c = client(t)
        c.lookup(q)
        now += 7 * day - 1
        c.lookup(q)
        assertEquals(1, t.urls.size)
        now += 1
        c.lookup(q)
        assertEquals(2, t.urls.size)
    }

    @Test fun requestShape() = runTest {
        val t = FakeTransport { _, _ -> status(404) }
        client(t).lookup(q)
        val url = t.urls.single()
        assertEquals("api.theintrodb.org", url.host)
        assertEquals("/v4/media", url.encodedPath)
        assertEquals(setOf("tmdb_id", "season", "episode"), url.queryParameterNames)
        assertEquals("1399", url.queryParameter("tmdb_id"))
        assertEquals("2", url.queryParameter("season"))
        assertEquals("5", url.queryParameter("episode"))
        assertTrue(t.headers.single().isEmpty())
    }
}
