package it.homecinema.tv.profile

import it.homecinema.tv.user.JsonUserStateStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The user state files of the profiles, with their `.tmp` and `.bad` companions. */
class ProfileFiles(private val filesDir: File) {
    private fun filesOf(id: String): List<File> {
        val state = JsonUserStateStore.fileFor(filesDir, id)
        return listOf(state, File(state.path + ".tmp"), File(state.path + ".bad"))
    }

    suspend fun exists(id: String): Boolean = withContext(Dispatchers.IO) { filesOf(id).any { it.exists() } }

    /** Throws if a file is still there afterwards. */
    suspend fun delete(id: String) {
        withContext(Dispatchers.IO) {
            val left = filesOf(id).filter { !it.delete() && it.exists() }
            if (left.isNotEmpty()) throw IOException("Could not delete ${left.size} state files")
        }
    }

    suspend fun names(): List<String> = withContext(Dispatchers.IO) {
        JsonUserStateStore.fileFor(filesDir).parentFile?.list()?.toList().orEmpty()
    }
}
