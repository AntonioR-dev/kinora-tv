@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import android.media.MediaCodecList
import androidx.core.net.toUri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import it.homecinema.tv.data.plex.PlexPlayback
import it.homecinema.tv.data.plex.PlexPositions
import it.homecinema.tv.data.plex.PlexResolved
import it.homecinema.tv.data.plex.PlexSession
import it.homecinema.tv.data.plex.plexClientProfile
import it.homecinema.tv.data.plex.plexFileReader
import it.homecinema.tv.data.plex.plexRatingKey
import it.homecinema.tv.data.plex.plexStart
import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.segments.ByteReader
import it.homecinema.tv.segments.MkvChapters
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Playing from a Plex server. Unlike [MediaAccess] it has to ask the server first. [session] is looked up at
 * the first use.
 */
class PlexMediaAccess(private val session: () -> PlexSession) {
    /**
     * Where the server has [titles], by their key; those that cannot be told are not there. For the detail pages:
     * it asks for no leave to play.
     */
    suspend fun positions(source: PlexSource, titles: List<PositionTitle>): Map<String, SeenPosition> =
        read(source) { it.readMany(source, titles) } ?: emptyMap()

    /** What the server has to resume, by its ids; null if it cannot be told. */
    suspend fun resumePositions(source: PlexSource): Map<String, SeenPosition>? =
        read(source) { it.resumable(source) }

    private suspend fun <T> read(source: PlexSource, ask: suspend (PlexPositions) -> T): T? =
        withContext(Dispatchers.IO) {
            try {
                val connections = session()
                // Before the timed reading: looking the server up at plex.tv must not use its time.
                connections.connection(source)
                ask(positionsOf(connections))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    private fun positionsOf(connections: PlexSession) = PlexPositions({ from, segments, query, page ->
        connections.getOnce(from, segments, query, page)
    })

    /** [size] is that of the file in the library, used if the server does not say. */
    suspend fun prepare(
        source: PlexSource,
        path: String,
        size: Long,
        resume: ResumeRequest,
    ): ServerPrepared = withContext(Dispatchers.IO) {
        val connections = session()
        val playback = PlexPlayback { from, segments, query, page -> connections.get(from, segments, query, page) }
        val file = when (val resolved = playback.resolve(source, path, deviceProfile)) {
            is PlexResolved.Failed -> return@withContext ServerPrepared.Failed(resolved.failure)
            is PlexResolved.Ready -> resolved.file
        }
        // The path has been checked: the server answered for it.
        val ratingKey = plexRatingKey(path).orEmpty()
        val start = plexStart(positionsOf(connections), source, ratingKey, file, resume)
        fun reader() = plexFileReader(connections, source, file.partKey) { playback.find(source, path)?.partKey }
        val video = reader()
        val chapters = reader()
        val extension = path.substringAfterLast('.', "").filter { it.isLetterOrDigit() }
        ServerPrepared.Ready(
            PlayableMedia(
                key = mediaKeyOf(source, path),
                // Names nothing: the extension tells the player what to try first.
                uri = "plex://media/file.$extension".toUri(),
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
                skipsIntros = false,
                serverLost = { video.serverLost },
                reportDetails = start.reports,
                startMs = start.positionMs,
            ),
        )
    }

    private companion object {
        /** What this device decodes: its own decoders, and for audio also the bundled FFmpeg. */
        val deviceProfile: String by lazy {
            val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filterNot { it.isEncoder }
                .flatMap { it.supportedTypes.toList() }
                .map { it.lowercase() }
                .toSet()
            plexClientProfile(
                video = { it in decoders },
                audio = { it.lowercase() in decoders || runCatching { FfmpegLibrary.supportsFormat(it) }.getOrDefault(false) },
            )
        }
    }
}
