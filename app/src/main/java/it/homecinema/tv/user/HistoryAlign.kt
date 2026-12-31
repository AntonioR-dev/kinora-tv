package it.homecinema.tv.user

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.user.model.Hidden
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState

/** What [library] says about each item key, for movies or for shows. */
private class Titles(items: List<Triple<String, Int?, List<AbsorbedTitle>>>) {
    /** TMDb id of each key, also of those merged into another title; no entry unless it is matched. */
    val ids = HashMap<String, Int>()

    /** A merged key, with the key of the title that now holds it. */
    val survivors = LinkedHashMap<String, String>()

    init {
        val own = items.mapTo(HashSet()) { it.first }
        for ((key, id, absorbed) in items) {
            if (id != null) ids[key] = id
            for (old in absorbed) {
                // A key that is a title again speaks for itself.
                if (old.key in own) continue
                survivors[old.key] = key
                if (id != null) ids[old.key] = id
            }
        }
    }
}

/**
 * The state with the TMDb ids that [library] has now, so that history follows a title whose match was corrected
 * or that was merged under another key; track choices of a merged key are copied to the one that holds it.
 * Only the ids of MATCHED titles are written: a doubtful match says nothing. An id removed by a reset
 * ([Library.droppedIds]) is cleared from the entries of its keys. No entry is ever removed. Returns this when
 * there is nothing to change.
 */
fun UserState.alignedWith(library: Library): UserState {
    val ids = LibraryIds(library)
    val movies = ids.movies
    val shows = ids.shows
    fun idFor(type: UserMediaType, key: String, id: Int?): Int? = ids.idFor(type, key, id)

    val newTracks = LinkedHashMap(tracks)
    for ((old, survivor) in movies.survivors + shows.survivors) {
        val choice = tracks[old] ?: continue
        if (survivor !in newTracks) newTracks[survivor] = choice
    }
    val next = copy(
        favorites = favorites.mapValues { (key, fav) ->
            val id = idFor(fav.type, key, fav.tmdbId)
            if (id == fav.tmdbId) fav else fav.copy(tmdbId = id)
        },
        watched = watched.mapValues { (mediaKey, w) ->
            val key = if (w.type == UserMediaType.EPISODE) MediaKeys.showKeyOf(mediaKey) else mediaKey
            val id = if (key == null) w.tmdbId else idFor(w.type, key, w.tmdbId)
            if (id == w.tmdbId) w else w.copy(tmdbId = id)
        },
        progress = progress.mapValues { (_, p) ->
            val id = idFor(p.type, p.itemKey, p.tmdbId)
            if (id == p.tmdbId) p else p.copy(tmdbId = id)
        },
        tracks = newTracks,
        hidden = hidden.alignedWith(ids),
    )
    return if (next == this) this else next
}

/** The hidden titles with the ids [library] has now, as in [UserState.alignedWith]; this map when none changes. */
fun Map<String, Hidden>.alignedWith(library: Library): Map<String, Hidden> =
    if (isEmpty()) this else alignedWith(LibraryIds(library))

private fun Map<String, Hidden>.alignedWith(ids: LibraryIds): Map<String, Hidden> {
    val next = mapValues { (key, h) ->
        val id = ids.idFor(h.type, key, h.tmdbId)
        if (id == h.tmdbId) h else h.copy(tmdbId = id)
    }
    return if (next == this) this else next
}

private class LibraryIds(private val library: Library) {
    val movies = Titles(library.movies.map { Triple(it.key, matchedId(it.match, it.meta?.tmdbId), it.absorbed) })
    val shows = Titles(library.shows.map { Triple(it.key, matchedId(it.match, it.meta?.tmdbId), it.absorbed) })

    /** The id an entry of [key] holding [id] should have. */
    fun idFor(type: UserMediaType, key: String, id: Int?): Int? =
        (if (type == UserMediaType.MOVIE) movies else shows).ids[key]
            ?: id?.takeUnless { it in library.droppedIds[key].orEmpty() }
}

/** The id of a title that is surely that one: a doubtful match says nothing. */
internal fun matchedId(match: MatchState, id: Int?): Int? = id.takeIf { match.status == MatchStatus.MATCHED }
