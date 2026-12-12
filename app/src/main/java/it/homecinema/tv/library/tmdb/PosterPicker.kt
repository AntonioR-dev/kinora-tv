package it.homecinema.tv.library.tmdb

/** A title poster as it comes from TMDb (`images.posters`). An empty [language] means no language. */
data class PosterCandidate(
    val path: String,
    val language: String?,
    val voteAverage: Double,
    val voteCount: Int,
    val width: Int,
    val aspectRatio: Double,
)

/**
 * Picks a poster without any text on it (pure function): needed for the tiles cropped from the poster,
 * where the title is drawn on top, otherwise it would appear twice. Returns the TMDb path, or null.
 *
 * Rules: language missing, empty or "xx" (other languages usually have the title printed on them);
 * aspect ratio between 0.6 and 0.75; width at least 500. Among the eligible ones the highest vote
 * average wins, then the vote count, then the width.
 */
object PosterPicker {
    private val order = compareByDescending<PosterCandidate> { it.voteAverage }
        .thenByDescending { it.voteCount }
        .thenByDescending { it.width }

    fun pick(posters: List<PosterCandidate>): String? =
        posters.filter(::isEligible).sortedWith(order).firstOrNull()?.path?.trim()

    private fun isEligible(c: PosterCandidate): Boolean =
        c.path.isNotBlank() &&
            isTextless(c.language) &&
            c.aspectRatio in MIN_ASPECT_RATIO..MAX_ASPECT_RATIO &&
            c.width >= MIN_WIDTH

    private fun isTextless(language: String?): Boolean =
        when (language?.trim()?.lowercase()) {
            null, "", "xx" -> true
            else -> false
        }

    private const val MIN_ASPECT_RATIO = 0.6
    private const val MAX_ASPECT_RATIO = 0.75
    private const val MIN_WIDTH = 500
}
