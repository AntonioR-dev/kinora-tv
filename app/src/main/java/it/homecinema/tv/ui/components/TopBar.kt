@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabDefaults
import androidx.tv.material3.TabRow
import androidx.tv.material3.TabRowDefaults
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.BarGlass
import it.homecinema.tv.ui.theme.BarGlassFocused
import it.homecinema.tv.ui.theme.ChromeHeight
import it.homecinema.tv.ui.theme.ChromeIconSize
import it.homecinema.tv.ui.theme.ChromeInnerHeight
import it.homecinema.tv.ui.theme.ChromeInset
import it.homecinema.tv.ui.theme.ChromeTabPadding
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.SelectedFaint

enum class Section(@StringRes val label: Int) {
    HOME(R.string.tab_home),
    MOVIES(R.string.tab_movies),
    SERIES(R.string.tab_series),
}

/** Duration of the tab container's transition to "focused" (fill and border). */
private const val BAR_FOCUS_MS = 150

private val STATUS_GAP = 12.dp
private val STATUS_WIDTH_WITH_PROFILE = 228.dp

/**
 * Top bar (h [ChromeHeight], 36 dp) in Apple TV style: 36 dp round menu button on the left, sections in the center in a
 * glass pill ([BarGlass] with a [GlassStroke] border, [ChromeInset] 3 dp around 30 dp tabs), optional [status] on the right (status
 * line, not focusable; at most 260 dp wide, 228 dp with [profile]), [profile] (the avatar button) at the far
 * right.
 * The selected section is a faint pill ([SelectedFaint], [Light] text) when focus is outside
 * the bar, and a solid one ([Light], [Dark] text) when the bar has focus; focus on the bar is also visible
 * from the container lightening up ([BarGlassFocused] and a [Light] border at 35%), because tv-material
 * does not scale the tabs up.
 * For the remote the bar has two levels, although it is drawn as one line: the menu button and the avatar
 * form a row "above" the sections. Up from a section goes to the menu button, Left/Right moves between
 * the two buttons, Down goes back to the selected section; Left/Right on the sections never leaves them.
 * The section changes on tab focus ([onSelect]); when focus re-enters the bar it returns to the
 * selected tab ([selectedTabFocus] + `focusRestorer`).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TopBar(
    selected: Section,
    onSelect: (Section) -> Unit,
    onMenu: () -> Unit,
    selectedTabFocus: FocusRequester,
    modifier: Modifier = Modifier,
    status: (@Composable () -> Unit)? = null,
    profile: (@Composable (Modifier) -> Unit)? = null,
) {
    var rowFocused by remember { mutableStateOf(false) }
    val menuFocus = remember { FocusRequester() }
    val profileFocus = remember { FocusRequester() }
    // States (without `by`) read only while drawing: the animation redraws the container, it does not recompose the bar.
    val containerFill = animateColorAsState(
        targetValue = if (rowFocused) BarGlassFocused else BarGlass,
        animationSpec = tween(BAR_FOCUS_MS),
        label = "barFill",
    )
    val containerStroke = animateColorAsState(
        targetValue = if (rowFocused) Light.copy(alpha = 0.35f) else GlassStroke,
        animationSpec = tween(BAR_FOCUS_MS),
        label = "barStroke",
    )
    Box(modifier.fillMaxWidth().height(ChromeHeight)) {
        // First focusable child: the caller's `focusRequester` on the bar lands here, as before.
        MenuButton(
            onClick = onMenu,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .focusRequester(menuFocus)
                .focusProperties {
                    up = FocusRequester.Cancel
                    start = FocusRequester.Cancel
                    end = if (profile != null) profileFocus else FocusRequester.Cancel
                    down = selectedTabFocus
                },
        )
        TabRow(
            selectedTabIndex = selected.ordinal,
            // Glass pill: 3 + 30 (tab) + 3 = 36 dp; the border is only drawn.
            // When focus re-enters the bar it returns to the active section:
            // otherwise it would go to the nearest tab, changing section.
            modifier = Modifier
                .align(Alignment.Center)
                // Like background + border with CircleShape: fill, then a 1 dp border inside.
                .drawBehind {
                    val radius = size.minDimension / 2
                    drawRoundRect(containerFill.value, cornerRadius = CornerRadius(radius))
                    val stroke = GlassStrokeWidth.toPx()
                    drawRoundRect(
                        containerStroke.value,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(radius - stroke / 2),
                        style = Stroke(stroke),
                    )
                }
                .padding(ChromeInset)
                .onFocusChanged { rowFocused = it.hasFocus }
                .focusRestorer(selectedTabFocus),
            containerColor = Color.Transparent,
            indicator = { tabPositions, doesTabRowHaveFocus ->
                tabPositions.getOrNull(selected.ordinal)?.let { position ->
                    // With `key` the pill is recreated when the row's focus changes: its color (animated by
                    // tv-material) switches together with the text, which is not animated, with no flashes of text on the wrong color.
                    key(doesTabRowHaveFocus) {
                        TabRowDefaults.PillIndicator(
                            currentTabPosition = position,
                            doesTabRowHaveFocus = doesTabRowHaveFocus,
                            activeColor = Light,
                            inactiveColor = SelectedFaint,
                        )
                    }
                }
            },
        ) {
            Section.entries.forEach { section ->
                key(section) {
                    Tab(
                        selected = section == selected,
                        onFocus = { onSelect(section) },
                        modifier = (if (section == selected) Modifier.focusRequester(selectedTabFocus) else Modifier)
                            .focusProperties {
                                up = menuFocus
                                if (section == Section.entries.first()) start = FocusRequester.Cancel
                                if (section == Section.entries.last()) end = FocusRequester.Cancel
                            },
                        colors = TabDefaults.pillIndicatorTabColors(
                            contentColor = Light.copy(alpha = 0.8f),
                            // Selected tab without focus: faint pill underneath, light text.
                            selectedContentColor = Light,
                            // A focused tab that is not yet selected has no light pill underneath.
                            focusedContentColor = Light,
                            focusedSelectedContentColor = Dark,
                        ),
                    ) {
                        Text(
                            stringResource(section.label),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            // Fixed height: the bar must stay 36 dp.
                            modifier = Modifier
                                .height(ChromeInnerHeight)
                                .padding(horizontal = ChromeTabPadding)
                                .wrapContentHeight(Alignment.CenterVertically),
                        )
                    }
                }
            }
        }
        if (status != null) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    // With the profile button the pill starts further left, but must not reach the tabs.
                    .widthIn(max = if (profile != null) STATUS_WIDTH_WITH_PROFILE + ChromeHeight + STATUS_GAP else 260.dp)
                    .padding(end = if (profile != null) ChromeHeight + STATUS_GAP else 0.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                status()
            }
        }
        // Last, so that focus requested on the bar still lands on the menu button.
        if (profile != null) {
            Box(Modifier.align(Alignment.CenterEnd)) {
                profile(
                    Modifier
                        .focusRequester(profileFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            start = menuFocus
                            end = FocusRequester.Cancel
                            down = selectedTabFocus
                        },
                )
            }
        }
    }
}

/**
 * 36 dp round menu button of the bar: [BarGlass] glass with a [GlassStroke] border, [Light] icon;
 * when focused solid [Light], [Dark] icon, scale 1.05 (like [RoundIconButton]).
 */
@Composable
private fun MenuButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(ChromeHeight).focusLabel(stringResource(R.string.menu)),
        scale = IconButtonDefaults.scale(focusedScale = FOCUSED_BUTTON_SCALE),
        glow = IconButtonDefaults.glow(),
        shape = IconButtonDefaults.shape(shape = CircleShape),
        colors = IconButtonDefaults.colors(
            containerColor = BarGlass,
            contentColor = Light,
            focusedContainerColor = Light,
            focusedContentColor = Dark,
            pressedContainerColor = Light,
            pressedContentColor = Dark,
        ),
        border = IconButtonDefaults.border(
            border = Border(BorderStroke(GlassStrokeWidth, GlassStroke), shape = CircleShape),
            focusedBorder = Border.None,
        ),
    ) {
        Icon(
            painterResource(R.drawable.ic_menu),
            contentDescription = stringResource(R.string.menu),
            modifier = Modifier.size(ChromeIconSize),
        )
    }
}
