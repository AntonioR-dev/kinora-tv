package it.homecinema.tv.library

import android.util.Log
import it.homecinema.tv.R
import it.homecinema.tv.data.plex.PlexException
import it.homecinema.tv.data.plex.PlexGet
import it.homecinema.tv.data.plex.PlexItem
import it.homecinema.tv.data.plex.PlexPage
import it.homecinema.tv.data.plex.container
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.RecognizedEpisode
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SourceUnavailable
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reads the chosen libraries of a Plex server. The server already knows its titles, so nothing is classified.
 * Whatever is missing from the result is removed from the saved library, so a list is read whole or the reading
 * fails. A single item that cannot be understood is skipped and its folder `plex/<ratingKey>` reported as unread,
 * which keeps what was saved of it; if most items are like that, the answers are not understood and it fails.
 *
 * A file's path is made up, `plex/<ratingKey>/<partId>/<file name>`: the server's own paths are not kept.
 */
class PlexLibraryReader(
    private val server: PlexGet,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : LibraryReader {
    private val locks = ConcurrentHashMap<String, Mutex>()

    override suspend fun read(source: LibrarySource, previous: Library?, onProgress: (Int) -> Unit): ReadResult {
        val plex = source as? PlexSource ?: error("not a Plex source")
        return locks.getOrPut(plex.id) { Mutex() }.withLock {
            withContext(dispatcher) { Reading(plex, onProgress).run() }
        }
    }

    /** Throws unless the server answers with every chosen library. */
    suspend fun check(source: PlexSource) {
        withContext(dispatcher) { chosenSections(source) }
    }

    /** Every chosen library, with its type. One that is missing is not an empty one. */
    private suspend fun chosenSections(source: PlexSource): List<Pair<String, String>> {
        val listed = server.get(source, listOf("library", "sections"), emptyMap(), null)
            .container().directories.orEmpty()
        if (source.sections.isEmpty()) throw SourceUnavailable(SECTION_MISSING)
        return source.sections.sorted().map { key ->
            val type = listed.firstOrNull { it.key == key }?.type
            if (type != MOVIE && type != SHOW) throw SourceUnavailable(SECTION_MISSING)
            key to type
        }
    }

    override fun problem(source: LibrarySource, error: Throwable): SourceProblem = when (error) {
        is SourceUnavailable -> error.reason
        // A PlexException is an IOException; a failure of the accounts file is any other one.
        is PlexException -> when (error.kind) {
            PlexException.Kind.UNAUTHORIZED ->
                SourceProblem(SourceProblem.Kind.SIGN_IN, R.string.plex_sign_in_again)
            PlexException.Kind.NO_SERVER, PlexException.Kind.NETWORK, PlexException.Kind.RENEWAL_FAILED ->
                SourceProblem(SourceProblem.Kind.SERVER, R.string.error_unreachable)
            PlexException.Kind.RATE_LIMITED, PlexException.Kind.HTTP,
            PlexException.Kind.BAD_RESPONSE, PlexException.Kind.INVALID_REQUEST,
            -> OTHER_PROBLEM
        }
        else -> OTHER_PROBLEM
    }

    /** One reading of one source. */
    private inner class Reading(private val source: PlexSource, private val onProgress: (Int) -> Unit) {
        private val movies = ArrayList<Recognized.Movie>()
        private val shows = ArrayList<Recognized.Show>()
        private var titles = 0
        private var leftOut = 0
        private val unread = LinkedHashSet<String>()
        private var examined = 0
        private var lost = 0
        private val missingShows = HashSet<String>()

        suspend fun run(): ReadResult {
            val t0 = System.nanoTime()
            for ((key, type) in chosenSections(source)) {
                if (type == MOVIE) readMovies(key) else readShows(key)
            }
            if (lost * 2 > examined) bad()
            val recognized = mergeMovies(movies) + mergeShows(shows)
            log("plex: items=${recognized.size} unread=${unread.size} left_out=$leftOut time_ms=${(System.nanoTime() - t0) / 1_000_000}")
            return ReadResult(recognized, unread.toList(), access = null, leftOut = leftOut)
        }

        private suspend fun readMovies(section: String) {
            for (item in withIds(list(section, MOVIE_TYPE), ::skip)) {
                val files = files(item)
                if (files.isEmpty()) continue
                val title = titleOf(item) ?: files.first().name.substringBeforeLast('.')
                val tmdbId = tmdbIdOf(item)
                val key = if (tmdbId == null && TitleFold.fold(title).isEmpty()) {
                    "m:path:${ratingKeyOf(item)}"
                } else {
                    LibraryKeys.movie(title, item.year, tmdbId)
                }
                movies += Recognized.Movie(key, title, item.year, altTitlesOf(item, title), tmdbId, files)
            }
        }

        private suspend fun readShows(section: String) {
            // A show that cannot be read again is left out here: its episodes are then skipped like any orphan.
            val listed = withIds(list(section, SHOW_TYPE)) {}
            val showKeys = listed.mapTo(HashSet()) { ratingKeyOf(it) }
            val episodes = HashMap<String, MutableList<RecognizedEpisode>>()
            for (item in list(section, EPISODE_TYPE)) {
                val show = item.grandparentRatingKey?.takeIf { it in showKeys }
                if (show == null) {
                    skipOrphan(item)
                    continue
                }
                val season = item.parentIndex?.takeIf { it >= 0 } // 0 is the specials
                // Without a season the number says nothing: history must not attach to another episode.
                val number = if (season == null) null else item.index?.takeIf { it >= 0 }
                for (file in files(item)) {
                    episodes.getOrPut(show) { ArrayList() } += RecognizedEpisode(file, season ?: 1, number, null)
                }
            }
            for (item in listed) {
                val ratingKey = ratingKeyOf(item)
                val own = episodes[ratingKey] ?: continue
                val title = titleOf(item) ?: own.first().file.name.substringBeforeLast('.')
                // The show's id: an episode's own id is never used.
                val tmdbId = tmdbIdOf(item)
                val key = if (tmdbId == null && TitleFold.fold(title).isEmpty()) {
                    "s:path:$ratingKey"
                } else {
                    LibraryKeys.show(title, tmdbId)
                }
                shows += Recognized.Show(key, title, item.year, altTitlesOf(item, title), tmdbId, own)
            }
        }

        /** An item that cannot be read: what was saved of it stays. */
        private fun skip(ratingKey: String) {
            examined++
            lost++
            unread += "plex/$ratingKey"
        }

        /**
         * An episode whose show is not there. A missing show is one odd item, however many episodes it has;
         * an episode that names no show counts by itself.
         */
        private fun skipOrphan(episode: PlexItem) {
            val path = ratingKeyOf(episode)
            val show = episode.grandparentRatingKey
            if (show == null || missingShows.add(show)) skip(path) else unread += "plex/$path"
        }

        /** Every item of one type in a library. A library that changes while it is read is read again. */
        private suspend fun list(section: String, type: Int): List<PlexItem> {
            repeat(LIST_ATTEMPTS) {
                val items = pages(section, type)
                if (items != null) {
                    // Movies and shows are the titles; their episodes are not counted.
                    if (type != EPISODE_TYPE) titles += items.size
                    return items
                }
            }
            bad()
        }

        /**
         * One reading of a list, page by page. The server may return another number of items than asked. Null if
         * the pages do not add up to one total: the list has changed on the way.
         */
        private suspend fun pages(section: String, type: Int): List<PlexItem>? {
            val items = ArrayList<PlexItem>()
            val seen = HashSet<String>()
            val query = buildMap {
                put("type", type.toString())
                if (type != EPISODE_TYPE) put("includeGuids", "1")
            }
            var total: Int? = null
            while (true) {
                val start = items.size
                val box = server.get(
                    source, listOf("library", "sections", section, "all"), query, PlexPage(start, PAGE_SIZE),
                ).container()
                val page = box.items.orEmpty()
                if (box.offset != null && box.offset != start) bad()
                if (box.size != null && box.size != page.size) bad()
                // Without a total, only an answer that ignored the paging is known to be the whole list.
                val says = box.totalSize ?: if (start == 0 && page.size > PAGE_SIZE) page.size else bad()
                if (total != null && says != total) return null
                total = says
                for (item in page) {
                    if (!seen.add(ratingKeyOf(item))) return null
                    items += item
                }
                if (type != EPISODE_TYPE) onProgress(titles + items.size)
                if (items.size == says) return items
                if (items.size > says || page.isEmpty()) return null
            }
        }

        /**
         * A server that lists no external id at all is asked for them item by item, a batch at a time. [onMissing]
         * gets the items it then does not return, which are dropped: without its id a title would change key.
         */
        private suspend fun withIds(items: List<PlexItem>, onMissing: (ratingKey: String) -> Unit): List<PlexItem> {
            if (items.any { !it.guids.isNullOrEmpty() }) return items
            val read = HashMap<String, PlexItem>()
            for (batch in items.map { ratingKeyOf(it) }.chunked(BATCH_SIZE)) {
                val box = server.get(
                    source, listOf("library", "metadata", batch.joinToString(",")), mapOf("includeGuids" to "1"), null,
                ).container()
                for (item in box.items.orEmpty()) read[ratingKeyOf(item)] = item
            }
            return items.mapNotNull { item ->
                val ratingKey = ratingKeyOf(item)
                val again = read[ratingKey]
                if (again == null) onMissing(ratingKey)
                again?.let { item.withGuidsOf(it) }
            }
        }

        /** One file for every version made of a single part. Versions split over several files cannot be played. */
        private fun files(item: PlexItem): List<ScannedFile> {
            val ratingKey = ratingKeyOf(item)
            val added = (item.addedAt ?: item.updatedAt ?: 0L) * 1000
            var odd = item.media.isNullOrEmpty()
            val files = item.media.orEmpty().mapNotNull { version ->
                val parts = version.parts.orEmpty()
                if (parts.size > 1) return@mapNotNull null
                val part = parts.singleOrNull()
                val partId = part?.id?.takeIf(::isSegment)
                if (partId == null) {
                    odd = true
                    return@mapNotNull null
                }
                val name = lastName(part.file) ?: lastName(part.key?.substringBefore('?')) ?: partId
                ScannedFile("plex/$ratingKey/$partId/$name", name, part.size ?: 0L, added, dirs = emptyList())
            }
            examined++
            // A version that cannot be read may be a saved one.
            if (odd) unread += "plex/$ratingKey"
            if (files.isEmpty()) {
                if (odd) lost++ else leftOut++
            }
            return files
        }
    }

    private fun PlexItem.withGuidsOf(other: PlexItem) = PlexItem(
        ratingKey, grandparentRatingKey, title, originalTitle, year, index, parentIndex, addedAt, updatedAt,
        other.guids, media,
    )

    /** Without it an item cannot even be kept: the reading fails. */
    private fun ratingKeyOf(item: PlexItem): String = item.ratingKey?.takeIf(::isSegment) ?: bad()

    /** An id usable as one segment of a path. */
    private fun isSegment(id: String): Boolean = id.isNotBlank() && '/' !in id && '\\' !in id

    private fun lastName(path: String?): String? =
        path?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }

    private fun titleOf(item: PlexItem): String? = item.title?.takeIf { it.isNotBlank() }

    private fun altTitlesOf(item: PlexItem, title: String): List<String> =
        listOfNotNull(item.originalTitle?.takeIf { it.isNotBlank() && TitleFold.fold(it) != TitleFold.fold(title) })

    private fun tmdbIdOf(item: PlexItem): Int? = item.guids.orEmpty().firstNotNullOfOrNull { guid ->
        guid.id?.takeIf { it.startsWith(TMDB) }?.removePrefix(TMDB)?.toIntOrNull()?.takeIf { it > 0 }
    }

    /** An HD and a 4K library hold the same title twice: one title with several versions, ordered as for files. */
    private fun mergeMovies(list: List<Recognized.Movie>): List<Recognized.Movie> =
        list.groupBy { it.key }.values.map { same ->
            val first = same.first()
            first.copy(
                year = same.firstNotNullOfOrNull { it.year },
                altTitles = same.flatMap { listOf(it.title) + it.altTitles }.filter { it != first.title }.distinct(),
                files = same.flatMap { it.files }.distinctBy { it.path }.sortedBy { it.name.lowercase(Locale.ROOT) },
            )
        }

    private fun mergeShows(list: List<Recognized.Show>): List<Recognized.Show> =
        list.groupBy { it.key }.values.map { same ->
            val first = same.first()
            first.copy(
                year = same.firstNotNullOfOrNull { it.year },
                altTitles = same.flatMap { listOf(it.title) + it.altTitles }.filter { it != first.title }.distinct(),
                episodes = same.flatMap { it.episodes }.distinctBy { it.file.path }.sortedWith(
                    compareBy<RecognizedEpisode>(
                        { it.season }, { it.episode ?: Int.MAX_VALUE }, { it.file.name.lowercase(Locale.ROOT) },
                    ),
                ),
            )
        }

    private fun bad(): Nothing = throw PlexException(PlexException.Kind.BAD_RESPONSE)

    // android.util.Log is not available in JVM tests: logging must never make anything fail.
    private fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private companion object {
        const val TAG = "FilmLibrary"
        const val PAGE_SIZE = 200
        const val BATCH_SIZE = 50
        const val LIST_ATTEMPTS = 3
        const val MOVIE = "movie"
        const val SHOW = "show"
        const val MOVIE_TYPE = 1
        const val SHOW_TYPE = 2
        const val EPISODE_TYPE = 4
        const val TMDB = "tmdb://"
        val OTHER_PROBLEM = SourceProblem(SourceProblem.Kind.OTHER, R.string.error_generic)
        val SECTION_MISSING = SourceProblem(SourceProblem.Kind.OTHER, R.string.plex_library_missing)
    }
}
