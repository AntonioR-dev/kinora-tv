package it.homecinema.tv.ui.theme

import androidx.compose.ui.unit.dp

// Shared sizes (docs/UI_DESIGN.md, "Style review (Dec 2026)").

/** Height of the top chrome: tab bar, menu button, status pill, view toggle. */
val ChromeHeight = 36.dp

/** Inset between a chrome container and its inner pill/bubbles. */
val ChromeInset = 3.dp

/** Height of what sits inside a chrome container (tab, toggle bubble). */
val ChromeInnerHeight = ChromeHeight - ChromeInset * 2

val ChromeIconSize = 18.dp
val ChromeInnerIconSize = 16.dp
val ChromeTabPadding = 18.dp
val GlassStrokeWidth = 1.dp

/** Vertical band reserved for the top bar in Home (the bar sits at the top of it). */
val TopBandHeight = 44.dp

/** Action buttons (Play, Restart, round icon buttons). */
val ActionHeight = 40.dp
val ActionIconSize = 18.dp
val ActionPaddingH = 22.dp

// Launch animation (docs/UI_DESIGN.md, "Launch animation (Dec 2026)").
/** Width of one tile of the animated mark. */
val LaunchTileWidth = 72.dp
/** Converted to sp at use (the wordmark ignores the system font scale, like the rest of the lockup). */
val LaunchWordmarkSize = 44.dp
