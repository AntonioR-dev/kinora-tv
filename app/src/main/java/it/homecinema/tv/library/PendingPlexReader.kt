package it.homecinema.tv.library

import it.homecinema.tv.R
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SourceUnavailable

/** Stands in until Plex libraries can be read: every reading fails, so a saved library stays as it is. */
internal object PendingPlexReader : LibraryReader {
    private val NOT_READABLE = SourceProblem(SourceProblem.Kind.OTHER, R.string.error_generic)

    override suspend fun read(source: LibrarySource, previous: Library?, onProgress: (Int) -> Unit): ReadResult =
        throw SourceUnavailable(NOT_READABLE)

    override fun problem(source: LibrarySource, error: Throwable): SourceProblem = NOT_READABLE
}
