package it.homecinema.tv.library.parse

import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.MediaKind
import it.homecinema.tv.library.model.ParsedName
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.RecognizedEpisode
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.library.model.TopEntry
import java.util.Locale

/**
 * From the saved folder tree to movies and shows (see docs/LIBRARY_PLAN.md §3.1).
 *
 * The kind is decided from the content, not from the name. Logic derived from aos-MediaLib (NOVA):
 * `TvShowFolderMatcher` / `TvShowPathMatcher` and `Movie*Matcher` (see NOTICE).
 */
object FolderClassifier {
    private const val MAX_CONTAINER_LEVEL = 3
    private const val MB = 1024L * 1024L
    private const val GB = 1024L * MB
    private const val SAMPLE_MAX_SIZE = 500 * MB
    private const val EXTRA_MAX_SIZE = 300 * MB

    // Same folders that the walk skips: extra safeguard in case the tree comes from elsewhere.
    private val SKIPPED_DIRS = setOf(
        "sample", "samples", "extra", "extras", "bonus", "featurettes", "trailers",
        "behind the scenes", "\$recycle.bin", "system volume information",
    )

    /**
     * A unit: a file at the root (depth 0, name null) or a folder at depth [depth]
     * (number of folders from the drive/share root down to it, included). The files are the original ones.
     */
    private class ContentUnit(val name: String?, val depth: Int, val files: List<ScannedFile>)

    fun classify(entries: List<TopEntry>, currentYear: Int): List<Recognized> {
        val units = ArrayList<ContentUnit>()
        for (entry in entries) {
            val files = entry.files.filter { isWanted(it) }
            if (files.isEmpty()) continue
            if (entry.isFolder) units += expand(entry.name, 1, files) else units += ContentUnit(null, 0, files)
        }

        val movies = ArrayList<Recognized.Movie>()
        val shows = ArrayList<Recognized.Show>()
        for (unit in units) {
            if (isSeries(unit)) buildShow(unit, currentYear)?.let { shows += it }
            else movies += buildMovies(unit, currentYear)
        }
        return mergeMovies(movies) + mergeShows(shows)
    }

    // ---- units and containers -------------------------------------------------------------------------

    private fun isWanted(f: ScannedFile): Boolean {
        if (f.dirs.any { it.trim().lowercase(Locale.ROOT) in SKIPPED_DIRS }) return false
        if (f.size < SAMPLE_MAX_SIZE && ReleaseTags.hasSampleWord(NameCleaner.stripExtension(f.name))) return false
        return true
    }

    private fun expand(name: String, depth: Int, files: List<ScannedFile>): List<ContentUnit> {
        if (depth <= MAX_CONTAINER_LEVEL && isContainer(name, depth, files)) {
            val groups = LinkedHashMap<String, MutableList<ScannedFile>>()
            for (f in files) groups.getOrPut(f.dirs[depth]) { ArrayList() } += f
            return groups.flatMap { (child, fs) -> expand(child, depth + 1, fs) }
        }
        return listOf(ContentUnit(name, depth, files))
    }

    /**
     * Container: no videos of its own, at least 2 subfolders, none of them a pure season folder or a disc
     * ("Stagione 2" = "Season 2", "S02"). A subfolder with a name before the marker ("Show.S03.1080p") is a
     * show on its own and does not prevent the container. A folder that itself carries the season marker is not one.
     */
    private fun isContainer(name: String, depth: Int, files: List<ScannedFile>): Boolean {
        if (EpisodePatterns.matchSeasonFolder(name) != null) return false
        if (files.any { it.dirs.size <= depth }) return false
        val children = files.map { it.dirs[depth] }.distinct()
        if (children.size < 2) return false
        // CD1 / CD2 / Disc 1 are discs of the same movie, not separate units.
        if (children.any { ReleaseTags.hasDiscToken(it) }) return false
        return children.none { c -> EpisodePatterns.matchSeasonFolder(c).let { it != null && it.show == null } }
    }

    /** A show if: the folder has the season marker, there is a season folder, or a file is an episode. */
    private fun isSeries(unit: ContentUnit): Boolean {
        if (unit.name != null && EpisodePatterns.matchSeasonFolder(unit.name) != null) return true
        return unit.files.any { f ->
            dirsOfUnit(unit, f).any { EpisodePatterns.matchSeasonFolder(it) != null } ||
                EpisodePatterns.matchFile(NameCleaner.stripExtension(f.name)) != null
        }
    }

    /** Folders from the unit (included) down to the file. */
    private fun dirsOfUnit(unit: ContentUnit, f: ScannedFile): List<String> = f.dirs.drop(maxOf(0, unit.depth - 1))

    /** Folders below the unit (unit excluded). */
    private fun relDirs(unit: ContentUnit, f: ScannedFile): List<String> = f.dirs.drop(unit.depth)

