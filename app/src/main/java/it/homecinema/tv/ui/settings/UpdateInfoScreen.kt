package it.homecinema.tv.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.BuildConfig
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.Raised

private val Faded = Light.copy(alpha = 0.6f)

/**
 * How to get [version]: by computer or with a downloader app on the TV. Nothing is downloaded by Kinora, and
 * nothing here takes focus: Back leaves.
 */
@Composable
fun UpdateInfoScreen(version: String) {
    ScreenScaffold(stringResource(R.string.update_dot)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp)) {
            Column(Modifier.weight(1f).padding(end = 32.dp)) {
                Row {
                    Version(stringResource(R.string.update_installed), BuildConfig.VERSION_NAME, Modifier.width(200.dp))
                    Version(stringResource(R.string.update_new), version)
                }
                Spacer(Modifier.height(28.dp))
                Text(stringResource(R.string.update_how), style = MaterialTheme.typography.titleMedium, color = Light)
                Spacer(Modifier.height(12.dp))
                Step(1) {
                    Body(stringResource(R.string.update_from_computer))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.update_command, version),
                        Modifier.background(Raised, RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = Light,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Step(2) { Body(stringResource(R.string.update_on_tv)) }
                Spacer(Modifier.height(20.dp))
                UpdateNote(stringResource(R.string.update_keeps_data))
                Spacer(Modifier.height(4.dp))
                UpdateNote(stringResource(R.string.update_qr_note))
            }
            Column(Modifier.width(272.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // The white card is the quiet zone of the code.
                Box(
                    Modifier.size(224.dp).background(Color.White, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(R.drawable.qr_releases),
                        contentDescription = stringResource(R.string.update_qr_description),
                        Modifier.size(165.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.update_page), style = MaterialTheme.typography.labelLarge, color = Faded)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.update_address),
                    style = MaterialTheme.typography.labelLarge,
                    color = Light,
                    textAlign = TextAlign.Center,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun Version(label: String, version: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Faded)
        Spacer(Modifier.height(4.dp))
        Text(version, style = MaterialTheme.typography.titleLarge, color = Light)
    }
}

@Composable
private fun Step(number: Int, content: @Composable () -> Unit) {
    Row {
        Box(Modifier.width(24.dp)) { Body("$number.") }
        Column { content() }
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Light.copy(alpha = 0.85f))
}

@Composable
private fun UpdateNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Light.copy(alpha = 0.8f))
}
