package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.library.model.Library
import it.homecinema.tv.ui.catalog.MovieDetailModel
import it.homecinema.tv.ui.catalog.ShowDetailModel
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress

/*
 * The server's positions on the detail pages. They are held in memory while a page is open and laid over what
 * Kinora's history gives: nothing of them is saved.
 */

/** What the server said of a title, and the duration of the version that would be played. */
class SeenPosition(val position: ServerPosition, val durationMs: Long) {
    override fun toString() = "SeenPosition"
}

/** A title whose position is asked with others: [key] is its mediaKey, [ids] every id it may be saved under. */
class PositionTitle(val key: String, val itemId: String, val versionId: String, val ids: List<String>) {
    override fun toString() = "PositionTitle"
}

/**
 * Of what was read, the titles not changed by hand meanwhile: [before] and [now] count the changes of each, by
 * mediaKey. A server whose clock is ahead would otherwise bring back what was just removed.
 */
fun <T> unchangedSince(read: Map<String, T>, before: Map<String, Int>, now: Map<String, Int>): Map<String, T> =
    read.filterKeys { before[it] == now[it] }

/** The episodes of one season of a show. The file played is the largest of an episode, as on the page. */
fun jellyfinSeasonTitles(library: Library, showKey: String, season: Int): List<PositionTitle> {
    val show = library.shows.firstOrNull { it.key == showKey } ?: return emptyList()
    return show.episodes.filter { it.season == season }
        .groupBy { MediaKeys.episode(show.key, it.season, it.episode, it.file.path) }
        .mapNotNull { (key, versions) ->
            val path = versions.maxBy { it.file.size }.file.path
            val itemId = jellyfinItemId(path) ?: return@mapNotNull null
            val ids = versions.flatMap { positionIdsOf(it.file.path) }.distinct()
            PositionTitle(key, itemId, path.split('/')[2], ids)
        }
}

/** The page of a movie with the server's position, if it is the one Play would resume from. */
fun MovieDetailModel.withServer(seen: SeenPosition, kinoraAtMs: Long?): MovieDetailModel {
    if (!serverWins(kinoraAtMs, seen.position, seen.durationMs)) return this
    val base = progress ?: Progress(ref.type, ref.itemKey, ref.tmdbId, ref.season, ref.episode, 0L, 0L, 0L)
    return copy(
        progress = base.copy(
            positionMs = seen.position.positionMs,
            durationMs = seen.durationMs,
            updatedMs = seen.position.playedAtMs ?: 0L,
        ),
    )
}

/**
 * The page of a show with the server's positions on its episodes: their bars and start positions only. The
 * starting episode stays the one of Kinora's history.
 */
fun ShowDetailModel.withServer(seenByKey: Map<String, SeenPosition>, atMsOf: (MediaRef) -> Long?): ShowDetailModel {
    if (seenByKey.isEmpty()) return this
    return copy(
        seasons = seasons.map { season ->
            season.copy(
                episodes = season.episodes.map { episode ->
                    val seen = seenByKey[episode.ref.mediaKey]
                    // Kinora's history is looked up only where the server has something to resume.
                    if (seen == null || seen.position.positionMs <= 0 ||
                        !serverWins(atMsOf(episode.ref), seen.position, seen.durationMs)
                    ) {
                        episode
                    } else {
                        episode.copy(
                            fraction = (seen.position.positionMs.toDouble() / seen.durationMs).toFloat(),
                            resumeMs = seen.position.positionMs,
                        )
                    }
                },
            )
        },
    )
}
