package it.homecinema.tv.library

import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.Recognized
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.SourceProblem

/**
 * The outcome of one reading of a source: the titles found, the folders that could not be read, and the access the
 * source was read with (null if it has no levels). [leftOut] counts the titles found but not playable.
 */
class ReadResult(
    val recognized: List<Recognized>,
    val failedDirs: List<String>,
    val access: StorageAccess?,
    val leftOut: Int = 0,
)

/** Turns a source into recognized titles. Merging them with the saved library is the repository's job. */
interface LibraryReader {
    /**
     * Reads [source]. [previous] is its saved library. [onProgress] gets the number of folders,
     * or of titles for a server, read so far.
     * Throws if the source cannot be read, or not well enough for the result to be believed.
     */
    suspend fun read(source: LibrarySource, previous: Library?, onProgress: (Int) -> Unit): ReadResult

    /** Translates a failure met while reading [source]. */
    fun problem(source: LibrarySource, error: Throwable): SourceProblem
}
