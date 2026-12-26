package it.homecinema.tv.source

import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.library.model.RemoteLister
import it.homecinema.tv.library.scan.SmbRemoteLister
import java.io.IOException

/** Scanning a network share. */
class SmbScanAccess(
    private val listerFor: (SmbServer) -> RemoteLister = ::SmbRemoteLister,
) : ScanAccess {
    override fun lister(source: LibrarySource): RemoteLister = when (source) {
        is SmbSource -> listerFor(source.server)
        is LocalSource, is ServerSource -> error("not a network source")
    }

    /** Nothing to check beforehand: an unreachable share fails when it is listed. */
    override fun ensureAvailable(source: LibrarySource) = Unit

    /** Network and share errors are I/O errors (the lister wraps smbj's unchecked ones); anything else is unexpected. */
    override fun problem(error: Throwable): SourceProblem = when (error) {
        is SourceUnavailable -> error.reason
        else -> SourceProblem(
            kind = if (error is IOException) SourceProblem.Kind.SERVER else SourceProblem.Kind.OTHER,
            message = smbErrorMessage(error),
        )
    }
}
