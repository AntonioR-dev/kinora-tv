package it.homecinema.tv.update

import it.homecinema.tv.library.tmdb.HttpTransport
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl

sealed interface UpdateReply {
    /** The latest release. [hasApk] false: it is still being published. */
    data class Release(val version: AppVersion, val hasApk: Boolean) : UpdateReply

    /** Too many requests from this network. */
    data class Busy(val retryAfterS: Int?) : UpdateReply
    data object Failed : UpdateReply
}

/**
 * Asks GitHub for the latest release: one GET without parameters, identifiers or cookies. Nothing here logs.
 * GitHub's "latest" skips drafts and prereleases.
 */
class UpdateClient(private val transport: HttpTransport) {
    suspend fun latest(): UpdateReply {
        val result = try {
            withTimeoutOrNull(TIMEOUT_MS) { transport.get(URL.toHttpUrl(), HEADERS) } ?: return UpdateReply.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            return UpdateReply.Failed
        } catch (_: RuntimeException) {
            return UpdateReply.Failed
        }
        return when (result.code) {
            200 -> parse(result.body)
            403, 429 -> UpdateReply.Busy(result.retryAfterS)
            else -> UpdateReply.Failed
        }
    }

    private fun parse(body: String): UpdateReply {
        val release = try {
            json.decodeFromString<ReleaseDto>(body)
        } catch (_: RuntimeException) {
            return UpdateReply.Failed
        }
        val version = AppVersion.parse(release.tag) ?: return UpdateReply.Failed
        val apk = "kinora-${version.text}.apk"
        return UpdateReply.Release(version, release.assets.any { it.name == apk && it.state == "uploaded" })
    }

    @Serializable
    private data class ReleaseDto(
        @SerialName("tag_name") val tag: String? = null,
        val assets: List<AssetDto> = emptyList(),
    )

    @Serializable
    private data class AssetDto(val name: String? = null, val state: String? = null)

    companion object {
        const val URL = "https://api.github.com/repos/AntonioR-dev/kinora-tv/releases/latest"
        const val TIMEOUT_MS = 15_000L

        val HEADERS = mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28")

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
