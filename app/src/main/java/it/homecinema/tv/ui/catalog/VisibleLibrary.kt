package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.user.alignedWith
import it.homecinema.tv.user.matchedId
import it.homecinema.tv.user.model.Hidden
import it.homecinema.tv.user.model.UserMediaType

/**
 * The library to browse: without the titles of [hidden]. Home, the grids and the collections are built from it;
 * detail pages, the player and the servers keep the whole one. This library when nothing of it is hidden.
 */
fun Library.visibleTo(hidden: Map<String, Hidden>): Library {
    if (hidden.isEmpty()) return this
    val filter = HiddenFilter(this, hidden)
    val visibleMovies = movies.filter {
        filter.entriesHiding(UserMediaType.MOVIE, it.key, it.absorbed, matchedId(it.match, it.meta?.tmdbId)).isEmpty()
    }
    val visibleShows = shows.filter {
        filter.entriesHiding(UserMediaType.SHOW, it.key, it.absorbed, matchedId(it.match, it.meta?.tmdbId)).isEmpty()
    }
    if (visibleMovies.size == movies.size && visibleShows.size == shows.size) return this
    return copy(movies = visibleMovies, shows = visibleShows)
}

/** The keys of the titles of this library that [visible] leaves out, with those merged into them. */
fun Library.keysLeftOutOf(visible: Library): Set<String> {
    if (visible === this) return emptySet()
    val shown = visible.movies.mapTo(HashSet()) { it.key }.apply { visible.shows.forEach { add(it.key) } }
    val out = HashSet<String>()
    for (m in movies) if (m.key !in shown) {
        out += m.key
        m.absorbed.forEach { out += it.key }
    }
    for (s in shows) if (s.key !in shown) {
        out += s.key
        s.absorbed.forEach { out += it.key }
    }
    return out - shown
}

/** One row of the list of hidden titles; [keys] are all the entries that hide it. */
data class HiddenRow(
    val keys: Set<String>,
    val type: UserMediaType,
    val title: String,
    val year: Int?,
    val inLibrary: Boolean,
    val atMs: Long,
)

/**
 * The hidden titles, one row each, the last hidden first. A title of [library] has the name it has there now;
 * the others (of another source, or gone) the one saved when they were hidden.
 */
fun hiddenRows(hidden: Map<String, Hidden>, library: Library?): List<HiddenRow> {
    if (hidden.isEmpty()) return emptyList()
    val rows = ArrayList<HiddenRow>()
    val listed = HashSet<String>()
    if (library != null) {
        val filter = HiddenFilter(library, hidden)
        class Title(
            val type: UserMediaType,
            val key: String,
            val absorbed: List<AbsorbedTitle>,
            val id: Int?,
            /** Name and year as browsed; worked out only for the hidden ones. */
            val item: () -> CatalogItem,
        )
        val titles = library.movies.map { m ->
            Title(UserMediaType.MOVIE, m.key, m.absorbed, matchedId(m.match, m.meta?.tmdbId)) {
                CatalogMapper.movies(library.copy(movies = listOf(m))).single()
            }
        } + library.shows.map { s ->
            Title(UserMediaType.SHOW, s.key, s.absorbed, matchedId(s.match, s.meta?.tmdbId)) {
                CatalogMapper.shows(library.copy(shows = listOf(s))).single()
            }
        }
        // Matched titles first: they collect every entry of their id, also the one of a file listed apart for now.
        for (t in titles.sortedBy { it.id == null }) {
            val keys = filter.entriesHiding(t.type, t.key, t.absorbed, t.id) - listed
            if (keys.isEmpty()) continue
            listed += keys
            val item = t.item()
            val atMs = keys.maxOf { hidden.getValue(it).atMs }
            rows += HiddenRow(keys, t.type, item.title, item.year, inLibrary = true, atMs = atMs)
        }
    }
    val others = hidden.entries.filter { it.key !in listed }
        .groupBy { (key, h) -> h.type to (h.tmdbId ?: key) }
    for (same in others.values) {
        val last = same.maxBy { it.value.atMs }.value
        val keys = same.mapTo(HashSet()) { it.key }
        rows += HiddenRow(keys, last.type, last.title, last.year, inLibrary = false, atMs = last.atMs)
    }
    return rows.sortedWith(compareByDescending<HiddenRow> { it.atMs }.thenBy { it.title }.thenBy { it.keys.min() })
}

/** What hides the titles of [library]: an entry of their key, of a key merged into them, or of their sure id. */
private class HiddenFilter(library: Library, hidden: Map<String, Hidden>) {
    // Aligned here too: the saved state follows the library a moment later.
    private val entries = hidden.alignedWith(library)

    private val byId: Map<Pair<UserMediaType, Int>, List<String>> = entries.entries
        .mapNotNull { (key, h) -> h.tmdbId?.let { (h.type to it) to key } }
        .groupBy({ it.first }, { it.second })

    /** Merged keys that are a title again speak for themselves. */
    private val own: Set<String> =
        library.movies.mapTo(HashSet()) { it.key }.apply { library.shows.forEach { add(it.key) } }

    fun entriesHiding(type: UserMediaType, key: String, absorbed: List<AbsorbedTitle>, id: Int?): Set<String> {
        val out = HashSet<String>()
        if (key in entries) out += key
        for (old in absorbed) if (old.key !in own && old.key in entries) out += old.key
        if (id != null) out += byId[type to id].orEmpty()
        return out
    }
}
