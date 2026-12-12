@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.SmbManager
import it.homecinema.tv.data.smb.SmbPaths
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.SmbStore
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Non-secret values offered in the form when nothing is saved yet. */
data class NetworkPrefill(val host: String = "", val share: String = "", val folder: String = "")

private enum class Field(@StringRes val label: Int) {
    HOST(R.string.field_host),
    SHARE(R.string.field_share),
    FOLDER(R.string.field_folder),
    USERNAME(R.string.field_username),
    PASSWORD(R.string.field_password),
    DOMAIN(R.string.field_domain),
}

/**
 * Sign-in form for an SMB folder. Empty [initialHost] = fields from what is already saved;
 * a PC picked from the list starts clean instead, unless it is the very one that is saved.
 */
@Composable
fun NetworkFormScreen(
    store: SmbStore,
    saved: SmbServer?,
    prefill: NetworkPrefill,
    initialHost: String,
    onConnected: (SmbServer) -> Unit,
) {
    val base = saved?.takeIf { initialHost.isEmpty() || it.host == initialHost }
    val values = remember {
        mutableStateOf(
            mapOf(
                Field.HOST to (base?.host ?: initialHost.ifEmpty { prefill.host }),
                Field.SHARE to (base?.share ?: prefill.share),
                Field.FOLDER to (base?.folder ?: prefill.folder),
                Field.USERNAME to base?.username.orEmpty(),
                Field.DOMAIN to base?.domain.orEmpty(),
                Field.PASSWORD to "",
            ),
        )
    }
    var editing by remember { mutableStateOf<Field?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val firstFocus = remember { FocusRequester() }
    val rowFocus = remember { Field.entries.associateWith { FocusRequester() } }

    fun value(field: Field) = values.value.getValue(field)

    // The saved password is valid only for the same PC and the same user:
    // when the destination changes it must be retyped, so it cannot end up elsewhere.
    fun reusablePassword(): String? = saved?.takeIf {
        it.host == SmbPaths.host(value(Field.HOST)) &&
            it.username == value(Field.USERNAME).trim() &&
            it.domain == value(Field.DOMAIN).trim()
    }?.password

    fun connect() {
        if (busy) return
        val password = value(Field.PASSWORD).ifEmpty { reusablePassword().orEmpty() }
        val server = SmbServer(
            host = SmbPaths.host(value(Field.HOST)),
            share = value(Field.SHARE).trim().trim('/', '\\'),
            folder = SmbPaths.folder(value(Field.FOLDER)),
            username = value(Field.USERNAME).trim(),
            domain = value(Field.DOMAIN).trim(),
            password = password,
        )
        if (server.host.isEmpty() || server.share.isEmpty() ||
            server.username.isEmpty() || server.password.isEmpty()
        ) {
            status = R.string.error_missing
            return
        }
        busy = true
        status = R.string.connecting
        scope.launch {
            try {
                withContext(Dispatchers.IO) { SmbManager.list(server, server.folder) }
                store.save(server)
                Log.i("FilmPerf", "smb login ok")
                onConnected(server)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only the class and the protocol's message: never the credentials.
                Log.w("FilmPerf", "smb login failed: ${e.javaClass.simpleName}: ${e.message}")
                status = smbErrorMessage(e)
            } finally {
                busy = false
            }
        }
    }

    ScreenScaffold(stringResource(R.string.network)) {
        LazyColumn(Modifier.width(640.dp)) {
            items(Field.entries.size) { index ->
                val field = Field.entries[index]
                val shown = when {
                    field != Field.PASSWORD -> value(field).ifEmpty { "—" }
                    value(field).isNotEmpty() -> "••••••••"
                    reusablePassword() != null -> stringResource(R.string.password_saved)
                    else -> "—"
                }
                MenuRow(
                    label = stringResource(field.label),
                    value = shown,
                    onClick = { editing = field },
                    modifier = Modifier
                        .focusRequester(rowFocus.getValue(field))
                        .then(
                            if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        ),
                )
            }
            item { MenuRow(stringResource(R.string.connect), ::connect) }
        }
        if (saved != null) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.replace_note), color = MaterialTheme.colorScheme.onBackground)
        }
        status?.let {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(it), color = MaterialTheme.colorScheme.onBackground)
        }
    }

    editing?.let { field ->
        fun close() {
            editing = null
            rowFocus.getValue(field).requestFocus()
        }
        TextEntryDialog(
            label = stringResource(field.label),
            initial = value(field),
            secret = field == Field.PASSWORD,
            onConfirm = {
                values.value = values.value + (field to it)
                status = null
                close()
            },
            onDismiss = ::close,
        )
    }

    InitialFocus(firstFocus)
}
