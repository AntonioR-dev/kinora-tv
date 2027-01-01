package it.homecinema.tv.data.plex

import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.data.server.ServerReportSink
import it.homecinema.tv.data.server.versionsOf
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.user.model.MediaRef

/** The item behind a library path, `plex/<ratingKey>/<partId>/<file name>`. */
fun plexRatingKey(path: String): String? {
    val parts = path.split('/')
    return parts.getOrNull(1)?.takeIf { parts.size >= 4 && parts[0] == "plex" && it.isNotEmpty() }
}

/** The items of the server behind [refs]: every version of each movie or episode, not only the one shown. */
fun plexRatingKeys(library: Library, refs: List<MediaRef>): List<String> {
    return versionsOf(library, refs).mapNotNull { plexRatingKey(it.path) }.distinct()
}

/** Where the reports go. Both return the HTTP status and may throw. */
interface PlexReportSink {
    /** [last]: the end of a playback, worth a second attempt. */
    suspend fun timeline(source: PlexSource, query: Map<String, String>, sessionId: String, last: Boolean): Int

    suspend fun mark(source: PlexSource, ratingKey: String, watched: Boolean): Int

    /** Where the server has [ratingKey], renewing a stale connection as [mark] does. It throws if the answer does not have the item. */
    suspend fun state(source: PlexSource, ratingKey: String): PlexPositionItem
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

    override suspend fun state(source: PlexSource, ratingKey: String): PlexPositionItem =
        session().get(source, listOf("library", "metadata", ratingKey)).positionItems()
            .firstOrNull { it.ratingKey == ratingKey }
            ?: throw PlexException(PlexException.Kind.BAD_RESPONSE)
}

/** Tells a Plex server, through [plex]. */
class PlexServerSink(private val plex: PlexReportSink) : ServerReportSink {
    override fun itemKeyOf(path: String): String? = plexRatingKey(path)

    /** A playback whose position could not be read is not reported: what the server holds is not overwritten. */
    override val needsDetails = true

    override suspend fun progress(
        source: ServerSource,
        itemKey: String,
        versionKey: String?,
        sessionId: String,
        first: Boolean,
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

    /**
     * The only way to forget a position is `unscrobble`, which forgets the watched mark too: it is sent only for a
     * title that has a position and no mark. If that cannot be read, nothing is sent.
     */
    override suspend fun clearPosition(source: ServerSource, itemKey: String): Int {
        val state = plex.state(source as PlexSource, itemKey)
        if ((state.viewOffset ?: 0L) <= 0 || (state.viewCount ?: 0) > 0) return 200
        return mark(source, itemKey, watched = false)
    }

    override fun isRefusal(error: Exception): Boolean =
        error is PlexException && error.kind == PlexException.Kind.UNAUTHORIZED

    private fun wireOf(state: ReportState): String = when (state) {
        ReportState.PLAYING -> "playing"
        ReportState.PAUSED -> "paused"
        ReportState.STOPPED -> "stopped"
    }
}
