@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.ui.components.SidePanel
import it.homecinema.tv.ui.profile.ActiveAvatar
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light

private val PROFILE_AVATAR_SIZE = 32.dp

/** Entries of the Home side menu (docs/METADATA_PLAN.md §0), in the order shown. */
enum class MenuAction(@StringRes val label: Int, @DrawableRes val icon: Int) {
    PROFILE(R.string.home_menu_profile, R.drawable.ic_person),
    REFRESH(R.string.home_menu_refresh, R.drawable.ic_refresh),
    NETWORK(R.string.home_menu_network, R.drawable.ic_network),
    SETTINGS(R.string.home_menu_settings, R.drawable.ic_settings),
    ABOUT(R.string.home_menu_about, R.drawable.ic_info),
}

/**
 * Home menu: a [SidePanel] from the left over the screen (it goes as the last child of the full-screen
 * Box). Focus enters on the first entry; Back calls [onDismiss]; [onAction] receives the chosen
 * entry (the caller closes the panel). The PROFILE entry shows [profile] (null = guest), and ABOUT a dot when
 * [updateAvailable].
 */
@Composable
internal fun SideMenu(
    visible: Boolean,
    profile: Profile?,
    updateAvailable: Boolean,
    onDismiss: () -> Unit,
    onAction: (MenuAction) -> Unit,
) {
    SidePanel(visible = visible, fromStart = true, onDismiss = onDismiss, width = 320.dp) {
        MenuAction.entries.forEach { action ->
            MenuEntry(action, profile, dot = updateAvailable && action == MenuAction.ABOUT, onClick = { onAction(action) })
        }
    }
}

@Composable
private fun MenuEntry(action: MenuAction, profile: Profile?, dot: Boolean, onClick: () -> Unit) {
    val isProfile = action == MenuAction.PROFILE
    val name = if (isProfile) profile?.name ?: stringResource(R.string.profiles_guest) else null
    ListItem(
        selected = false,
        onClick = onClick,
        headlineContent = {
            Text(stringResource(action.label), style = MaterialTheme.typography.titleMedium)
        },
        supportingContent = name?.let {
            { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        leadingContent = {
            if (isProfile) {
                ActiveAvatar(profile, PROFILE_AVATAR_SIZE)
            } else {
                Icon(
                    painterResource(action.icon),
                    contentDescription = null,
                    modifier = Modifier.size(ListItemDefaults.IconSize),
                )
            }
        },
        trailingContent = if (dot) {
            { UpdateDot() }
        } else {
            null
        },
        shape = ListItemDefaults.shape(shape = RoundedCornerShape(12.dp)),
        colors = ListItemDefaults.colors(
            contentColor = Light,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
        ),
        scale = ListItemDefaults.scale(focusedScale = 1.05f),
    )
}

/** Marks the About entry when a newer version exists; in the content colour of the row. */
@Composable
private fun UpdateDot() {
    val description = stringResource(R.string.update_dot)
    val color = LocalContentColor.current
    Box(
        Modifier.size(8.dp).background(color, CircleShape).semantics { contentDescription = description },
    )
}
