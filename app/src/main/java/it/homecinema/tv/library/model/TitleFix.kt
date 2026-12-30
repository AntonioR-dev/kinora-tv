package it.homecinema.tv.library.model

import kotlinx.serialization.Serializable

/** Version of the fixes file this app can read. */
const val FIXES_VERSION = 1

/** The most paths kept for a title. */
const val MAX_PATHS = 50

@Serializable
enum class FixType { MOVIE, SHOW }

/**
 * The TMDb id the user chose for a title. [keys]: the item key and the keys merged into it; [paths]: files of
 * the title, a second anchor for when the key changes. Paths are never logged.
 */
@Serializable
data class TitleFix(
    val type: FixType,
    val keys: List<String>,
    val paths: List<String> = emptyList(),
    val tmdbId: Int,
    val atMs: Long,
)

/** A title that was merged into another one with the same TMDb id. */
@Serializable
data class AbsorbedTitle(
    val key: String,
    val localTitle: String,
    val year: Int? = null,
    val paths: List<String> = emptyList(),
    val altTitles: List<String> = emptyList(),
    /** The title that holds it had no year and took this one. */
    val lentYear: Boolean = false,
)

/**
 * A reset whose library may not be saved yet: written with the removal of its fixes, so that the title does
 * not stay on the removed ids if the process ends in between.
 */
@Serializable
data class PendingReset(
    val type: FixType,
    val keys: List<String>,
    val paths: List<String>,
    /** By key of a removed fix, its ids: see [Library.droppedIds]. */
    val dropped: Map<String, Set<Int>>,
    val searchKey: String,
)

/** The year of the title's own names, not one taken from a title merged into it. */
val MovieItem.ownYear: Int? get() = year.takeUnless { absorbed.any { it.lentYear } }
val ShowItem.ownYear: Int? get() = year.takeUnless { absorbed.any { it.lentYear } }

val MovieItem.ownAltTitles: List<String> get() = ownTitles(altTitles, absorbed)
val ShowItem.ownAltTitles: List<String> get() = ownTitles(altTitles, absorbed)

/** [altTitles] without the names that came from the titles merged into this one. */
private fun ownTitles(altTitles: List<String>, absorbed: List<AbsorbedTitle>): List<String> {
    if (absorbed.isEmpty()) return altTitles
    val theirs = absorbed.flatMapTo(HashSet()) { title -> (title.altTitles + title.localTitle).map(TitleFold::fold) }
    return altTitles.filter { TitleFold.fold(it) !in theirs }
}

val MovieItem.paths: List<String> get() = files.map { it.path }
val ShowItem.paths: List<String> get() = episodes.map { it.file.path }

/** At most [MAX_PATHS] of [paths], taken in turn from each folder, so that every folder keeps an anchor. */
fun capPaths(paths: List<String>): List<String> {
    if (paths.size <= MAX_PATHS) return paths
    val folders = paths.groupBy { it.substring(0, it.lastIndexOfAny(charArrayOf('\\', '/')).coerceAtLeast(0)) }.values
    val out = ArrayList<String>(MAX_PATHS)
    var round = 0
    while (out.size < MAX_PATHS) {
        for (folder in folders) if (round < folder.size && out.size < MAX_PATHS) out.add(folder[round])
        round++
    }
    return out
}

/** The fixes of one source. Each key belongs to one fix (see [with]). */
@Serializable
data class TitleFixes(
    val version: Int = FIXES_VERSION,
    val fixes: List<TitleFix> = emptyList(),
    val resets: List<PendingReset> = emptyList(),
) {
    /** The fix of an item: by its key, else by any file it shares with a fix. */
    fun find(type: FixType, key: String, paths: List<String>): TitleFix? {
        if (fixes.isEmpty()) return null
        fixes.lastOrNull { it.type == type && key in it.keys }?.let { return it }
        val own = paths.toHashSet()
        return fixes.lastOrNull { fix -> fix.type == type && fix.paths.any { it in own } }
    }

    /** The fixes that share a key or a file with the title. */
    fun matching(type: FixType, keys: Set<String>, paths: Set<String>): List<TitleFix> =
        fixes.filter { fix -> fix.type == type && (fix.keys.any { it in keys } || fix.paths.any { it in paths }) }

    /** With [fix], which replaces the ones about the same title and takes over their keys. */
    fun with(fix: TitleFix): TitleFixes {
        val old = matching(fix.type, fix.keys.toSet(), fix.paths.toSet())
        val merged = fix.copy(keys = (fix.keys + old.flatMap { it.keys }).distinct())
        val keys = merged.keys.toSet()
        val paths = fix.paths.toSet()
        // A new choice also overrides a reset still waiting for the same title.
        val waiting = resets.filterNot { r ->
            r.type == fix.type && (r.keys.any { it in keys } || r.paths.any { it in paths })
        }
        return copy(fixes = fixes - old.toSet() + merged, resets = waiting)
    }

    fun without(removed: List<TitleFix>): TitleFixes = copy(fixes = fixes - removed.toSet())

    /**
     * With the new key of every title that only its files still tie to a fix. A fix whose key is still in
     * [library], on its own or merged into another title, takes no other one. Returns this if nothing is new.
     */
    fun adopting(library: Library): TitleFixes {
        if (fixes.isEmpty()) return this
        var next = this
        fun adopt(type: FixType, items: List<Pair<String, List<String>>>, absorbed: List<AbsorbedTitle>) {
            val present = items.mapTo(HashSet()) { it.first }
            absorbed.forEach { present.add(it.key) }
            for ((key, paths) in items) {
                val fix = next.find(type, key, paths) ?: continue
                if (fix.keys.any { it in present }) continue
                next = next.copy(fixes = next.fixes.map { if (it === fix) fix.copy(keys = fix.keys + key) else it })
            }
        }
        adopt(FixType.MOVIE, library.movies.map { it.key to it.paths }, library.movies.flatMap { it.absorbed })
        adopt(FixType.SHOW, library.shows.map { it.key to it.paths }, library.shows.flatMap { it.absorbed })
        return next
    }
}
