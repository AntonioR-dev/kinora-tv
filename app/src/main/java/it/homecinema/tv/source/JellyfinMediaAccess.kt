@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import it.homecinema.tv.data.jellyfin.JellyfinMethod
import it.homecinema.tv.data.jellyfin.JellyfinPlayback
import it.homecinema.tv.data.jellyfin.JellyfinPositions
import it.homecinema.tv.data.jellyfin.JellyfinResolved
import it.homecinema.tv.data.jellyfin.JellyfinSegmentReader
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.jellyfin.PositionTitle
import it.homecinema.tv.data.jellyfin.SeenPosition
import it.homecinema.tv.data.jellyfin.ResumeRequest
import it.homecinema.tv.data.jellyfin.jellyfinFileReader
import it.homecinema.tv.data.jellyfin.jellyfinStart
import it.homecinema.tv.segments.ByteReader
import it.homecinema.tv.segments.MkvChapters
import it.homecinema.tv.segments.Segments
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The segments of the version [versionId], asked once: a failure leaves the connection that playback uses as it is.
 */
internal suspend fun serverSegments(session: JellyfinSession, source: JellyfinSource, versionId: String): Segments? =
    JellyfinSegmentReader { from, segments, query ->
        session.requestOnce(from, segments, JellyfinMethod.GET, null, query)
    }.read(source, versionId)

/**
 * Playing from a Jellyfin server. Like [PlexMediaAccess] it asks the server first. [session] is looked up at the
 * first use.
 */
class JellyfinMediaAccess(private val session: () -> JellyfinSession) {
    /**
     * Where the server has the movie whose file Play would open, at [path]; null if it cannot be told, or if Play
     * would not read it. Found as Play finds it.
     */
    suspend fun moviePosition(source: JellyfinSource, path: String, titleIds: List<String>): SeenPosition? =
        withContext(Dispatchers.IO) {
            try {
                withTimeoutOrNull(PAGE_TIMEOUT_MS) {
                    val connections = session()
                    val playback = JellyfinPlayback { from, segments, query -> connections.request(from, segments, query) }
                    val file = (playback.resolve(source, path) as? JellyfinResolved.Ready)?.file
                    if (file?.reports == null) return@withTimeoutOrNull null
                    positionsOf(connections)
                        .read(source, path.split('/')[1], file.id, file.versionIds + titleIds)
                        ?.let { SeenPosition(it, file.durationMs) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    /** As [moviePosition] for the episodes of a season, by mediaKey; those that cannot be told are not there. */
    suspend fun seasonPositions(source: JellyfinSource, titles: List<PositionTitle>): Map<String, SeenPosition> =
        withContext(Dispatchers.IO) {
            try {
                positionsOf(session()).readMany(source, titles)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
        }

    /** What the server has to resume, by its ids; null if it cannot be told. */
    suspend fun resumePositions(source: JellyfinSource): Map<String, SeenPosition>? =
        withContext(Dispatchers.IO) {
            try {
                positionsOf(session()).resumable(source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    private fun positionsOf(connections: JellyfinSession) = JellyfinPositions({ from, segments, query ->
        connections.requestOnce(from, segments, JellyfinMethod.GET, null, query)
    })

    /** [size] is that of the file in the library, used if the server does not say. */
    suspend fun prepare(source: JellyfinSource, path: String, size: Long, resume: ResumeRequest): ServerPrepared =
        withContext(Dispatchers.IO) {
            val connections = session()
            val playback = JellyfinPlayback { from, segments, query -> connections.request(from, segments, query) }
            val file = when (val resolved = playback.resolve(source, path)) {
                is JellyfinResolved.Failed -> return@withContext ServerPrepared.Failed(resolved.failure)
                is JellyfinResolved.Ready -> resolved.file
            }
            val positions = positionsOf(connections)
            // The path has been checked: the server answered for it.
            val start = jellyfinStart(positions, source, path.split('/')[1], file, resume)
            fun reader() = jellyfinFileReader(connections, source, file.id)
            val video = reader()
            val chapters = reader()
            val extension = path.substringAfterLast('.', "").filter { it.isLetterOrDigit() }
            ServerPrepared.Ready(
                PlayableMedia(
                    key = mediaKeyOf(source, path),
                    // Names nothing: the extension tells the player what to try first.
                    uri = "jellyfin://media/file.$extension".toUri(),
                    factory = DataSource.Factory { ServerDataSource(video) },
                    readChapters = {
                        if (!MkvChapters.appliesTo(path)) {
                            emptyList()
                        } else {
                            MkvChapters.read(
                                ByteReader { offset, length -> chapters.readFully(offset, length) },
                                file.size ?: size,
                            )
                        }
                    },
                    close = chapters::close,
                    serverLost = { video.serverLost },
                    reportDetails = start.reports,
                    startMs = start.positionMs,
                    readServerSegments = { withContext(Dispatchers.IO) { serverSegments(connections, source, file.id) } },
                ),
            )
        }

    private companion object {
        const val PAGE_TIMEOUT_MS = 10_000L
    }
}
