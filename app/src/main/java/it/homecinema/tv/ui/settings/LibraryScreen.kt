@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.model.ScanStatus
import it.homecinema.tv.source.ServerType
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ProgressBar
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light

private const val UPDATE_ROW = 0
private const val SOURCE_ROW = 1
private const val LOCAL_ROW = 2
private const val NETWORK_ROW = 3
private const val EXTERNAL_ROW = 4
private const val HIDDEN_ROW = 5
private const val ROWS = 6

/** The row to focus: the one that had the last OK ([opened]), unless it is disabled now and takes no focus. */
internal fun libraryFocusRow(opened: Int, hasSource: Boolean, hiddenCount: Int): Int = when {
    opened == UPDATE_ROW && !hasSource -> SOURCE_ROW
    opened == HIDDEN_ROW && hiddenCount == 0 -> if (hasSource) UPDATE_ROW else SOURCE_ROW
    else -> opened
}

/**
 * Settings > Library, for every profile and the guest: state of the library, update on demand, its source, the
 * network, external databases and the hidden titles. [sourceName] and [serverName] are of the source in use; null = none.
 */
@Composable
fun LibraryScreen(
    sourceName: String?,
    serverName: String?,
    status: ScanStatus,
    lastScanMs: Long?,
    movies: Int,
    shows: Int,
    /** Titles hidden by who is using the app. */
    hiddenCount: Int,
    onHidden: () -> Unit,
    onUpdate: () -> Unit,
    onSource: () -> Unit,
    onLocal: () -> Unit,
    onNetwork: () -> Unit,
    onExternal: () -> Unit,
    /** The source in use is a server, which is read title by title, not folder by folder. */
    serverType: ServerType? = null,
) {
    val requesters = remember { List(ROWS) { FocusRequester() } }
    // The row that had the last OK: Back from its screen returns to it.
    var opened by rememberSaveable { mutableIntStateOf(UPDATE_ROW) }
    val hasSource = sourceName != null
    val running = status is ScanStatus.Scanning || status is ScanStatus.Matching
    val inset = Modifier.padding(horizontal = 16.dp)

    ScreenScaffold(stringResource(R.string.settings_library)) {
        Text(
            if (!hasSource) {
                stringResource(R.string.library_no_source_hint)
            } else {
                stringResource(
                    R.string.library_last_update,
                    lastScanMs?.let { libraryDateText(it) } ?: stringResource(R.string.library_never),
                )
            },
            modifier = inset,
            style = MaterialTheme.typography.bodyLarge,
            color = Light,
        )
        if (hasSource) {
            Text(
                if (status is ScanStatus.Offline) {
                    stringResource(R.string.status_offline, stringResource(status.message))
                } else {
                    stringResource(
                        R.string.library_counts,
                        pluralStringResource(R.plurals.catalog_movies, movies, movies),
                        pluralStringResource(R.plurals.catalog_shows, shows, shows),
                    )
                },
                modifier = inset.padding(top = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Light.copy(alpha = 0.6f),
                maxLines = 2,
            )
        }
        val progress = when (status) {
            is ScanStatus.Scanning -> if (serverType != null) {
                pluralStringResource(serverTexts(serverType).titlesRead, status.folders, status.folders)
            } else {
                stringResource(R.string.library_folders_read, status.folders)
            }
            is ScanStatus.Matching -> stringResource(R.string.status_matching, status.done, status.total)
            else -> null
        }
        if (progress != null) {
            Spacer(Modifier.height(10.dp))
            Text(progress, modifier = inset, style = MaterialTheme.typography.labelLarge, color = Light.copy(alpha = 0.8f))
            if (status is ScanStatus.Matching && status.total > 0) {
                Spacer(Modifier.height(6.dp))
                ProgressBar(status.done.toFloat() / status.total)
            }
        }
        Spacer(Modifier.height(20.dp))
        MenuRow(
            stringResource(R.string.library_update_now),
            {
                opened = UPDATE_ROW
                // Stays focusable while running, so that the focus does not move by itself.
                if (!running) onUpdate()
            },
            Modifier.focusRequester(requesters[UPDATE_ROW]),
            value = if (running) stringResource(R.string.library_running) else null,
            enabled = hasSource,
        )
        MenuRow(
            stringResource(R.string.source_title),
            {
                opened = SOURCE_ROW
                onSource()
            },
            Modifier.focusRequester(requesters[SOURCE_ROW]),
            value = sourceName ?: stringResource(R.string.source_none),
        )
        MenuRow(
            stringResource(R.string.local_library),
            {
                opened = LOCAL_ROW
                onLocal()
            },
            Modifier.focusRequester(requesters[LOCAL_ROW]),
        )
        MenuRow(
            stringResource(R.string.network),
            {
                opened = NETWORK_ROW
                onNetwork()
            },
            Modifier.focusRequester(requesters[NETWORK_ROW]),
            value = serverName,
        )
        MenuRow(
            stringResource(R.string.settings_external_title),
            {
                opened = EXTERNAL_ROW
                onExternal()
            },
            Modifier.focusRequester(requesters[EXTERNAL_ROW]),
        )
        MenuRow(
            stringResource(R.string.hidden_titles),
            {
                opened = HIDDEN_ROW
                onHidden()
            },
            Modifier.focusRequester(requesters[HIDDEN_ROW]),
            value = if (hiddenCount == 0) stringResource(R.string.hidden_none) else hiddenCount.toString(),
            enabled = hiddenCount > 0,
        )
    }
    InitialFocus(requesters[libraryFocusRow(opened, hasSource, hiddenCount)])
}
