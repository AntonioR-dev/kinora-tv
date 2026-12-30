package it.homecinema.tv.library.store

import it.homecinema.tv.library.model.AbsorbedTitle
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.ShowItem

/** Merges the result of a scan with the previous library, keeping the metadata already downloaded. */
object LibraryMerger {
    data class Result(val library: Library, val added: Int, val removed: Int)

    fun merge(
        previous: Library?,
        sourceId: String,
        /** Folders that could not be read: what was saved under them is kept. */
        failedDirs: List<String>,
        recognized: List<Recognized>,
        nowMs: Long,
    ): Result {
        // Different folder: start from scratch (including the search cache).
        val prev = previous?.takeIf { it.sourceId == sourceId }
        val failed = failedDirs.map(::normalizePath)

        val prevMovies = prev?.movies.orEmpty().associateBy { it.key }
        val prevShows = prev?.shows.orEmpty().associateBy { it.key }

        // Equal keys in the same list (the classifier already merges them, but it is not trusted): they are merged.
        val newMovies = recognized.filterIsInstance<Recognized.Movie>().groupBy { it.key }
        val newShows = recognized.filterIsInstance<Recognized.Show>().groupBy { it.key }

        val movies = ArrayList<MovieItem>()
        for ((key, group) in newMovies) {
            val old = prevMovies[key]
            val files = group.flatMap { it.files }.distinctBy { it.path }.map { it.toRef() }.toMutableList()
            if (old != null) files += old.files.filter { f -> isUnder(f.path, failed) && files.none { it.path == f.path } }
            if (files.isEmpty()) continue
            val first = group.first()
            movies += MovieItem(
                key = key,
                localTitle = first.title,
                year = group.firstNotNullOfOrNull { it.year },
                altTitles = mergeTitles(first.title, group.map { it.title }, group.flatMap { it.altTitles }),
                files = files,
                addedMs = old?.addedMs ?: nowMs,
                meta = old?.meta,
                match = old?.match ?: MatchState(),
                // The year above is the title's own: none is on loan any more.
                absorbed = stillAbsorbed(old?.absorbed, newMovies.keys, failed).map { it.copy(lentYear = false) },
            )
        }
        // Movies that no longer appear: only the files under unread folders remain.
        for (old in prevMovies.values) {
            if (old.key in newMovies) continue
            val kept = old.files.filter { isUnder(it.path, failed) }
            if (kept.isNotEmpty()) {
                movies += old.copy(files = kept, absorbed = stillAbsorbed(old.absorbed, newMovies.keys, failed))
            }
        }

        val shows = ArrayList<ShowItem>()
        for ((key, group) in newShows) {
            val old = prevShows[key]
            val oldMeta = old?.episodes.orEmpty()
                .filter { it.meta != null && it.episode != null }
                .associateBy({ it.season to it.episode }, { it.meta })
            val episodes = group.flatMap { it.episodes }.distinctBy { it.file.path }
                .map { ep ->
                    EpisodeItem(
                        file = ep.file.toRef(),
                        season = ep.season,
                        episode = ep.episode,
                        episodeEnd = ep.episodeEnd,
                        meta = ep.episode?.let { oldMeta[ep.season to it] },
                    )
                }.toMutableList()
            if (old != null) {
                episodes += old.episodes.filter { e -> isUnder(e.file.path, failed) && episodes.none { it.file.path == e.file.path } }
            }
            if (episodes.isEmpty()) continue
            val first = group.first()
            shows += ShowItem(
                key = key,
                localTitle = first.title,
                year = group.firstNotNullOfOrNull { it.year },
                altTitles = mergeTitles(first.title, group.map { it.title }, group.flatMap { it.altTitles }),
                episodes = episodes,
                addedMs = old?.addedMs ?: nowMs,
                meta = old?.meta,
                match = old?.match ?: MatchState(),
                absorbed = stillAbsorbed(old?.absorbed, newShows.keys, failed).map { it.copy(lentYear = false) },
            )
        }
        for (old in prevShows.values) {
            if (old.key in newShows) continue
            val kept = old.episodes.filter { isUnder(it.file.path, failed) }
            if (kept.isNotEmpty()) {
                shows += old.copy(episodes = kept, absorbed = stillAbsorbed(old.absorbed, newShows.keys, failed))
            }
        }

        val added = movies.count { it.key !in prevMovies } + shows.count { it.key !in prevShows }
        val removed = prevMovies.keys.count { k -> movies.none { it.key == k } } +
            prevShows.keys.count { k -> shows.none { it.key == k } }

        val library = Library(
            sourceId = sourceId,
            lastScanMs = nowMs,
            movies = movies,
            shows = shows,
            searchCache = prev?.searchCache.orEmpty(),
            droppedIds = prev?.droppedIds.orEmpty(),
            partialScan = failedDirs.isNotEmpty(),
        )
        return Result(library, added, removed)
    }

    /** The merged titles whose files are kept only because their folder could not be read. */
    private fun stillAbsorbed(
        old: List<AbsorbedTitle>?,
        recognized: Set<String>,
        failed: List<String>,
    ): List<AbsorbedTitle> = old.orEmpty().filter { it.key !in recognized }.mapNotNull { title ->
        val paths = title.paths.filter { isUnder(it, failed) }
        if (paths.isEmpty()) null else title.copy(paths = paths)
    }

    private fun ScannedFile.toRef() = FileRef(path, size, modifiedMs)

    /** The main title and the alternatives without repetitions (the main title is not included among the alternatives). */
    private fun mergeTitles(main: String, titles: List<String>, alts: List<String>): List<String> =
        (titles + alts).filter { it != main }.distinct()

    private fun normalizePath(p: String): String = p.replace('/', '\\').trim('\\')

    /** SMB is case-insensitive; an empty list of unread folders covers nothing. */
    private fun isUnder(path: String, dirs: List<String>): Boolean {
        if (dirs.isEmpty()) return false
        val p = normalizePath(path)
        return dirs.any { d -> d.isEmpty() || p.equals(d, ignoreCase = true) || p.startsWith("$d\\", ignoreCase = true) }
    }
}
