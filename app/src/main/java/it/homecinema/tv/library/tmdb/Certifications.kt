package it.homecinema.tv.library.tmdb

/**
 * Age rating (pure function), shown as it is: the country of the metadata language first (Italy for
 * it-IT), then the United States, otherwise null. Empty strings do not count.
 */
object Certifications {
    private const val THEATRICAL = 3

    private fun countries(language: String): List<String> = listOf(MetadataLanguage.region(language), "US").distinct()

    /** Movies, from `release_dates`: country -> (certification, release type). Within a country type 3 (theatrical) wins. */
    fun movie(byCountry: Map<String, List<Pair<String, Int>>>, language: String = MetadataLanguage.LEGACY): String? {
        for (country in countries(language)) {
            val valid = byCountry[country].orEmpty()
                .mapNotNull { (cert, type) -> cert.trim().takeIf { it.isNotEmpty() }?.let { it to type } }
            val pick = valid.firstOrNull { it.second == THEATRICAL } ?: valid.firstOrNull()
            if (pick != null) return pick.first
        }
        return null
    }

    /** TV shows, from `content_ratings`: country -> rating. */
    fun show(byCountry: Map<String, String>, language: String = MetadataLanguage.LEGACY): String? =
        countries(language).firstNotNullOfOrNull { byCountry[it]?.trim()?.takeIf { r -> r.isNotEmpty() } }
}
