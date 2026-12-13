package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.smb.ExplorerSort
import it.homecinema.tv.data.smb.RawShare
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.isCurrentSource

/** Pure logic of the sign-in and explorer screens (tested on the JVM). */

/** Time after which a listing is given up (error_slow and "Try again"). */
const val LIST_TIMEOUT_MS = 15_000L

/** Request ids: a listing result is applied only if it belongs to the latest request. */
class RequestIds {
    private var last = 0

    fun next(): Int = ++last

    fun isCurrent(id: Int): Boolean = id == last

    /** Invalidates every request in flight. */
    fun invalidate() {
        last++
    }
}

/** What OK on the top button does. */
enum class UseFolderAction {
    /** Nothing saved yet: save without asking. */
    SAVE,

    /** A different folder is saved: ask before replacing it. */
    CONFIRM_REPLACE,

    /** This very folder is already the library folder: nothing to do. */
    NONE,
}

/**
 * [candidate]: what saving the folder on screen would store (null on the share list). The very same
 * folder with the very same login ([SmbServer.sameAs]) is "current"; the same folder with a different login is
 * saved without asking (nothing is replaced, only the credentials).
 */
fun useFolderAction(saved: SmbServer?, candidate: SmbServer?): UseFolderAction = when {
    candidate == null -> UseFolderAction.NONE
    saved == null -> UseFolderAction.SAVE
    isCurrentSource(saved, candidate.host, candidate.share, candidate.folder) ->
        if (saved.sameAs(candidate)) UseFolderAction.NONE else UseFolderAction.SAVE
    else -> UseFolderAction.CONFIRM_REPLACE
}

/** Whether saving [chosen] must rescan: new source, new credentials, or the library is busy or offline. */
fun needsRescan(previous: SmbServer?, chosen: SmbServer, sourceChanged: Boolean, busyOrOffline: Boolean): Boolean =
    previous == null || sourceChanged || !previous.sameAs(chosen) || busyOrOffline

/** Shares in natural order (case-insensitive). */
fun sortedShares(shares: List<RawShare>): List<RawShare> =
    shares.sortedWith { a, b -> ExplorerSort.compare(a.name, b.name) }

/**
 * Index of the row that gets focus when a listing appears: the child we came back from (focus restore),
 * otherwise the first one; null if the list is empty.
 */
fun focusIndex(names: List<String>, previousChild: String?): Int? {
    if (names.isEmpty()) return null
    val i = if (previousChild == null) -1 else names.indexOf(previousChild)
    return if (i >= 0) i else 0
}

/** Typed share name: no slashes around it. Empty = nothing to open. */
fun cleanShareName(input: String): String = input.trim().trim('/', '\\').trim()
