package it.homecinema.tv.source

import it.homecinema.tv.data.jellyfin.jellyfinPositionIds
import it.homecinema.tv.data.jellyfin.jellyfinSeasonTitles
import it.homecinema.tv.data.jellyfin.positionIdsOf
import it.homecinema.tv.data.plex.plexRatingKey
import it.homecinema.tv.data.plex.plexRatingKeys
import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.serverSeasonTitles
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.user.model.MediaRef

/**
 * The ids of a server a position of the file at [path] may be saved under, the item's first; none for a path of no
 * server. A Plex path also holds the id of a part, which is not one of them: it could be that of another item.
 */
fun serverIdsOf(path: String): List<String> =
    if (path.startsWith("plex/")) listOfNotNull(plexRatingKey(path)) else positionIdsOf(path)

/** [serverIdsOf] for every version of [refs]. */
fun positionIds(source: ServerSource, library: Library, refs: List<MediaRef>): List<String> = when (source) {
    is PlexSource -> plexRatingKeys(library, refs)
    is JellyfinSource -> jellyfinPositionIds(library, refs)
}

/** The positions of the server of a source, for Home and the detail pages. */
class ServerPositionAccess(private val plex: PlexMediaAccess, private val jellyfin: JellyfinMediaAccess) {
    /** What the server has to resume, by its ids; null if it cannot be told. */
    suspend fun resumePositions(source: ServerSource): Map<String, SeenPosition>? = when (source) {
        is PlexSource -> plex.resumePositions(source)
        is JellyfinSource -> jellyfin.resumePositions(source)
    }

    /**
     * Where the server has the movie whose file Play would open, at [path]; null if it cannot be told. [ids] are
     * those of every version of it.
     */
    suspend fun moviePosition(source: ServerSource, path: String, mediaKey: String, ids: List<String>): SeenPosition? =
        when (source) {
            is PlexSource -> plexRatingKey(path)?.let { itemId ->
                val title = PositionTitle(mediaKey, itemId, itemId, (listOf(itemId) + ids).distinct())
                plex.positions(source, listOf(title))[mediaKey]
            }
            is JellyfinSource -> jellyfin.moviePosition(source, path, ids)
        }

    fun seasonTitles(source: ServerSource, library: Library, showKey: String, season: Int): List<PositionTitle> =
        when (source) {
            // An item of Plex is what is played: it has no id of its own for a version.
            is PlexSource -> serverSeasonTitles(
                library, showKey, season, ::serverIdsOf, versionIdOf = { plexRatingKey(it).orEmpty() },
            )
            is JellyfinSource -> jellyfinSeasonTitles(library, showKey, season)
        }

    suspend fun seasonPositions(source: ServerSource, titles: List<PositionTitle>): Map<String, SeenPosition> =
        when (source) {
            is PlexSource -> plex.positions(source, titles)
            is JellyfinSource -> jellyfin.seasonPositions(source, titles)
        }
}
