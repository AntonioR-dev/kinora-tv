package it.homecinema.tv.ui.player

/**
 * Accumulated seeks: forward/back only move a target point; the player seeks just once,
 * on confirmation (each seek reopens the SMB file and closing it can take 0.7 s).
 *
 * One step on the first press, then one every 3 repeats of the held key. Within the
 * same press the steps grow: 1-4 are [backMs]/[fwdMs], 5-12 are triple, from the 13th on sextuple.
 * A new press (repeat 0) or a change of direction restarts from step 1: single taps
 * stay predictable ([backMs] / [fwdMs] each). The target stays within [0, duration − 1 s].
 * Pure class: the 700 ms confirmation timing is handled by whoever uses it.
 */
class SeekAccumulator(private val backMs: Long = 10_000, private val fwdMs: Long = 30_000) {
    /** Pending target point; null if there is no seek to confirm. */
    var targetMs: Long? = null
        private set

    private var stepInBurst = 0
    private var burstDir = 0

    /**
     * One step in direction [dir] (-1 back, +1 forward). [repeatCount] is the key's (0 = press).
     * An unknown [durationMs] (≤ 0) only limits at 0. Returns false if the repeat was skipped.
     */
    fun step(dir: Int, repeatCount: Int, positionMs: Long, durationMs: Long): Boolean {
        if (dir == 0) return false
        if (repeatCount > 0 && repeatCount % REPEAT_EVERY != 0) return false
        val sign = if (dir < 0) -1 else 1
        if (repeatCount == 0 || sign != burstDir) stepInBurst = 0
        burstDir = sign
        stepInBurst++
        val from = targetMs ?: positionMs.coerceAtLeast(0L)
        val max = if (durationMs > 0) (durationMs - END_MARGIN_MS).coerceAtLeast(0L) else Long.MAX_VALUE
        targetMs = (from + stepMs(sign, stepInBurst, backMs, fwdMs)).coerceIn(0L, max)
        return true
    }

    /** Target point to pass to seekTo (null if nothing is pending); then the accumulator is cleared. */
    fun commit(): Long? {
        val target = targetMs
        cancel()
        return target
    }

    /** Cancels the pending seek. */
    fun cancel() {
        targetMs = null
        stepInBurst = 0
        burstDir = 0
    }

    companion object {
        /** How many repeats of the held key it takes to make one step. */
        const val REPEAT_EVERY = 3

        /** The seek never reaches the last second: the file would end right away. */
        const val END_MARGIN_MS = 1_000L

        /** Size (signed) of step [stepInBurst] (from 1) in direction [dir]. */
        fun stepMs(dir: Int, stepInBurst: Int, backMs: Long, fwdMs: Long): Long {
            val base = if (dir < 0) -backMs else fwdMs
            val factor = when {
                stepInBurst <= 4 -> 1
                stepInBurst <= 12 -> 3
                else -> 6
            }
            return base * factor
        }
    }
}
