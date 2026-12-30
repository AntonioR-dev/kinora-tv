package it.homecinema.tv.library

import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.tmdb.MetaLanguageCache

/** Joins the matched items that have the same TMDb id into the first of them, as pure functions. */
object DuplicateMerger {
    /** [survivors]: the key of every item that was absorbed, with the key of the one that now holds it. */
    data class Result<T>(val items: List<T>, val survivors: Map<String, String> = emptyMap())

    fun movies(items: List<MovieItem>): Result<MovieItem> {
        val groups = items.indices.filter { items[it].match.status == MatchStatus.MATCHED && items[it].meta != null }
            .groupBy { items[it].meta!!.tmdbId }.values.filter { it.size > 1 }
        if (groups.isEmpty()) return Result(items)
        val out = items.toMutableList()
        val drop = HashSet<Int>()
        val survivors = HashMap<String, String>()
        for (g in groups) {
            val keep = g.first()
            val rest = g.drop(1).map { items[it] }
            val k = items[keep]
            out[keep] = k.copy(
                files = (k.files + rest.flatMap { it.files }).distinctBy { it.path },
                altTitles = mergeTitles(k.localTitle, k.altTitles, rest.map { it.localTitle to it.altTitles }),
                addedMs = minOf(k.addedMs, rest.minOf { it.addedMs }),
                year = k.year ?: rest.firstNotNullOfOrNull { it.year },
            )
            rest.forEach { if (it.key != k.key) survivors[it.key] = k.key }
            drop.addAll(g.drop(1))
        }
        return Result(out.filterIndexed { i, _ -> i !in drop }, survivors)
    }

    fun shows(items: List<ShowItem>): Result<ShowItem> {
        val groups = items.indices.filter { items[it].match.status == MatchStatus.MATCHED && items[it].meta != null }
            .groupBy { items[it].meta!!.tmdbId }.values.filter { it.size > 1 }
        if (groups.isEmpty()) return Result(items)
        val out = items.toMutableList()
        val drop = HashSet<Int>()
        val survivors = HashMap<String, String>()
        for (g in groups) {
            val keep = g.first()
            val rest = g.drop(1).map { items[it] }
            val k = items[keep]
            out[keep] = k.copy(
                // Text in another language (a failed refresh) must not end up under the kept show's language.
                episodes = (k.episodes + rest.flatMap { r ->
                    val same = MetaLanguageCache.languageOf(r.meta?.metaLanguage) ==
                        MetaLanguageCache.languageOf(k.meta?.metaLanguage)
                    if (same) r.episodes else r.episodes.map { it.copy(meta = null) }
                }).distinctBy { it.file.path },
                altTitles = mergeTitles(k.localTitle, k.altTitles, rest.map { it.localTitle to it.altTitles }),
                addedMs = minOf(k.addedMs, rest.minOf { it.addedMs }),
                year = k.year ?: rest.firstNotNullOfOrNull { it.year },
            )
            rest.forEach { if (it.key != k.key) survivors[it.key] = k.key }
            drop.addAll(g.drop(1))
        }
        return Result(out.filterIndexed { i, _ -> i !in drop }, survivors)
    }

    private fun mergeTitles(main: String, alts: List<String>, others: List<Pair<String, List<String>>>): List<String> {
        val seen = hashSetOf(TitleFold.fold(main))
        val out = ArrayList<String>()
        for (t in alts + others.flatMap { listOf(it.first) + it.second }) if (seen.add(TitleFold.fold(t))) out.add(t)
        return out
    }
}
