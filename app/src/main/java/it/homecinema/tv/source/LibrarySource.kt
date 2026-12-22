package it.homecinema.tv.source

import it.homecinema.tv.data.smb.SmbServer
import java.security.MessageDigest
import java.util.Locale

/** Where a library comes from. */
sealed interface LibrarySource {
    /** Identifies the folder; stored inside the saved library. */
    val id: String

    /** The library folder, as the source's lister expects it. */
    val rootPath: String

    /** True when [other] is this folder, read with the same credentials. */
    fun sameAccess(other: LibrarySource): Boolean
}

/** A folder of a network share. Not a data class: two logins to one folder share the [id] but are not interchangeable. */
class SmbSource(val server: SmbServer) : LibrarySource {
    override val id: String = sourceIdOf(server)
    override val rootPath: String get() = server.folder

    // SmbServer.sameAs ignores the folder, which the id covers.
    override fun sameAccess(other: LibrarySource): Boolean =
        other is SmbSource && other.id == id && server.sameAs(other.server)
}

/** Identifies one file of one source: the same path in two sources gives two keys. Holds the path: never log it. */
fun mediaKeyOf(source: LibrarySource, path: String): String = "${source.id}:$path"

/** SHA-256 of the lowercased "host/share/folder", first 16 hexadecimal characters. Never the user name or the password. */
fun sourceIdOf(server: SmbServer): String {
    val text = "${server.host}/${server.share}/${server.folder}".lowercase(Locale.ROOT)
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val hex = StringBuilder(16)
    for (i in 0 until 8) hex.append("%02x".format(digest[i].toInt() and 0xff))
    return hex.toString()
}
