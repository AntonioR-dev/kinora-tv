package it.homecinema.tv.library

import android.util.Log
import it.homecinema.tv.R
import it.homecinema.tv.data.jellyfin.JellyfinAnswerException
import it.homecinema.tv.data.jellyfin.JellyfinException
import it.homecinema.tv.data.jellyfin.JellyfinGet
import it.homecinema.tv.data.jellyfin.JellyfinItem
import it.homecinema.tv.data.jellyfin.JellyfinItems
import it.homecinema.tv.data.jellyfin.JellyfinMediaSource
import it.homecinema.tv.data.jellyfin.JellyfinViews
import it.homecinema.tv.data.jellyfin.decoded
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.library.model.RecognizedEpisode
import it.homecinema.tv.library.model.ScannedFile
import it.homecinema.tv.library.model.TitleFold
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SourceUnavailable
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reads the chosen libraries of a Jellyfin server, as [PlexLibraryReader] does for Plex: a list is read whole or the
 * reading fails, and an item that cannot be understood is skipped with its folder `jellyfin/<itemId>` reported as
 * unread, which keeps what was saved of it. Each page is reduced to what is kept as soon as it arrives.
 *
 * A file's path is made up, `jellyfin/<itemId>/<mediaSourceId>/<file name>`: the server's folders are not kept.
 */
