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
import it.homecinema.tv.data.server.PlayFailure
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.ui.components.ConfirmDialog
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.player.PlayerTime
import it.homecinema.tv.ui.settings.serverTexts
import it.homecinema.tv.ui.settings.serverTitle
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
    LostCard(R.string.drive_removed_title, R.string.drive_removed_body, savedMs, onClose)
}

/** In place of the player once the server can no longer be reached. */
@Composable
fun ServerLostScreen(savedMs: Long?, onClose: () -> Unit) {
    LostCard(R.string.plex_lost_title, R.string.plex_lost_body, savedMs, onClose)
}

@Composable
private fun LostCard(title: Int, unsaved: Int, savedMs: Long?, onClose: () -> Unit) {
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
                stringResource(title),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                color = Light,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (savedMs == null) {
                    stringResource(unsaved)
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

/**
 * A file of a server that cannot be played. [onConfirm] null: only "Close"; else [confirm] is the other button.
 */
@Composable
fun ServerPlayDialog(
    failure: PlayFailure,
    source: ServerSource,
    type: UserMediaType?,
    confirm: Int?,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
) {
    val texts = serverTexts(source.type)
    val server = serverTitle(source)
    val title = when (failure) {
        PlayFailure.UNREACHABLE -> texts.playUnreachableTitle
        PlayFailure.NOT_ALLOWED -> texts.playRefusedTitle
        PlayFailure.SIGN_IN, PlayFailure.GONE, PlayFailure.OTHER -> R.string.player_error_title
    }
    val body = when (failure) {
        PlayFailure.UNREACHABLE -> stringResource(
            if (type == UserMediaType.EPISODE) {
                texts.playUnreachableEpisode
            } else {
                texts.playUnreachableMovie
            },
            server,
        )
        PlayFailure.NOT_ALLOWED -> stringResource(texts.playRefusedBody, server)
        PlayFailure.SIGN_IN -> stringResource(texts.signInExpired)
        PlayFailure.GONE -> stringResource(texts.playGone)
        PlayFailure.OTHER -> stringResource(R.string.error_generic)
    }
    val close = stringResource(R.string.drive_close)
    ConfirmDialog(
        title = stringResource(title),
        body = body,
        confirm = confirm?.let { stringResource(it) } ?: close,
        cancel = confirm?.let { close },
        onConfirm = if (confirm == null) onClose else onConfirm,
        onCancel = onClose,
    )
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
