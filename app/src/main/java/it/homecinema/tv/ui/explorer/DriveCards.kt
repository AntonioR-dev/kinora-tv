package it.homecinema.tv.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.ConfirmDialog
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.player.PlayerTime
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass
import it.homecinema.tv.user.model.UserMediaType

/**
 * In place of the player after the drive was taken out. [savedMs] null = no position was saved. Back is handled by
 * the app's navigation, like the button.
 */
@Composable
fun DriveRemovedScreen(savedMs: Long?, onClose: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val initialFocus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(520.dp)
                .background(PopupGlass, shape)
                .border(GlassStrokeWidth, GlassStroke, shape)
                .padding(24.dp),
        ) {
            Text(
                stringResource(R.string.drive_removed_title),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                color = Light,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (savedMs == null) {
                    stringResource(R.string.drive_removed_body)
                } else {
                    stringResource(R.string.drive_removed_saved, PlayerTime.format(savedMs))
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                color = Light.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(24.dp))
            PillButton(
                text = stringResource(R.string.drive_close),
                icon = null,
                onClick = onClose,
                modifier = Modifier.widthIn(min = 100.dp).focusRequester(initialFocus),
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { initialFocus.requestFocus() } }
}

/** Asked to play a file of a drive that is not connected. [type] null = a file outside the library. */
@Composable
fun DriveNeededDialog(type: UserMediaType?, onRetry: () -> Unit, onClose: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.drive_needed_title),
        body = stringResource(
            when (type) {
                UserMediaType.MOVIE -> R.string.drive_needed_movie
                UserMediaType.EPISODE -> R.string.drive_needed_episode
                UserMediaType.SHOW, null -> R.string.drive_needed_video
            },
        ),
        confirm = stringResource(R.string.explorer_retry),
        cancel = stringResource(R.string.drive_close),
        onConfirm = onRetry,
        onCancel = onClose,
    )
}
