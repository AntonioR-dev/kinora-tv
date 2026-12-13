package it.homecinema.tv.ui.player

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Subtitle delay adjustment rules (pure). Positive = subtitles appear later. */
object SubtitleDelayRules {
    const val MIN_MS = -10_000
    const val MAX_MS = 10_000
    const val STEP_MS = 100
    const val FAST_STEP_MS = 500

    /** Key repeats after which a held key moves in [FAST_STEP_MS] steps. */
    const val FAST_AFTER = 10

    /**
     * New delay after a key press in direction [dir] (-1/+1); [repeat] is the key repeat count (0 = fresh press).
     * The result is snapped to the step grid and clamped. A held key stops at 0 once when the value would cross it.
     */
    fun step(currentMs: Int, dir: Int, repeat: Int): Int {
        val size = if (repeat >= FAST_AFTER) FAST_STEP_MS else STEP_MS
        val d = if (dir < 0) -1 else 1
        val snapped = Math.floorDiv(currentMs + STEP_MS / 2, STEP_MS) * STEP_MS
        // Snap first, then move; 250 -> 300 then +/-step.
        // A held key stops at 0 once (repeat resets on a new press).
        if (snapped == 0 && repeat > 0) return 0
        val target = (snapped + d * size).coerceIn(MIN_MS, MAX_MS)
        val crosses = (snapped > 0 && target < 0) || (snapped < 0 && target > 0)
        return if (crosses && repeat > 0) 0 else target
    }

    /** "+0.3", "−1.5" (U+2212), "0.0", with the locale's decimal separator. */
    fun label(ms: Int, locale: Locale): String {
        val format = DecimalFormat("0.0", DecimalFormatSymbols(locale))
        val text = format.format(Math.abs(ms) / 1000.0)
        return when {
            ms > 0 -> "+$text"
            ms < 0 -> "−$text"
            else -> text
        }
    }

    /** Position the text renderer sees: subtitles with a positive delay appear later. */
    fun shiftUs(positionUs: Long, delayMs: Int): Long = positionUs - delayMs * 1000L
}
