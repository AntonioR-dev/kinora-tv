@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import it.homecinema.tv.segments.Chapter

/**
 * What the player needs to play one file. [key] is [mediaKeyOf]; [factory] reads [uri].
 * [readChapters] is blocking: call it on an IO thread. [close] closes what [readChapters] has open, from any thread;
 * the player's own reading is closed by releasing the player.
 */
class PlayableMedia(
    val key: String,
    val uri: Uri,
    val factory: DataSource.Factory,
    val readChapters: () -> List<Chapter>,
    val close: () -> Unit = {},
    /** False where "Skip intro" and "Skip recap" are not offered. The end credits are not affected. */
    val skipsIntros: Boolean = true,
    /** Set where the file is on a server: true once reading it has failed because the server cannot be reached. */
    val serverLost: (() -> Boolean)? = null,
)

/** Playing a file of a source. */
interface MediaAccess {
    /** [path] is a file as the source's lister returns it. Opens nothing. */
    fun media(source: LibrarySource, path: String): PlayableMedia
}
