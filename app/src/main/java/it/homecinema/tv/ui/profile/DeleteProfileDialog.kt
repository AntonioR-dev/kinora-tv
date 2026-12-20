package it.homecinema.tv.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass

private val DestructiveRed = Color(0xFFFF453A)

/** Confirmation before deleting a profile. Focus starts on Cancel; Back cancels. */
@Composable
fun DeleteProfileDialog(name: String, failed: Boolean, onDelete: () -> Unit, onCancel: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val cancelFocus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(520.dp)
                    .background(PopupGlass, shape)
                    .border(GlassStrokeWidth, GlassStroke, shape)
                    .padding(24.dp),
            ) {
                Text(
                    stringResource(R.string.profiles_delete_title, name),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                    color = Light,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.profiles_delete_body),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                    color = Light.copy(alpha = 0.8f),
                )
                if (failed) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.profiles_error_delete),
                        style = MaterialTheme.typography.bodySmall,
                        color = DestructiveRed,
                    )
                }
                Spacer(Modifier.height(32.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(
                        text = stringResource(R.string.cancel),
                        icon = null,
                        onClick = onCancel,
                        modifier = Modifier.widthIn(min = 100.dp).focusRequester(cancelFocus),
                    )
                    PillButton(
                        text = stringResource(R.string.profiles_delete_confirm),
                        icon = null,
                        onClick = onDelete,
                        primary = false,
                        accent = DestructiveRed,
                        modifier = Modifier.widthIn(min = 96.dp),
                    )
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    }
}
