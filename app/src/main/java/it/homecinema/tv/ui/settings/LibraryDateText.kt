package it.homecinema.tv.ui.settings

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import java.time.ZoneId

/** "today at 14:32", "yesterday at 14:32" or date and time, in the interface language and the device's clock format. */
@Composable
internal fun libraryDateText(atMs: Long): String {
    val context = LocalContext.current
    val locale = LanguagePrefs.effectiveLocale(context)
    val label = UpdateLabel.of(
        atMs = atMs,
        nowMs = System.currentTimeMillis(),
        zone = ZoneId.systemDefault(),
        locale = locale,
        timePattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "hm"),
        datePattern = DateFormat.getBestDateTimePattern(locale, "dMMMy"),
    )
    return when (label.day) {
        UpdateDay.TODAY -> stringResource(R.string.library_today, label.time)
        UpdateDay.YESTERDAY -> stringResource(R.string.library_yesterday, label.time)
        UpdateDay.OTHER -> stringResource(R.string.library_on_date, label.date.orEmpty(), label.time)
    }
}
