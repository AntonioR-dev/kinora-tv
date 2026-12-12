package it.homecinema.tv.data.smb

/** Normalization of what the user typed. smbj uses the "\" separator. */
object SmbPaths {
    private val videoExtensions = setOf(
        "mkv", "mp4", "m4v", "avi", "mov", "ts", "m2ts", "mpg", "mpeg", "webm", "wmv",
    )

    fun host(input: String): String =
        input.trim().removePrefix("smb://").trim('/', '\\')
            .substringBefore('/').substringBefore('\\')

    fun folder(input: String): String =
        input.split('/', '\\').map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("\\")

    fun join(folder: String, name: String): String =
        if (folder.isEmpty()) name else "$folder\\$name"

    fun parent(path: String): String = path.substringBeforeLast('\\', "")

    fun isVideo(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in videoExtensions
}
