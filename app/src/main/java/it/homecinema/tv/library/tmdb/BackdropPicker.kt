package it.homecinema.tv.library.tmdb

/** A title backdrop as it comes from TMDb (`images.backdrops`). An empty [language] means no language. */
data class BackdropCandidate(
    val path: String,
    val language: String?,
    val voteAverage: Double,
    val voteCount: Int,
    val width: Int,
    val aspectRatio: Double,
)

/**
 * Picks a backdrop without any text on it (pure function): needed where the logo is drawn on top,
 * otherwise the title would appear twice. Returns the TMDb path, or null.
 *
 * Rules: language missing, empty or "xx" (other languages usually have the title printed on them);
 * aspect ratio between 1.6 and 1.9; width at least 1280. If the main backdrop ([primary]) is among
 * the eligible ones it wins; otherwise the highest vote average, then the vote count, then the width.
 */
object BackdropPicker {
    private val order = compareByDescending<BackdropCandidate> { it.voteAverage }
        .thenByDescending { it.voteCount }
        .thenByDescending { it.width }

    fun pick(primary: String?, backdrops: List<BackdropCandidate>): String? {
        val eligible = backdrops.filter(::isEligible)
        if (eligible.isEmpty()) return null
        val main = primary?.trim()?.takeIf { it.isNotEmpty() }
        if (main != null && eligible.any { it.path.trim() == main }) return main
        return eligible.sortedWith(order).first().path.trim()
    }

    private fun isEligible(c: BackdropCandidate): Boolean =
        c.path.isNotBlank() &&
            isTextless(c.language) &&
            c.aspectRatio in MIN_ASPECT_RATIO..MAX_ASPECT_RATIO &&
            c.width >= MIN_WIDTH

    private fun isTextless(language: String?): Boolean =
        when (language?.trim()?.lowercase()) {
            null, "", "xx" -> true
            else -> false
        }

    private const val MIN_ASPECT_RATIO = 1.6
    private const val MAX_ASPECT_RATIO = 1.9
    private const val MIN_WIDTH = 1280
}
