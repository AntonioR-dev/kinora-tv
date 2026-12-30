package it.homecinema.tv.library

import it.homecinema.tv.library.model.CachedSearch
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FixType
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TitleFixes
import it.homecinema.tv.library.model.ownAltTitles
import it.homecinema.tv.library.model.ownYear
import it.homecinema.tv.library.model.paths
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
    /** The choice could not be written: nothing was changed. */
    data object NotSaved : TitleResult
    /** The title, or its source, is no longer there: nothing was changed. */
    data object Gone : TitleResult
}

/** The key of the title that [key] has been merged into; null if [key] is still there, or nowhere. */
fun Library.survivingKey(type: TitleType, key: String): String? = when (type) {
    TitleType.MOVIE ->
        if (movies.any { it.key == key }) null else movies.firstOrNull { m -> m.absorbed.any { it.key == key } }?.key
    TitleType.SHOW ->
        if (shows.any { it.key == key }) null else shows.firstOrNull { s -> s.absorbed.any { it.key == key } }?.key
}

/** The refresh of one title, as the screens see it. */
sealed interface TitleRefresh {
    data object Running : TitleRefresh
    data class Finished(val result: TitleResult) : TitleRefresh
}

/**
 * A change to one title. It carries only what TMDb and the matching decide, so it can be applied again to
 * a newer copy of the library (a scan running meanwhile) without losing the files that copy has found.
 */
sealed class TitlePatch {
    abstract val key: String

    /** Null only for a [Reset] that found no title. */
    abstract val tmdbId: Int?

    /** Other keys of the same title, and its files: an item with one of them is the title too. */
    abstract val others: Set<String>
    abstract val paths: Set<String>

    /** Keys merged into an item that become items of their own before the change (see [detaching]). */
    abstract val detach: Set<String>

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
        override val others: Set<String> = emptySet(),
        override val paths: Set<String> = emptySet(),
        override val detach: Set<String> = emptySet(),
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
        override val others: Set<String> = emptySet(),
        override val paths: Set<String> = emptySet(),
        override val detach: Set<String> = emptySet(),
    ) : TitlePatch() {
        override val tmdbId get() = meta.tmdbId
    }

    /**
     * Back to automatic matching: the title loses its metadata and then takes [found]. Without [found] the title
     * is left unmatched ([match]); the [others] are matched again by the next run.
     */
    data class Reset(
        val type: TitleType,
        override val key: String,
        override val others: Set<String>,
        override val paths: Set<String>,
        override val searchKey: String,
        override val match: MatchState,
        val found: TitlePatch?,
        /** By key of a fix removed by this reset, its ids. */
        val dropped: Map<String, Set<Int>> = emptyMap(),
        override val detach: Set<String> = emptySet(),
    ) : TitlePatch() {
        override val tmdbId get() = found?.tmdbId
        override val search get() = found?.search
    }

    private fun isOther(itemKey: String, itemPaths: () -> List<String>): Boolean =
        itemKey in others || (paths.isNotEmpty() && itemPaths().any { it in paths })

    /** Only the title itself takes the new match state: the others keep theirs, and only get the metadata. */
    private fun matchFor(isTitle: Boolean, current: MatchState): MatchState =
        if (isTitle) match ?: current else current

    /** [library] with this change, duplicates not merged yet; null if the title is not in it. */
    fun applyTo(library: Library): Library? {
        if (this is Reset) return applyReset(library.detaching(type, detach))
        @Suppress("NAME_SHADOWING")
        val library = library.detaching(if (this is Movie) TitleType.MOVIE else TitleType.SHOW, detach)
        var found = false
        // The title itself, and the items already matched to the same id (they are merged with it).
        fun isTarget(named: Boolean, state: MatchState, id: Int?): Boolean =
            (named || (state.status == MatchStatus.MATCHED && id == tmdbId)).also { if (it) found = true }

        val changed = when (this) {
            is Reset -> library
            is Movie -> library.copy(
                movies = library.movies.map {
                    val named = it.key == key || isOther(it.key) { it.paths }
                    if (!isTarget(named, it.match, it.meta?.tmdbId)) it
                    else it.copy(meta = meta, match = matchFor(named, it.match))
                },
            )
            is Show -> library.copy(
                shows = library.shows.map { item ->
                    val named = item.key == key || isOther(item.key) { item.paths }
                    if (!isTarget(named, item.match, item.meta?.tmdbId)) return@map item
                    val foreign = item.meta != null &&
                        MetaLanguageCache.languageOf(item.meta.metaLanguage) != MetaLanguageCache.languageOf(meta.metaLanguage)
                    // Another show: none of the old text is about it.
                    val changedId = item.meta?.tmdbId != meta.tmdbId
                    val next = item.episodes.map { ep ->
                        when {
                            ep.season in seasons -> ep.copy(meta = ep.episode?.let { episodes[ep.season to it] })
                            foreign || changedId -> ep.copy(meta = null)
                            else -> ep
                        }
                    }
                    // Seasons this copy has and that were not asked for: their text is downloaded at the next run.
                    val missing = next.any { it.episode != null && it.meta == null && it.season !in seasons }
                    item.copy(
                        meta = if (missing) meta.copy(fetchedMs = 0L) else meta,
                        match = matchFor(named, item.match),
                        episodes = next,
                    )
                },
            )
        }
        if (!found) return null
        // An id given to the title again is no longer one to drop; a doubtful match gives none.
        val id = tmdbId
        val kept = if (id == null || !changed.isMatchedTo(id)) changed else changed.withoutDropped(others + key, id)
        val cacheKey = searchKey ?: return kept
        val entry = search
        return kept.copy(
            searchCache = if (entry == null) kept.searchCache - cacheKey else kept.searchCache + (cacheKey to entry),
        )
    }

    /** True if the title of this change, under any of its keys or files, is MATCHED to [id]. */
    private fun Library.isMatchedTo(id: Int): Boolean =
        movies.any {
            this@TitlePatch is Movie && it.match.status == MatchStatus.MATCHED && it.meta?.tmdbId == id &&
                (it.key == this@TitlePatch.key || isOther(it.key) { it.paths })
        } || shows.any {
            this@TitlePatch is Show && it.match.status == MatchStatus.MATCHED && it.meta?.tmdbId == id &&
                (it.key == this@TitlePatch.key || isOther(it.key) { it.paths })
        }

    private fun Library.withoutDropped(keys: Set<String>, id: Int): Library {
        if (keys.none { id in droppedIds[it].orEmpty() }) return this
        return copy(
            droppedIds = droppedIds
                .mapValues { (itemKey, ids) -> if (itemKey in keys) ids - id else ids }
                .filterValues { it.isNotEmpty() },
        )
    }

    /**
     * A reset item also forgets the titles merged into it: their history must not follow the id it gets next,
     * which may not be theirs. The next scan lists them again on their own.
     */
    private fun Reset.applyReset(library: Library): Library? {
        var present = false
        // The title's own state: PENDING when [found] is about to set it.
        fun stateOf(itemKey: String): MatchState = if (itemKey == key && found == null) match else MatchState()
        fun isTitle(itemKey: String, itemPaths: () -> List<String>): Boolean =
            (itemKey == key || isOther(itemKey, itemPaths)).also { if (it) present = true }

        val cleared = when (type) {
            TitleType.MOVIE -> library.copy(
                movies = library.movies.map {
                    if (!isTitle(it.key) { it.paths }) it
                    else it.copy(
                        meta = null, match = stateOf(it.key), altTitles = it.ownAltTitles, year = it.ownYear,
                        absorbed = emptyList(),
                    )
                },
            )
            TitleType.SHOW -> library.copy(
                shows = library.shows.map { item ->
                    if (!isTitle(item.key) { item.paths }) return@map item
                    item.copy(
                        meta = null,
                        match = stateOf(item.key),
                        altTitles = item.ownAltTitles,
                        year = item.ownYear,
                        absorbed = emptyList(),
                        episodes = item.episodes.map { it.copy(meta = null) },
                    )
                },
            )
        }
        if (!present) return null
        // [found] takes back, for the title's own key, an id it is matched to again.
        val without = cleared.copy(searchCache = cleared.searchCache - searchKey).dropping(dropped)
        return found?.applyTo(without) ?: without
    }
}

