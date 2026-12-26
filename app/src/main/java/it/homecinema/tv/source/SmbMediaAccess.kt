@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import it.homecinema.tv.data.smb.SmbChapterReader
import it.homecinema.tv.data.smb.SmbDataSource

/** Playing from a network share. */
class SmbMediaAccess : MediaAccess {
    override fun media(source: LibrarySource, path: String): PlayableMedia = when (source) {
        is SmbSource -> PlayableMedia(
            key = mediaKeyOf(source, path),
            uri = SmbDataSource.uriFor(source.server, path),
            factory = SmbDataSource.Factory(source.server),
            readChapters = { SmbChapterReader.readChapters(source.server, path) },
        )
        is LocalSource, is ServerSource -> error("not a network source")
    }
}