    // ---- shows ---------------------------------------------------------------------------------------

    private fun buildShow(unit: ContentUnit, currentYear: Int): Recognized.Show? {
        val folder: ParsedName? = unit.name?.let { MediaNameParser.parseFolder(it, currentYear) }
        val episodes = ArrayList<RecognizedEpisode>()
        val fileTitles = ArrayList<String>()
        val fileYears = ArrayList<Int>()
        var seasonDirYear: Int? = null
        var fileTmdb: Int? = null

        for (f in unit.files) {
            val nameNoExt = NameCleaner.stripExtension(f.name)
            val parsed = MediaNameParser.parseFile(f.name, currentYear)
            val isEpisode = parsed.kind == MediaKind.EPISODE
            if (isEpisode) {
                if (parsed.title.isNotBlank()) fileTitles += parsed.title
                parsed.year?.let { fileYears += it }
            }
            if (fileTmdb == null) fileTmdb = parsed.tmdbId

            // Season folder closest to the file (the unit itself counts).
            var dirMarker: EpisodePatterns.SeasonMarker? = null
            for (d in dirsOfUnit(unit, f).asReversed()) {
                val m = EpisodePatterns.matchSeasonFolder(d)
                if (m != null) {
                    dirMarker = m
                    if (seasonDirYear == null) seasonDirYear = NameCleaner.extractYear(d, currentYear).year
                    break
                }
            }

            val season = (if (isEpisode) parsed.season else null) ?: dirMarker?.season ?: 1
            val episode = if (isEpisode) parsed.episode else if (dirMarker != null) EpisodePatterns.matchEpisodeOnly(nameNoExt) else null
            val end = if (isEpisode) parsed.episodeEnd else null
            episodes += RecognizedEpisode(f, season, episode, end)
        }

        val folderTitle = folder?.title?.takeIf { it.isNotBlank() }
        val title = folderTitle ?: mostFrequent(fileTitles)
            ?: NameCleaner.stripExtension(unit.name ?: unit.files.first().name)
        if (title.isBlank()) return null
        val alt = distinctTitles(fileTitles, exclude = title)
        val year = folder?.year ?: seasonDirYear ?: mostFrequent(fileYears.map { it.toString() })?.toInt()
        val tmdbId = folder?.tmdbId ?: fileTmdb
        val sorted = episodes.sortedWith(
            compareBy<RecognizedEpisode>({ it.season }, { it.episode ?: Int.MAX_VALUE }, { it.file.name.lowercase(Locale.ROOT) }),
        )
        return Recognized.Show(LibraryKeys.show(title, tmdbId), title, year, alt, tmdbId, sorted)
    }

    // ---- movies ----------------------------------------------------------------------------------------

    private fun buildMovies(unit: ContentUnit, currentYear: Int): List<Recognized.Movie> {
        val mains = mainFiles(unit.files)
        if (mains.isEmpty()) return emptyList()
        val folder: ParsedName? = unit.name?.let { MediaNameParser.parseFolder(it, currentYear) }
        val folderTitle = folder?.takeIf { usableTitle(it) }?.title

        if (mains.size == 1) return listOf(singleMovie(unit, mains[0], folder, folderTitle, currentYear))

        val parsed = mains.map { MediaNameParser.parseFile(it.name, currentYear) }
        val sameTitle = parsed.map { TitleFold.fold(it.title) }.distinct().size == 1
        val discs = mains.any { f ->
            ReleaseTags.hasDiscToken(NameCleaner.stripExtension(f.name)) ||
                relDirs(unit, f).any { ReleaseTags.hasDiscToken(it) }
        }
        if (sameTitle && discs) {
            val first = parsed[0]
            val title = folderTitle ?: first.title.ifBlank { fallbackTitle(unit, mains[0]) }
            val alt = distinctTitles(parsed.map { it.title }, exclude = title)
            val year = folder?.year ?: parsed.firstNotNullOfOrNull { it.year }
            val tmdbId = folder?.tmdbId ?: parsed.firstNotNullOfOrNull { it.tmdbId }
            return listOf(Recognized.Movie(LibraryKeys.movie(title, year, tmdbId), title, year, alt, tmdbId, mains))
        }

        // Every file is a movie (collections such as "Ritorno al futuro" = "Back to the Future").
        return mains.mapIndexed { i, f ->
            val p = parsed[i]
            if (isBlankTitle(p.title)) {
                val base = folderTitle ?: fallbackTitle(unit, f)
                val title = "$base (${i + 1})"
                Recognized.Movie("m:path:${f.path}", title, p.year, emptyList(), p.tmdbId, listOf(f))
            } else {
                Recognized.Movie(LibraryKeys.movie(p.title, p.year, p.tmdbId), p.title, p.year, emptyList(), p.tmdbId, listOf(f))
            }
        }
    }

