package it.homecinema.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import it.homecinema.tv.update.UpdateStatus

/** The value of the "Check for updates" row; null = never checked. */
@Composable
internal fun updateStatusText(status: UpdateStatus): String? = when (status) {
    UpdateStatus.None -> null
    UpdateStatus.Checking -> stringResource(R.string.update_checking)
    UpdateStatus.UpToDate -> stringResource(R.string.update_up_to_date)
    is UpdateStatus.Available -> stringResource(R.string.update_available_value, status.version)
    UpdateStatus.Failed -> stringResource(R.string.update_failed)
    UpdateStatus.Busy -> stringResource(R.string.update_busy)
}
