package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.source.JellyfinSource
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads where the profile's user left a title, from `/UserItems/{id}/UserData`, `/Items` or `/UserItems/Resume`.
 * [server] asks once: a playback is waiting, or what is read is worth less than the one going on.
 */
class JellyfinPositions(
    private val server: JellyfinGet,
    private val timeoutMs: Long = TIMEOUT_MS,
    private val listTimeoutMs: Long = LIST_TIMEOUT_MS,
) {
    private class Answer(val id: String, val position: ServerPosition?, val gone: Boolean = false)

    /**
     * The position saved last among those of the item [itemId], of the version [versionId] and of [others]; of two
     * with the same date, one that is not the item's. Null if the reading failed or took too long. One of [others]
     * that the server does not have is left out.
     */
    suspend fun read(source: JellyfinSource, itemId: String, versionId: String, others: List<String>): ServerPosition? {
        val needed = setOf(itemId, versionId)
        val ids = (listOf(itemId, versionId) + others).distinct().filter(::isId)
        val answers = withTimeoutOrNull(timeoutMs) {
            coroutineScope { ids.map { async { ask(source, it) } }.awaitAll() }
        } ?: return null
        if (answers.any { it.position == null && (!it.gone || it.id in needed) }) return null
        return newest(answers.mapNotNull { a -> a.position?.let { a.id to it } }, itemId)
    }

    /**
     * As [read] for many [titles] at once, from `/Items`, by their key. A title with an id the server does not give
     * with its user data, or whose duration it does not know, is left out; so are those of a request that failed or
     * was not answered in time.
     */
    suspend fun readMany(source: JellyfinSource, titles: List<PositionTitle>): Map<String, SeenPosition> {
        val answered = HashMap<String, JellyfinPositionItem>()
        val ids = titles.flatMap { it.ids }.distinct().filter(::isId)
        withTimeoutOrNull(listTimeoutMs) {
            for (chunk in ids.chunked(CHUNK)) askMany(source, chunk).forEach { item -> item.id?.let { answered[it] = item } }
        }
        return buildMap {
            for (title in titles) {
                val own = (listOf(title.itemId, title.versionId) + title.ids).distinct().filter(::isId)
                val data = own.mapNotNull { id -> answered[id]?.userData?.let { id to it } }
                if (data.size != own.size) continue
                if (listOf(title.itemId, title.versionId).any { (answered[it]?.runTimeTicks ?: 0) <= 0 }) continue
                val position = newest(data.map { (id, d) -> id to positionOf(d) }, title.itemId)
                put(title.key, SeenPosition(position, answered.getValue(title.versionId).runTimeTicks!! / TICKS_PER_MS))
            }
        }
    }

    /**
     * What the server has to resume in the chosen libraries, by the server's id: that of the item, or of the version
     * played. The libraries are read one after the other. An item without a duration is left out. Null if a request
     * failed or all of them took too long: a part of the list would look like the whole of it.
     */
    suspend fun resumable(source: JellyfinSource): Map<String, SeenPosition>? = try {
        withTimeoutOrNull(listTimeoutMs) {
            buildMap {
                for (section in source.sections.sorted()) {
                    val query = mapOf(
                        "parentId" to section,
                        "includeItemTypes" to "Movie,Episode",
                        "enableUserData" to "true",
                        "enableImages" to "false",
                        "enableTotalRecordCount" to "false",
                        "limit" to RESUME_LIMIT.toString(),
                    )
                    val items = server.get(source, listOf("UserItems", "Resume"), query)
                        .decoded(JellyfinPositionItems.serializer()).items
                    for (item in items) {
                        val id = item.id ?: continue
                        val data = item.userData ?: continue
                        val durationMs = (item.runTimeTicks ?: 0L) / TICKS_PER_MS
                        if (durationMs > 0) put(id, SeenPosition(positionOf(data), durationMs))
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun askMany(source: JellyfinSource, ids: List<String>): List<JellyfinPositionItem> = try {
        val query = mapOf(
            "ids" to ids.joinToString(","),
            "enableUserData" to "true",
            "enableImages" to "false",
            "collapseBoxSetItems" to "false",
        )
        server.get(source, listOf("Items"), query).decoded(JellyfinPositionItems.serializer()).items
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /** Of the positions to resume, the one saved last; of two with the same date, one that is not the item's. */
    private fun newest(positions: List<Pair<String, ServerPosition>>, itemId: String): ServerPosition =
        positions.filter { it.second.positionMs > 0 }
            .maxWithOrNull(
                compareBy<Pair<String, ServerPosition>> { it.second.playedAtMs ?: Long.MIN_VALUE }
                    .thenBy { it.first != itemId },
            )
            ?.second ?: ServerPosition(0L, null)

    private fun positionOf(data: JellyfinUserData) =
        ServerPosition(data.positionTicks / TICKS_PER_MS, millisOf(data.lastPlayed))

    private suspend fun ask(source: JellyfinSource, id: String): Answer = try {
        val response = server.get(source, listOf("UserItems", id, "UserData"), emptyMap())
        if (response.code == 404) {
            Answer(id, null, gone = true)
        } else {
            Answer(id, positionOf(response.decoded(JellyfinUserData.serializer())))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Answer(id, null)
    }

    /** An id of dots would change the path of the request. */
    private fun isId(id: String) = id.isNotBlank() && id != "." && id != ".."

    private companion object {
        const val TIMEOUT_MS = 3_000L
        const val LIST_TIMEOUT_MS = 10_000L
        /** Titles asked for in one request: the answer stays short of the limit of a brief one. */
        const val CHUNK = 25
        /** Titles to resume asked for in one library, for the same reason. */
        const val RESUME_LIMIT = 25
        const val TICKS_PER_MS = 10_000L
    }
}

/** A date of the server, which may come without its zone: it is then UTC. Null if there is none to read. */
internal fun millisOf(date: String?): Long? {
    if (date == null) return null
    return runCatching { OffsetDateTime.parse(date).toInstant().toEpochMilli() }
        .recoverCatching { LocalDateTime.parse(date).toInstant(ZoneOffset.UTC).toEpochMilli() }
        .getOrNull()
}