private fun Library.dropping(dropped: Map<String, Set<Int>>): Library {
    if (dropped.isEmpty()) return this
    return copy(droppedIds = droppedIds + dropped.mapValues { (key, ids) -> droppedIds[key].orEmpty() + ids })
}

/**
 * Without the dropped ids that a title is MATCHED to under that very key: history must keep those. A key merged
 * into another title does not count. Returns this if there is none.
 */
fun Library.withoutRegainedIds(): Library {
    if (droppedIds.isEmpty()) return this
    val regained = HashMap<String, Int>()
    for (m in movies) if (m.match.status == MatchStatus.MATCHED) m.meta?.let { regained[m.key] = it.tmdbId }
    for (s in shows) if (s.match.status == MatchStatus.MATCHED) s.meta?.let { regained[s.key] = it.tmdbId }
    if (droppedIds.none { (key, ids) -> regained[key] in ids }) return this
    return copy(
        droppedIds = droppedIds
            .mapValues { (key, ids) -> regained[key]?.let { ids - it } ?: ids }
            .filterValues { it.isNotEmpty() },
    )
}

/**
 * [this], as saved, with the resets of [fixes] that may not be in it: the titles still on a removed id lose
 * it and are matched again. Returns this if there is none.
 */
fun Library.withPendingResets(fixes: TitleFixes): Library = fixes.resets.fold(this) { library, reset ->
    val keys = reset.keys.toSet()
    val paths = reset.paths.toSet()
    val ids = reset.dropped.values.flatMapTo(HashSet()) { it }
    fun isStale(key: String, itemPaths: List<String>, id: Int?): Boolean =
        id != null && id in ids && (key in keys || itemPaths.any { it in paths })
    val cleared = when (reset.type) {
        FixType.MOVIE -> library.copy(
            movies = library.movies.map {
                if (!isStale(it.key, it.paths, it.meta?.tmdbId)) it
                else it.copy(
                    meta = null, match = MatchState(), altTitles = it.ownAltTitles, year = it.ownYear,
                    absorbed = emptyList(),
                )
            },
        )
        FixType.SHOW -> library.copy(
            shows = library.shows.map { item ->
                if (!isStale(item.key, item.paths, item.meta?.tmdbId)) return@map item
                item.copy(
                    meta = null,
                    match = MatchState(),
                    altTitles = item.ownAltTitles,
                    year = item.ownYear,
                    absorbed = emptyList(),
                    episodes = item.episodes.map { it.copy(meta = null) },
                )
            },
        )
    }
    cleared.copy(searchCache = cleared.searchCache - reset.searchKey).dropping(reset.dropped)
}
