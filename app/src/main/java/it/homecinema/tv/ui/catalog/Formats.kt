package it.homecinema.tv.ui.catalog

import java.util.Locale

/** Formats for the data shown on detail screens and in list rows. */
object Formats {
    /** "1 h 34 min", "2 h", "48 min". */
    fun runtime(min: Int): String {
        val m = min.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> "$r min"
            r == 0 -> "$h h"
            else -> "$h h $r min"
        }
    }

    /** Rating with one decimal digit, using the default locale's separator: "6.4" (or "6,4"). */
    fun rating(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

    /** "S01 E05"; episode without a number: "S01". */
    fun code(s: Int, e: Int?): String = "S${pad(s)}" + if (e != null) " E${pad(e)}" else ""

    /** Short form for Continue watching and for the episode overview: "S1 E3"; without a number "S1". */
    fun shortCode(s: Int, e: Int?): String = "S$s" + if (e != null) " E$e" else ""

    private fun pad(n: Int): String = n.toString().padStart(2, '0')
}
