package it.homecinema.tv.ui.settings

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** How the day of the last library update is told. */
enum class UpdateDay {
    TODAY, YESTERDAY, OTHER;

    companion object {
        /** Calendar days in [zone], not periods of 24 hours. */
        fun of(atMs: Long, nowMs: Long, zone: ZoneId): UpdateDay {
            fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            val at = day(atMs)
            val today = day(nowMs)
            return when (at) {
                today -> TODAY
                today.minusDays(1) -> YESTERDAY
                else -> OTHER
            }
        }
    }
}

/** The parts of the label of the last update; [date] only when the day is neither today nor yesterday. */
data class UpdateLabel(val day: UpdateDay, val time: String, val date: String?) {
    companion object {
        /** [timePattern] and [datePattern] are `SimpleDateFormat` patterns already fit for [locale]. */
        fun of(atMs: Long, nowMs: Long, zone: ZoneId, locale: Locale, timePattern: String, datePattern: String): UpdateLabel {
            fun format(pattern: String) = SimpleDateFormat(pattern, locale)
                .apply { timeZone = TimeZone.getTimeZone(zone) }
                .format(Date(atMs))
            val day = UpdateDay.of(atMs, nowMs, zone)
            return UpdateLabel(day, format(timePattern), if (day == UpdateDay.OTHER) format(datePattern) else null)
        }
    }
}
