package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.data.server.ReportDetails
import it.homecinema.tv.source.JellyfinSource
import kotlin.coroutines.cancellation.CancellationException

/**
 * One version of a title as the server has it now. [id] is its item id: the file is asked for by it. [reports] is
 * what reports of its playback need; null where none may be sent. [durationMs] is 0 if unknown; [versionIds] are
 * those of every version of the item.
 */
class JellyfinFile(
    val id: String,
    val size: Long?,
    val reports: ReportDetails? = null,
    val durationMs: Long = 0L,
    val versionIds: List<String> = emptyList(),
) {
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
        val info = response.decoded(JellyfinPlaybackInfo.serializer())
        val version = info.mediaSources.firstOrNull { it.id == versionId } ?: return null
        // Of a title whose duration it does not know, the server takes any report as "played". Reports name the
        // item too: its own version has to be there with a duration as well.
        val own = info.mediaSources.firstOrNull { it.id == itemId }
        val timed = listOf(version, own).all { (it?.runTimeTicks ?: 0) > 0 }
        return JellyfinFile(
            versionId,
            version.size,
            ReportDetails(versionId, info.playSessionId).takeIf { timed },
            durationMs = (version.runTimeTicks ?: 0) / 10_000,
            versionIds = info.mediaSources.mapNotNull { it.id },
        )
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
