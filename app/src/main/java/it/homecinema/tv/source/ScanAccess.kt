package it.homecinema.tv.source

import androidx.annotation.StringRes
import it.homecinema.tv.library.model.RemoteLister
import java.io.IOException

/** Why a source could not be read. [message] is what the user is told. */
data class SourceProblem(val kind: Kind, @StringRes val message: Int) {
    enum class Kind {
        /** The computer holding the folder could not be reached or refused. */
        SERVER,

        /** The drive holding the folder is not connected. */
        DRIVE_MISSING,

        /** The system does not let the app read the storage. */
        PERMISSION,

        OTHER,
    }
}

/** Thrown by [ScanAccess.ensureAvailable]. The exception text holds no path or host. */
class SourceUnavailable(val reason: SourceProblem) : IOException("source unavailable: ${reason.kind}")

/** What scanning a library needs from a source. */
interface ScanAccess {
    fun lister(source: LibrarySource): RemoteLister

    /** Blocking; call it on an IO thread. */
    @Throws(SourceUnavailable::class)
    fun ensureAvailable(source: LibrarySource)

    /** Translates a failure of [lister] or [ensureAvailable]. */
    fun problem(error: Throwable): SourceProblem
}
