package it.homecinema.tv.library

import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.tmdb.MetaLanguageCache

enum class TitleType { MOVIE, SHOW }

data class TitleId(val type: TitleType, val key: String)

/** Outcome of a change to one title. */
sealed interface TitleResult {
    /** [key] is the key the title has now: it differs when it was merged into another one. */
    data class Done(val key: String) : TitleResult
    data object NoKey : TitleResult
    data object InvalidKey : TitleResult
    data object Unreachable : TitleResult
    data object NotFound : TitleResult
    /** The title, or its source, is no longer there: nothing was changed. */
    data object Gone : TitleResult
}

/** The refresh of one title, as the screens see it. */
sealed interface TitleRefresh {
    data object Running : TitleRefresh
    data class Finished(val result: TitleResult) : TitleRefresh
}

/**
 * New metadata for one title. It carries only what TMDb and the matching decide, so it can be applied again to
 * a newer copy of the library (a scan running meanwhile) without losing the files that copy has found.
 */
sealed class TitlePatch {
    abstract val key: String
    abstract val tmdbId: Int

    /** null = the match state stays as it is. */
    abstract val match: MatchState?

    /** The entry of the search cache that this change decides: set to [search], removed if that is null. */
    abstract val searchKey: String?
    abstract val search: CachedSearch?

    data class Movie(
        override val key: String,
        val meta: MovieMeta,
        override val match: MatchState? = null,
        override val searchKey: String? = null,
        override val search: CachedSearch? = null,
    ) : TitlePatch() {
        override val tmdbId get() = meta.tmdbId
    }

    data class Show(
        override val key: String,
        val meta: ShowMeta,
        /** The seasons asked for: their episodes take the text of [episodes], or none. */
        val seasons: Set<Int>,
        val episodes: Map<Pair<Int, Int>, EpisodeMeta>,
        override val match: MatchState? = null,
        override val searchKey: String? = null,
        override val search: CachedSearch? = null,
    ) : TitlePatch() {
        override val tmdbId get() = meta.tmdbId
    }

    /** Only the title itself takes the new match state: the others keep theirs, and only get the metadata. */
    private fun matchFor(itemKey: String, current: MatchState): MatchState =
        if (itemKey == key) match ?: current else current

    /** [library] with this change, duplicates not merged yet; null if the title is not in it. */
    fun applyTo(library: Library): Library? {
        var found = false
        // The title itself, and the items already matched to the same id (they are merged with it).
        fun isTarget(itemKey: String, state: MatchState, id: Int?): Boolean =
            (itemKey == key || (state.status == MatchStatus.MATCHED && id == tmdbId)).also { if (it) found = true }

        val changed = when (this) {
            is Movie -> library.copy(
                movies = library.movies.map {
                    if (!isTarget(it.key, it.match, it.meta?.tmdbId)) it
                    else it.copy(meta = meta, match = matchFor(it.key, it.match))
                },
            )
            is Show -> library.copy(
                shows = library.shows.map { item ->
                    if (!isTarget(item.key, item.match, item.meta?.tmdbId)) return@map item
                    val foreign = item.meta != null &&
                        MetaLanguageCache.languageOf(item.meta.metaLanguage) != MetaLanguageCache.languageOf(meta.metaLanguage)
                    item.copy(
                        meta = meta,
                        match = matchFor(item.key, item.match),
                        episodes = item.episodes.map { ep ->
                            when {
                                ep.season in seasons -> ep.copy(meta = ep.episode?.let { episodes[ep.season to it] })
                                foreign -> ep.copy(meta = null)
                                else -> ep
                            }
                        },
                    )
                },
            )
        }
        if (!found) return null
        val cacheKey = searchKey ?: return changed
        val entry = search
        return changed.copy(
            searchCache = if (entry == null) changed.searchCache - cacheKey else changed.searchCache + (cacheKey to entry),
        )
    }
}
