package it.homecinema.tv.ui.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Confirmation of the accumulated seek after the last direction key. */
internal const val SEEK_COMMIT_MS = 700L

/**
 * Pending seek with a timed confirmation: [SeekAccumulator] moves the target point and, [commitMs]
 * after the last direction KeyDown, the seek is confirmed with [onCommit] (target point, null if
 * there was nothing to confirm).
 *
 * The timer restarts on every KeyDown, even on the repeats the accumulator skips (one step every 3):
 * on Android 9 repeats arrive after 500 ms and then every 50 ms, and if the timer restarted only on steps
 * the confirmation could fire while the key is still held down. KeyUp is not used: the one for fast
 * forward/rewind never reaches the controls (PlayerKeyRouter consumes it).
 */
internal class SeekScrubber(
    private val scope: CoroutineScope,
    private val onCommit: (Long?) -> Unit,
    private val commitMs: Long = SEEK_COMMIT_MS,
    private val seek: SeekAccumulator = SeekAccumulator(),
) {
    private var commitJob: Job? = null

    /** Pending target point; null if there is none. */
    val targetMs: Long? get() = seek.targetMs

    /** A direction KeyDown ([dir] -1/+1, key's [repeatCount]): a step if it is due, then the timer restarts. */
    fun step(dir: Int, repeatCount: Int, positionMs: Long, durationMs: Long) {
        seek.step(dir, repeatCount, positionMs, durationMs)
        // With no pending seek (e.g. a repeat skipped after a cancellation) there is nothing to confirm.
        if (seek.targetMs == null) return
        commitJob?.cancel()
        commitJob = scope.launch {
            delay(commitMs)
            commitJob = null
            commit()
        }
    }

    /** Confirms immediately (center key or timer expired). */
    fun commit() {
        commitJob?.cancel()
        commitJob = null
        onCommit(seek.commit())
    }

    /** Cancels the pending seek, without confirming. */
    fun cancel() {
        commitJob?.cancel()
        commitJob = null
        seek.cancel()
    }
}
