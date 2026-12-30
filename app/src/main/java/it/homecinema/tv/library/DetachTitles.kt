package it.homecinema.tv.library

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ownAltTitles
import it.homecinema.tv.library.model.paths

/**
 * [this] with the titles of [keys], merged into others, as items of their own again, each with its files and the
 * metadata of the item it leaves. A scan does the same from the files; this does it at once, from what the merge
 * kept: files beyond the paths it kept stay where they are until then. Returns this if there is none.
 */
fun Library.detaching(type: TitleType, keys: Set<String>): Library {
    if (keys.isEmpty()) return this
    return when (type) {
        TitleType.MOVIE -> {
            val present = movies.mapTo(HashSet()) { it.key }
            val next = movies.flatMap { it.detached(keys - present) }
            if (next.size == movies.size) this else copy(movies = next)
        }
        TitleType.SHOW -> {
            val present = shows.mapTo(HashSet()) { it.key }
            val next = shows.flatMap { it.detached(keys - present) }
            if (next.size == shows.size) this else copy(shows = next)
        }
    }
}

/** For each file that merged titles list, the key of the one that holds it: the narrowest of those listing it. */
internal fun fileOwners(absorbed: List<AbsorbedTitle>): Map<String, String> {
    val owners = HashMap<String, String>()
    for (title in absorbed.sortedBy { it.paths.size }) for (path in title.paths) owners.getOrPut(path) { title.key }
    return owners
}

/** The titles of [keys] that have files here, each with them (see [fileOwners]). */
private fun split(absorbed: List<AbsorbedTitle>, paths: List<String>, keys: Set<String>): Map<AbsorbedTitle, Set<String>> {
    if (absorbed.none { it.key in keys }) return emptyMap()
    val owner = fileOwners(absorbed)
    val own = paths.groupBy { owner[it] }
    val out = LinkedHashMap<AbsorbedTitle, Set<String>>()
    for (title in absorbed) if (title.key in keys) own[title.key]?.let { out[title] = it.toSet() }
    // An item is never left without files.
    return if (out.values.sumOf { it.size } >= paths.size) emptyMap() else out
}

private fun MovieItem.detached(keys: Set<String>): List<MovieItem> {
    val leaving = split(absorbed, paths, keys)
    if (leaving.isEmpty()) return listOf(this)
    val rest = copy(absorbed = absorbed - leaving.keys)
    val kept = copy(
        files = files.filter { file -> leaving.values.none { file.path in it } },
        absorbed = rest.absorbed,
        altTitles = altTitles.filter { it in rest.copy(absorbed = leaving.keys.toList()).ownAltTitles },
        year = year.takeUnless { leaving.keys.any { it.lentYear } },
    )
    return listOf(kept) + leaving.map { (title, own) ->
        MovieItem(
            title.key, title.localTitle, title.year, title.altTitles, files.filter { it.path in own },
            addedMs, meta, match,
        )
    }
}

private fun ShowItem.detached(keys: Set<String>): List<ShowItem> {
    val leaving = split(absorbed, paths, keys)
    if (leaving.isEmpty()) return listOf(this)
    val rest = copy(absorbed = absorbed - leaving.keys)
    val kept = copy(
        episodes = episodes.filter { episode -> leaving.values.none { episode.file.path in it } },
        absorbed = rest.absorbed,
        altTitles = altTitles.filter { it in rest.copy(absorbed = leaving.keys.toList()).ownAltTitles },
        year = year.takeUnless { leaving.keys.any { it.lentYear } },
    )
    return listOf(kept) + leaving.map { (title, own) ->
        ShowItem(
            title.key, title.localTitle, title.year, title.altTitles, episodes.filter { it.file.path in own },
            addedMs, meta, match,
        )
    }
}
