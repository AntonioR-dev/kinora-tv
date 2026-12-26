package it.homecinema.tv.data.plex

import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.data.server.ServerReportSink
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef

/** The item behind a library path, `plex/<ratingKey>/<partId>/<file name>`. */
fun plexRatingKey(path: String): String? {
    val parts = path.split('/')
    return parts.getOrNull(1)?.takeIf { parts.size >= 4 && parts[0] == "plex" && it.isNotEmpty() }
}

/** The items of the server behind [refs]: every version of each movie or episode, not only the one shown. */
fun plexRatingKeys(library: Library, refs: List<MediaRef>): List<String> {
    val wanted = refs.mapTo(HashSet()) { it.mediaKey }
    val movies = library.movies.filter { MediaKeys.movie(it.key) in wanted }.flatMap { it.files }
    val episodes = library.shows.flatMap { show ->
        show.episodes.filter { MediaKeys.episode(show.key, it.season, it.episode, it.file.path) in wanted }
            .map { it.file }
    }
    return (movies + episodes).mapNotNull { plexRatingKey(it.path) }.distinct()
}

/** Where the reports go. Both return the HTTP status and may throw. */
interface PlexReportSink {
    /** [last]: the end of a playback, worth a second attempt. */
    suspend fun timeline(source: PlexSource, query: Map<String, String>, sessionId: String, last: Boolean): Int

    suspend fun mark(source: PlexSource, ratingKey: String, watched: Boolean): Int
}

class PlexSessionSink(private val session: () -> PlexSession) : PlexReportSink {
    override suspend fun timeline(source: PlexSource, query: Map<String, String>, sessionId: String, last: Boolean): Int {
        val path = listOf(":", "timeline")
        val connections = session()
        return if (last) {
            connections.command(source, PlexMethod.POST, path, query, sessionId).code
        } else {
            connections.commandOnce(source, PlexMethod.POST, path, query, sessionId).code
        }
    }

    override suspend fun mark(source: PlexSource, ratingKey: String, watched: Boolean): Int = session().command(
        source,
        PlexMethod.PUT,
        listOf(":", if (watched) "scrobble" else "unscrobble"),
        mapOf("identifier" to "com.plexapp.plugins.library", "key" to ratingKey),
    ).code
}

/** Tells a Plex server, through [plex]. */
class PlexServerSink(private val plex: PlexReportSink) : ServerReportSink {
    override fun itemKeyOf(path: String): String? = plexRatingKey(path)

    override suspend fun progress(
        source: ServerSource,
        itemKey: String,
        sessionId: String,
        state: ReportState,
        positionMs: Long,
        durationMs: Long,
    ): Int {
        val query = mapOf(
            "ratingKey" to itemKey,
            "key" to "/library/metadata/$itemKey",
            "state" to wireOf(state),
            "time" to positionMs.toString(),
            "duration" to durationMs.toString(),
        )
        return plex.timeline(source as PlexSource, query, sessionId, last = state == ReportState.STOPPED)
    }

    override suspend fun mark(source: ServerSource, itemKey: String, watched: Boolean): Int =
        plex.mark(source as PlexSource, itemKey, watched)

    override fun isRefusal(error: Exception): Boolean =
        error is PlexException && error.kind == PlexException.Kind.UNAUTHORIZED

    private fun wireOf(state: ReportState): String = when (state) {
        ReportState.PLAYING -> "playing"
        ReportState.PAUSED -> "paused"
        ReportState.STOPPED -> "stopped"
    }
}
