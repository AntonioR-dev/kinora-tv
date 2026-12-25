package it.homecinema.tv.ui.components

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass

private val DestructiveRed = Color(0xFFFF453A)

/**
 * Centered confirmation card with two buttons. Back cancels.
 * [destructive]: Cancel comes first and has the focus, the action is red and at rest. Otherwise the action comes
 * first and has the focus.
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    /** Null: a notice with [confirm] alone. */
    cancel: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    destructive: Boolean = false,
) {
    val shape = RoundedCornerShape(18.dp)
    val initialFocus = remember { FocusRequester() }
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
                    title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                    color = Light,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                    color = Light.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (destructive) {
                        PillButton(
                            text = cancel.orEmpty(),
                            icon = null,
                            onClick = onCancel,
                            modifier = Modifier.widthIn(min = 100.dp).focusRequester(initialFocus),
                        )
                        PillButton(
                            text = confirm,
                            icon = null,
                            onClick = onConfirm,
                            primary = false,
                            accent = DestructiveRed,
                        )
                    } else {
                        PillButton(
                            text = confirm,
                            icon = null,
                            onClick = onConfirm,
                            modifier = Modifier.focusRequester(initialFocus),
                        )
                        if (cancel != null) {
                            PillButton(text = cancel, icon = null, onClick = onCancel, primary = false)
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { initialFocus.requestFocus() } }
    }
}
