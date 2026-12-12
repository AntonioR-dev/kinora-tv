package it.homecinema.tv.library.tmdb

/**
 * Age rating (pure function), shown as it is: Italy first, then the United States,
 * otherwise null. Empty strings do not count.
 */
object Certifications {
    private const val THEATRICAL = 3
    private val countries = listOf("IT", "US")

    /** Movies, from `release_dates`: country -> (certification, release type). Within a country type 3 (theatrical) wins. */
    fun movie(byCountry: Map<String, List<Pair<String, Int>>>): String? {
        for (country in countries) {
            val valid = byCountry[country].orEmpty()
                .mapNotNull { (cert, type) -> cert.trim().takeIf { it.isNotEmpty() }?.let { it to type } }
            val pick = valid.firstOrNull { it.second == THEATRICAL } ?: valid.firstOrNull()
            if (pick != null) return pick.first
        }
        return null
    }

    /** TV shows, from `content_ratings`: country -> rating. */
    fun show(byCountry: Map<String, String>): String? =
        countries.firstNotNullOfOrNull { byCountry[it]?.trim()?.takeIf { r -> r.isNotEmpty() } }
}
