package it.homecinema.tv.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass
import java.util.Locale

/** Width of the menu (glass). */
private val MENU_WIDTH = 240.dp

/** The focused item sticks out this far beyond the sides of the menu, as in the reference design. */
private val PILL_OUTSET = 6.dp

private val ROW_HEIGHT = 38.dp
private const val MAX_ROWS = 7

/** Horizontal inner margin of the items and the title. */
private val ITEM_PADDING = 16.dp

/** Round buttons: diameter and gap between one and the next (also used to align the menus). */
internal val BUTTON_SIZE = 40.dp
internal val BUTTON_GAP = 10.dp

/** Right margin of the button row (right edge at x 912 of 960). */
internal val SIDE_MARGIN = 48.dp

/** Distance from the bottom of the screen to the bottom edge of the menus (y 396 of 540: 12 dp above the buttons). */
private val MENU_BOTTOM = 144.dp

/** Distance from the right edge of the screen to the right edge of button [b]. */
internal fun buttonEndInset(b: PlayerButton): Dp =
    SIDE_MARGIN + (BUTTON_SIZE + BUTTON_GAP) * (PlayerButton.entries.size - 1 - b.ordinal)

/**
 * Open menu, drawn in the same Box as the controls: never a Popup or Dialog, which would add a
 * window on top of the HDR video surface. Its right edge matches that of the button that opens it.
 */
@Composable
internal fun PlayerMenuLayer(ui: PlayerUiState, modifier: Modifier = Modifier) {
    val open = ui.focus as? PlayerFocus.Menu
    // During the closing animation the content of the last open menu is still needed.
    val last = remember { arrayOfNulls<PlayerFocus.Menu>(1) }
    if (open != null) last[0] = open
    val shown = open ?: last[0]
    val origin = TransformOrigin(1f, 1f)
    AnimatedVisibility(
        visible = open != null,
        enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.94f, transformOrigin = origin),
        exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.94f, transformOrigin = origin),
        modifier = modifier.padding(
            end = (shown?.let { buttonEndInset(it.b) } ?: SIDE_MARGIN) - PILL_OUTSET,
            bottom = MENU_BOTTOM,
        ),
    ) {
        val menu = shown ?: return@AnimatedVisibility
        val items = menuItems(menu.b, ui)
        // While closing, no item stays highlighted.
        PlayerMenu(menuTitle(menu.b), items, focusedIndex = if (open != null) menu.index else -1)
    }
}

@Composable
private fun menuTitle(b: PlayerButton): String = stringResource(
    when (b) {
        PlayerButton.SPEED -> R.string.player_menu_speed
        PlayerButton.SUBTITLES -> R.string.player_menu_subtitles
        PlayerButton.AUDIO -> R.string.player_menu_audio
        PlayerButton.ZOOM -> R.string.player_menu_zoom
    },
)

@Composable
internal fun labelStrings(): LabelStrings {
    val unknown = stringResource(R.string.player_lang_unknown)
    val forced = stringResource(R.string.player_track_forced)
    val track = stringResource(R.string.player_track_unknown)
    val mono = stringResource(R.string.player_channels_mono)
    val stereo = stringResource(R.string.player_channels_stereo)
    return remember(unknown, forced, track, mono, stereo) {
        LabelStrings(
            unknownLanguage = unknown,
            forced = { String.format(Locale.getDefault(), forced, it) },
            track = { String.format(Locale.getDefault(), track, it) },
            mono = mono,
            stereo = stereo,
        )
    }
}

/** Items of menu [b], with the check mark on the choice in use. */
@Composable
internal fun menuItems(b: PlayerButton, ui: PlayerUiState): List<MenuItem> {
    val checked = ui.menuChecked(b)
    return when (b) {
        PlayerButton.SPEED -> SpeedMenu.SPEEDS.mapIndexed { i, f -> MenuItem(SpeedMenu.label(f), i == checked) }
        PlayerButton.SUBTITLES -> {
            val off = MenuItem(stringResource(R.string.player_sub_off), checked == 0)
            val labels = TrackLabels.textLabels(ui.text.map { it.spec }, labelStrings())
            val delay = MenuItem(
                stringResource(R.string.player_sub_delay),
                checked = false,
                value = stringResource(R.string.player_sub_delay_value, SubtitleDelayRules.label(ui.subtitleDelayMs, Locale.getDefault())),
            )
            listOf(off) + labels.mapIndexed { i, label -> MenuItem(label, checked == i + 1) } + delay
        }
        PlayerButton.AUDIO -> TrackLabels.audioLabels(ui.audio.map { it.spec }, labelStrings())
            .mapIndexed { i, label -> MenuItem(label, i == checked) }
        PlayerButton.ZOOM -> listOf(
            R.string.player_zoom_fit,
            R.string.player_zoom_fill,
            R.string.player_zoom_stretch,
        ).mapIndexed { i, id -> MenuItem(stringResource(id), i == checked) }
    }
}

/**
 * Glass menu: uppercase title, at most 7 visible items (the list follows the focused item and does not
 * scroll on its own: nothing in here is focusable, the focus is virtual).
 */
@Composable
private fun PlayerMenu(title: String, items: List<MenuItem>, focusedIndex: Int) {
    val visibleRows = items.size.coerceIn(1, MAX_ROWS)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (focusedIndex - (MAX_ROWS - 1)).coerceAtLeast(0))
    LaunchedEffect(focusedIndex) {
        if (focusedIndex < 0) return@LaunchedEffect
        val first = listState.firstVisibleItemIndex
        when {
            focusedIndex < first -> listState.scrollToItem(focusedIndex)
            focusedIndex > first + MAX_ROWS - 1 -> listState.scrollToItem(focusedIndex - (MAX_ROWS - 1))
        }
    }
    Column(
        Modifier
            .width(MENU_WIDTH + PILL_OUTSET * 2)
            .drawBehind {
                // The glass is inset by PILL_OUTSET on each side: the focused pill sticks out beyond it.
                val inset = PILL_OUTSET.toPx()
                val radius = CornerRadius(18.dp.toPx())
                val panel = Size(size.width - inset * 2, size.height)
                drawRoundRect(PopupGlass, Offset(inset, 0f), panel, radius)
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    GlassStroke,
                    Offset(inset + stroke / 2, stroke / 2),
                    Size(panel.width - stroke, panel.height - stroke),
                    radius,
                    style = Stroke(stroke),
                )
            }
            .padding(vertical = 8.dp),
    ) {
        Text(
            title.uppercase(Locale.ROOT),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
            color = Light.copy(alpha = 0.55f),
            maxLines = 1,
            modifier = Modifier.padding(start = PILL_OUTSET + ITEM_PADDING, end = PILL_OUTSET + ITEM_PADDING, top = 8.dp, bottom = 6.dp),
        )
        LazyColumn(
            state = listState,
            userScrollEnabled = false,
            modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT * visibleRows),
        ) {
            itemsIndexed(items) { i, item -> MenuRow(item, focused = i == focusedIndex) }
        }
    }
}

@Composable
private fun MenuRow(item: MenuItem, focused: Boolean) {
    val color = if (focused) Dark else Light.copy(alpha = 0.9f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .then(if (focused) Modifier.background(Light, RoundedCornerShape(12.dp)) else Modifier)
            .padding(horizontal = PILL_OUTSET + ITEM_PADDING),
    ) {
        Text(
            item.label,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (item.value != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                item.value,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                color = color,
                maxLines = 1,
            )
        } else if (item.checked) {
            Spacer(Modifier.width(8.dp))
            Image(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                colorFilter = ColorFilter.tint(color),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
