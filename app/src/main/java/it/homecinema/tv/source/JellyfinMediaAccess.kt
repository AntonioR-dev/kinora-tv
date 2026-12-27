@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import it.homecinema.tv.data.jellyfin.JellyfinPlayback
import it.homecinema.tv.data.jellyfin.JellyfinResolved
import it.homecinema.tv.data.jellyfin.JellyfinSession
import it.homecinema.tv.data.jellyfin.jellyfinFileReader
import it.homecinema.tv.segments.ByteReader
import it.homecinema.tv.segments.MkvChapters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Playing from a Jellyfin server. Like [PlexMediaAccess] it asks the server first. [session] is looked up at the
 * first use. The server is told nothing about what is played.
 */
class JellyfinMediaAccess(private val session: () -> JellyfinSession) {
    /** [size] is that of the file in the library, used if the server does not say. */
    suspend fun prepare(source: JellyfinSource, path: String, size: Long): ServerPrepared =
        withContext(Dispatchers.IO) {
            val connections = session()
            val playback = JellyfinPlayback { from, segments, query -> connections.request(from, segments, query) }
            val file = when (val resolved = playback.resolve(source, path)) {
                is JellyfinResolved.Failed -> return@withContext ServerPrepared.Failed(resolved.failure)
                is JellyfinResolved.Ready -> resolved.file
            }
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
                ),
            )
        }
}
