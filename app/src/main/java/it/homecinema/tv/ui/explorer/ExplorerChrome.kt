@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.explorer

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.ListingSummary
import it.homecinema.tv.ui.components.ChromePillButton
import it.homecinema.tv.ui.components.ConfirmDialog
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.settings.FolderPlace
import it.homecinema.tv.ui.settings.UseFolderAction
import it.homecinema.tv.ui.theme.ChromeHeight

/** Parts shared by the network and the local explorer. */

/** Where the folder on screen is and, once listed, what it holds. */
@Composable
fun ExplorerSubtitle(crumbs: List<String>, summary: ListingSummary?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SecondaryText(
            crumbs.joinToString(" › "),
            modifier = Modifier.weight(1f, fill = false),
            overflow = TextOverflow.StartEllipsis,
        )
        if (summary != null) {
            SecondaryText(
                "  ·  " + pluralStringResource(R.plurals.explorer_folders, summary.folders, summary.folders) + " · " +
                    pluralStringResource(R.plurals.explorer_videos, summary.videos, summary.videos),
            )
        }
    }
}

/** The button that saves the folder on screen. [action] NONE: it says that this folder is the saved one. */
@Composable
fun UseFolderButton(
    action: UseFolderAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    ChromePillButton(
        text = stringResource(
            if (action == UseFolderAction.NONE && enabled) {
                R.string.explorer_current_folder
            } else {
                R.string.explorer_use_folder
            },
        ),
        icon = R.drawable.ic_check,
        // A disabled button could not take the focus, and on an empty folder it is all there is: it only looks
        // disabled, and OK does nothing.
        onClick = { if (enabled) onClick() },
        modifier = if (enabled) modifier else modifier.alpha(0.5f).semantics { disabled() },
    )
    Spacer(Modifier.height(12.dp))
}

/** Keeps the button's slot while a folder loads or cannot be read: no layout shift. */
@Composable
fun UseFolderButtonSlot() {
    Spacer(Modifier.height(ChromeHeight + 12.dp))
}

/**
 * Asked before [folder] takes the place of the [current] source. [profileName] null = the guest.
 */
@Composable
fun UseFolderDialog(
    folder: String,
    current: FolderPlace,
    profileName: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.use_folder_title),
        body = if (profileName == null) {
            stringResource(R.string.use_folder_body_guest, folder, current.name, current.place)
        } else {
            stringResource(R.string.use_folder_body, profileName, folder, current.name, current.place)
        },
        confirm = stringResource(R.string.use_folder_yes),
        cancel = stringResource(R.string.cancel),
        onConfirm = onConfirm,
        onCancel = onCancel,
    )
}
