@file:OptIn(UnstableApi::class)

package it.homecinema.tv.source

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import it.homecinema.tv.R
import it.homecinema.tv.data.local.LocalChapterReader
import it.homecinema.tv.data.local.LocalLister
import it.homecinema.tv.data.local.LocalVolume
import it.homecinema.tv.data.local.LocalVolumes
import it.homecinema.tv.data.local.OpenFileGuard
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.local.currentStorageAccess
import it.homecinema.tv.data.local.resolveInside
import it.homecinema.tv.library.model.ListingTimedOut
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Scanning and playing from a drive or the internal storage. */
class LocalBackend(
    /** The mounted volumes, as they are now. */
    private val volumes: () -> List<LocalVolume>,
    private val access: () -> StorageAccess,
    private val listerFor: (File) -> RemoteLister = { LocalLister(it) },
    /** How long a single read of the drive may take before the scan is given up. */
    private val timeoutMs: Long = READ_TIMEOUT_MS,
) : ScanAccess, MediaAccess {

    constructor(context: Context) : this(
        volumes = LocalVolumes(context)::mounted,
        access = context.applicationContext.let { app -> { currentStorageAccess(app) } },
    )

    override fun lister(source: LibrarySource): RemoteLister {
        val local = local(source)
        val lister = listerFor(bounded { volumeOf(local) }?.root ?: throw SourceUnavailable(DRIVE_MISSING))
        return object : RemoteLister {
            override fun list(path: String): List<RemoteEntry> = try {
                bounded { lister.list(path) }
            } catch (e: ListingTimedOut) {
                throw e
            } catch (e: IOException) {
                // Says why, if the drive or the access has gone.
                ensureAvailable(local)
                throw e
            }
        }
    }

    /** The access first: without it, before API 30, the drive itself cannot be seen. */
    override fun ensureAvailable(source: LibrarySource) {
        val local = local(source)
        if (!access().canRead) throw SourceUnavailable(NO_ACCESS)
        // A drive that does not answer must not leave the scan waiting for ever.
        try {
            val volume = bounded { volumeOf(local) } ?: throw SourceUnavailable(DRIVE_MISSING)
            // A drive pulled out may still be listed as mounted for a moment.
            if (!bounded { resolveInside(volume.root, local.folder)?.isDirectory == true }) {
                throw SourceUnavailable(UNREADABLE)
            }
        } catch (_: ListingTimedOut) {
            throw SourceUnavailable(UNREADABLE)
        }
    }

    /**
     * Runs a read of the drive on a thread of its own: a hung one cannot be interrupted, only left behind, so that the
     * scan can end.
     */
    private fun <T> bounded(read: () -> T): T {
        val result = readers.submit(Callable { read() })
        return try {
            result.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            throw ListingTimedOut()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    override fun accessLevel(source: LibrarySource): StorageAccess = access()

    override fun problem(error: Throwable): SourceProblem =
        if (error is SourceUnavailable) error.reason else UNREADABLE

    override fun media(source: LibrarySource, path: String): PlayableMedia {
        val local = local(source)
        // With the drive gone, or a path outside it, a file that cannot exist: the player reports it on opening.
        val file = volumeOf(local)?.let { resolveInside(it.root, path) } ?: File("/dev/null/unavailable")
        val chapters = OpenFileGuard()
        return PlayableMedia(
            key = mediaKeyOf(local, path),
            uri = Uri.fromFile(file),
            factory = DataSource.Factory { PathlessFileDataSource() },
            readChapters = { LocalChapterReader.readChapters(file, chapters) },
            close = chapters::close,
        )
    }

    private fun local(source: LibrarySource): LocalSource =
        requireNotNull(source as? LocalSource) { "not a local source" }

    private fun volumeOf(source: LocalSource): LocalVolume? = volumes().firstOrNull { it.key == source.volumeId }

    private companion object {
        const val READ_TIMEOUT_MS = 30_000L
        val readers = Executors.newCachedThreadPool { Thread(it, "local-read").apply { isDaemon = true } }

        val DRIVE_MISSING = SourceProblem(SourceProblem.Kind.DRIVE_MISSING, R.string.local_drive_missing)
        val NO_ACCESS = SourceProblem(SourceProblem.Kind.PERMISSION, R.string.local_no_access)
        val UNREADABLE = SourceProblem(SourceProblem.Kind.OTHER, R.string.local_folder_unreadable)
    }
}

/**
 * [FileDataSource] with failures that say why but not where: its exceptions name the file, and the player logs them.
 */
private class PathlessFileDataSource(private val file: FileDataSource = FileDataSource()) : DataSource by file {
    override fun open(dataSpec: DataSpec): Long = pathless { file.open(dataSpec) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = pathless { file.read(buffer, offset, length) }

    private inline fun <T> pathless(block: () -> T): T =
        try {
            block()
        } catch (e: DataSourceException) {
            throw DataSourceException(e.reason)
        }
}
