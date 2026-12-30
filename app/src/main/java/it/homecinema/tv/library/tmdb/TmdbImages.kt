package it.homecinema.tv.library.tmdb

/**
 * TMDb image URLs (public, no key needed). A null or empty path -> null.
 *
 * Every size is a named constant: to roll back (memory, drawing time) it is enough to change one
 * line. Rule: the image is requested at the tile size × 2 px, never more
 * (see docs/UI_DESIGN.md §A1).
 */
object TmdbImages {
    private const val BASE = "https://image.tmdb.org/t/p/"

    /** Poster of a search result (80×120 px). */
    const val SIZE_POSTER_TINY = "w92"
    /** Poster for grid and rows (212×318 px). */
    const val SIZE_POSTER = "w342"
    /** Large poster of the list (560×840 px); w500 used to be upscaled 1.12×. */
    const val SIZE_POSTER_LARGE = "w780"
    /** Full-screen backdrop (1280×720 px, see §B3). */
    const val SIZE_BACKDROP = "w1280"
    /** Medium backdrop: Continue watching and 16:9 tiles. */
    const val SIZE_BACKDROP_MEDIUM = "w780"
    /** Small blurred backdrop (160×90 px). */
    const val SIZE_BACKDROP_SMALL = "w300"
    /** Small still of the episode. */
    const val SIZE_STILL = "w300"
    /** Still for episodes and Continue watching (416×234 px); w300 used to be upscaled 1.4×. */
    const val SIZE_STILL_LARGE = "original"
    /** Cast photo (192 px). */
    const val SIZE_PROFILE = "w185"
    /** Logo for hero, detail and player (limit 840×280 px); w500 used to be upscaled up to 1.7×. */
    const val SIZE_LOGO = "original"
    /** Logo inside 16:9 tiles (limit 240×84 px). */
    const val SIZE_LOGO_SMALL = "w300"
    /** Poster cropped into a 16:9 tile (396 px wide; w342 would be upscaled 1.16×). */
    const val SIZE_POSTER_CROP = "w500"

    fun poster(path: String?): String? = build(SIZE_POSTER, path)
    fun posterTiny(path: String?): String? = build(SIZE_POSTER_TINY, path)
    fun backdrop(path: String?): String? = build(SIZE_BACKDROP, path)
    fun still(path: String?): String? = build(SIZE_STILL, path)
    fun profile(path: String?): String? = build(SIZE_PROFILE, path)

    // F4/F5
    fun logo(path: String?): String? = build(SIZE_LOGO, path)
    fun posterLarge(path: String?): String? = build(SIZE_POSTER_LARGE, path)
    fun backdropMedium(path: String?): String? = build(SIZE_BACKDROP_MEDIUM, path)
    fun backdropSmall(path: String?): String? = build(SIZE_BACKDROP_SMALL, path)

    // 4K graphics
    fun logoSmall(path: String?): String? = build(SIZE_LOGO_SMALL, path)
    fun stillLarge(path: String?): String? = build(SIZE_STILL_LARGE, path)
    fun posterCrop(path: String?): String? = build(SIZE_POSTER_CROP, path)

    private fun build(size: String, path: String?): String? {
        val p = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return BASE + size + if (p.startsWith("/")) p else "/$p"
    }
}
