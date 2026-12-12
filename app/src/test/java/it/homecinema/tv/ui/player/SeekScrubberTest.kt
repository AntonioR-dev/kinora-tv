package it.homecinema.tv.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeekScrubberTest {
    private val pos = 100_000L
    private val duration = 7_200_000L

    private fun TestScope.scrubber(commits: MutableList<Long?>) = SeekScrubber(this, { commits += it })

    /** Holds forward down: KeyDown with repeat 0, then one repeat every [everyMs] after [firstMs]. */
    private fun TestScope.hold(s: SeekScrubber, repeats: Int, firstMs: Long, everyMs: Long) {
        s.step(1, 0, pos, duration)
        for (r in 1..repeats) {
            advanceTimeBy(if (r == 1) firstMs else everyMs)
            s.step(1, r, pos, duration)
        }
    }

    /** After the last KeyDown: nothing at 699 ms, the commit at 700. */
    private fun TestScope.assertCommitsAfter700(commits: List<Long?>, expected: Long) {
        advanceTimeBy(SEEK_COMMIT_MS - 1)
        runCurrent()
        assertTrue("committed while the key is still held down: $commits", commits.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf<Long?>(expected), commits)
    }

    @Test fun sparseRepeatsWithoutStepDoNotCommitMidway() = runTest {
        // One repeat every 300 ms: the steps (0, 3, 6, 9) are 900 ms apart, more than the 700 ms commit delay.
        val commits = mutableListOf<Long?>()
        val s = scrubber(commits)
        hold(s, repeats = 9, firstMs = 300, everyMs = 300)
        assertTrue(commits.isEmpty())
        assertEquals(pos + 4 * 30_000, s.targetMs)
        assertCommitsAfter700(commits, pos + 4 * 30_000)
        assertNull(s.targetMs)
    }

    @Test fun android9RepeatsCommitOnlyAfterRelease() = runTest {
        // 500 ms, then every 50 ms: 40 repeats = 14 steps (4 of 30 s, 8 of 90 s, 2 of 180 s).
        val commits = mutableListOf<Long?>()
        val s = scrubber(commits)
        hold(s, repeats = 40, firstMs = 500, everyMs = 50)
        assertCommitsAfter700(commits, pos + 4 * 30_000 + 8 * 90_000 + 2 * 180_000)
    }

    @Test fun immediateCommitHasNoSecondTimedCommit() = runTest {
        val commits = mutableListOf<Long?>()
        val s = scrubber(commits)
        s.step(-1, 0, pos, duration)
        advanceTimeBy(200)
        s.commit()
        assertEquals(listOf<Long?>(pos - 10_000), commits)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, commits.size)
    }

    @Test fun cancelledDoesNotCommit() = runTest {
        val commits = mutableListOf<Long?>()
        val s = scrubber(commits)
        s.step(1, 0, pos, duration)
        s.cancel()
        assertNull(s.targetMs)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(commits.isEmpty())
    }

    @Test fun skippedRepeatWithoutPendingSeekDoesNotStartTimer() = runTest {
        // Back cancels while the key is still down: repeats without a step confirm nothing.
        val commits = mutableListOf<Long?>()
        val s = scrubber(commits)
        s.step(1, 0, pos, duration)
        s.cancel()
        s.step(1, 1, pos, duration)
        s.step(1, 2, pos, duration)
        assertNull(s.targetMs)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(commits.isEmpty())
    }

    @Test fun separatePressesBeyondTimerCommitOnceEach() = runTest {
        val commits = mutableListOf<Long?>()
        val s = scrubber(commits)
        s.step(1, 0, pos, duration)
        advanceTimeBy(SEEK_COMMIT_MS + 1)
        s.step(1, 0, pos + 30_000, duration)
        advanceTimeBy(SEEK_COMMIT_MS + 1)
        assertEquals(listOf<Long?>(pos + 30_000, pos + 60_000), commits)
    }
}
