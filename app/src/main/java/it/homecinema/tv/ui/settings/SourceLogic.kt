package it.homecinema.tv.ui.settings

import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.source.SavedSource

/** Labels and focus of the source screens (tested on the JVM). */

/** Name of a network folder: its last folder, or the share for the share's root. */
fun folderName(server: SmbServer): String = server.folder.substringAfterLast('\\').ifEmpty { server.share }

/** Address to display: never the user name, which for a Microsoft account can be an email address. */
fun sourcePath(server: SmbServer): String =
    "smb://" + listOf(server.host, server.share, server.folder.replace('\\', '/'))
        .filter { it.isNotEmpty() }.joinToString("/")

/** A source in one line, as the value of a settings row. */
fun sourceLabel(server: SmbServer): String = "${folderName(server)} · ${server.host}"

/**
 * Row of the source list that gets the focus: the one that was opened (coming back), else the source in use,
 * else the first. [ids].size is the "Add local folder" row, then "Add network folder" and "Add Plex".
 */
fun sourceListFocus(ids: List<String>, openedId: String?, currentId: String?): Int {
    if (openedId == ADD_LOCAL) return ids.size
    if (openedId == ADD_SOURCE) return ids.size + 1
    if (openedId == ADD_PLEX) return ids.size + 2
    val opened = ids.indexOf(openedId)
    if (opened >= 0) return opened
    val current = ids.indexOf(currentId)
    return if (current >= 0) current else 0
}

/** A local folder to display: the volume, then the folders. */
fun localFolderPath(volumeName: String, folder: String): String =
    (listOf(volumeName) + folder.split('/').filter { it.isNotEmpty() }).joinToString(" › ")

/** The name of a source and where it is, as in "Films on PC" (both only for display). */
class FolderPlace(val name: String, val place: String)

/** Where the sign-in takes the login it starts from. */
sealed interface LoginStart {
    /** Nothing saved: the fields are empty apart from the host. */
    data object Empty : LoginStart

    /** The login of the source in use. */
    data object Current : LoginStart

    /** The login of this saved source, still to be read from the registry. */
    data class Saved(val sourceId: String) : LoginStart
}

/**
 * The sign-in for [host] starts from the login of [sourceId] ("Change folder"), else of the source in use, else of
 * any saved folder on that PC. The guest never gets a saved login: with it a folder could be saved, or shares
 * browsed, with somebody else's password.
 */
fun loginStart(
    guest: Boolean,
    host: String,
    sourceId: String?,
    currentId: String?,
    currentHost: String?,
    saved: List<SavedSource>,
): LoginStart {
    if (guest) return LoginStart.Empty
    if (currentHost == host && (sourceId == null || sourceId == currentId)) return LoginStart.Current
    val id = sourceId ?: saved.firstOrNull { it.server?.host == host }?.id
    return if (id == null) LoginStart.Empty else LoginStart.Saved(id)
}

/** Stand for the "Add" rows in [sourceListFocus]; no source id looks like these. */
const val ADD_SOURCE = "+"
const val ADD_LOCAL = "+local"
const val ADD_PLEX = "+plex"

/** The rows of a source's page, in the order they are shown. */
enum class SourceAction { USE, SIGN_IN, LIBRARIES, CHANGE_FOLDER, REPORT, VERIFY, REMOVE, OPEN }

/**
 * [usable]: this version can read the entry. The guest cannot remove. [browsable]: reached from the Network
 * screen, for the source in use, whose folder can then be opened. [plex]: a server, which has no folder to change;
 * its libraries can be chosen, and it can be told what is watched and signed in to again ([signInExpired]), never
 * by the guest.
 */
fun sourceActions(
    usable: Boolean,
    guest: Boolean,
    browsable: Boolean,
    plex: Boolean = false,
    signInExpired: Boolean = false,
): List<SourceAction> = buildList {
    if (usable) {
        add(SourceAction.USE)
        if (plex && !guest && signInExpired) add(SourceAction.SIGN_IN)
        if (plex && !guest) add(SourceAction.LIBRARIES)
        if (!plex) add(SourceAction.CHANGE_FOLDER)
        if (plex && !guest) add(SourceAction.REPORT)
        add(SourceAction.VERIFY)
    }
    if (!guest) add(SourceAction.REMOVE)
    if (usable && browsable) add(SourceAction.OPEN)
}

/**
 * The row with the focus: [last] (the one selected before) if it can still take it, else "Use", or "Change
 * folder" (else the next row) for the source already in use, whose "Use" row is disabled. null if there is no row.
 */
fun sourceActionFocus(actions: List<SourceAction>, inUse: Boolean, last: SourceAction?): SourceAction? = when {
    last != null && last in actions && !(inUse && last == SourceAction.USE) -> last
    inUse && SourceAction.CHANGE_FOLDER in actions -> SourceAction.CHANGE_FOLDER
    else -> actions.firstOrNull { !(inUse && it == SourceAction.USE) }
}

/** What the notice before taking a Plex source says about reporting. */
enum class PlexUseNotice { GUEST, REPORTING, NOT_REPORTING }

fun plexUseNotice(guest: Boolean, reporting: Boolean): PlexUseNotice = when {
    guest -> PlexUseNotice.GUEST
    reporting -> PlexUseNotice.REPORTING
    else -> PlexUseNotice.NOT_REPORTING
}

/** A Plex server in one line: the word "Plex", then the chosen libraries if their names are known. */
fun plexLine(sectionNames: List<String>): String =
    if (sectionNames.isEmpty()) "Plex" else "Plex  ·  " + sectionNames.joinToString(", ")

/** The name of a Plex source. */
fun plexName(serverName: String): String = serverName.ifBlank { "Plex" }

/** True if another saved source signs in with the account of [source]: removing [source] keeps the sign-in. */
fun sharesAccount(source: SavedSource, saved: List<SavedSource>): Boolean {
    val account = source.plex?.accountId ?: return false
    return saved.any { it.id != source.id && it.plex?.accountId == account }
}

/**
 * True if the open network session must be dropped after [removed] is deleted: it was opened with its login, and
 * the source now in use ([current]) does not share it (a running scan or the browser would lose it).
 */
fun dropsSession(session: SmbServer, removed: SmbServer, current: SmbServer?): Boolean =
    session.sameAs(removed) && current?.sameAs(session) != true

/** "A", "A and B", "A, B and C". [and] joins two parts, as in "%1$s and %2$s". */
fun joinNames(names: List<String>, and: String): String = when (names.size) {
    0 -> ""
    1 -> names.single()
    else -> and.format(names.dropLast(1).joinToString(", "), names.last())
}
