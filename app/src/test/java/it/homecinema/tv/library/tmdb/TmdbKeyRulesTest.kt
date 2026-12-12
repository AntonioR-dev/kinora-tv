package it.homecinema.tv.library.tmdb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TmdbKeyRulesTest {
    private val v3 = "0123456789abcdef0123456789ABCDEF"
    private val v4 = "eyJ" + "a".repeat(40) + "." + "b".repeat(40) + "." + "c".repeat(20)

    // ---- precedence ----

    @Test
    fun userKeyWinsOverBuildKey() {
        val e = TmdbKeyRules.effective("user-key", "build-key")
        assertEquals(KeySource.USER, e.source)
        assertNotNull(e.credential)
    }

    @Test
    fun buildKeyUsedWhenNoUserKey() {
        val e = TmdbKeyRules.effective(null, "build-key")
        assertEquals(KeySource.BUILD, e.source)
        assertNotNull(e.credential)
    }

    @Test
    fun blankKeysGiveNone() {
        val e = TmdbKeyRules.effective("  ", "")
        assertEquals(KeySource.NONE, e.source)
        assertNull(e.credential)
        assertEquals(KeySource.NONE, TmdbKeyRules.effective(null, "   ").source)
    }

    @Test
    fun invalidUserKeyDoesNotFallBack() {
        // Whatever the user saved stays in force, even if it later turns out invalid.
        val e = TmdbKeyRules.effective("rejected-later", "build-key")
        assertEquals(KeySource.USER, e.source)
    }

    @Test
    fun effectiveKeyPrintsNoValue() {
        val text = TmdbKeyRules.effective("SECRETVALUE", "").toString()
        assertTrue(!text.contains("SECRETVALUE"))
    }

    // ---- format ----

    @Test
    fun v3HexAccepted() {
        assertEquals(KeyFormat.V3, TmdbKeyRules.validateFormat(v3))
    }

    @Test
    fun v4JwtAccepted() {
        assertEquals(KeyFormat.V4, TmdbKeyRules.validateFormat(v4))
    }

    @Test
    fun whitespaceTrimmed() {
        assertEquals(KeyFormat.V3, TmdbKeyRules.validateFormat("  $v3\n"))
        assertEquals(KeyFormat.V4, TmdbKeyRules.validateFormat("\t$v4 "))
    }

    @Test
    fun nonAsciiRejected() {
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat("0123456789abcdef0123456789abcdé"))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat(v4.replace("bbbb", "bbè")))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat(v4.replace("bbbb", "b b")))
    }

    @Test
    fun wrongLengthRejected() {
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat(""))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat("abc"))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat(v3.dropLast(1)))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat(v3 + "0"))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat("g".repeat(32)))
        // JWT-like but too short, or with the wrong number of dots.
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat("eyJabc.def.ghi"))
        assertEquals(KeyFormat.INVALID, TmdbKeyRules.validateFormat("eyJ" + "a".repeat(120) + ".b"))
    }

    // ---- outcome mapping ----

    @Test
    fun successMapsToValid() {
        assertEquals(KeyCheck.VALID, TmdbKeyRules.checkOf(null))
    }

    @Test
    fun unauthorizedMapsToInvalid() {
        assertEquals(KeyCheck.INVALID, TmdbKeyRules.checkOf(TmdbException.Unauthorized()))
    }

    @Test
    fun networkServerRateLimitedMapToUnreachable() {
        assertEquals(KeyCheck.UNREACHABLE, TmdbKeyRules.checkOf(TmdbException.Network("UnknownHostException")))
        assertEquals(KeyCheck.UNREACHABLE, TmdbKeyRules.checkOf(TmdbException.Server(503)))
        assertEquals(KeyCheck.UNREACHABLE, TmdbKeyRules.checkOf(TmdbException.RateLimited(2)))
    }

    @Test
    fun plainCancellationIsRethrown() {
        try {
            TmdbKeyRules.checkOf(CancellationException("caller cancelled"))
            fail("expected CancellationException")
        } catch (_: CancellationException) {
        }
    }

    @Test
    fun checkMapsOutcomesAndTimeout() = runTest {
        assertEquals(KeyCheck.VALID, TmdbKeyRules.check(1_000) { })
        assertEquals(KeyCheck.INVALID, TmdbKeyRules.check(1_000) { throw TmdbException.Unauthorized() })
        assertEquals(KeyCheck.UNREACHABLE, TmdbKeyRules.check(1_000) { throw TmdbException.Network("X") })
        assertEquals(KeyCheck.UNREACHABLE, TmdbKeyRules.check(1_000) { delay(5_000) })
    }

    @Test
    fun timeoutIsATimeoutCancellation() {
        // Guards the ordering in checkOf: the timeout subtype must be tested before plain cancellation.
        val timeout = runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(1) { delay(1_000) } } }
            .exceptionOrNull()
        assertTrue(timeout is TimeoutCancellationException)
        assertEquals(KeyCheck.UNREACHABLE, TmdbKeyRules.checkOf(timeout))
    }
}
