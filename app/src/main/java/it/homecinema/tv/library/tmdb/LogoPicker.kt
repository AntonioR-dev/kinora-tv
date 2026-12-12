package it.homecinema.tv.library.tmdb

/** A title logo as it comes from TMDb (`images.logos`). An empty [language] means no language. */
data class LogoCandidate(
    val path: String,
    val language: String?,
    val voteAverage: Double,
    val voteCount: Int,
    val width: Int,
    val aspectRatio: Double,
)

/**
 * Picks the title logo (pure function). Returns the TMDb path (the URL is built with
 * [TmdbImages.logo]) or null: in that case the UI falls back to the title as text.
 *
 * Rules: `.png` only (`.svg` cannot be decoded); chosen language first (Italian by default), then English, then no
 * language, all others excluded; logos that are too tall are discarded (aspect ratio < 0.90: the
 * nearly square ones, such as 0.988, are kept). Order: wide logos first (aspect ratio >= 1.0) and
 * only then the nearly square ones, so a wide English logo beats a square Italian one; within each
 * group the language, then the vote average, the vote count and the width.
 */
object LogoPicker {
    private val order = compareBy<Pair<Int, LogoCandidate>> { if (it.second.aspectRatio >= MIN_ASPECT_RATIO) 0 else 1 }
        .thenBy { it.first }
        .thenByDescending { it.second.voteAverage }
        .thenByDescending { it.second.voteCount }
        .thenByDescending { it.second.width }

    fun pick(logos: List<LogoCandidate>, language: String = MetadataLanguage.LEGACY): String? {
        val chosen = MetadataLanguage.iso639(language)
        return pickRanked(logos) { languageRank(it, chosen) }
    }

    private fun pickRanked(logos: List<LogoCandidate>, rank: (String?) -> Int?): String? =
        logos.asSequence()
            .filter { it.path.isNotBlank() && it.path.trim().endsWith(".png", ignoreCase = true) }
            .filter { it.aspectRatio >= MIN_SQUARE_ASPECT_RATIO }
            .mapNotNull { c -> rank(c.language)?.let { it to c } }
            .sortedWith(order)
            .firstOrNull()
            ?.second?.path?.trim()

    /**
     * Chosen language = 0, en = 1, no language = 2, others = null (excluded, including "xx", which TMDb now
     * returns). When the chosen language is English it is rank 0 and the separate English rank never applies.
     */
    private fun languageRank(language: String?, chosen: String): Int? {
        val l = language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return when (l) {
            chosen -> 0
            "en" -> 1
            null -> 2
            else -> null
        }
    }

    /** Wide logo: comes before the nearly square ones. */
    private const val MIN_ASPECT_RATIO = 1.0
    /** Minimum threshold: below it, the logo in the 16:9 tile would be too narrow to read. */
    private const val MIN_SQUARE_ASPECT_RATIO = 0.9
}
