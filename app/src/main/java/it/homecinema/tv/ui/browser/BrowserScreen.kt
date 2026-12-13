@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.browser

import android.os.SystemClock
import android.text.format.Formatter
import android.util.Log
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.SmbEntry
import it.homecinema.tv.data.smb.SmbManager
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.data.smb.smbLogDescription
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface Listing {
    data object Loading : Listing
    data class Ready(val entries: List<SmbEntry>) : Listing
    data class Failed(val message: Int) : Listing
}

/** Contents of a folder: subfolders and videos. */
@Composable
fun BrowserScreen(
    server: SmbServer,
    path: String,
    onFolder: (String) -> Unit,
    onVideo: (SmbEntry) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current

    LaunchedEffect(path, attempt) {
        listing = Listing.Loading
        listing = try {
            val started = SystemClock.elapsedRealtime()
            val entries = withContext(Dispatchers.IO) {
                // "Retry" starts again from a new connection, not from the previous session.
                if (attempt > 0) SmbManager.reset()
                SmbManager.list(server, path)
            }
            Log.i("FilmPerf", "smb list ok: ${entries.size} entries in ${SystemClock.elapsedRealtime() - started} ms")
            Listing.Ready(entries)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FilmPerf", "smb list failed: ${smbLogDescription(e)}")
            Listing.Failed(smbErrorMessage(e, server.guest))
        }
    }

    ScreenScaffold(path.ifEmpty { server.share }.substringAfterLast('\\')) {
        when (val state = listing) {
            Listing.Loading -> Message(stringResource(R.string.loading))
            is Listing.Failed -> {
                Message(stringResource(state.message))
                MenuRow(
                    stringResource(R.string.retry),
                    { attempt++ },
                    Modifier.focusRequester(focus),
                )
                InitialFocus(focus)
            }
            is Listing.Ready -> if (state.entries.isEmpty()) {
                Message(stringResource(R.string.empty_folder))
            } else {
                LazyColumn {
                    itemsIndexed(state.entries, key = { _, entry -> entry.path }) { index, entry ->
                        MenuRow(
                            label = if (entry.isFolder) "${entry.name}/" else entry.name,
                            value = if (entry.isFolder) {
                                null
                            } else {
                                Formatter.formatShortFileSize(context, entry.size)
                            },
                            onClick = { if (entry.isFolder) onFolder(entry.path) else onVideo(entry) },
                            modifier = if (index == 0) {
                                Modifier.focusRequester(focus)
                            } else {
                                Modifier
                            },
                        )
                        if (index == 0) InitialFocus(focus, key = path)
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onBackground)
}
