package it.homecinema.tv.data.plex

import it.homecinema.tv.source.PlexSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The part of a list that is asked for. */
class PlexPage(val start: Int, val size: Int)

/** A GET from the server of a source, as [PlexSession.get]. */
fun interface PlexGet {
    suspend fun get(source: PlexSource, path: List<String>, query: Map<String, String>, page: PlexPage?): PlexResponse
}

/*
 * The answers of a server. They hold titles and file names: no data classes, and nothing here is logged.
 */

@Serializable
class PlexContainer(
    val size: Int? = null,
    val totalSize: Int? = null,
    val offset: Int? = null,
    @SerialName("Directory") val directories: List<PlexSection>? = null,
    @SerialName("Metadata") val items: List<PlexItem>? = null,
    /** Of a playback decision; 1000 means direct play. */
    val generalDecisionCode: Int? = null,
    val directPlayDecisionCode: Int? = null,
)

@Serializable
class PlexSection(val key: String? = null, val type: String? = null, val title: String? = null)

/** A movie, a show or an episode. For an episode [index] is its number and [parentIndex] the season. */
@Serializable
class PlexItem(
    val ratingKey: String? = null,
    val grandparentRatingKey: String? = null,
    val title: String? = null,
    val originalTitle: String? = null,
    val year: Int? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val addedAt: Long? = null,
    val updatedAt: Long? = null,
    @SerialName("Guid") val guids: List<PlexGuid>? = null,
    @SerialName("Media") val media: List<PlexMedia>? = null,
)

@Serializable
class PlexGuid(val id: String? = null)

/** One version of a title. */
@Serializable
class PlexMedia(@SerialName("Part") val parts: List<PlexPart>? = null)

@Serializable
class PlexPart(
    val id: String? = null,
    val key: String? = null,
    val file: String? = null,
    val size: Long? = null,
    /** Of a playback decision: "directplay", "transcode"... */
    val decision: String? = null,
)

@Serializable
private class PlexReply(@SerialName("MediaContainer") val container: PlexContainer)

// Lenient: ids are taken as strings or numbers.
private val plexJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

/** The container of a successful answer. Any other status, or an answer not understood, is a [PlexException]. */
internal fun PlexResponse.container(): PlexContainer {
    if (code != 200) throw PlexException(PlexException.Kind.HTTP, code)
    return try {
        plexJson.decodeFromString(PlexReply.serializer(), body).container
    } catch (e: IllegalArgumentException) { // SerializationException quotes the body: it is dropped
        throw PlexException(PlexException.Kind.BAD_RESPONSE)
    }
}
