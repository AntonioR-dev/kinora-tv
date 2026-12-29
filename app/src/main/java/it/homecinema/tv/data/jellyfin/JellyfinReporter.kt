package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.ReportState
import it.homecinema.tv.data.server.ServerReportSink
import it.homecinema.tv.data.server.versionsOf
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.source.JellyfinSource
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.user.model.MediaRef
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The item behind a library path, `jellyfin/<itemId>/<mediaSourceId>/<file name>`. */
fun jellyfinItemId(path: String): String? {
    val parts = path.split('/')
    if (parts.size < 4 || parts[0] != "jellyfin") return null
    // An id of dots would change the path of the request.
    return parts[1].takeIf { it.isNotBlank() && it != "." && it != ".." }
}

/** The items of the server behind [refs]: those of every version of each movie or episode. */
fun jellyfinItemIds(library: Library, refs: List<MediaRef>): List<String> =
    versionsOf(library, refs).mapNotNull { jellyfinItemId(it.path) }.distinct()

/** The ids of the server a position of [refs] may be saved under: the items and every version of them. */
fun jellyfinPositionIds(library: Library, refs: List<MediaRef>): List<String> =
    versionsOf(library, refs).flatMap { positionIdsOf(it.path) }.distinct()

/** The ids of the server behind one library path: the item and the version. */
internal fun positionIdsOf(path: String): List<String> {
    val parts = path.split('/')
    fun isId(id: String) = id.isNotBlank() && id != "." && id != ".."
    // The first is the item's, without which there is none.
    if (parts.size < 4 || parts[0] != "jellyfin" || !isId(parts[1])) return emptyList()
    return listOf(parts[1], parts[2]).filter(::isId)
}

/** A request to the server of a source, giving its status. It may throw. */
fun interface JellyfinSend {
    /** [once]: not repeated, and the connection that playback is using is left as it is. */
    suspend fun send(
        source: JellyfinSource,
        path: List<String>,
        method: JellyfinMethod,
        json: String?,
        once: Boolean,
    ): Int
}

/** Sends through [session]. What is not sent once is repeated once if the server cannot be reached. */
class JellyfinSessionSend(private val session: () -> JellyfinSession) : JellyfinSend {
    override suspend fun send(
        source: JellyfinSource,
        path: List<String>,
        method: JellyfinMethod,
        json: String?,
        once: Boolean,
    ): Int = if (once) {
        session().requestOnce(source, path, method, json).code
    } else {
        session().request(source, path, method = method, json = json, brief = true, repeatable = true).code
    }
}

/**
 * Tells a Jellyfin server, through [server]. The start and the progress of a playback are asked for once; its end
 * and the marks are worth a second attempt. OkHttp's own retry on a broken connection can still send a POST again:
 * the worst of it is one play counted twice.
 *
 * A stop without a position would mark the title as played: with no known position it says it failed, which
 * changes nothing on the server.
 */
class JellyfinServerSink(private val server: JellyfinSend) : ServerReportSink {
    override fun itemKeyOf(path: String): String? = jellyfinItemId(path)

    // None are given for a file whose duration the server does not know.
    override val needsDetails = true

    override suspend fun progress(
        source: ServerSource,
        itemKey: String,
        versionKey: String?,
        sessionId: String,
        first: Boolean,
        state: ReportState,
        positionMs: Long,
        durationMs: Long,
    ): Int {
        val stopped = state == ReportState.STOPPED
        val known = positionMs >= 0
        if (!stopped && !known) return NOT_SENT
        val path = when {
            stopped -> listOf("Sessions", "Playing", "Stopped")
            first -> listOf("Sessions", "Playing")
            else -> listOf("Sessions", "Playing", "Progress")
        }
        val body = buildJsonObject {
            put("ItemId", itemKey)
            put("MediaSourceId", versionKey ?: itemKey)
            put("PlaySessionId", sessionId)
            if (known) put("PositionTicks", positionMs * TICKS_PER_MS)
            put("IsPaused", state == ReportState.PAUSED)
            put("PlayMethod", "DirectPlay")
            put("CanSeek", true)
            if (!known) put("Failed", true)
        }
        return server.send(source as JellyfinSource, path, JellyfinMethod.POST, body.toString(), once = !stopped)
    }

    override suspend fun mark(source: ServerSource, itemKey: String, watched: Boolean): Int = server.send(
        source as JellyfinSource,
        listOf("UserPlayedItems", itemKey),
        if (watched) JellyfinMethod.POST else JellyfinMethod.DELETE,
        null,
        once = false,
    )

    // Only the field sent is changed.
    override suspend fun clearPosition(source: ServerSource, itemKey: String): Int = server.send(
        source as JellyfinSource,
        listOf("UserItems", itemKey, "UserData"),
        JellyfinMethod.POST,
        buildJsonObject { put("PlaybackPositionTicks", 0) }.toString(),
        once = false,
    )

    override fun isRefusal(error: Exception): Boolean =
        error is JellyfinException && error.kind == JellyfinException.Kind.SIGN_IN

    private companion object {
        const val TICKS_PER_MS = 10_000L
        const val NOT_SENT = 0
    }
}