class JellyfinLibraryReader(
    private val server: JellyfinGet,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : LibraryReader {
    private val locks = ConcurrentHashMap<String, Mutex>()

    override suspend fun read(source: LibrarySource, previous: Library?, onProgress: (Int) -> Unit): ReadResult {
        val jellyfin = source as? JellyfinSource ?: error("not a Jellyfin source")
        return locks.getOrPut(jellyfin.id) { Mutex() }.withLock {
            withContext(dispatcher) { Reading(jellyfin, onProgress).run() }
        }
    }

    /** Throws unless the server answers with every chosen library. */
    suspend fun check(source: JellyfinSource) {
        withContext(dispatcher) { chosenViews(source) }
    }

    /** Every chosen library, with its type. One that is missing is not an empty one. */
    private suspend fun chosenViews(source: JellyfinSource): List<Pair<String, String>> {
        val listed = server.get(source, listOf("UserViews"), emptyMap()).decoded(JellyfinViews.serializer()).items
        if (source.sections.isEmpty()) throw SourceUnavailable(SECTION_MISSING)
        return source.sections.sorted().map { id ->
            val type = listed.firstOrNull { it.id == id }?.collectionType
            if (type != MOVIES && type != TV_SHOWS) throw SourceUnavailable(SECTION_MISSING)
            id to type
        }
    }

    override fun problem(source: LibrarySource, error: Throwable): SourceProblem = when (error) {
        is SourceUnavailable -> error.reason
        is JellyfinException -> when (error.kind) {
            JellyfinException.Kind.SIGN_IN ->
                SourceProblem(SourceProblem.Kind.SIGN_IN, R.string.jellyfin_sign_in_again)
            // The sign-in is good: a chosen library is no longer open to this user.
            JellyfinException.Kind.NOT_AVAILABLE -> SECTION_MISSING
            JellyfinException.Kind.NETWORK, JellyfinException.Kind.CERTIFICATE, JellyfinException.Kind.TLS,
            JellyfinException.Kind.NOT_PRIVATE, JellyfinException.Kind.NOT_JELLYFIN,
            JellyfinException.Kind.OTHER_SERVER, JellyfinException.Kind.NOT_SECURE,
            -> UNREACHABLE
            JellyfinException.Kind.INVALID_REQUEST -> OTHER_PROBLEM
        }
        // A proxy whose server is down, or a server closed to this address.
        is JellyfinAnswerException -> if (error.code in SERVER_DOWN) UNREACHABLE else OTHER_PROBLEM
        else -> OTHER_PROBLEM
    }

    /** What is kept of one item of a list. */
    private class Entry(
        val id: String,
        val title: String?,
        val originalTitle: String?,
        val year: Int?,
        val tmdbId: Int?,
        val seriesId: String?,
        val season: Int?,
        val number: Int?,
        val numberEnd: Int?,
        val files: List<ScannedFile>,
        /** A version could not be understood: it may be a saved one. */
        val odd: Boolean,
    )

    /** One reading of one source. */
    private inner class Reading(private val source: JellyfinSource, private val onProgress: (Int) -> Unit) {
        private val movies = ArrayList<Recognized.Movie>()
        private val shows = ArrayList<Recognized.Show>()
        private var titles = 0
        private var leftOut = 0
        private val unread = LinkedHashSet<String>()
        private var examined = 0
        private var lost = 0
        private val missingShows = HashSet<String>()

        /** The versions already taken: a server may list one under more than one item. */
        private val versions = HashSet<String>()

        /** Series asked for one by one; null for one the server does not give. */
        private val askedShows = HashMap<String, Entry?>()

        suspend fun run(): ReadResult {
            val t0 = System.nanoTime()
            for ((id, type) in chosenViews(source)) {
                if (type == MOVIES) readMovies(id) else readShows(id)
            }
            if (lost * 2 > examined) bad()
            val recognized = mergeServerMovies(movies) + mergeServerShows(shows)
            log("jellyfin: items=${recognized.size} unread=${unread.size} left_out=$leftOut time_ms=${(System.nanoTime() - t0) / 1_000_000}")
            return ReadResult(recognized, unread.toList(), access = null, leftOut = leftOut)
        }

        private suspend fun readMovies(view: String) {
            for (entry in list(view, MOVIE)) {
                count(entry)
                val files = untaken(entry)
                if (files.isEmpty()) continue
                val title = entry.title ?: files.first().name.substringBeforeLast('.')
                val key = if (entry.tmdbId == null && TitleFold.fold(title).isEmpty()) {
                    "m:path:${entry.id}"
                } else {
                    LibraryKeys.movie(title, entry.year, entry.tmdbId)
                }
                movies += Recognized.Movie(
                    key, title, entry.year, altTitlesOf(entry, title), entry.tmdbId, files,
                )
            }
        }

        private suspend fun readShows(view: String) {
            val listed = ArrayList(list(view, SERIES))
            val ids = listed.mapTo(HashSet()) { it.id }
            val found = list(view, EPISODE)
            // A series merged from several folders is listed under one id, while episodes may name another.
            for (id in found.mapNotNullTo(LinkedHashSet()) { it.seriesId }) {
                if (id in ids) continue
                val series = askedShow(id) ?: continue
                listed += series
                ids += id
            }
            val episodes = HashMap<String, MutableList<RecognizedEpisode>>()
            for (entry in found) {
                val show = entry.seriesId?.takeIf { it in ids }
                if (show == null) {
                    skipOrphan(entry)
                    continue
                }
                count(entry)
                for (file in untaken(entry)) {
                    episodes.getOrPut(show) { ArrayList() } +=
                        RecognizedEpisode(file, entry.season ?: 1, entry.number, entry.numberEnd)
                }
            }
            for (entry in listed) {
                val own = episodes[entry.id] ?: continue
                val title = entry.title ?: own.first().file.name.substringBeforeLast('.')
                // The series' id: an episode's own id is never used.
                val key = if (entry.tmdbId == null && TitleFold.fold(title).isEmpty()) {
                    "s:path:${entry.id}"
                } else {
                    LibraryKeys.show(title, entry.tmdbId)
                }
                shows += Recognized.Show(key, title, entry.year, altTitlesOf(entry, title), entry.tmdbId, own)
            }
        }

        private fun untaken(entry: Entry): List<ScannedFile> =
            entry.files.filter { versions.add(it.path.split('/')[2]) }

        /**
         * The series [id], asked for by itself. Null if the server does not have it or answers with something else,
         * or past [MAX_SERIES_REQUESTS]: its episodes are then orphans. Any other failure fails the reading.
         */
        private suspend fun askedShow(id: String): Entry? {
            if (id in askedShows) return askedShows[id]
            // An id of dots would change the path of the request.
            if (!isSegment(id) || id == "." || id == ".." || askedShows.size >= MAX_SERIES_REQUESTS) return null
            val response = server.get(source, listOf("Items", id), emptyMap())
            val series = if (response.code == 404) {
                null
            } else {
                try {
                    response.decoded(JellyfinItem.serializer())
                        .takeIf { it.id == id && (it.type == null || it.type == SERIES) }
                        ?.let { entryOf(it, id, SERIES) }
                } catch (e: JellyfinAnswerException) {
                    if (e.code != 200) throw e
                    null
                }
            }
            askedShows[id] = series
            return series
        }

        /** A movie or an episode: whether it is playable, left out or not understood. */
        private fun count(entry: Entry) {
            examined++
            if (entry.odd) unread += "jellyfin/${entry.id}"
            if (entry.files.isEmpty()) {
                if (entry.odd) lost++ else leftOut++
            }
        }

        /**
         * An episode whose series is not there. A missing series is one odd item, however many episodes it has;
         * an episode that names no series counts by itself.
         */
        private fun skipOrphan(episode: Entry) {
            val show = episode.seriesId
            if (show == null || missingShows.add(show)) {
                examined++
                lost++
            }
            unread += "jellyfin/${episode.id}"
        }

        /** Every item of one type in a library. A library that changes while it is read is read again. */
        private suspend fun list(view: String, type: String): List<Entry> {
            repeat(LIST_ATTEMPTS) {
                val entries = pages(view, type)
                if (entries != null) {
                    // Movies and series are the titles; their episodes are not counted.
                    if (type != EPISODE) titles += entries.size
                    return entries
                }
            }
            bad()
        }

        /**
         * One reading of a list, page by page. The server may return another number of items than asked. Null if
         * the pages do not add up to one total: the list has changed on the way.
         */
        private suspend fun pages(view: String, type: String): List<Entry>? {
            val entries = ArrayList<Entry>()
            val seen = HashSet<String>()
            var total: Int? = null
            var start = 0
            while (true) {
                val page = server.get(source, listOf("Items"), query(view, type, start))
                    .decoded(JellyfinItems.serializer())
                if (page.start != null && page.start != start) bad()
                if (page.total < 0) bad()
                if (total != null && page.total != total) return null
                total = page.total
                for (item in page.items) {
                    val id = item.id?.takeIf(::isSegment) ?: bad()
                    if (!seen.add(id)) return null
                    // A missing episode, should the server list one all the same: there is nothing to keep.
                    if (item.locationType != VIRTUAL) entries += entryOf(item, id, type)
                }
                start += page.items.size
                if (type != EPISODE) onProgress(titles + start)
                if (start == page.total) return entries
                if (start > page.total || page.items.isEmpty()) return null
            }
        }

        private fun query(view: String, type: String, start: Int): Map<String, String> = mapOf(
            "parentId" to view,
            "recursive" to "true",
            "includeItemTypes" to type,
            "collapseBoxSetItems" to "false",
            "excludeLocationTypes" to VIRTUAL,
            "enableUserData" to "false",
            "enableImages" to "false",
            // Names repeat ("Pilot"): the date keeps their order the same from one page to the next.
            "sortBy" to "SortName,DateCreated",
            "fields" to when (type) {
                SERIES -> "ProviderIds,OriginalTitle"
                EPISODE -> "MediaSources,DateCreated"
                else -> "ProviderIds,MediaSources,OriginalTitle,DateCreated"
            },
            "startIndex" to start.toString(),
            "limit" to PAGE_SIZE.toString(),
        )

        private fun entryOf(item: JellyfinItem, id: String, type: String): Entry {
            val episode = type == EPISODE
            // Without a season the number says nothing: history must not attach to another episode.
            val season = item.parentIndex?.takeIf { episode && it >= 0 } // 0 is the specials
            val number = if (season == null) null else item.index?.takeIf { it >= 0 }
            var odd = false
            val files = ArrayList<ScannedFile>()
            if (type != SERIES) {
                val versions = item.mediaSources.orEmpty()
                // The parts are those of the item's own version: that one cannot be played, the others can.
                val inParts = (item.partCount ?: 1) > 1
                when {
                    versions.isEmpty() -> odd = !inParts
                    else -> {
                        val added = millisOf(item.dateCreated)
                        for (version in versions) {
                            if (inParts && version.id == id) continue
                            if (!isPlayable(version, item.videoType)) continue
                            val sourceId = version.id?.takeIf(::isSegment)
                            if (sourceId == null) {
                                odd = true
                                continue
                            }
                            val name = fileName(version, item.name, sourceId)
                            files += ScannedFile(
                                "jellyfin/$id/$sourceId/$name", name, version.size ?: 0L, added, dirs = emptyList(),
                            )
                        }
                    }
                }
            }
            return Entry(
                id = id,
                title = if (episode) null else item.name?.takeIf { it.isNotBlank() },
                originalTitle = if (episode) null else item.originalTitle?.takeIf { it.isNotBlank() },
                year = if (episode) null else item.year,
                tmdbId = if (episode) null else tmdbIdOf(item),
                seriesId = if (episode) item.seriesId?.takeIf { it.isNotBlank() } else null,
                season = season,
                number = number,
                numberEnd = number?.let { first -> item.indexEnd?.takeIf { it > first } },
                files = files,
                odd = odd,
            )
        }
    }

    /**
     * False for a disc folder, a remote source, a `.strm` or a placeholder. [itemType] is the video type of the item,
     * which is that of its first version only: it counts for a version that says none.
     */
    private fun isPlayable(version: JellyfinMediaSource, itemType: String?): Boolean =
        (version.videoType ?: itemType ?: "VideoFile") == "VideoFile" && version.isRemote != true &&
            (version.protocol == null || version.protocol == "File") && version.type != "Placeholder" &&
            version.path?.endsWith(".strm", ignoreCase = true) != true

    /** The last part of the server's path, or else made from the title and the container. */
    private fun fileName(version: JellyfinMediaSource, title: String?, sourceId: String): String {
        version.path?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }
            ?.let { return it }
        val base = title?.replace('/', ' ')?.replace('\\', ' ')?.takeIf { it.isNotBlank() } ?: sourceId
        val extension = version.container?.substringBefore(',')?.takeIf { it.isNotBlank() && isSegment(it) }
        return if (extension == null) base else "$base.$extension"
    }

    /** An id usable as one segment of a path. */
    private fun isSegment(id: String): Boolean = id.isNotBlank() && '/' !in id && '\\' !in id

    private fun millisOf(date: String?): Long =
        date?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

    private fun altTitlesOf(entry: Entry, title: String): List<String> =
        listOfNotNull(entry.originalTitle?.takeIf { TitleFold.fold(it) != TitleFold.fold(title) })

    private fun tmdbIdOf(item: JellyfinItem): Int? = item.providerIds.orEmpty().entries
        .firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }
        ?.value?.toIntOrNull()?.takeIf { it > 0 }

    private fun bad(): Nothing = throw JellyfinAnswerException(200)

    // android.util.Log is not available in JVM tests: logging must never make anything fail.
    private fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private companion object {
        const val TAG = "FilmLibrary"
        const val PAGE_SIZE = 200
        const val LIST_ATTEMPTS = 3
        /** In one reading: more unlisted series than this is not a matter of merged folders. */
        const val MAX_SERIES_REQUESTS = 100
        const val MOVIES = "movies"
        const val TV_SHOWS = "tvshows"
        const val MOVIE = "Movie"
        const val SERIES = "Series"
        const val EPISODE = "Episode"
        const val VIRTUAL = "Virtual"
        val SERVER_DOWN = setOf(502, 503, 504)
        val OTHER_PROBLEM = SourceProblem(SourceProblem.Kind.OTHER, R.string.error_generic)
        val UNREACHABLE = SourceProblem(SourceProblem.Kind.SERVER, R.string.error_unreachable)
        val SECTION_MISSING = SourceProblem(SourceProblem.Kind.OTHER, R.string.plex_library_missing)
    }
}
