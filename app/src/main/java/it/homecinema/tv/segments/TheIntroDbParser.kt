package it.homecinema.tv.segments

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Parses a TheIntroDB answer. Only `intro` and `recap` are used; `credits`, `preview` and the rest are ignored.
 * Never throws. Returns null when the body cannot be decoded (not JSON, wrong types), so callers do not
 * cache it; a valid JSON object without intro/recap (e.g. `{"code":"no_submissions"}`) is a valid empty list.
 */
object TheIntroDbParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    private data class EntryDto(
        @SerialName("start_ms") val startMs: Long? = null,
        @SerialName("end_ms") val endMs: Long? = null,
    )

    @Serializable
    private data class BodyDto(
        val intro: List<EntryDto>? = null,
        val recap: List<EntryDto>? = null,
    )

    fun parse(body: String): List<SkipRange>? {
        val dto = try {
            json.decodeFromString(BodyDto.serializer(), body)
        } catch (_: Exception) {
            return null
        }
        return entries(SkipKind.INTRO, dto.intro) + entries(SkipKind.RECAP, dto.recap)
    }

    /** Missing start is 0; missing end drops the entry; so does end <= start (the `{0,0}` "no segment" marker). */
    private fun entries(kind: SkipKind, list: List<EntryDto>?): List<SkipRange> =
        list.orEmpty().mapNotNull { e ->
            val start = e.startMs ?: 0L
            val end = e.endMs ?: return@mapNotNull null
            if (end <= start) null else SkipRange(kind, start, end)
        }
}
