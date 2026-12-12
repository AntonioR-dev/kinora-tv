package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.tmdb.TmdbImages

/** TMDb image URLs used by the catalog: every size comes from [TmdbImages]. */
internal object CatalogImages {
    fun poster(path: String?): String? = TmdbImages.poster(path)
    fun backdrop(path: String?): String? = TmdbImages.backdrop(path)
    fun still(path: String?): String? = TmdbImages.still(path)
    fun profile(path: String?): String? = TmdbImages.profile(path)
    fun logo(path: String?): String? = TmdbImages.logo(path)
    fun posterLarge(path: String?): String? = TmdbImages.posterLarge(path)
    fun backdropMedium(path: String?): String? = TmdbImages.backdropMedium(path)
    fun backdropSmall(path: String?): String? = TmdbImages.backdropSmall(path)
    fun logoSmall(path: String?): String? = TmdbImages.logoSmall(path)
    fun stillLarge(path: String?): String? = TmdbImages.stillLarge(path)
    fun posterCrop(path: String?): String? = TmdbImages.posterCrop(path)
}
