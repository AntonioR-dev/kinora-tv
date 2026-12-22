package it.homecinema.tv.ui.explorer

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.player.PlayerTime
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass

/**
 * Asked for a video with a saved position. Not a `ConfirmDialog`: there Back is the second button, here it only
 * closes the card, without playing.
 */
@Composable
fun ResumeDialog(
    name: String,
    status: FileStatus,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val initialFocus = remember { FocusRequester() }
    val position = PlayerTime.format(status.positionMs)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(520.dp)
                    .background(PopupGlass, shape)
                    .border(GlassStrokeWidth, GlassStroke, shape)
                    .padding(24.dp),
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                    color = Light,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (status.durationMs > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.local_stopped_at, position, PlayerTime.format(status.durationMs)),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                        color = Light.copy(alpha = 0.8f),
                    )
                }
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(
                        text = stringResource(R.string.local_resume_from, position),
                        icon = R.drawable.ic_play,
                        onClick = onResume,
                        modifier = Modifier.focusRequester(initialFocus),
                    )
                    PillButton(
                        text = stringResource(R.string.detail_restart),
                        icon = R.drawable.ic_restart,
                        onClick = onStartOver,
                        primary = false,
                    )
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { initialFocus.requestFocus() } }
    }
}
