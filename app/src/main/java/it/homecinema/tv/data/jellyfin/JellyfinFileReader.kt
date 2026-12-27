package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.RangeReadException
import it.homecinema.tv.data.server.RangeReader
import it.homecinema.tv.data.server.RangeServer
import it.homecinema.tv.data.server.RangeStream
import it.homecinema.tv.source.JellyfinSource
import java.io.IOException

/** Reads the file of the version [versionId] of a Jellyfin server. */
fun jellyfinFileReader(session: JellyfinSession, source: JellyfinSource, versionId: String): RangeReader =
    RangeReader(JellyfinRangeServer(session, source, versionId))

private class JellyfinRangeServer(
    private val session: JellyfinSession,
    private val source: JellyfinSource,
    private val versionId: String,
) : RangeServer {
    override suspend fun open(position: Long, length: Long): RangeStream {
        val stream = session.stream(source, versionId, position, length)
        // These say more than "the read failed".
        if (stream.code == 403 || stream.code in SERVER_DOWN) {
            stream.close()
            throw JellyfinAnswerException(stream.code)
        }
        return stream
    }

    override fun drop() = session.drop(source)

    /** The id is what the file is asked by: there is no other key to look up. */
    override suspend fun findAgain(): Boolean = false

    // Anything else is the accounts file.
    override fun reasonOf(error: IOException): RangeReadException.Reason = when (error) {
        is JellyfinException -> when (error.kind) {
            JellyfinException.Kind.SIGN_IN, JellyfinException.Kind.NOT_AVAILABLE ->
                RangeReadException.Reason.UNAUTHORIZED
            JellyfinException.Kind.INVALID_REQUEST -> RangeReadException.Reason.OTHER
            else -> RangeReadException.Reason.NETWORK
        }
        is JellyfinAnswerException -> when (error.code) {
            403 -> RangeReadException.Reason.UNAUTHORIZED
            in SERVER_DOWN -> RangeReadException.Reason.NETWORK
            else -> RangeReadException.Reason.OTHER
        }
        else -> RangeReadException.Reason.OTHER
    }

    private companion object {
        val SERVER_DOWN = setOf(502, 503, 504)
    }
}
