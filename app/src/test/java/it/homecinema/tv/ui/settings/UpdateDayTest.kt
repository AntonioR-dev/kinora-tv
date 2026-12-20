package it.homecinema.tv.ui.settings

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateDayTest {
    private val zone = ZoneId.of("Europe/Rome")

    private fun ms(month: Int, day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun of(at: Long, now: Long) = UpdateDay.of(at, now, zone)

    @Test fun sameCalendarDayIsToday() {
        assertEquals(UpdateDay.TODAY, of(ms(12, 20, 0, 1), ms(12, 20, 23, 59)))
    }

    @Test fun acrossMidnightIsYesterdayEvenIfMinutesAgo() {
        assertEquals(UpdateDay.YESTERDAY, of(ms(12, 19, 23, 59), ms(12, 20, 0, 1)))
        assertEquals(UpdateDay.YESTERDAY, of(ms(12, 19, 0, 1), ms(12, 20, 23, 59)))
    }

    @Test fun olderOrInTheFutureShowsTheDate() {
        assertEquals(UpdateDay.OTHER, of(ms(12, 18, 23, 59), ms(12, 20, 0, 1)))
        assertEquals(UpdateDay.OTHER, of(ms(12, 21, 12), ms(12, 20, 12)))
    }

    @Test fun daylightSavingDayStillCountsAsOneDay() {
        // 29 March 2026 has 23 hours in Rome.
        assertEquals(UpdateDay.YESTERDAY, of(ms(3, 28, 23, 30), ms(3, 29, 23, 45)))
    }

    private fun label(at: Long, now: Long) = UpdateLabel.of(at, now, zone, Locale.ITALY, "HH:mm", "d MMM yyyy")

    @Test fun labelHasTheDateOnlyBeforeYesterday() {
        val now = ms(12, 20, 18)
        assertEquals(UpdateLabel(UpdateDay.TODAY, "14:32", null), label(ms(12, 20, 14, 32), now))
        assertEquals(UpdateLabel(UpdateDay.YESTERDAY, "09:05", null), label(ms(12, 19, 9, 5), now))
        assertEquals(UpdateLabel(UpdateDay.OTHER, "14:32", "12 dic 2026"), label(ms(12, 12, 14, 32), now))
    }
}
