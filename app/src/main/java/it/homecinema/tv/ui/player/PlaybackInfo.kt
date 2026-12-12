package it.homecinema.tv.ui.player

import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.FormatStrings
import it.homecinema.tv.ui.catalog.Formats
import it.homecinema.tv.ui.catalog.MovieDetailModel
import it.homecinema.tv.ui.detail.DetailLogic

/**
 * What to show in the player controls. [title]: large line at the bottom left; [subtitle]:
 * small line above the title (episodes only, "Show · S1 E3"); [logoUrl]: logo at the top
 * left, null = nothing at the top (never text up there). For the panel's Info tab: [overview] plot;
 * [facts] the movie's data lines (year, runtime, genres, rating). Pure class, no Android resources.
 */
data class PlaybackInfo(
    val title: String,
    val subtitle: String? = null,
    val logoUrl: String? = null,
    val overview: String? = null,
    val facts: List<String> = emptyList(),
) {
    companion object {
        fun movie(item: CatalogItem): PlaybackInfo = PlaybackInfo(title = item.title, logoUrl = item.logoUrl)

        /** Movie with plot and tab data: year, runtime, genres, rating. */
        fun movie(detail: MovieDetailModel, fmt: FormatStrings): PlaybackInfo = movie(detail.item).copy(
            overview = detail.overview,
            facts = DetailLogic.movieMetaParts(detail.item, fmt) + listOfNotNull(detail.certification),
        )

        /** The episode title, or its short code ("S1 E3") if missing; above it, "Show · S1 E3". */
        fun episode(show: CatalogItem, ep: EpisodeUi, fmt: FormatStrings): PlaybackInfo {
            val code = Formats.shortCode(ep.season, ep.episode, fmt)
            return PlaybackInfo(
                title = ep.title?.takeIf { it.isNotBlank() } ?: code,
                subtitle = "${show.title} · $code",
                logoUrl = show.logoUrl,
                overview = ep.overview,
            )
        }

        /**
         * File opened from the Browser: name without folder and without the last extension
         * ("Some.Movie.2019.1080p.mkv" -> "Some.Movie.2019.1080p"). Names starting with a dot are kept whole.
         */
        fun file(name: String): PlaybackInfo {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
            val dot = base.lastIndexOf('.')
            val title = if (dot > 0) base.substring(0, dot) else base
            return PlaybackInfo(title = title.ifBlank { name })
        }
    }
}
