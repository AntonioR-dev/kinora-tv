package it.homecinema.tv.segments

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Parses a TheIntroDB answer. Only `intro`, `recap` and `credits` are used; `preview` and the rest are ignored.
 * Never throws. Returns null when the body cannot be decoded (not JSON, wrong types), so callers do not
 * cache it; a valid JSON object without segments (e.g. `{"code":"no_submissions"}`) is a valid empty [Segments].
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
        val credits: List<EntryDto>? = null,
    )

    fun parse(body: String): Segments? {
        val dto = try {
            json.decodeFromString(BodyDto.serializer(), body)
        } catch (_: Exception) {
            return null
        }
        return Segments(
            entries(SkipKind.INTRO, dto.intro) + entries(SkipKind.RECAP, dto.recap),
            credits(dto.credits),
        )
    }

    /** Every usable entry: a missing start drops it, a missing end means "to the end of the file". */
    private fun credits(list: List<EntryDto>?): List<CreditsMark> =
        list.orEmpty().mapNotNull { e ->
            val start = e.startMs ?: return@mapNotNull null
            val end = e.endMs
            if (end != null && end <= start) null else CreditsMark(start, end)
        }

    /** Missing start is 0; missing end drops the entry; so does end <= start (the `{0,0}` "no segment" marker). */
    private fun entries(kind: SkipKind, list: List<EntryDto>?): List<SkipRange> =
        list.orEmpty().mapNotNull { e ->
            val start = e.startMs ?: 0L
            val end = e.endMs ?: return@mapNotNull null
            if (end <= start) null else SkipRange(kind, start, end)
        }
}
