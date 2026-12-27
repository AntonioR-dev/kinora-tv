package it.homecinema.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import java.util.Locale
import kotlinx.coroutines.delay

private const val TICK_MS = 250L

/**
 * The Quick Connect code with the time it has left. The gaps are tighter than on the Plex code page: with two
 * more lines, the longest texts must still leave the button on screen.
 */
@Composable
internal fun JellyfinCodePage(
    title: String,
    code: JellyfinStep.Code,
    remainingS: () -> Int,
    focus: FocusRequester,
    onCancel: () -> Unit,
) {
    val remaining by produceState(remainingS(), code) {
        while (true) {
            value = remainingS()
            delay(TICK_MS)
        }
    }
    val soft = Light.copy(alpha = 0.8f)
    val faint = Light.copy(alpha = 0.6f)
    ScreenScaffold(title, titleMaxLines = 1) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.jellyfin_code_open),
                style = MaterialTheme.typography.bodyLarge,
                color = soft,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.jellyfin_code_path),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = Light,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.plex_code_enter), style = MaterialTheme.typography.bodyLarge, color = soft)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val shape = RoundedCornerShape(14.dp)
                code.code.forEach { char ->
                    Box(
                        Modifier
                            .size(width = 64.dp, height = 80.dp)
                            .background(MaterialTheme.colorScheme.surface, shape)
                            .border(GlassStrokeWidth, GlassStroke, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            char.toString(),
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontSize = 40.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = Light,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val left = "%d:%02d".format(Locale.ROOT, remaining / 60, remaining % 60)
            listOf(
                stringResource(R.string.jellyfin_code_waiting, left),
                "${code.serverName}  ·  ${shownAddress(code.address)}",
                stringResource(R.string.jellyfin_code_hint),
            ).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = faint, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(8.dp))
            PillButton(
                text = stringResource(R.string.cancel),
                icon = null,
                onClick = onCancel,
                modifier = Modifier.focusRequester(focus),
            )
        }
    }
}
