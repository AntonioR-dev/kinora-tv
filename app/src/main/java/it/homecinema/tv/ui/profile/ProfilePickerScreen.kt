package it.homecinema.tv.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileRules
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light

/** Positions of the approved mockups, in dp on the 960 x 540 screen. */
private class Metrics(val titleY: Dp, val rowY: List<Dp>, val circle: Dp, val pitch: Dp)

private fun metricsOf(firstRun: Boolean, rows: Int): Metrics = when {
    firstRun -> Metrics(118.dp, listOf(312.dp), 112.dp, 180.dp)
    rows == 1 -> Metrics(122.dp, listOf(278.dp), 112.dp, 144.dp)
    else -> Metrics(76.dp, listOf(196.dp, 368.dp), 88.dp, 128.dp)
}

/**
 * "Who's watching?" (or the welcome on the first run): the profiles, "Add Profile" and the guest.
 * [focusKey] is the [PickerItem.key] focused on entry.
 */
@Composable
fun ProfilePickerScreen(
    profiles: List<Profile>,
    focusKey: String,
    onProfile: (Profile) -> Unit,
    onAdd: () -> Unit,
    onGuest: () -> Unit,
) {
    val items = remember(profiles) { PickerLayout.items(profiles) }
    val rows = remember(items) { PickerLayout.rows(items) }
    val firstRun = profiles.isEmpty()
    val metrics = metricsOf(firstRun, rows.size)
    val focus = remember { FocusRequester() }

    Box(Modifier.fillMaxSize()) {
        PickerBackground(profiles)
        CenteredAt(metrics.titleY, 48.dp) {
            Text(
                stringResource(if (firstRun) R.string.profiles_welcome_title else R.string.profiles_who),
                style = MaterialTheme.typography.displaySmall,
                color = Light,
                maxLines = 1,
            )
        }
        if (firstRun) {
            CenteredAt(175.dp, 48.dp) {
                Text(
                    stringResource(R.string.profiles_welcome_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Light.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(520.dp),
                )
            }
        }
        rows.forEachIndexed { index, row ->
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = metrics.rowY[index] - metrics.circle / 2),
                horizontalArrangement = Arrangement.Center,
            ) {
                row.forEach { item ->
                    val modifier = if (item.key == focusKey) Modifier.focusRequester(focus) else Modifier
                    PickerCell(
                        item = item,
                        circle = metrics.circle,
                        width = metrics.pitch,
                        modifier = modifier,
                        onClick = {
                            when (item) {
                                is PickerItem.User -> onProfile(item.profile)
                                PickerItem.Add -> onAdd()
                                PickerItem.Guest -> onGuest()
                            }
                        },
                    )
                }
            }
        }
        if (profiles.size >= ProfileRules.MAX_PROFILES) {
            CenteredAt(494.dp, 24.dp) {
                Text(
                    stringResource(R.string.profiles_max, ProfileRules.MAX_PROFILES),
                    style = MaterialTheme.typography.bodySmall,
                    color = Light.copy(alpha = 0.6f),
                )
            }
        }
    }
    InitialFocus(focus)
}

/** A full-width band of [height] whose middle is at [y] from the top. */
@Composable
private fun BoxScope.CenteredAt(y: Dp, height: Dp, content: @Composable () -> Unit) {
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .offset(y = y - height / 2)
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun PickerCell(item: PickerItem, circle: Dp, width: Dp, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val label = when (item) {
        is PickerItem.User -> item.profile.name
        PickerItem.Add -> stringResource(R.string.profiles_add)
        PickerItem.Guest -> stringResource(R.string.profiles_guest)
    }
    Column(Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        FocusableCircle(circle, onClick, modifier.onFocusChanged { focused = it.isFocused }) {
            when (item) {
                is PickerItem.User -> ProfileAvatar(item.profile.avatar, item.profile.name, item.profile.color, circle)
                PickerItem.Add -> AddAvatar(circle)
                PickerItem.Guest -> GuestAvatar(circle)
            }
        }
        Spacer(Modifier.height(13.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = Light.copy(alpha = if (focused) 1f else 0.7f),
            maxLines = if (item == PickerItem.Add) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(width).offset(y = if (focused) 3.dp else 0.dp),
        )
    }
}

private val DEFAULT_GLOWS = listOf("blue", "purple", "teal")

/** Three large painted gradients in the profiles' colors (no blur on API 28), darkened by a scrim. */
@Composable
private fun PickerBackground(profiles: List<Profile>) {
    val colors = remember(profiles) {
        (profiles.map { it.color } + DEFAULT_GLOWS).distinct().take(3).map { rgb(AvatarCatalog.colors(it).top) }
    }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Dark)
        glow(colors[0], 130.dp.toPx(), 80.dp.toPx(), 520.dp.toPx(), 0.62f)
        glow(colors[1], 850.dp.toPx(), 140.dp.toPx(), 500.dp.toPx(), 0.55f)
        glow(colors[2], 520.dp.toPx(), 560.dp.toPx(), 520.dp.toPx(), 0.55f)
        drawRect(Color.Black.copy(alpha = 0.4f))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.glow(color: Color, x: Float, y: Float, radius: Float, alpha: Float) {
    drawRect(
        Brush.radialGradient(
            0f to color.copy(alpha = alpha),
            0.45f to color.copy(alpha = alpha * 0.55f),
            1f to color.copy(alpha = 0f),
            center = Offset(x, y),
            radius = radius,
        ),
    )
}
