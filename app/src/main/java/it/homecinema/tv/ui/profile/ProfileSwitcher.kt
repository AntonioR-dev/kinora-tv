@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.SidePanel
import it.homecinema.tv.ui.theme.Light

private val CIRCLE = 72.dp

// Positions of the approved mockup. With three rows (5 or more profiles) they are closer, to fit 540 dp.
private val GRID_TOP = 24.dp
private val ROW_HEIGHT = 124.dp
private val COMPACT_GRID_TOP = 8.dp
private val COMPACT_ROW_HEIGHT = 114.dp
/** A compact row whose "Add Profile" label takes two lines. */
private val COMPACT_ADD_ROW_HEIGHT = 122.dp
private const val FOCUSED_SCALE = 1.1f

/**
 * Quick profile switcher: a [SidePanel] from the right (last child of a full-screen Box), 3 circles per row
 * and "Profile Settings" at the bottom. Focus enters on the profile in use; Back calls [onDismiss].
 */
@Composable
fun ProfileSwitcher(
    visible: Boolean,
    profiles: List<Profile>,
    active: Active,
    onDismiss: () -> Unit,
    onProfile: (Profile) -> Unit,
    onGuest: () -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
) {
    val items = remember(profiles) { SwitcherLayout.items(profiles) }
    val initialKey = SwitcherLayout.initialKey(items, active.key)
    val initialFocus = remember { FocusRequester() }

    SidePanel(visible = visible, fromStart = false, onDismiss = onDismiss, initialFocus = initialFocus) {
        Text(
            stringResource(R.string.profiles_title),
            style = MaterialTheme.typography.headlineMedium,
            color = Light,
            maxLines = 1,
        )
        val rows = SwitcherLayout.rows(items)
        val compact = rows.size > 2
        Spacer(Modifier.height(if (compact) COMPACT_GRID_TOP else GRID_TOP))
        // One child of the panel, so its spacing does not apply between the rows of circles.
        Column(Modifier.fillMaxWidth()) {
            rows.forEach { row ->
                val height = when {
                    !compact -> ROW_HEIGHT
                    PickerItem.Add in row -> COMPACT_ADD_ROW_HEIGHT
                    else -> COMPACT_ROW_HEIGHT
                }
                Row(Modifier.fillMaxWidth().height(height)) {
                    row.forEach { item ->
                        SwitcherCell(
                            item = item,
                            current = item.key == active.key,
                            circleModifier = if (item.key == initialKey) Modifier.focusRequester(initialFocus) else Modifier,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                when (item) {
                                    is PickerItem.User -> onProfile(item.profile)
                                    PickerItem.Guest -> onGuest()
                                    PickerItem.Add -> onAdd()
                                }
                            },
                        )
                    }
                    repeat(SwitcherLayout.COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Light.copy(alpha = 0.12f)))
        MenuRow(label = stringResource(R.string.profiles_settings), onClick = onSettings)
    }
}

@Composable
private fun SwitcherCell(
    item: PickerItem,
    current: Boolean,
    circleModifier: Modifier,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val label = when (item) {
        is PickerItem.User -> item.profile.name
        PickerItem.Add -> stringResource(R.string.profiles_add)
        PickerItem.Guest -> stringResource(R.string.profiles_guest)
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(CIRCLE)) {
            FocusableCircle(
                size = CIRCLE,
                onClick = onClick,
                modifier = circleModifier
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { selected = current },
                focusedScale = FOCUSED_SCALE,
            ) {
                when (item) {
                    is PickerItem.User -> ProfileAvatar(item.profile.avatar, item.profile.name, item.profile.color, CIRCLE)
                    PickerItem.Add -> AddAvatar(CIRCLE)
                    PickerItem.Guest -> GuestAvatar(CIRCLE)
                }
            }
            if (current) {
                // Outside the circle's clip; it follows the edge when the circle grows.
                val shift = if (focused) CIRCLE * ((FOCUSED_SCALE - 1f) / 2) else 0.dp
                // Above the focused circle, which the TV surface raises.
                CurrentBadge(CIRCLE * 0.28f, Modifier.align(Alignment.BottomEnd).offset(shift, shift).zIndex(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = Light.copy(alpha = if (focused) 1f else 0.7f),
            maxLines = if (item == PickerItem.Add) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
