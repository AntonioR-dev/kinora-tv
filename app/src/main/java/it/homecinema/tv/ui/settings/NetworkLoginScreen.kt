@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.tv.material3.Text
import androidx.tv.material3.MaterialTheme
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.LoginValidation
import it.homecinema.tv.data.smb.NetBiosName
import it.homecinema.tv.data.smb.RecentHostNames
import it.homecinema.tv.data.smb.SmbBrowser
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.SmbStage
import it.homecinema.tv.data.smb.cleanHostName
import it.homecinema.tv.data.smb.isIpv4Literal
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.data.smb.smbLogDescription
import it.homecinema.tv.ui.components.CheckboxRow
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Field(@StringRes val label: Int) {
    USERNAME(R.string.field_username),
    PASSWORD(R.string.field_password),
    DOMAIN(R.string.field_domain),
}

/**
 * Sign-in to a PC: username, password, domain (optional) or guest access. Never asks for a share or a
 * folder: those are chosen in the explorer. Exactly one logon attempt per press of Connect.
 * [newBrowser]: FilmApp closes the previous connection and hands out a new, empty one.
 */
@Composable
fun NetworkLoginScreen(
    fields: LoginFields,
    saved: SmbServer?,
    newBrowser: () -> SmbBrowser,
    onSignedIn: (SmbLogin) -> Unit,
) {
    var editing by remember { mutableStateOf<Field?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Connecting… or the error: one line under the button.
    var status by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val rowFocus = remember { Field.entries.associateWith { FocusRequester() } }
    val guestFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }

    // PC name for the title; the manual entry of a name has nothing to look up. Only the title changes:
    // what is saved stays the host as it was chosen or typed.
    LaunchedEffect(fields.host) {
        if (fields.label == null && fields.host.isNotEmpty() && fields.host.all { it.isDigit() || it == '.' }) {
            fields.label = RecentHostNames[fields.host]?.text
                ?: withContext(Dispatchers.IO) {
                    val netBios = if (isIpv4Literal(fields.host)) NetBiosName.query(fields.host) else null
                    netBios ?: cleanHostName(reverseName(fields.host), fields.host)
                }
        }
    }

    fun reusable(): String? = LoginValidation.reusablePassword(saved, fields.host, fields.username, fields.domain)

    fun connect() {
        if (busy) return
        val guest = fields.guest
        val reusablePassword = reusable()
        val user = fields.username.trim()
        val domain = fields.domain.trim()
        if (LoginValidation.check(guest, user, fields.password, reusablePassword != null) != null) {
            status = R.string.error_missing
            return
        }
        val password = fields.password.ifEmpty { reusablePassword.orEmpty() }
        busy = true
        status = R.string.connecting
        scope.launch {
            val browser = newBrowser()
            try {
                browser.open(fields.host, SmbBrowser.credentials(guest, user, password, domain), guest)
                Log.i("FilmPerf", "smb login ok")
                fields.connected = true
                onSignedIn(
                    if (guest) SmbLogin("", "", "", true) else SmbLogin(user, password, domain, false),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only the class and the SMB status: never the credentials, the PC or the message.
                Log.w("FilmPerf", "smb login failed: ${smbLogDescription(e)}")
                browser.close()
                status = smbErrorMessage(e, guest, SmbStage.CONNECT)
            } finally {
                busy = false
            }
        }
    }

    val title = fields.label ?: fields.host
    ScreenScaffold(
        title = title,
        subtitle = if (fields.label != null && fields.label != fields.host) {
            { SecondaryText(fields.host) }
        } else {
            null
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (!fields.guest) {
                Field.entries.forEach { field ->
                    val shown = when (field) {
                        Field.USERNAME -> fields.username.ifEmpty { "—" }
                        Field.PASSWORD -> when {
                            fields.password.isNotEmpty() -> "••••••••"
                            reusable() != null -> stringResource(R.string.password_saved)
                            else -> "—"
                        }
                        Field.DOMAIN -> fields.domain.ifEmpty { "—" }
                    }
                    MenuRow(
                        label = stringResource(field.label),
                        value = shown,
                        onClick = { editing = field },
                        modifier = Modifier.focusRequester(rowFocus.getValue(field)),
                    )
                }
            }
            CheckboxRow(
                label = stringResource(R.string.login_guest),
                checked = fields.guest,
                onCheckedChange = {
                    fields.guest = it
                    status = null
                },
                modifier = Modifier.focusRequester(guestFocus),
            )
        }
        Spacer(Modifier.height(18.dp))
        PillButton(
            text = stringResource(R.string.login_connect),
            icon = null,
            onClick = ::connect,
            primary = true,
            modifier = Modifier.focusRequester(connectFocus),
        )
        status?.let {
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodySmall,
                color = Light.copy(alpha = 0.6f),
                maxLines = 2,
            )
        }
    }

    editing?.let { field ->
        fun close() {
            editing = null
            rowFocus.getValue(field).requestFocus()
        }
        TextEntryDialog(
            label = stringResource(field.label),
            initial = when (field) {
                Field.USERNAME -> fields.username
                Field.PASSWORD -> fields.password
                Field.DOMAIN -> fields.domain
            },
            secret = field == Field.PASSWORD,
            onConfirm = {
                when (field) {
                    Field.USERNAME -> fields.username = it
                    Field.PASSWORD -> fields.password = it
                    Field.DOMAIN -> fields.domain = it
                }
                status = null
                close()
            },
            onDismiss = ::close,
        )
    }

    // Coming back from the explorer: Connect. First visit: Username (the checkbox if the saved login is a guest one).
    InitialFocus(
        if (fields.connected) connectFocus else if (fields.guest) guestFocus else rowFocus.getValue(Field.USERNAME),
    )
    // Turning guest access on or off hides/shows rows above the checkbox: the focus stays on it.
    var firstGuest by remember { mutableStateOf(true) }
    LaunchedEffect(fields.guest) {
        if (firstGuest) {
            firstGuest = false
        } else {
            runCatching { guestFocus.requestFocus() }
        }
    }
}
