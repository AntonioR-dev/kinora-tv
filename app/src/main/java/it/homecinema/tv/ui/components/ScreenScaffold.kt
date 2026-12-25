@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light

/** Page with a title and TV-safe margins. */
@Composable
fun ScreenScaffold(
    title: String,
    subtitle: (@Composable () -> Unit)? = null,
    /** For a title the app did not write (a folder name): a long one is cut instead of wrapping. */
    titleMaxLines: Int = Int.MAX_VALUE,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 48.dp, vertical = 27.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            subtitle()
            Spacer(Modifier.height(12.dp))
        } else {
            Spacer(Modifier.height(20.dp))
        }
        content()
    }
}

/** Header of a group of rows, with an optional [note] at its right. */
@Composable
fun SectionHeader(title: String, note: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = Light.copy(alpha = 0.6f))
        if (note != null) SecondaryText(note)
    }
}

/** Secondary text under a title: bodySmall, Light at 60%. */
@Composable
fun SecondaryText(text: String, modifier: Modifier = Modifier, overflow: TextOverflow = TextOverflow.Clip) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = Light.copy(alpha = 0.6f),
        maxLines = 1,
        overflow = overflow,
    )
}

/**
 * Row selectable with the remote. [leadingIcon]: small icon before the label; [trailingContent]: custom
 * trailing element (replaces [value]). [leadingContent]: custom leading element (replaces [leadingIcon]).
 * [supporting]: second line. A row that is not [enabled] does nothing when selected.
 */
@Composable
fun MenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    @DrawableRes leadingIcon: Int? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        // tv-material keeps a disabled item focusable, with a focus that can hardly be seen.
        modifier = modifier.focusProperties { canFocus = enabled }.padding(vertical = 2.dp),
        enabled = enabled,
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = supporting?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        leadingContent = leadingContent?.let { content -> { content() } } ?: leadingIcon?.let {
            { Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(24.dp)) }
        },
        // Bounded, so that a long value (the name of a source) never squeezes the label out.
        trailingContent = trailingContent ?: value?.let {
            { Text(it, Modifier.widthIn(max = ValueMaxWidth), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
    )
}

/** Widest value shown at the right of a [MenuRow]. */
private val ValueMaxWidth = 420.dp

/** Size of the checkbox square. */
private val CheckboxSize = 22.dp

/**
 * Row with a checkbox: OK toggles it. The box follows the row's content color (light on the dark row,
 * dark on the focused light row): off = 2 px stroke at 40%, empty; on = filled, with the check in the opposite color.
 */
@Composable
fun CheckboxRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    MenuRow(
        label = label,
        supporting = supporting,
        onClick = { onCheckedChange(!checked) },
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
        },
        trailingContent = { CheckboxBox(checked) },
    )
}

@Composable
private fun CheckboxBox(checked: Boolean) {
    val color = LocalContentColor.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .size(CheckboxSize)
            .then(
                if (checked) {
                    Modifier.background(color, shape)
                } else {
                    Modifier.border(2.dp, color.copy(alpha = 0.4f), shape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = if (color.luminance() > 0.5f) Dark else Light,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
