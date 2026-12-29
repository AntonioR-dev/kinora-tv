package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.source.JellyfinSource
import java.io.IOException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A GET from the server of a source, as [JellyfinSession.request]. */
fun interface JellyfinGet {
    suspend fun get(source: JellyfinSource, path: List<String>, query: Map<String, String>): JellyfinResponse
}

/** A status other than 200, or a 200 whose body is not understood. It carries the status only. */
class JellyfinAnswerException(val code: Int) : IOException("unusable answer") {
    override fun toString() = "JellyfinAnswerException($code)"
}

/*
 * The answers of a server. They hold titles and paths: no data classes, and nothing here is logged. Only what is
 * used is declared, so that the rest (the streams of every file, for one) is not kept.
 */

/** A library of the user, from `/UserViews`. A mixed one has no [collectionType]. */
@Serializable
class JellyfinView(
    @SerialName("Id") val id: String? = null,
    @SerialName("CollectionType") val collectionType: String? = null,
    @SerialName("Name") val name: String? = null,
)

/** Without the list, an answer is not an empty library: it is refused. */
@Serializable
class JellyfinViews(@SerialName("Items") val items: List<JellyfinView>)

/** A page of `/Items`. Without its items or its total it is refused. */
@Serializable
class JellyfinItems(
    @SerialName("Items") val items: List<JellyfinItem>,
    @SerialName("TotalRecordCount") val total: Int,
    @SerialName("StartIndex") val start: Int? = null,
)

/** A movie, a series or an episode. For an episode [index] is its number and [parentIndex] the season. */
@Serializable
class JellyfinItem(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
    /** "Movie", "Series" or "Episode". */
    @SerialName("Type") val type: String? = null,
    @SerialName("OriginalTitle") val originalTitle: String? = null,
    @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("IndexNumber") val index: Int? = null,
    @SerialName("IndexNumberEnd") val indexEnd: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndex: Int? = null,
    @SerialName("DateCreated") val dateCreated: String? = null,
    @SerialName("LocationType") val locationType: String? = null,
    @SerialName("PartCount") val partCount: Int? = null,
    @SerialName("VideoType") val videoType: String? = null,
    @SerialName("ProviderIds") val providerIds: Map<String, String?>? = null,
    @SerialName("MediaSources") val mediaSources: List<JellyfinMediaSource>? = null,
)

/** One version of a title. Its [id] is the item id of that version. */
@Serializable
class JellyfinMediaSource(
    @SerialName("Id") val id: String? = null,
    @SerialName("Path") val path: String? = null,
    @SerialName("Size") val size: Long? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("Protocol") val protocol: String? = null,
    @SerialName("VideoType") val videoType: String? = null,
    @SerialName("IsRemote") val isRemote: Boolean? = null,
    /** "Default", "Grouping" or "Placeholder". */
    @SerialName("Type") val type: String? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
)

/** The answer of `/Items/{id}/PlaybackInfo`: the versions as they are now. Without the list it is refused. */
@Serializable
class JellyfinPlaybackInfo(
    @SerialName("MediaSources") val mediaSources: List<JellyfinMediaSource>,
    @SerialName("PlaySessionId") val playSessionId: String? = null,
)

/** The answer of `/UserItems/{id}/UserData`. Without a position it is refused. */
@Serializable
class JellyfinUserData(
    @SerialName("PlaybackPositionTicks") val positionTicks: Long,
    @SerialName("LastPlayedDate") val lastPlayed: String? = null,
)

/** An item of `/Items` asked for by id, for its position only. */
@Serializable
class JellyfinPositionItem(
    @SerialName("Id") val id: String? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("UserData") val userData: JellyfinUserData? = null,
)

@Serializable
class JellyfinPositionItems(@SerialName("Items") val items: List<JellyfinPositionItem>)

/** The answer of `/MediaSegments/{id}`. Without the list it is refused. */
@Serializable
class JellyfinSegments(@SerialName("Items") val items: List<JellyfinSegment>)

/** A marked stretch of a file. [type] is "Intro", "Outro", "Recap", "Preview", "Commercial" or "Unknown". */
@Serializable
class JellyfinSegment(
    @SerialName("Type") val type: String? = null,
    @SerialName("StartTicks") val startTicks: Long? = null,
    @SerialName("EndTicks") val endTicks: Long? = null,
)

private val jellyfinJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

/** The body of a successful answer. */
internal fun <T> JellyfinResponse.decoded(serializer: DeserializationStrategy<T>): T {
    if (code != 200) throw JellyfinAnswerException(code)
    return try {
        jellyfinJson.decodeFromString(serializer, body)
    } catch (e: IllegalArgumentException) { // SerializationException quotes the body: it is dropped
        throw JellyfinAnswerException(code)
    }
}
