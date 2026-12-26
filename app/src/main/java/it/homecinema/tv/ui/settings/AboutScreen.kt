package it.homecinema.tv.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.update.UpdateState
import it.homecinema.tv.update.UpdateStatus

private const val CHECK_ROW = 0
private const val CREDITS_ROW = 1
private const val PRIVACY_ROW = 2

/** About Kinora: version, update check, credits, privacy. The same for every profile and the guest. */
@Composable
fun AboutScreen(
    update: UpdateState,
    /** Each time the screen is opened or returned to. */
    onOpen: () -> Unit,
    onCheck: () -> Unit,
    onUpdateAvailable: () -> Unit,
    onAutomatic: (Boolean) -> Unit,
    onCredits: () -> Unit,
    onPrivacy: () -> Unit,
) {
    val requesters = remember { List(3) { FocusRequester() } }
    var opened by rememberSaveable { mutableIntStateOf(CHECK_ROW) }
    fun row(index: Int) = Modifier.focusRequester(requesters[index])
    fun open(index: Int, action: () -> Unit): () -> Unit = {
        opened = index
        action()
    }

    LaunchedEffect(Unit) { onOpen() }

    ScreenScaffold(stringResource(R.string.home_menu_about)) {
        Header()
        Spacer(Modifier.height(8.dp))
        MenuRow(
            stringResource(R.string.about_check),
            {
                when (update.status) {
                    is UpdateStatus.Available -> open(CHECK_ROW, onUpdateAvailable)()
                    else -> onCheck()
                }
            },
            row(CHECK_ROW),
            value = updateStatusText(update.status),
        )
        MenuRow(
            stringResource(R.string.about_automatic),
            { onAutomatic(!update.automatic) },
            value = stringResource(if (update.automatic) R.string.settings_on else R.string.settings_off),
        )
        MenuRow(stringResource(R.string.about_credits), open(CREDITS_ROW, onCredits), row(CREDITS_ROW))
        MenuRow(stringResource(R.string.about_privacy), open(PRIVACY_ROW, onPrivacy), row(PRIVACY_ROW))
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(start = 16.dp)) {
            Footer(stringResource(R.string.about_free_software))
            Spacer(Modifier.height(6.dp))
            Footer(stringResource(R.string.about_repository))
        }
    }
    InitialFocus(requesters[opened])
}

@Composable
private fun Footer(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Light.copy(alpha = 0.6f))
}

/** The app's mark (the launcher icon), name and version. */
@Composable
private fun Header() {
    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(16.dp)
        Box(
            Modifier.size(80.dp).clip(shape)
                .background(colorResource(R.color.ic_launcher_background))
                .border(1.dp, GlassStroke, shape),
            contentAlignment = Alignment.Center,
        ) {
            // An adaptive icon shows the central 72 of its 108 units.
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.requiredSize(120.dp))
        }
        Spacer(Modifier.width(20.dp))
        Column {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = Light)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyMedium,
                color = Light.copy(alpha = 0.6f),
            )
        }
    }
}
