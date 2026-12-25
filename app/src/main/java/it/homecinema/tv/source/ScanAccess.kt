package it.homecinema.tv.source

import androidx.annotation.StringRes
import it.homecinema.tv.R
import it.homecinema.tv.data.local.StorageAccess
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

        /** The sign-in to the account of the source is missing or no longer accepted. */
        SIGN_IN,

        OTHER,
    }
}

/** Thrown by [ScanAccess.ensureAvailable]. The exception text holds no path or host. */
class SourceUnavailable(val reason: SourceProblem) : IOException("source unavailable: ${reason.kind}")

/** A walk that would see less than the one that built the library: it would drop what it cannot see. */
val ACCESS_REDUCED = SourceProblem(SourceProblem.Kind.PERMISSION, R.string.local_access_reduced)

/** Two listings of a folder that do not agree: neither is believed. */
val UNSTABLE_LISTING = SourceProblem(SourceProblem.Kind.OTHER, R.string.local_folder_unreadable)

/** What scanning a library needs from a source. */
interface ScanAccess {
    fun lister(source: LibrarySource): RemoteLister

    /**
     * Run before a walk, and again after it: a walk during which the source went away is not believed.
     * Blocking; call it on an IO thread.
     */
    @Throws(SourceUnavailable::class)
    fun ensureAvailable(source: LibrarySource)

    /** How much of the source can be read now; null where there is only all or nothing. */
    fun accessLevel(source: LibrarySource): StorageAccess? = null

    /** Translates a failure of [lister] or [ensureAvailable]. */
    fun problem(error: Throwable): SourceProblem
}
