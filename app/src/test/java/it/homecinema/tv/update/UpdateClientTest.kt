package it.homecinema.tv.update

import it.homecinema.tv.library.tmdb.HttpResult
import it.homecinema.tv.library.tmdb.HttpTransport
import it.homecinema.tv.library.tmdb.TmdbException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateClientTest {
    private fun release(tag: String, apk: String = "kinora-0.12.0-beta.apk", state: String = "uploaded") =
        """{"tag_name":"$tag","draft":false,"extra":{"a":1},"assets":[{"name":"$apk","state":"$state","size":1}]}"""

    private suspend fun reply(code: Int, body: String = "", retryAfter: Int? = null) =
        UpdateClient { _, _ -> HttpResult(code, body, retryAfter) }.latest()

    private fun assertRelease(expected: String, hasApk: Boolean, reply: UpdateReply) {
        val release = reply as UpdateReply.Release
        assertEquals(expected, release.version.text)
        assertEquals(hasApk, release.hasApk)
    }

    @Test fun goodReply() = runTest {
        assertRelease("0.12.0-beta", true, reply(200, release("v0.12.0-beta")))
    }

    @Test fun apkMissingOrNotReady() = runTest {
        assertRelease("0.12.0-beta", false, reply(200, """{"tag_name":"v0.12.0-beta"}"""))
        assertRelease("0.12.0-beta", false, reply(200, """{"tag_name":"v0.12.0-beta","assets":null}"""))
        assertRelease("0.12.0-beta", false, reply(200, release("v0.12.0-beta", apk = "app-release.apk")))
        assertRelease("0.12.0-beta", false, reply(200, release("v0.12.0-beta", state = "starter")))
    }

    @Test fun unreadableRepliesFail() = runTest {
        listOf("<html></html>", "", "{}", """{"tag_name":"nightly"}""", "[]").forEach {
            assertEquals(it, UpdateReply.Failed, reply(200, it))
        }
    }

    @Test fun errorStatuses() = runTest {
        assertEquals(UpdateReply.Busy(null), reply(403))
        assertEquals(UpdateReply.Busy(60), reply(429, retryAfter = 60))
        assertEquals(UpdateReply.Failed, reply(404))
        assertEquals(UpdateReply.Failed, reply(500))
    }

    @Test fun networkErrorsFail() = runTest {
        assertEquals(UpdateReply.Failed, UpdateClient { _, _ -> throw IOException() }.latest())
        assertEquals(UpdateReply.Failed, UpdateClient { _, _ -> throw TmdbException.Network("x") }.latest())
    }

    @Test fun timesOut() = runTest {
        assertEquals(UpdateReply.Failed, UpdateClient { _, _ -> awaitCancellation() }.latest())
        assertEquals(UpdateClient.TIMEOUT_MS, testScheduler.currentTime)
    }

    @Test fun cancellationPropagates() = runTest {
        val thrown = runCatching { UpdateClient { _, _ -> throw CancellationException() }.latest() }
        assertTrue(thrown.exceptionOrNull() is CancellationException)
    }

    @Test fun sendsNothingButTheTwoHeaders() = runTest {
        var url: HttpUrl? = null
        var headers = emptyMap<String, String>()
        val transport = HttpTransport { u, h ->
            url = u
            headers = h
            HttpResult(404, "", null)
        }
        UpdateClient(transport).latest()
        assertEquals("https://api.github.com/repos/AntonioR-dev/kinora-tv/releases/latest", url.toString())
        assertNull(url?.query)
        assertEquals(setOf("Accept", "X-GitHub-Api-Version"), headers.keys)
    }
}
