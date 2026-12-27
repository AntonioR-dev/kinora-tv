package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.source.JellyfinSource
import kotlin.coroutines.cancellation.CancellationException

/** One version of a title as the server has it now. [id] is its item id: the file is asked for by it. */
class JellyfinFile(val id: String, val size: Long?) {
    override fun toString() = "JellyfinFile"
}

sealed interface JellyfinResolved {
    class Ready(val file: JellyfinFile) : JellyfinResolved
    class Failed(val failure: PlayFailure) : JellyfinResolved
}

/**
 * Asks the server for the version behind a library path, `jellyfin/<itemId>/<mediaSourceId>/<file name>`. No device
 * profile is sent: the original file is played, never a converted one.
 */
class JellyfinPlayback(private val server: JellyfinGet) {
    suspend fun resolve(source: JellyfinSource, path: String): JellyfinResolved = try {
        find(source, path)?.let { JellyfinResolved.Ready(it) } ?: JellyfinResolved.Failed(PlayFailure.GONE)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        JellyfinResolved.Failed(failureOf(e))
    }

    /** The version of [path]; null if the server no longer has it. */
    private suspend fun find(source: JellyfinSource, path: String): JellyfinFile? {
        val parts = path.split('/')
        if (parts.size < 4 || parts[0] != "jellyfin") return null
        val itemId = parts[1]
        val versionId = parts[2]
        if (!isId(itemId) || !isId(versionId)) return null
        val response = server.get(source, listOf("Items", itemId, "PlaybackInfo"), emptyMap())
        if (response.code == 404) return null
        return response.decoded(JellyfinPlaybackInfo.serializer()).mediaSources
            .firstOrNull { it.id == versionId }
            ?.let { JellyfinFile(versionId, it.size) }
    }

    /** An id of dots would change the path of the request. */
    private fun isId(id: String) = id.isNotBlank() && id != "." && id != ".."
}

private fun failureOf(error: Exception): PlayFailure = when (error) {
    is JellyfinException -> when (error.kind) {
        JellyfinException.Kind.SIGN_IN -> PlayFailure.SIGN_IN
        JellyfinException.Kind.NOT_AVAILABLE -> PlayFailure.NOT_ALLOWED
        JellyfinException.Kind.INVALID_REQUEST -> PlayFailure.OTHER
        else -> PlayFailure.UNREACHABLE
    }
    is JellyfinAnswerException -> when (error.code) {
        403 -> PlayFailure.NOT_ALLOWED
        // A proxy whose server is down, or a server closed to this address.
        502, 503, 504 -> PlayFailure.UNREACHABLE
        else -> PlayFailure.OTHER
    }
    else -> PlayFailure.OTHER
}
