@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.data.smb.Breadcrumb
import it.homecinema.tv.data.smb.ExplorerNav
import it.homecinema.tv.data.smb.FolderCap
import it.homecinema.tv.data.smb.FolderListing
import it.homecinema.tv.data.smb.RawShare
import it.homecinema.tv.data.smb.SmbBrowser
import it.homecinema.tv.data.smb.SmbServer
import it.homecinema.tv.data.smb.SmbStage
import it.homecinema.tv.data.smb.smbErrorMessage
import it.homecinema.tv.data.smb.smbLogDescription
import it.homecinema.tv.ui.components.ChromePillButton
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** What the list shows for a location. */
private sealed interface Content {
    data object Loading : Content
    class Shares(val shares: List<RawShare>) : Content
    class Folders(val listing: FolderListing) : Content
    class Failed(@StringRes val message: Int) : Content
}

/** [content] belongs to [nav]: a result is shown only for the location it was requested for. */
private class Shown(val nav: ExplorerNav, val content: Content)

/**
 * File explorer: ONE screen with an internal location stack ([ExplorerNav]). Level 0 lists the PC's shares,
 * the others the folders of a share. Back goes up one level (at the share list it falls through to FilmApp, which
 * returns to the sign-in). The button at the top saves the current folder as the library folder.
 */
