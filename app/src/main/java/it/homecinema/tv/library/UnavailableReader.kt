package it.homecinema.tv.library

import it.homecinema.tv.R
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.source.SourceUnavailable

/**
 * Stands in for a type of server whose libraries cannot be read yet. It fails, so that a saved library is kept:
 * an empty result would replace it.
 */
object UnavailableReader : LibraryReader {
    private val problem = SourceProblem(SourceProblem.Kind.OTHER, R.string.error_generic)

    override suspend fun read(source: LibrarySource, previous: Library?, onProgress: (Int) -> Unit): ReadResult =
        throw SourceUnavailable(problem)

    override fun problem(source: LibrarySource, error: Throwable): SourceProblem = problem
}
