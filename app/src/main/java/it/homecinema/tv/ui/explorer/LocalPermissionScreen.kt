@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.explorer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.local.currentStorageAccess
import it.homecinema.tv.data.local.mediaPermission
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.theme.Light

private const val PREFS = "local_access"
private const val ASKED = "asked"

/** What the app may read, and how to ask for more. [requestAllFiles] skips the dialog, which cannot give that. */
class AccessState(val access: StorageAccess, val request: () -> Unit, val requestAllFiles: () -> Unit)

/**
 * The access as it is now, read again every time the app comes back (from a system page, in particular). Nothing is
 * asked until [AccessState.request] is called.
 */
@Composable
fun rememberStorageAccess(): AccessState {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val permission = mediaPermission(Build.VERSION.SDK_INT)

    fun rationale() = activity?.shouldShowRequestPermissionRationale(permission) == true

    fun read(): StorageAccess =
        currentStorageAccess(context, asked = prefs.getBoolean(ASKED, false), rationale = rationale())

    fun markAsked() = prefs.edit { putBoolean(ASKED, true) }

    var access by remember { mutableStateOf(read()) }
    // The page opened last: if it changed nothing, the next one is tried.
    var lastPage by rememberSaveable { mutableStateOf<GrantStep?>(null) }
    // The "all files" row keeps its own: it starts at those pages whatever was opened to get the first access.
    var lastAllFilesPage by rememberSaveable { mutableStateOf<GrantStep?>(null) }
    var rationaleBefore by rememberSaveable { mutableStateOf(false) }
    // Dialogs in a row closed with no answer: some devices never show it.
    var unanswered by rememberSaveable { mutableIntStateOf(0) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // "Asked" is only the dialog, once answered: a settings page, or a dialog still open, would read as blocked.
        if (answeredDialog(granted, rationaleBefore, rationale())) {
            markAsked()
            unanswered = 0
        } else if (++unanswered > 1) {
            // Twice: the next press tries the page after the dialog.
            lastPage = GrantStep.MEDIA_PERMISSION
        }
        access = read()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = read() }

    /** The page opened, the first one that exists after [last]; null if none. */
    fun open(steps: List<GrantStep>, last: GrantStep?): GrantStep? {
        for (step in stepsAfter(steps, last)) {
            val opened = if (step == GrantStep.MEDIA_PERMISSION) {
                rationaleBefore = rationale()
                runCatching { dialog.launch(permission) }.isSuccess
            } else {
                activity != null && openPage(activity, step)
            }
            if (opened) return step
        }
        return null
    }

    return AccessState(
        access = access,
        request = {
            val steps = grantSteps(Build.VERSION.SDK_INT, blocked = access == StorageAccess.BLOCKED)
            open(steps, lastPage)?.let { lastPage = lastPageAfter(lastPage, it) }
        },
        requestAllFiles = {
            open(grantSteps(Build.VERSION.SDK_INT, blocked = true), lastAllFilesPage)?.let { lastAllFilesPage = it }
        },
    )
}

/** False if this device does not have the page. */
@SuppressLint("InlinedApi") // the "all files" steps only exist from API 30 (see grantSteps)
private fun openPage(activity: Activity, step: GrantStep): Boolean {
    val own = Uri.fromParts("package", activity.packageName, null)
    val intent = when (step) {
        GrantStep.ALL_FILES_APP -> Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, own)
        GrantStep.ALL_FILES_GENERAL -> Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        GrantStep.APP_DETAILS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
        GrantStep.MEDIA_PERMISSION -> return false
    }
    return try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** Why the files are needed, or, once [blocked], where to allow them. */
@Composable
fun LocalPermissionScreen(blocked: Boolean, onContinue: () -> Unit, onNotNow: () -> Unit) {
    val focus = remember { FocusRequester() }
    ScreenScaffold(stringResource(R.string.local_library)) {
        Column(Modifier.padding(horizontal = 16.dp).widthIn(max = 640.dp)) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(if (blocked) R.string.local_blocked_title else R.string.local_permission_title),
                style = MaterialTheme.typography.titleLarge,
                color = Light,
            )
            val paragraphs = if (blocked) {
                listOf(R.string.local_blocked_body, R.string.local_blocked_how)
            } else {
                listOf(R.string.local_permission_why, R.string.local_permission_read_only, R.string.local_permission_next)
            }
            paragraphs.forEach { paragraph ->
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(paragraph),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Light.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(
                    text = stringResource(if (blocked) R.string.local_open_settings else R.string.local_continue),
                    icon = null,
                    onClick = onContinue,
                    modifier = Modifier.focusRequester(focus),
                )
                PillButton(
                    text = stringResource(R.string.local_not_now),
                    icon = null,
                    onClick = onNotNow,
                    primary = false,
                )
            }
        }
    }
    InitialFocus(focus, key = blocked)
}
