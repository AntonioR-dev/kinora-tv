package it.homecinema.tv.source

import it.homecinema.tv.data.smb.SmbServer
import java.security.MessageDigest
import java.util.Locale

/** Where a library comes from. */
sealed interface LibrarySource {
    /** Identifies the folder; stored inside the saved library. */
    val id: String

    /** True when [other] is this folder, read with the same credentials. */
    fun sameAccess(other: LibrarySource): Boolean
}

/** A source that is a folder of files, read by walking it. */
sealed interface FileTreeSource : LibrarySource {
    /** The library folder, as the source's lister expects it. */
    val rootPath: String
}

/** A folder of a network share. Not a data class: two logins to one folder share the [id] but are not interchangeable. */
class SmbSource(val server: SmbServer) : FileTreeSource {
    override val id: String = sourceIdOf(server)
    override val rootPath: String get() = server.folder

    // SmbServer.sameAs ignores the folder, which the id covers.
    override fun sameAccess(other: LibrarySource): Boolean =
        other is SmbSource && other.id == id && server.sameAs(other.server)
}

/**
 * A folder of a drive or of the internal storage. [volumeId] recognises the volume again; [volumeLabel] is only for
 * display. [folder] is relative to the volume's root, with "/" ("" is the whole volume).
 */
class LocalSource(val volumeId: String, val volumeLabel: String, folder: String) : FileTreeSource {
    val folder: String = folder.split('/').filter { it.isNotEmpty() }.joinToString("/")
    override val id: String = localIdOf(volumeId, this.folder)
    override val rootPath: String get() = folder

    override fun sameAccess(other: LibrarySource): Boolean = other is LocalSource && other.id == id
}

/** The types of server a source can be on; [entryType] is what the registry saves, [label] the product's name. */
enum class ServerType(val entryType: String, val label: String) {
    PLEX(SourceEntry.TYPE_PLEX, "Plex"),
    JELLYFIN(SourceEntry.TYPE_JELLYFIN, "Jellyfin");

    companion object {
        /** Null for an entry that is not of a server, or of a type this version does not know. */
        fun of(entryType: String): ServerType? = entries.firstOrNull { it.entryType == entryType }
    }
}

/**
 * A source whose titles are listed by a server. [serverName] and [sectionNames], the names of the chosen
 * libraries, are only for display; [sections] are the chosen libraries.
 */
sealed interface ServerSource : LibrarySource {
    val type: ServerType
    val serverName: String
    val sections: Set<String>
    val sectionNames: List<String>
}

/**
 * One Plex server as one account sees it, with the libraries chosen on it. It holds no token and no address: those
 * are in [it.homecinema.tv.data.plex.PlexAccountStore].
 */
class PlexSource(
    val machineId: String,
    val accountId: String,
    override val serverName: String,
    sections: Set<String>,
    override val sectionNames: List<String> = emptyList(),
) : ServerSource {
    override val type: ServerType get() = ServerType.PLEX
    override val sections: Set<String> = sections.toSet()
    override val id: String = plexIdOf(machineId, accountId)

    // Tokens are not compared: a renewed one must not cause a rescan.
    override fun sameAccess(other: LibrarySource): Boolean =
        other is PlexSource && other.id == id && other.sections == sections

    override fun toString() = "PlexSource"
}

/**
 * One server as one of its users sees it, with the libraries chosen on it. It holds no token and no address: those
 * are in [it.homecinema.tv.data.jellyfin.JellyfinAccountStore].
 */
class JellyfinSource(
    val serverId: String,
    val userId: String,
    override val serverName: String,
    sections: Set<String>,
    override val sectionNames: List<String> = emptyList(),
) : ServerSource {
    override val type: ServerType get() = ServerType.JELLYFIN
    override val sections: Set<String> = sections.toSet()
    override val id: String = jellyfinIdOf(serverId, userId)

    override fun sameAccess(other: LibrarySource): Boolean =
        other is JellyfinSource && other.id == id && other.sections == sections

    override fun toString() = "JellyfinSource"
}

/** Identifies one file of one source: the same path in two sources gives two keys. Holds the path: never log it. */
fun mediaKeyOf(source: LibrarySource, path: String): String = "${source.id}:$path"

/** SHA-256 of the lowercased "host/share/folder", first 16 hexadecimal characters. Never the user name or the password. */
fun sourceIdOf(server: SmbServer): String {
    val text = "${server.host}/${server.share}/${server.folder}".lowercase(Locale.ROOT)
    return shortHash(text)
}

private val NETWORK_ID = Regex("[0-9a-f]{16}")

/** True if [id] has the form given by [sourceIdOf], which only network sources have. */
fun isNetworkId(id: String): Boolean = NETWORK_ID.matches(id)

/** Starts every id of a local source, and no other. */
const val LOCAL_ID_PREFIX = "l-"

/** "l-" and the first 16 hexadecimal characters of the SHA-256 of "local|volume|folder". */
fun localIdOf(volumeId: String, folder: String): String = LOCAL_ID_PREFIX + shortHash("local|$volumeId|$folder")

/** Starts every id of a Plex source, and no other. */
const val PLEX_ID_PREFIX = "p-"

/** "p-" and the first 16 hexadecimal characters of the SHA-256 of "plex|machine|account". */
fun plexIdOf(machineId: String, accountId: String): String = PLEX_ID_PREFIX + shortHash("plex|$machineId|$accountId")

/** Starts every id of a Jellyfin source, and no other. */
const val JELLYFIN_ID_PREFIX = "j-"

/** "j-" and the first 16 hexadecimal characters of the SHA-256 of "jellyfin|server|user". */
fun jellyfinIdOf(serverId: String, userId: String): String =
    JELLYFIN_ID_PREFIX + shortHash("jellyfin|$serverId|$userId")

private fun shortHash(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val hex = StringBuilder(16)
    for (i in 0 until 8) hex.append("%02x".format(digest[i].toInt() and 0xff))
    return hex.toString()
}
