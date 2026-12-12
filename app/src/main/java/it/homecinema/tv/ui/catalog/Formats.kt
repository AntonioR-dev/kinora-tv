package it.homecinema.tv.ui.catalog

import java.util.Locale

/**
 * Translated templates the formats need (from `strings_catalog.xml`), so [Formats] stays pure.
 * Each template takes the numbers as `%1$d`, `%2$d`.
 */
data class FormatStrings(
    /** "%1$d h %2$d min": hours and minutes. */
    val runtimeHm: String,
    /** "%1$d h": whole hours. */
    val runtimeH: String,
    /** "%1$d min": minutes only. */
    val runtimeM: String,
    /** "S%1$02d E%2$02d": season and episode, zero-padded. */
    val episodeCode: String,
    /** "S%1$d E%2$d": short form. */
    val episodeShort: String,
    /** "S%1$02d": season only, zero-padded. */
    val seasonCode: String,
    /** "S%1$d": season only, short form. */
    val seasonShort: String,
    /** "E%1$d": episode number only. */
    val episodeOnly: String,
)

/** Formats for the data shown on detail screens and in list rows. */
object Formats {
    // Digits are always ASCII, whatever the device language.
    private fun fmt(template: String, vararg args: Any): String = String.format(Locale.ROOT, template, *args)

    /** "1 h 34 min", "2 h", "48 min". */
    fun runtime(min: Int, s: FormatStrings): String {
        val m = min.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> fmt(s.runtimeM, r)
            r == 0 -> fmt(s.runtimeH, h)
            else -> fmt(s.runtimeHm, h, r)
        }
    }

    /** Rating with one decimal digit, using the default locale's separator: "6.4" (or "6,4"). */
    fun rating(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

    /** "S01 E05"; episode without a number: "S01". */
    fun code(s: Int, e: Int?, f: FormatStrings): String =
        if (e != null) fmt(f.episodeCode, s, e) else fmt(f.seasonCode, s)

    /** Short form for Continue watching and for the episode overview: "S1 E3"; without a number "S1". */
    fun shortCode(s: Int, e: Int?, f: FormatStrings): String =
        if (e != null) fmt(f.episodeShort, s, e) else fmt(f.seasonShort, s)

    /** "E5". */
    fun episodeOnly(e: Int, f: FormatStrings): String = fmt(f.episodeOnly, e)
}
