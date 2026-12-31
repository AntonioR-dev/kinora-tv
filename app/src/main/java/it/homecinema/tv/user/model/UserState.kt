package it.homecinema.tv.user.model

import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
enum class UserMediaType { MOVIE, SHOW, EPISODE }

/**
 * Favorites, watched flags and progress of a profile; saved in `filesDir/user/state-<profileId>.json`,
 * separate from the library (which is reset by "Remove folder").
 */
@Serializable
data class UserState(
    val version: Int = 1,
    val profileId: String = "default",
    /** Key = the item's key in the library (movie or show). */
    val favorites: Map<String, Favorite> = emptyMap(),
    /** Key = mediaKey (see [MediaKeys]). */
    val watched: Map<String, Watched> = emptyMap(),
    /** Key = mediaKey (see [MediaKeys]). */
    val progress: Map<String, Progress> = emptyMap(),
    /**
     * Audio language and subtitles chosen in the player. Key = the item's key in the library (movie or
     * show): for a show the choice applies to all episodes.
     */
    val tracks: Map<String, TrackChoice> = emptyMap(),
    /**
     * Files played outside the library, key = [MediaKeys.file]; never shown on Home. Their track choices are in
     * [tracks] under the same key. Added without a new [version]: an older build ignores it.
     */
    val files: Map<String, FileProgress> = emptyMap(),
    /**
     * Titles this profile does not want to see while browsing, key = the item's key in the library. Added
     * without a new [version]: an older build ignores it.
     */
    val hidden: Map<String, Hidden> = emptyMap(),
)

/**
 * A hidden movie or show. [tmdbId] only of a sure match; [title] and [year] as shown when it was hidden, for a
 * list read with a library that does not have it.
 */
@Serializable
data class Hidden(
    val type: UserMediaType,
    val tmdbId: Int? = null,
    val title: String,
    val year: Int? = null,
    val atMs: Long,
)

/** Where a file outside the library was left. [positionMs] 0 = nothing to resume. */
@Serializable
data class FileProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedMs: Long = 0L,
    val watched: Boolean = false,
)

/**
 * Track choice: [audio] and [text] describe the chosen track (null = no saved choice, the default
 * one stays); [textOff] = subtitles turned off; [textDelayMs] = subtitle delay (positive = later), 0 = in sync.
 */
@Serializable
data class TrackChoice(
    val audio: TrackSpec? = null,
    val text: TrackSpec? = null,
    val textOff: Boolean = false,
    val textDelayMs: Int = 0,
)

/**
 * File-independent description of a track, to find it again in another episode or after a new
 * scan: language (ISO 639, as given by the container), label, channels, format and forced subtitles.
 */
@Serializable
data class TrackSpec(
    val language: String? = null,
    val label: String? = null,
    val channels: Int? = null,
    val mimeType: String? = null,
    val forced: Boolean = false,
)

@Serializable
data class Favorite(val type: UserMediaType, val tmdbId: Int? = null, val atMs: Long)

/** [tmdbId]: of the movie or the show (also for an episode). */
@Serializable
data class Watched(
    val type: UserMediaType,
    val tmdbId: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val atMs: Long,
)

@Serializable
data class Progress(
    val type: UserMediaType,
    val itemKey: String,
    val tmdbId: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val positionMs: Long,
    val durationMs: Long,
    val updatedMs: Long,
)

/** Reference to what is being watched: [mediaKey] for the state, [itemKey] = movie or show in the library. */
data class MediaRef(
    val mediaKey: String,
    val itemKey: String,
    val type: UserMediaType,
    val tmdbId: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

object MediaKeys {
    /** A movie uses its library key. */
    fun movie(itemKey: String): String = itemKey

    /** A file outside the library; [path] is relative to the volume. Holds the path: never log it. */
    fun file(volumeId: String, path: String): String = "$FILE_PREFIX$volumeId:$path"

    const val FILE_PREFIX = "f:"

    /**
     * Numbered episode: `"e:<showKey>#<s>:<e>"` (e.g. `"e:s:tmdb:1399#1:3"`).
     * Episode without a number: `"e:<showKey>#<s>:f<h>"`, where `<h>` is the first 8 lowercase hexadecimal
     * characters of the SHA-1 of the UTF-8 bytes of `filePath.lowercase(Locale.ROOT)`.
     * [filePath] is used only when [episode] is null.
     */
    fun episode(showKey: String, season: Int, episode: Int?, filePath: String): String =
        if (episode != null) "e:$showKey#$season:$episode" else "e:$showKey#$season:f${pathHash(filePath)}"

    /** Show key of an episode mediaKey (`"e:<showKey>#<s>:<e>"`); null if it is not an episode key. */
    fun showKeyOf(mediaKey: String): String? {
        if (!mediaKey.startsWith("e:")) return null
        val hash = mediaKey.lastIndexOf('#')
        if (hash < 3) return null
        return mediaKey.substring(2, hash)
    }

    private fun pathHash(path: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(path.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(8)
        for (i in 0 until 4) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX[b ushr 4]).append(HEX[b and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789abcdef"
}
