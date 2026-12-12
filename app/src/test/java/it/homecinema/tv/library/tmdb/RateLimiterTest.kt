package it.homecinema.tv.library.tmdb

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RateLimiterTest {
    private class Fake {
        var nowMs = 0L
        val sleeps = mutableListOf<Long>()
        val limiter = RateLimiter(20, nanoClock = { nowMs * 1_000_000 }, sleeper = { ms -> sleeps += ms; nowMs += ms })
    }

    @Test
    fun twentyPermitsImmediatelyThenWait() = runTest {
        val f = Fake()
        repeat(20) { f.limiter.acquire() }
        assertTrue("no wait for the first 20", f.sleeps.isEmpty())
        f.limiter.acquire()
        assertEquals(listOf(1000L), f.sleeps)
        assertEquals(1000L, f.nowMs)
    }

    @Test
    fun slidingWindow() = runTest {
        val f = Fake()
        repeat(10) { f.limiter.acquire() } // t=0
        f.nowMs = 500
        repeat(10) { f.limiter.acquire() } // t=500, window full
        f.limiter.acquire() // needs the release of the 10 permits from t=0: wait of 500 ms
        assertEquals(listOf(500L), f.sleeps)
        assertEquals(1000L, f.nowMs)
    }

    @Test
    fun afterOneSecondPauseItIsFreeAgain() = runTest {
        val f = Fake()
        repeat(20) { f.limiter.acquire() }
        f.nowMs += 1000
        repeat(20) { f.limiter.acquire() }
        assertTrue(f.sleeps.isEmpty())
    }

    @Test
    fun withCoroutineDelayNoPreciseWaitsNeeded() = runTest {
        val limiter = RateLimiter(20, nanoClock = { currentTime * 1_000_000 })
        List(60) { async { limiter.acquire() } }.awaitAll()
        // 60 permits at 20/s: the last ones start after at least 2 seconds (virtual time).
        assertTrue("virtual time ${currentTime}", currentTime >= 2000)
        assertTrue(currentTime < 3000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositivePermitsAreInvalid() {
        RateLimiter(0)
    }
}
