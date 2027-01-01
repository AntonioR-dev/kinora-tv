package it.homecinema.tv.data.plex

import android.util.Log
import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.data.server.ReportDetails
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.source.PlexSource
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** The file as the server has it now. [partKey] changes with the file: read at every playback, never saved. */
class PlexFile(
    val partKey: String,
    val size: Long?,
    internal val mediaIndex: Int,
    /** What the reports of its playback need. */
    val reports: ReportDetails? = null,
    /** Where the server has the item; null if it cannot be told. */
    val seen: SeenPosition? = null,
) {
    override fun toString() = "PlexFile"
}

sealed interface PlexResolved {
    class Ready(val file: PlexFile) : PlexResolved
    class Failed(val failure: PlayFailure) : PlexResolved
}

/** Asks the server for the file behind a library path, `plex/<ratingKey>/<partId>/<file name>`, and for leave to play it. */
class PlexPlayback(private val server: PlexGet) {
    /** [profile] is the client profile of this device, see [plexClientProfile]. */
    suspend fun resolve(source: PlexSource, path: String, profile: String): PlexResolved = try {
        val found = find(source, path)
        when {
            found == null -> PlexResolved.Failed(PlayFailure.GONE)
            !allowed(source, path, found, profile) -> PlexResolved.Failed(PlayFailure.NOT_ALLOWED)
            else -> PlexResolved.Ready(found)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        PlexResolved.Failed(failureOf(e))
    }

    /** The file of [path] as it is now; null if the server no longer has it. */
    suspend fun find(source: PlexSource, path: String): PlexFile? {
        val (ratingKey, partId) = idsOf(path) ?: return null
        val response = server.get(source, listOf("library", "metadata", ratingKey), emptyMap(), null)
        if (response.code == 404) return null
        val media = response.container().items?.firstOrNull { it.ratingKey == ratingKey }?.media.orEmpty()
        media.forEachIndexed { index, version ->
            val part = version.parts?.singleOrNull()
            if (part != null && part.id == partId) {
                val key = part.key ?: return null
                // The id is that of the item: the reporter matches what waits by it. It names its own session.
                return PlexFile(key, part.size, index, ReportDetails(ratingKey, null), seenIn(response, ratingKey))
            }
        }
        return null
    }

    /** From the same answer as the file. One that cannot be read does not stop the playback. */
    private fun seenIn(response: PlexResponse, ratingKey: String): SeenPosition? = try {
        response.positionItems().firstOrNull { it.ratingKey == ratingKey }?.let(::seenOf)
    } catch (e: PlexException) {
        null
    }

    /** False only if the server says no to playing the original file. It is never asked to convert it. */
    private suspend fun allowed(source: PlexSource, path: String, file: PlexFile, profile: String): Boolean {
        val ratingKey = idsOf(path)?.first ?: return false
        val session = UUID.randomUUID().toString()
        val response = server.get(
            source,
            listOf("video", ":", "transcode", "universal", "decision"),
            mapOf(
                "path" to "/library/metadata/$ratingKey",
                "mediaIndex" to file.mediaIndex.toString(),
                "partIndex" to "0",
                "directPlay" to "1",
                "directStream" to "0",
                "protocol" to "http",
                "location" to "lan",
                "subtitles" to "none", // subtitles are drawn by the player: they never call for a conversion
                "hasMDE" to "1",
                "transcodeSessionId" to session,
                "session" to session,
                "X-Plex-Client-Profile-Name" to "Generic",
                "X-Plex-Client-Profile-Extra" to profile,
            ),
            null,
        )
        // Forbidden is a refusal. Otherwise only a decision code says no: an answer that cannot be used (another
        // status, a body not understood, no codes) does not stop playback.
        if (response.code != 200) {
            log("plex decision: http=${response.code}")
            return response.code != 403
        }
        val box = try {
            response.container()
        } catch (e: PlexException) {
            log("plex decision: unreadable")
            return true
        }
        val parts = box.items.orEmpty().flatMap { it.media.orEmpty() }.flatMap { it.parts.orEmpty() }
        val directPlay = box.directPlayDecisionCode
        log("plex decision: general=${box.generalDecisionCode} direct=$directPlay")
        return when {
            directPlay != null -> directPlay == DIRECT_PLAY
            box.generalDecisionCode != null || parts.any { it.decision != null } ->
                box.generalDecisionCode == DIRECT_PLAY || parts.any { it.decision == "directplay" }
            else -> true
        }
    }

    private fun idsOf(path: String): Pair<String, String>? {
        val parts = path.split('/')
        if (parts.size < 4 || parts[0] != "plex" || parts[1].isBlank() || parts[2].isBlank()) return null
        return parts[1] to parts[2]
    }

    // android.util.Log is not available in JVM tests: logging must never make anything fail.
    private fun log(message: String) {
        runCatching { Log.i("FilmPerf", message) }
    }

    private companion object {
        const val DIRECT_PLAY = 1000
    }
}

private fun failureOf(error: Exception): PlayFailure = when ((error as? PlexException)?.kind) {
    PlexException.Kind.NETWORK, PlexException.Kind.NO_SERVER -> PlayFailure.UNREACHABLE
    PlexException.Kind.UNAUTHORIZED -> PlayFailure.SIGN_IN
    else -> PlayFailure.OTHER
}

/** Plex's names of video codecs and the Android types of their decoders. */
private val VIDEO_CODECS = listOf(
    "h264" to "video/avc",
    "hevc" to "video/hevc",
    "mpeg2video" to "video/mpeg2",
    "mpeg4" to "video/mp4v-es",
    "vc1" to "video/wvc1",
    "vp8" to "video/x-vnd.on2.vp8",
    "vp9" to "video/x-vnd.on2.vp9",
    "av1" to "video/av01",
)

private val AUDIO_CODECS = listOf(
    "aac" to "audio/mp4a-latm",
    "ac3" to "audio/ac3",
    "eac3" to "audio/eac3",
    "truehd" to "audio/true-hd",
    "dca" to "audio/vnd.dts",
    "mp2" to "audio/mpeg-L2",
    "mp3" to "audio/mpeg",
    "flac" to "audio/flac",
    "alac" to "audio/alac",
    "opus" to "audio/opus",
    "vorbis" to "audio/vorbis",
)

/** The files Media3 opens, by Plex's names. */
private val CONTAINERS = listOf("mkv", "mp4", "mov", "avi", "mpegts", "mpeg")

/**
 * The `X-Plex-Client-Profile-Extra` that declares what can be played without conversion: the containers of the
 * player, and the codecs for which [video] and [audio] say there is a decoder (asked by Android type). PCM needs
 * none.
 */
fun plexClientProfile(video: (String) -> Boolean, audio: (String) -> Boolean): String {
    val videoCodecs = VIDEO_CODECS.filter { video(it.second) }.joinToString(",") { it.first }
    val audioCodecs = (AUDIO_CODECS.filter { audio(it.second) }.map { it.first } + "pcm").joinToString(",")
    if (videoCodecs.isEmpty()) return ""
    return CONTAINERS.joinToString("+") {
        "add-direct-play-profile(type=videoProfile&container=$it" +
            "&videoCodec=$videoCodecs&audioCodec=$audioCodecs&subtitleCodec=*)"
    }
}
