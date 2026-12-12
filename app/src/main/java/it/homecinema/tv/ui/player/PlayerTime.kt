package it.homecinema.tv.ui.player

/** Player times: "32:15", "1:05:49"; the remaining time uses the typographic minus (U+2212). */
object PlayerTime {
    private const val MINUS = '−'

    /** "m:ss" below one hour, "h:mm:ss" from one hour. Truncated to the second; negatives count as 0. */
    fun format(ms: Long): String {
        val totalSeconds = ms.coerceAtLeast(0L) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "$hours:${two(minutes)}:${two(seconds)}"
        } else {
            "$minutes:${two(seconds)}"
        }
    }

    /** Time remaining until the end ("−1:05:49"); null if the duration is unknown (C.TIME_UNSET is negative) or zero. */
    fun remaining(posMs: Long, durMs: Long): String? {
        if (durMs <= 0) return null
        return MINUS + format((durMs - posMs.coerceAtLeast(0L)).coerceAtLeast(0L))
    }

    private fun two(value: Long): String = if (value < 10) "0$value" else value.toString()
}

/** Title lines in the controls (pure class). */
object PlayerTitles {
    /**
     * Small line above the title. An episode without a title uses its code ("S1 E3") as the title and
     * "Show · S1 E3" as the small line: the code would appear twice, so only "Show" is kept.
     */
    fun smallLine(info: PlaybackInfo): String? {
        val subtitle = info.subtitle?.takeIf { it.isNotBlank() } ?: return null
        val suffix = " · ${info.title}"
        return if (subtitle.endsWith(suffix) && subtitle.length > suffix.length) {
            subtitle.removeSuffix(suffix)
        } else {
            subtitle
        }
    }
}
