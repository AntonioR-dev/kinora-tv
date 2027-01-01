package it.homecinema.tv.data.server

import it.homecinema.tv.library.model.Library
import it.homecinema.tv.ui.catalog.MovieDetailModel
import it.homecinema.tv.ui.catalog.ShowDetailModel
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserState
import kotlinx.coroutines.delay

/*
 * The server's positions on the detail pages and on Home. They are held in memory and laid over what Kinora's history
 * gives: nothing of them is saved.
 */

/** What the server said of a title, and the duration of the version that would be played. */
class SeenPosition(val position: ServerPosition, val durationMs: Long) {
    override fun equals(other: Any?) =
        other is SeenPosition && other.position == position && other.durationMs == durationMs

    override fun hashCode() = 31 * position.hashCode() + durationMs.hashCode()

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

/**
 * What the server has to resume, by its ids. [before] counts the changes made by hand, by mediaKey, when it was asked.
 */
class ServerResume(val byId: Map<String, SeenPosition>, val before: Map<String, Int>) {
    // By content: a reading that says the same as the one held changes nothing on screen.
    override fun equals(other: Any?) = other is ServerResume && other.byId == byId && other.before == before

    override fun hashCode() = 31 * byId.hashCode() + before.hashCode()

    override fun toString() = "ServerResume"

    /** Of [matched], the titles not changed by hand since the server was asked, see [unchangedSince]. */
    fun stillValid(matched: Map<MediaRef, SeenPosition>, now: Map<String, Int>): Map<MediaRef, SeenPosition> =
        matched.filterKeys { before[it.mediaKey] == now[it.mediaKey] }
}

/** How long after a failed reading of what there is to resume it is asked once more. */
internal const val RESUME_RETRY_MS = 10_000L

/** [read], and if it fails (null) once more after [RESUME_RETRY_MS]. */
suspend fun <T : Any> withOneRetry(read: suspend () -> T?): T? = read() ?: run {
    delay(RESUME_RETRY_MS)
    read()
}

/**
 * The titles behind what the server has to resume: [refs] are those of the library by file path, [byId] is by the
 * server's ids, of which unknown ones are dropped. Of several positions of one title the one saved last, as in Play.
 * [idsOf] gives the server's ids behind a path, the item's first; none if the path is not the server's.
 */
fun resumeByTitle(
    refs: Map<String, MediaRef>,
    byId: Map<String, SeenPosition>,
    idsOf: (String) -> List<String>,
): Map<MediaRef, SeenPosition> {
    if (byId.isEmpty()) return emptyMap()
    // The flag: the position is not the item's own, which wins between two of the same date.
    val order = compareBy<Pair<SeenPosition, Boolean>> { it.first.position.playedAtMs ?: Long.MIN_VALUE }
        .thenBy { it.second }
    val found = HashMap<MediaRef, Pair<SeenPosition, Boolean>>()
    for ((path, ref) in refs) {
        val ids = idsOf(path)
        val itemId = ids.firstOrNull() ?: continue
        for (id in ids) {
            val seen = byId[id] ?: continue
            if (seen.position.positionMs <= 0) continue
            val candidate = seen to (id != itemId)
            val old = found[ref]
            if (old == null || order.compare(candidate, old) > 0) found[ref] = candidate
        }
    }
    return found.mapValues { it.value.first }
}

/**
 * The history with the server's positions that Play would resume from ([serverWins]), for Home only: it is not to be
 * saved. This same instance if none is. [atMsOf] is when Kinora last had a say on a title, see [kinoraAtMs].
 */
fun UserState.withServer(seen: Map<MediaRef, SeenPosition>, atMsOf: (MediaRef) -> Long?): UserState {
    val won = seen.filter { (ref, it) -> serverWins(atMsOf(ref), it.position, it.durationMs) }
    if (won.isEmpty()) return this
    return copy(
        progress = progress + won.map { (ref, it) ->
            ref.mediaKey to Progress(
                ref.type, ref.itemKey, ref.tmdbId, ref.season, ref.episode,
                positionMs = it.position.positionMs,
                durationMs = it.durationMs,
                updatedMs = it.position.playedAtMs ?: 0L,
            )
        },
    )
}

/** The episodes of one season of a show. The file played is the largest of an episode, as on the page. */
fun serverSeasonTitles(
    library: Library,
    showKey: String,
    season: Int,
    idsOf: (String) -> List<String>,
    versionIdOf: (String) -> String,
): List<PositionTitle> {
    val show = library.shows.firstOrNull { it.key == showKey } ?: return emptyList()
    return show.episodes.filter { it.season == season }
        .groupBy { MediaKeys.episode(show.key, it.season, it.episode, it.file.path) }
        .mapNotNull { (key, versions) ->
            val path = versions.maxBy { it.file.size }.file.path
            val itemId = idsOf(path).firstOrNull() ?: return@mapNotNull null
            val ids = versions.flatMap { idsOf(it.file.path) }.distinct()
            PositionTitle(key, itemId, versionIdOf(path), ids)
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