    private fun singleMovie(
        unit: ContentUnit, file: ScannedFile, folder: ParsedName?, folderTitle: String?, currentYear: Int,
    ): Recognized.Movie {
        val p = MediaNameParser.parseFile(file.name, currentYear)
        val title = folderTitle ?: p.title.ifBlank { fallbackTitle(unit, file) }
        val alt = distinctTitles(listOf(p.title), exclude = title)
        val year = folder?.year ?: p.year
        val tmdbId = folder?.tmdbId ?: p.tmdbId
        return Recognized.Movie(LibraryKeys.movie(title, year, tmdbId), title, year, alt, tmdbId, listOf(file))
    }

    /** Main files, sorted by name: without extras (trailers...) and, when a file is above 1 GB, without the files below 300 MB. */
    private fun mainFiles(files: List<ScannedFile>): List<ScannedFile> {
        val hasBig = files.any { it.size > GB }
        return files
            .filter { f ->
                !ReleaseTags.hasExtraWord(NameCleaner.stripExtension(f.name)) && !(hasBig && f.size < EXTRA_MAX_SIZE)
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    /** The folder title is usable if it has at least one letter, or if it has a year ("1917 (2019)"). */
    private fun usableTitle(p: ParsedName): Boolean = p.title.any { it.isLetter() } || (p.title.isNotBlank() && p.year != null)

    /** Blank title (`01.mkv`): no letters and fewer than 3 characters. "300", "1917" are titles. */
    private fun isBlankTitle(t: String): Boolean = t.none { it.isLetter() } && t.length < 3

    private fun fallbackTitle(unit: ContentUnit, f: ScannedFile): String {
        val raw = unit.name ?: NameCleaner.stripExtension(f.name)
        return NameCleaner.normalizeSeparators(raw).ifBlank { raw }
    }

    // ---- utilities and merge by key -----------------------------------------------------------------

    private fun mostFrequent(values: List<String>): String? {
        if (values.isEmpty()) return null
        val counts = LinkedHashMap<String, Int>()
        val firstSeen = HashMap<String, String>()
        for (v in values) {
            val k = TitleFold.fold(v).ifEmpty { v }
            counts[k] = (counts[k] ?: 0) + 1
            firstSeen.putIfAbsent(k, v)
        }
        val best = counts.maxByOrNull { it.value }?.key ?: return null // on a tie the first one wins
        return firstSeen[best]
    }

    /** Titles that are distinct by [TitleFold.fold], non-blank and different from [exclude]. */
    private fun distinctTitles(titles: List<String>, exclude: String): List<String> {
        val seen = hashSetOf(TitleFold.fold(exclude))
        val out = ArrayList<String>()
        for (t in titles) {
            if (t.isBlank()) continue
            if (seen.add(TitleFold.fold(t))) out += t
        }
        return out
    }

    private fun mergeMovies(list: List<Recognized.Movie>): List<Recognized.Movie> {
        val groups = LinkedHashMap<String, MutableList<Recognized.Movie>>()
        for (m in list) groups.getOrPut(m.key) { ArrayList() } += m
        return groups.values.map { g ->
            val first = g[0]
            if (g.size == 1) first
            else Recognized.Movie(
                key = first.key,
                title = first.title,
                year = g.firstNotNullOfOrNull { it.year },
                altTitles = mergeAlt(g.map { it.title } + g.flatMap { it.altTitles }, first.title),
                tmdbId = g.firstNotNullOfOrNull { it.tmdbId },
                files = g.flatMap { it.files }.distinctBy { it.path }.sortedBy { it.name.lowercase(Locale.ROOT) },
            )
        }
    }

    private fun mergeShows(list: List<Recognized.Show>): List<Recognized.Show> {
        val groups = LinkedHashMap<String, MutableList<Recognized.Show>>()
        for (s in list) groups.getOrPut(s.key) { ArrayList() } += s
        return groups.values.map { g ->
            val first = g[0]
            if (g.size == 1) first
            else Recognized.Show(
                key = first.key,
                title = first.title,
                year = g.firstNotNullOfOrNull { it.year },
                altTitles = mergeAlt(g.map { it.title } + g.flatMap { it.altTitles }, first.title),
                tmdbId = g.firstNotNullOfOrNull { it.tmdbId },
                episodes = g.flatMap { it.episodes }.distinctBy { it.file.path }.sortedWith(
                    compareBy<RecognizedEpisode>({ it.season }, { it.episode ?: Int.MAX_VALUE }, { it.file.name.lowercase(Locale.ROOT) }),
                ),
            )
        }
    }

    private fun mergeAlt(titles: List<String>, exclude: String): List<String> = distinctTitles(titles, exclude)
}
