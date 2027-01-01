package it.homecinema.tv.data.plex

import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerPosition
import it.homecinema.tv.data.server.ServerStart
import it.homecinema.tv.data.server.serverStart
import it.homecinema.tv.source.PlexSource
import it.homecinema.tv.user.WatchRules
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** Where [item] was left. No offset: nothing to resume. */
internal fun positionOf(item: PlexPositionItem) = ServerPosition(
    (item.viewOffset ?: 0L).coerceAtLeast(0L),
    item.lastViewedAt?.takeIf { it > 0 }?.times(1000),
)

/** As [positionOf], with the duration. Null for a position in a title of unknown duration: it cannot be judged. */
internal fun seenOf(item: PlexPositionItem): SeenPosition? {
    val position = positionOf(item)
    val durationMs = (item.duration ?: 0L).coerceAtLeast(0L)
    return SeenPosition(position, durationMs).takeUnless { position.positionMs > 0 && durationMs == 0L }
}

/** The start of [file] of the item [ratingKey], see [serverStart]. */
suspend fun plexStart(
    positions: PlexPositions,
    source: PlexSource,
    ratingKey: String,
    file: PlexFile,
    request: ResumeRequest,
): ServerStart = serverStart(request, file.reports) {
    file.seen?.let { positions.readOthers(source, it, ratingKey, request.titleIds) }
}

/**
 * Reads where the account left a title, from `/library/metadata/{ids}` and the "continue watching" hubs.
 * [server] asks once: a playback is waiting, or what is read is worth less than the one going on.
 */
class PlexPositions(
    private val server: PlexGet,
    private val timeoutMs: Long = TIMEOUT_MS,
    private val listTimeoutMs: Long = LIST_TIMEOUT_MS,
) {
    private class Answer(val position: ServerPosition?, val gone: Boolean = false)

    /**
     * The position saved last among [own], that of the item [ratingKey] being played, and those of [others], the
     * other items of the title; [own] wins between two of the same date. The duration is that of [own]. Null if the
     * reading failed or took too long, or the position found is in an item of unknown duration. One of [others]
     * that the server does not have is left out.
     */
    suspend fun readOthers(source: PlexSource, own: SeenPosition, ratingKey: String, others: List<String>): SeenPosition? {
        val ids = others.distinct().filter { it != ratingKey && isId(it) }
        if (ids.isEmpty()) return own
        val answers = withTimeoutOrNull(timeoutMs) {
            coroutineScope { ids.map { async { ask(source, it) } }.awaitAll() }
        } ?: return null
        if (answers.any { it.position == null && !it.gone }) return null
        val newest = newest(listOf(own.position) + answers.mapNotNull { it.position }) ?: return own
        return SeenPosition(newest, own.durationMs).takeIf { own.durationMs > 0 }
    }

    /**
     * As [readOthers] for many [titles] at once, by their key. A title with an item the server does not give, or
     * whose duration it does not know, is left out; so are those of a request that failed or was not answered in time.
     */
    suspend fun readMany(source: PlexSource, titles: List<PositionTitle>): Map<String, SeenPosition> {
        val answered = HashMap<String, PlexPositionItem>()
        val ids = titles.flatMap { idsOf(it) }.distinct().filter(::isId)
        withTimeoutOrNull(listTimeoutMs) {
            for (chunk in ids.chunked(CHUNK)) {
                askMany(source, chunk).forEach { item -> item.ratingKey?.let { answered[it] = item } }
            }
        }
        return buildMap {
            for (title in titles) {
                val own = idsOf(title).filter(::isId)
                val items = own.mapNotNull { answered[it] }
                if (items.size != own.size) continue
                val item = answered[title.itemId] ?: continue
                val durationMs = item.duration ?: 0L
                if (durationMs <= 0) continue
                // The item's own comes first: it wins between two of the same date.
                put(title.key, SeenPosition(newest(items.map(::positionOf)) ?: positionOf(item), durationMs))
            }
        }
    }

    /**
     * What the server has to resume in the chosen libraries, by the server's id. The libraries are read one after
     * the other. Left out: what is not a movie or an episode or has no duration, and a position too short for Kinora
     * to save, the next episodes with none included. Null if a request failed or all of them took too long: a part
     * of the list would look like the whole of it.
     */
    suspend fun resumable(source: PlexSource): Map<String, SeenPosition>? = try {
        withTimeoutOrNull(listTimeoutMs) {
            buildMap {
                for (section in source.sections.sorted().filter(::isId)) {
                    val path = listOf("hubs", "sections", section, "continueWatching", "items")
                    for (item in server.get(source, path, emptyMap(), PlexPage(0, RESUME_LIMIT)).positionItems()) {
                        val id = item.ratingKey ?: continue
                        if (item.type != "movie" && item.type != "episode") continue
                        if ((item.duration ?: 0L) <= 0) continue
                        if ((item.viewOffset ?: 0L) < WatchRules.MIN_PROGRESS_MS) continue
                        put(id, seenOf(item) ?: continue)
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun idsOf(title: PositionTitle) = (listOf(title.itemId, title.versionId) + title.ids).distinct()

    /** Of the positions to resume, the one saved last; of two with the same date, the first. */
    private fun newest(positions: List<ServerPosition>): ServerPosition? =
        positions.filter { it.positionMs > 0 }.maxByOrNull { it.playedAtMs ?: Long.MIN_VALUE }

    private suspend fun ask(source: PlexSource, id: String): Answer = try {
        val response = server.get(source, listOf("library", "metadata", id), emptyMap(), null)
        if (response.code == 404) {
            Answer(null, gone = true)
        } else {
            Answer(response.positionItems().firstOrNull { it.ratingKey == id }?.let(::positionOf))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Answer(null)
    }

    private suspend fun askMany(source: PlexSource, ids: List<String>): List<PlexPositionItem> = try {
        server.get(source, listOf("library", "metadata", ids.joinToString(",")), emptyMap(), null).positionItems()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /** An id of dots, or one with a separator, would change what the request asks. */
    private fun isId(id: String) = id.isNotBlank() && id != "." && id != ".." && '/' !in id && ',' !in id

    private companion object {
        const val TIMEOUT_MS = 3_000L
        const val LIST_TIMEOUT_MS = 10_000L
        /** Titles asked for in one request. */
        const val CHUNK = 25
        /** Titles to resume asked for in one library. */
        const val RESUME_LIMIT = 50
    }
}
