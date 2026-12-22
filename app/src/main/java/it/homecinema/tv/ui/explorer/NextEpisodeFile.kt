package it.homecinema.tv.ui.explorer

import it.homecinema.tv.data.smb.ExplorerSort
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.parse.EpisodePatterns
import it.homecinema.tv.library.parse.NameCleaner
import it.homecinema.tv.library.parse.ReleaseTags

/** The next episode of a file that is not in the library (pure, tested on the JVM). */
class NextFile(val entry: RemoteEntry, val season: Int, val episode: Int)

private const val SAMPLE_MAX_SIZE = 500L * 1024 * 1024

/** [show] as written before the episode marker, compared without punctuation and case. */
private fun showKey(show: String): String = TitleFold.fold(show).ifEmpty { show }

private fun match(name: String): EpisodePatterns.EpisodeMatch? =
    EpisodePatterns.matchFile(NameCleaner.stripExtension(name))

private fun isSample(entry: RemoteEntry): Boolean =
    entry.size < SAMPLE_MAX_SIZE && ReleaseTags.hasSampleWord(NameCleaner.stripExtension(entry.name))

/**
 * The first episode after the file [currentName] among the videos of its folder, gaps skipped; null if there is none or
 * the names do not say clearly: both must be recognised by [EpisodePatterns] as the same show, numbered the same way.
 * There is no alphabetical guessing. Specials (season 0) only follow specials. Of two versions of an episode the
 * largest wins.
 */
fun nextEpisodeFile(currentName: String, folder: List<RemoteEntry>): NextFile? {
    val current = match(currentName) ?: return null
    val show = showKey(current.show)
    val last = current.episodeEnd ?: current.episode
    return folder.asSequence()
        .filter { !it.isFolder && it.name != currentName && !isSample(it) }
        .mapNotNull { entry -> match(entry.name)?.let { entry to it } }
        .filter { (_, m) ->
            showKey(m.show) == show && m.seasonExplicit == current.seasonExplicit &&
                (m.season == 0) == (current.season == 0) &&
                (m.season > current.season || (m.season == current.season && m.episode > last))
        }
        .minWithOrNull(
            Comparator { (a, x), (b, y) ->
                when {
                    x.season != y.season -> x.season.compareTo(y.season)
                    x.episode != y.episode -> x.episode.compareTo(y.episode)
                    a.size != b.size -> b.size.compareTo(a.size)
                    else -> ExplorerSort.compare(a.name, b.name)
                }
            },
        )
        ?.let { (entry, m) -> NextFile(entry, m.season, m.episode) }
}
