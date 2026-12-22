package it.homecinema.tv.data.local

import it.homecinema.tv.data.smb.SmbPaths
import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/**
 * Lists the folders and videos of one volume. Paths are relative to [volumeRoot], with "/" ("" is the root). Nothing outside
 * the volume is ever listed, whether asked with ".." or reached through a link.
 */
class LocalLister(
    private val volumeRoot: File,
    /** Type, size and date of a file, following links; throws if they cannot be read. */
    private val attributes: (File) -> BasicFileAttributes = {
        Files.readAttributes(it.toPath(), BasicFileAttributes::class.java)
    },
) : RemoteLister {
    /** A folder that cannot be listed throws: it must never look empty. The messages hold no path. */
    @Throws(IOException::class)
    override fun list(path: String): List<RemoteEntry> {
        val root = volumeRoot.canonicalFile
        val folder = resolveInside(root, path) ?: throw IOException("outside the volume")
        val children = folder.listFiles() ?: throw IOException("folder not readable")
        val parent = path.split('/').filter { it.isNotEmpty() }.joinToString("/")
        val atRoot = folder == root
        return children.sortedBy { it.name }.mapNotNull { child ->
            val name = child.name
            if (isHidden(name, atRoot)) return@mapNotNull null
            val info = attributesOf(child) ?: return@mapNotNull null
            val isFolder = info.isDirectory
            if (!isFolder && !SmbPaths.isVideo(name)) return@mapNotNull null
            if (!isSafeTarget(root, folder, child)) return@mapNotNull null
            RemoteEntry(
                name = name,
                path = if (parent.isEmpty()) name else "$parent/$name",
                isFolder = isFolder,
                size = if (isFolder) 0L else info.size(),
                modifiedMs = info.lastModifiedTime().toMillis(),
            )
        }
    }

    /**
     * Null only for what is not there (deleted meanwhile, or a broken link) or whose name cannot be a path. Any other failure throws: on a failing
     * drive `isDirectory` and `length` would just say "no" and 0, and the file would look missing.
     */
    private fun attributesOf(child: File): BasicFileAttributes? = try {
        attributes(child)
    } catch (_: NoSuchFileException) {
        null
    } catch (_: InvalidPathException) {
        null
    } catch (_: IOException) {
        if (!Files.isSymbolicLink(child.toPath())) throw IOException("entry not readable")
        null
    }

    /** Where [child] really is must be inside the volume, not hidden, and not [folder] or above it (a loop). */
    private fun isSafeTarget(root: File, folder: File, child: File): Boolean {
        val target = try {
            child.canonicalFile
        } catch (_: IOException) {
            throw IOException("entry not readable")
        }
        if (!isInside(root, target) || isInside(target, folder)) return false
        val segments = target.path.removePrefix(root.path).split(File.separatorChar).filter { it.isNotEmpty() }
        return segments.withIndex().none { (i, segment) -> isHidden(segment, atRoot = i == 0) }
    }
}

/** [path] under the volume [root], or null if it would be outside it. */
fun resolveInside(root: File, path: String): File? {
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.any { it == "." || it == ".." }) return null
    return try {
        val base = root.canonicalFile
        segments.fold(base) { folder, name -> File(folder, name) }.canonicalFile.takeIf { isInside(base, it) }
    } catch (_: IOException) {
        null
    }
}

/** True if [file] is [folder] or below it; both canonical. */
private fun isInside(folder: File, file: File): Boolean =
    file.path == folder.path || file.path.startsWith(folder.path.trimEnd(File.separatorChar) + File.separatorChar)

/** Names starting with "." or "$" everywhere; the system folders at the root of a volume. */
private fun isHidden(name: String, atRoot: Boolean): Boolean =
    name.startsWith(".") || name.startsWith("$") ||
        (atRoot && (name.equals("Android", ignoreCase = true) || name.equals("LOST.DIR", ignoreCase = true)))