@Composable
fun NetworkExplorerScreen(
    fields: LoginFields,
    login: SmbLogin,
    browser: SmbBrowser,
    saved: SmbServer?,
    saveFailed: Boolean,
    onUseFolder: (SmbServer) -> Unit,
) {
    val host = fields.host
    val hostLabel = fields.label ?: host
    var nav by remember { mutableStateOf(ExplorerNav()) }
    var focusChild by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(Shown(ExplorerNav(), Content.Loading)) }
    var attempt by remember { mutableIntStateOf(0) }
    var confirmReplace by remember { mutableStateOf(false) }
    var enterShare by remember { mutableStateOf(false) }
    // Listings already seen, for the life of the screen: going back is instant.
    val cache = remember { HashMap<ExplorerNav, Content>() }
    val ids = remember { RequestIds() }
    val listState = rememberLazyListState()
    val rowFocus = remember { FocusRequester() }
    val topFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    val content = if (shown.nav == nav) shown.content else Content.Loading
    val names: List<String> = when (content) {
        is Content.Shares -> content.shares.map { it.name }
        is Content.Folders -> content.listing.folders
        else -> emptyList()
    }

    LaunchedEffect(nav, attempt) {
        val id = ids.next()
        val here = nav
        cache[here]?.let {
            shown = Shown(here, it)
            return@LaunchedEffect
        }
        shown = Shown(here, Content.Loading)
        val stage = if (here.share == null) SmbStage.SHARES else SmbStage.FOLDER
        val result: Content = try {
            withTimeoutOrNull(LIST_TIMEOUT_MS) {
                if (here.share == null) {
                    val list = sortedShares(browser.listShares())
                    if (list.isEmpty()) Content.Failed(R.string.error_shares) else Content.Shares(list)
                } else {
                    Content.Folders(browser.listFolders(here.share, here.path))
                }
            } ?: Content.Failed(R.string.error_slow)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Class and SMB status only: never the PC, the user, the password or the message.
            Log.w("FilmPerf", "smb explorer list failed: ${smbLogDescription(e)}")
            Content.Failed(smbErrorMessage(e, login.guest, stage))
        }
        if (!ids.isCurrent(id)) return@LaunchedEffect
        if (result is Content.Shares || result is Content.Folders) cache[here] = result
        shown = Shown(here, result)
    }

    // Focus: the row we came back from, else the first one; no subfolders: the top button; error: "Try again".
    LaunchedEffect(shown) {
        val c = shown.content
        if (c is Content.Loading) return@LaunchedEffect
        val list = when (c) {
            is Content.Shares -> c.shares.map { it.name }
            is Content.Folders -> c.listing.folders
            else -> emptyList()
        }
        val index = focusIndex(list, focusChild)
        withFrameNanos { }
        if (index != null) {
            listState.scrollToItem(index)
            withFrameNanos { }
            runCatching { rowFocus.requestFocus() }
        } else if (c is Content.Failed) {
            runCatching { retryFocus.requestFocus() }
        } else if (c is Content.Folders) {
            runCatching { topFocus.requestFocus() }
        }
        focusChild = null
    }

    BackHandler(enabled = !nav.isShareList && !confirmReplace && !enterShare) {
        val up = nav.up()
        focusChild = up.previousChild
        nav = up.nav
    }

    fun candidate(): SmbServer? = nav.share?.let { share ->
        SmbServer(
            host = host,
            share = share,
            folder = nav.path,
            username = login.username,
            domain = login.domain,
            password = login.password,
            guest = login.guest,
        )
    }

    fun save() {
        candidate()?.let(onUseFolder)
    }

    val title = if (nav.isShareList) hostLabel else nav.path.substringAfterLast('\\').ifEmpty { nav.share.orEmpty() }
    ScreenScaffold(
        title = title,
        subtitle = {
            if (nav.isShareList) {
                if (content is Content.Shares) {
                    SecondaryText(stringResource(R.string.explorer_shares) + " · " + content.shares.size)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SecondaryText(
                        Breadcrumb.of(hostLabel, nav.share, nav.path).joinToString(" › "),
                        modifier = Modifier.weight(1f, fill = false),
                        overflow = TextOverflow.StartEllipsis,
                    )
                    if (content is Content.Folders) {
                        val s = content.listing.summary
                        SecondaryText(
                            "  ·  " + pluralStringResource(R.plurals.explorer_folders, s.folders, s.folders) + " · " +
                                pluralStringResource(R.plurals.explorer_videos, s.videos, s.videos),
                        )
                    }
                }
            }
        },
    ) {
        val action = useFolderAction(saved, candidate())
        if (!nav.isShareList && content is Content.Folders) {
            ChromePillButton(
                text = stringResource(
                    if (action == UseFolderAction.NONE) R.string.explorer_current_folder else R.string.explorer_use_folder,
                ),
                icon = R.drawable.ic_check,
                onClick = {
                    when (action) {
                        UseFolderAction.SAVE -> save()
                        UseFolderAction.CONFIRM_REPLACE -> confirmReplace = true
                        UseFolderAction.NONE -> Unit
                    }
                },
                modifier = Modifier.focusRequester(topFocus),
            )
            Spacer(Modifier.height(12.dp))
        } else if (!nav.isShareList) {
            // Keeps the button's slot while a level loads: no layout shift.
            Spacer(Modifier.height(ChromeHeight + 12.dp))
        }
        if (saveFailed) {
            Text(
                stringResource(R.string.error_save),
                style = MaterialTheme.typography.bodySmall,
                color = Light.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(8.dp))
        }
        when (content) {
            Content.Loading -> SecondaryText(stringResource(R.string.explorer_loading))
            is Content.Failed -> Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(content.message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Light.copy(alpha = 0.85f),
                    maxLines = 3,
                )
                Spacer(Modifier.height(10.dp))
                MenuRow(
                    stringResource(R.string.explorer_retry),
                    { attempt++ },
                    Modifier.focusRequester(retryFocus),
                )
                if (nav.isShareList) {
                    MenuRow(stringResource(R.string.explorer_enter_share), { enterShare = true })
                }
            }
            is Content.Shares, is Content.Folders -> {
                val remarks = (content as? Content.Shares)?.shares?.associate { it.name to it.remark }.orEmpty()
                val target = remember(shown) { focusIndex(names, focusChild) }
                if (content is Content.Folders && names.isEmpty()) {
                    Text(
                        stringResource(R.string.explorer_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Light.copy(alpha = 0.6f),
                    )
                }
                LazyColumn(Modifier.fillMaxWidth(), state = listState) {
                    itemsIndexed(names, key = { _, name -> name }) { index, name ->
                        MenuRow(
                            label = name,
                            leadingIcon = if (content is Content.Shares) R.drawable.ic_network else R.drawable.ic_folder,
                            value = remarks[name]?.takeIf { it.isNotEmpty() },
                            onClick = {
                                focusChild = null
                                nav = nav.enter(name)
                            },
                            modifier = if (index == target) Modifier.focusRequester(rowFocus) else Modifier,
                        )
                    }
                    if (content is Content.Folders && content.listing.capped) {
                        item {
                            SecondaryText(
                                stringResource(R.string.explorer_capped, FolderCap.MAX),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmReplace) {
        fun cancel() {
            confirmReplace = false
            runCatching { topFocus.requestFocus() }
        }
        ReplaceDialog(
            onReplace = {
                confirmReplace = false
                save()
            },
            onCancel = ::cancel,
        )
    }

    if (enterShare) {
        fun close() {
            enterShare = false
            runCatching { retryFocus.requestFocus() }
        }
        TextEntryDialog(
            label = stringResource(R.string.explorer_enter_share),
            initial = "",
            secret = false,
            onConfirm = {
                val name = cleanShareName(it)
                enterShare = false
                if (name.isNotEmpty()) {
                    focusChild = null
                    nav = ExplorerNav(name, "")
                } else {
                    close()
                }
            },
            onDismiss = ::close,
        )
    }
}

/** Centered card like the player's error card: "Replace the library folder?" with [Replace] and [Cancel]. */
@Composable
private fun ReplaceDialog(onReplace: () -> Unit, onCancel: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val replaceFocus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(520.dp)
                    .background(PopupGlass, shape)
                    .border(1.dp, GlassStroke, shape)
                    .padding(24.dp),
            ) {
                Text(
                    stringResource(R.string.replace_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                    color = Light,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.replace_body),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    color = Light.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(
                        text = stringResource(R.string.replace_yes),
                        icon = null,
                        onClick = onReplace,
                        primary = true,
                        modifier = Modifier.focusRequester(replaceFocus),
                    )
                    PillButton(
                        text = stringResource(R.string.cancel),
                        icon = null,
                        onClick = onCancel,
                        primary = false,
                    )
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { replaceFocus.requestFocus() } }
    }
}
