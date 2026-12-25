@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.source.SourceProblem
import it.homecinema.tv.ui.theme.BarGlass
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light

/**
 * Library status line: scan progress or error, then the TMDb warning. Empty if there is nothing to say.
 * With [compact] (the TopBar's `status` slot): a single `labelLarge` line with short texts, in a glass
 * pill ([BarGlass] with a [GlassStroke] border, [ChromeHeight] tall) that is present only when there is text; the scan takes precedence over the TMDb warning.
 */
@Composable
fun LibraryStatusLine(
    status: ScanStatus,
    tmdb: TmdbAvailability,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    if (compact) {
        CompactStatusText(status, tmdb, modifier)
        return
    }
    val scan = when (status) {
        ScanStatus.Idle, is ScanStatus.Done -> null
        is ScanStatus.Scanning -> stringResource(R.string.library_scanning)
        is ScanStatus.Matching -> stringResource(R.string.status_matching, status.done, status.total)
        is ScanStatus.Offline -> stringResource(R.string.status_offline, stringResource(status.message))
    }
    val tmdbText = when (tmdb) {
        TmdbAvailability.AVAILABLE -> null
        TmdbAvailability.NO_KEY -> stringResource(R.string.tmdb_no_key)
        TmdbAvailability.INVALID_KEY -> stringResource(R.string.tmdb_invalid_key)
        TmdbAvailability.UNREACHABLE -> stringResource(R.string.tmdb_unreachable)
    }
    if (scan == null && tmdbText == null) return
    Column(modifier) {
        for (line in listOfNotNull(scan, tmdbText)) {
            Text(
                line,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
    }
}

/** What the compact line says (pure logic, tested in `ui/home/HomeLogicTest`). */
sealed interface CompactStatus {
    data object Scanning : CompactStatus
    data class Matching(val done: Int, val total: Int) : CompactStatus
    data class Offline(val kind: SourceProblem.Kind) : CompactStatus
    data class Tmdb(val availability: TmdbAvailability) : CompactStatus

    companion object {
        /** Only during scanning and matching or with network or TMDb problems; null otherwise. */
        fun of(status: ScanStatus, tmdb: TmdbAvailability): CompactStatus? = when (status) {
            is ScanStatus.Scanning -> Scanning
            is ScanStatus.Matching -> Matching(status.done, status.total)
            is ScanStatus.Offline -> Offline(status.kind)
            ScanStatus.Idle, is ScanStatus.Done ->
                if (tmdb == TmdbAvailability.AVAILABLE) null else Tmdb(tmdb)
        }
    }
}

@Composable
private fun CompactStatusText(status: ScanStatus, tmdb: TmdbAvailability, modifier: Modifier) {
    val text = when (val s = CompactStatus.of(status, tmdb) ?: return) {
        CompactStatus.Scanning -> stringResource(R.string.home_status_scanning)
        is CompactStatus.Matching -> stringResource(R.string.home_status_matching, s.done, s.total)
        is CompactStatus.Offline -> stringResource(
            when (s.kind) {
                SourceProblem.Kind.SERVER -> R.string.home_status_offline
                SourceProblem.Kind.DRIVE_MISSING -> R.string.home_status_drive
                SourceProblem.Kind.PERMISSION -> R.string.home_status_no_access
                // Its own wording comes with the screen that signs in again.
                SourceProblem.Kind.SIGN_IN, SourceProblem.Kind.OTHER -> R.string.home_status_not_updated
            },
        )
        is CompactStatus.Tmdb -> when (s.availability) {
            TmdbAvailability.NO_KEY -> stringResource(R.string.home_status_tmdb_no_key)
            TmdbAvailability.INVALID_KEY -> stringResource(R.string.home_status_tmdb_invalid)
            TmdbAvailability.UNREACHABLE, TmdbAvailability.AVAILABLE -> stringResource(R.string.home_status_tmdb_unreachable)
        }
    }
    // Pill like the tab bar: same height as the bar ([ChromeHeight]), centered vertically.
    Box(
        modifier = modifier
            .height(ChromeHeight)
            .background(BarGlass, CircleShape)
            .border(GlassStrokeWidth, GlassStroke, CircleShape)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = Light.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
