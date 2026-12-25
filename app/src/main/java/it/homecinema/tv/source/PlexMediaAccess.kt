@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import android.media.MediaCodecList
import androidx.core.net.toUri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import it.homecinema.tv.data.plex.PlexFileReader
import it.homecinema.tv.data.plex.PlexPlayFailure
import it.homecinema.tv.data.plex.PlexPlayback
import it.homecinema.tv.data.plex.PlexResolved
import it.homecinema.tv.data.plex.PlexSession
import it.homecinema.tv.data.plex.plexClientProfile
import it.homecinema.tv.segments.ByteReader
import it.homecinema.tv.segments.MkvChapters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface PlexPrepared {
    class Ready(val media: PlayableMedia) : PlexPrepared
    class Failed(val failure: PlexPlayFailure) : PlexPrepared
}

/**
 * Playing from a Plex server. Unlike [MediaAccess] it has to ask the server first. [session] is looked up at
 * the first use.
 */
class PlexMediaAccess(private val session: () -> PlexSession) {
    /** [size] is that of the file in the library, used if the server does not say. */
    suspend fun prepare(source: PlexSource, path: String, size: Long): PlexPrepared = withContext(Dispatchers.IO) {
        val connections = session()
        val playback = PlexPlayback { from, segments, query, page -> connections.get(from, segments, query, page) }
        val file = when (val resolved = playback.resolve(source, path, deviceProfile)) {
            is PlexResolved.Failed -> return@withContext PlexPrepared.Failed(resolved.failure)
            is PlexResolved.Ready -> resolved.file
        }
        fun reader() = PlexFileReader(connections, source, file.partKey) { playback.find(source, path)?.partKey }
        val video = reader()
        val chapters = reader()
        val extension = path.substringAfterLast('.', "").filter { it.isLetterOrDigit() }
        PlexPrepared.Ready(
            PlayableMedia(
                key = mediaKeyOf(source, path),
                // Names nothing: the extension tells the player what to try first.
                uri = "plex://media/file.$extension".toUri(),
                factory = DataSource.Factory { PlexDataSource(video) },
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
