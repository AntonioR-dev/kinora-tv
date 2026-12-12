package it.homecinema.tv.ui.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R

/** The [FormatStrings] templates in the current language; stable between recompositions. */
@Composable
fun rememberFormatStrings(): FormatStrings {
    val hm = stringResource(R.string.format_runtime_hm)
    val h = stringResource(R.string.format_runtime_h)
    val m = stringResource(R.string.format_runtime_m)
    val code = stringResource(R.string.format_episode_code)
    val short = stringResource(R.string.format_episode_short)
    val seasonCode = stringResource(R.string.format_season_code)
    val seasonShort = stringResource(R.string.format_season_short)
    val only = stringResource(R.string.format_episode_only)
    return remember(hm, h, m, code, short, seasonCode, seasonShort, only) {
        FormatStrings(hm, h, m, code, short, seasonCode, seasonShort, only)
    }
}
