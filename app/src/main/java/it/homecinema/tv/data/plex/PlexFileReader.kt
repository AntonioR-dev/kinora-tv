package it.homecinema.tv.data.plex

import it.homecinema.tv.data.server.RangeReadException
import it.homecinema.tv.data.server.RangeReader
import it.homecinema.tv.data.server.RangeServer
import it.homecinema.tv.data.server.RangeStream
import it.homecinema.tv.source.PlexSource
import java.io.IOException

/** Reads a file of a Plex server. If its key is no longer known it is asked once with [findAgain]. */
fun plexFileReader(
    session: PlexSession,
    source: PlexSource,
    partKey: String,
    findAgain: suspend () -> String?,
): RangeReader = RangeReader(PlexRangeServer(session, source, partKey, findAgain))

private class PlexRangeServer(
    private val session: PlexSession,
    private val source: PlexSource,
    partKey: String,
    private val find: suspend () -> String?,
) : RangeServer {
    @Volatile private var key = partKey

    override suspend fun open(position: Long, length: Long): RangeStream {
        val stream = session.stream(source, key, position, length)
        return RangeStream(
            stream.code, stream.contentRange, stream.contentLength, stream.input, stream::cancel, stream::close,
        )
    }

    override fun drop() = session.drop(source)

    override suspend fun findAgain(): Boolean {
        key = find() ?: return false
        return true
    }

    // Anything else is the accounts file.
    override fun reasonOf(error: IOException): RangeReadException.Reason = when ((error as? PlexException)?.kind) {
        PlexException.Kind.NETWORK, PlexException.Kind.NO_SERVER -> RangeReadException.Reason.NETWORK
        PlexException.Kind.UNAUTHORIZED, PlexException.Kind.RENEWAL_FAILED -> RangeReadException.Reason.UNAUTHORIZED
        else -> RangeReadException.Reason.OTHER
    }
}
