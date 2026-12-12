package it.homecinema.tv.ui.player

import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.Formats
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.user.model.MediaRef

/** Tabs of the player panel (below the bar). */
enum class PlayerTab { INFO, EPISODES }

/**
 * Episodes of the series being played, for the "Episodes" tab and for "Next episode". The indices
 * are positions in the [seasons] list (already sorted: seasons ascending, "Specials" last, episodes by
 * number), not season or episode numbers. [seasonIndex]/[episodeIndex]: the episode being played
 * ([episodeIndex] is -1 if it cannot be found); [next]: the episode to offer next, null if there is none.
 * [fallbackImageUrl]: the series backdrop for episodes without a still. Pure class, no Android resources.
 */
data class PlayerEpisodes(
    val seasons: List<SeasonUi>,
    val seasonIndex: Int,
    val episodeIndex: Int,
    val next: EpisodeUi?,
    val fallbackImageUrl: String?,
) {
    /** Number of episodes in each season, used to move focus. */
    val seasonSizes: List<Int> get() = seasons.map { it.episodes.size }

    /** The episode being played; null if it cannot be found. */
    val current: EpisodeUi? get() = episodeAt(seasonIndex, episodeIndex)

    fun episodeAt(season: Int, episode: Int): EpisodeUi? = seasons.getOrNull(season)?.episodes?.getOrNull(episode)

    companion object {
        /**
         * null if [seasons] is empty. The [current] episode is looked up by key, then (if numbered) by season
         * and episode: a new scan may have changed its key.
         */
        fun of(seasons: List<SeasonUi>, current: MediaRef, fallbackImageUrl: String?): PlayerEpisodes? {
            if (seasons.isEmpty()) return null
            val byKey = locate(seasons) { it.ref.mediaKey == current.mediaKey }
            val at = byKey
                ?: current.episode?.let { number ->
                    locate(seasons) { it.season == current.season && it.episode == number }
                }
            val seasonIndex = at?.first ?: 0
            val episodeIndex = at?.second ?: -1
            return PlayerEpisodes(
                seasons = seasons,
                seasonIndex = seasonIndex,
                episodeIndex = episodeIndex,
                next = NextEpisode.after(seasons, seasonIndex, episodeIndex),
                fallbackImageUrl = fallbackImageUrl,
            )
        }

        /** "S1E3": code without spaces, for logs. */
        fun logCode(ep: EpisodeUi): String = Formats.shortCode(ep.season, ep.episode).replace(" ", "")

        private fun locate(seasons: List<SeasonUi>, match: (EpisodeUi) -> Boolean): Pair<Int, Int>? {
            seasons.forEachIndexed { s, season ->
                val e = season.episodes.indexOfFirst(match)
                if (e >= 0) return s to e
            }
            return null
        }
    }
}

/** Which episode to offer after the one being played. */
object NextEpisode {
    /**
     * The episode after ([seasonIndex], [episodeIndex]): the next one in the same season, otherwise the
     * first one of the next season that has episodes. Missing episodes are skipped (E4 is followed by E6 if
     * E5 does not exist, S1 by S3 if S2 does not exist). From "Specials" there is no move on to the seasons,
     * and from the seasons there is no move on to "Specials". Episode not found ([episodeIndex] < 0): null.
     */
    fun after(seasons: List<SeasonUi>, seasonIndex: Int, episodeIndex: Int): EpisodeUi? {
        val season = seasons.getOrNull(seasonIndex) ?: return null
        if (episodeIndex < 0) return null
        season.episodes.getOrNull(episodeIndex + 1)?.let { return it }
        if (season.number == 0) return null
        return seasons.drop(seasonIndex + 1)
            .firstOrNull { it.number >= 1 && it.episodes.isNotEmpty() }
            ?.episodes?.first()
    }
}
