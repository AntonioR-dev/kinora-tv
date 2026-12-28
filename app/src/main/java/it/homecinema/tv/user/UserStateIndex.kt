package it.homecinema.tv.user

import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched

/**
 * Lookup in the state: first by key, then falling back to the TMDb identity
 * (type, tmdbId[, season, episode]), which covers merged movies and renamed files.
 */
class UserStateIndex(private val state: UserState) {
    /** The latest mark of each identity. */
    private val watchedAtById: Map<StateIdentity, Long> = buildMap {
        for (w in state.watched.values) {
            val id = w.identity() ?: continue
            val old = get(id)
            if (old == null || w.atMs > old) put(id, w.atMs)
        }
    }

    private val progressById: Map<StateIdentity, Progress> = buildMap {
        for (p in state.progress.values) {
            val id = p.identity() ?: continue
            val old = get(id)
            if (old == null || p.updatedMs > old.updatedMs) put(id, p)
        }
    }

    /** When the title was marked as watched; null if it is not. */
    fun watchedAt(ref: MediaRef): Long? = state.watched[ref.mediaKey]?.atMs
        ?: identityOf(ref)?.let { watchedAtById[it] }

    private val favoriteIds: Set<StateIdentity> =
        state.favorites.values.mapNotNullTo(HashSet()) { favoriteIdentityOf(it.type, it.tmdbId) }

    fun progress(ref: MediaRef): Progress? =
        state.progress[ref.mediaKey] ?: identityOf(ref)?.let { progressById[it] }

    fun isWatched(ref: MediaRef): Boolean =
        ref.mediaKey in state.watched || identityOf(ref)?.let { it in watchedAtById } == true

    /** Favorites are per movie or show: a reference to an episode counts for its show. */
    fun isFavorite(ref: MediaRef): Boolean =
        ref.itemKey in state.favorites || favoriteIdentityOf(ref.type, ref.tmdbId)?.let { it in favoriteIds } == true
}

/** Identity independent of the keys; the type is always part of it (TMDb movie and show ids are separate spaces). */
internal data class StateIdentity(val type: UserMediaType, val tmdbId: Int, val season: Int?, val episode: Int?)

/** null if there is not enough for a safe fallback: an episode needs tmdbId, season and number. */
internal fun identityOf(type: UserMediaType, tmdbId: Int?, season: Int?, episode: Int?): StateIdentity? {
    if (tmdbId == null) return null
    return when (type) {
        UserMediaType.MOVIE, UserMediaType.SHOW -> StateIdentity(type, tmdbId, null, null)
        UserMediaType.EPISODE ->
            if (season == null || episode == null) null else StateIdentity(type, tmdbId, season, episode)
    }
}

internal fun identityOf(ref: MediaRef): StateIdentity? = identityOf(ref.type, ref.tmdbId, ref.season, ref.episode)

/** Type of the favorite: an episode counts as its show (the tmdbId is the show's). */
internal fun favoriteType(type: UserMediaType): UserMediaType =
    if (type == UserMediaType.EPISODE) UserMediaType.SHOW else type

internal fun favoriteIdentityOf(type: UserMediaType, tmdbId: Int?): StateIdentity? =
    identityOf(favoriteType(type), tmdbId, null, null)

internal fun Watched.identity(): StateIdentity? = identityOf(type, tmdbId, season, episode)

internal fun Progress.identity(): StateIdentity? = identityOf(type, tmdbId, season, episode)
