package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.launch

/** About > Credits and licences. OK on a row opens its text ([onOpen] with the credit's id). */
@Composable
fun CreditsScreen(onOpen: (String) -> Unit) {
    val requesters = remember { List(CREDITS.size) { FocusRequester() } }
    var opened by rememberSaveable { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    ScreenScaffold(stringResource(R.string.about_credits)) {
        Column(Modifier.verticalScroll(scroll)) {
            Row(Modifier.padding(start = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TmdbLogo()
                Spacer(Modifier.width(20.dp))
                Text(
                    stringResource(R.string.tmdb_attribution),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Light.copy(alpha = 0.8f),
                )
            }
            CREDITS.forEachIndexed { index, credit ->
                MenuRow(
                    label = stringResource(credit.name),
                    onClick = {
                        // TheIntroDB is a service: nothing to open.
                        if (credit.file != null) {
                            opened = index
                            onOpen(credit.id)
                        }
                    },
                    modifier = Modifier.focusRequester(requesters[index]).onFocusChanged {
                        // The texts above the first row and below the last take no focus: scroll to them.
                        if (it.isFocused && index == 0) scope.launch { scroll.animateScrollTo(0) }
                        if (it.isFocused && index == CREDITS.lastIndex) {
                            scope.launch { scroll.animateScrollTo(scroll.maxValue) }
                        }
                    },
                    value = credit.license?.label
                        ?: if (credit.file == null) stringResource(R.string.credits_online_service) else null,
                )
            }
            Text(
                stringResource(R.string.credits_non_affiliation),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Light.copy(alpha = 0.6f),
            )
        }
    }
    InitialFocus(requesters[opened])
}
