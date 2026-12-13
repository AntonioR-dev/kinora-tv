package it.homecinema.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass
import kotlinx.coroutines.delay

/** Steady focus needed before the label appears. */
const val LABEL_DELAY_MS = 450L
private const val FADE_IN_MS = 150
private const val FADE_OUT_MS = 100
private val SAFE_MARGIN = 48.dp
private val LABEL_GAP = 8.dp

/** Where the chip goes relative to its button. */
enum class LabelPlacement { Below, Above }

/**
 * Holds the label request of the button that currently wants one. Only one label at a time.
 * [current] is Compose snapshot state, so the host layer reacts to it.
 */
class FocusLabels {
    class Req(
        val owner: Any,
        val text: String,
        val boundsInRoot: Rect,
        val placement: LabelPlacement,
    )

    var current: Req? by mutableStateOf(null)
        private set

    /** Replaces the current request (an owner asking again keeps the label up: the host keys on the owner). */
    fun show(owner: Any, text: String, bounds: Rect, placement: LabelPlacement) {
        current = Req(owner, text, bounds, placement)
    }

    /**
     * Clears the request only if it belongs to [owner]: the focus-gained of a new node can arrive
     * before the focus-lost of the old one.
     */
    fun hide(owner: Any) {
        if (current?.owner === owner) current = null
    }

    /** Updates text/bounds of [owner]'s request without changing who owns it; ignored for anyone else. */
    fun update(owner: Any, text: String, bounds: Rect) {
        val c = current ?: return
        if (c.owner !== owner) return
        if (c.text == text && c.boundsInRoot == bounds) return
        current = Req(owner, text, bounds, c.placement)
    }
}

val LocalFocusLabels = staticCompositionLocalOf<FocusLabels?> { null }

/** The label is drawn only once focus has stayed on [current] (an owner) long enough: [shownFor] is that owner. */
fun labelVisible(current: Any?, shownFor: Any?): Boolean = current != null && shownFor === current

/** Request to render: the live one while visible, otherwise the last visible one (kept for the fade-out). */
fun labelToRender(current: FocusLabels.Req?, shownFor: Any?, last: FocusLabels.Req?): FocusLabels.Req? =
    if (current != null && labelVisible(current.owner, shownFor)) current else last

/** X (px, in the container) of a label centred on its anchor, kept inside the [safe] band. */
fun focusLabelX(anchorLeft: Int, anchorWidth: Int, labelWidth: Int, containerWidth: Int, safe: Int): Int {
    val centred = anchorLeft + (anchorWidth - labelWidth) / 2
    val max = containerWidth - safe - labelWidth
    return if (max < safe) safe else centred.coerceIn(safe, max)
}

/** Y (px, in the container) of the label: [gap] below the anchor or [gap] above it. */
fun focusLabelY(anchorTop: Int, anchorHeight: Int, labelHeight: Int, gap: Int, placement: LabelPlacement): Int =
    when (placement) {
        LabelPlacement.Below -> anchorTop + anchorHeight + gap
        LabelPlacement.Above -> anchorTop - gap - labelHeight
    }

/**
 * Root of a screen: provides [LocalFocusLabels] and draws the label layer as the LAST child, so no
 * parent clips it (no Popup/Dialog: they steal focus and the player forbids them).
 */
@Composable
fun FocusLabelHost(
    modifier: Modifier = Modifier.fillMaxSize(),
    content: @Composable BoxScope.() -> Unit,
) {
    val labels = remember { FocusLabels() }
    Box(modifier) {
        androidx.compose.runtime.CompositionLocalProvider(LocalFocusLabels provides labels) {
            content()
        }
        FocusLabelLayer(labels)
    }
}

@Composable
private fun FocusLabelLayer(labels: FocusLabels) {
    val current = labels.current
    // Owner whose label may be drawn: set only AFTER the delay, reset the moment the owner changes.
    var shownFor by remember { mutableStateOf<Any?>(null) }
    // Last request that was visible; kept alive during the fade-out. Plain holder: no state write in composition.
    val lastShown = remember { arrayOfNulls<FocusLabels.Req>(1) }
    val visible = labelVisible(current?.owner, shownFor)
    val req = labelToRender(current, shownFor, lastShown[0])
    if (visible) lastShown[0] = current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val owner = current?.owner
    LaunchedEffect(owner) {
        shownFor = null
        if (owner != null) {
            delay(LABEL_DELAY_MS)
            shownFor = owner
        }
    }
    val safe = with(LocalDensity.current) { SAFE_MARGIN.roundToPx() }
    val gap = with(LocalDensity.current) { LABEL_GAP.roundToPx() }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(FADE_IN_MS)),
            exit = fadeOut(tween(FADE_OUT_MS)),
        ) {
            if (req != null) {
                Text(
                    req.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = Light,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val p = measurable.measure(
                                constraints.copy(
                                    minWidth = 0,
                                    minHeight = 0,
                                    maxWidth = (constraints.maxWidth - 2 * safe).coerceAtLeast(0),
                                ),
                            )
                            val b = req.boundsInRoot
                            val left = (b.left - origin.x).toInt()
                            val top = (b.top - origin.y).toInt()
                            val x = focusLabelX(left, b.width.toInt(), p.width, constraints.maxWidth, safe)
                            val y = focusLabelY(top, b.height.toInt(), p.height, gap, req.placement)
                            layout(constraints.maxWidth, constraints.maxHeight) { p.place(x, y) }
                        }
                        .background(PopupGlass, LABEL_SHAPE)
                        .border(GlassStrokeWidth, GlassStroke, LABEL_SHAPE)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private val LABEL_SHAPE = RoundedCornerShape(8.dp)

/**
 * Shows [text] next to this node while it has focus (after [LABEL_DELAY_MS]). No-op without a [FocusLabelHost].
 * With [focused] == null it follows Compose focus: place it BEFORE the button's own focusable. With an
 * explicit [focused] (the player, where focus is state) the caller drives it. Not focusable itself.
 */
fun Modifier.focusLabel(
    text: String,
    placement: LabelPlacement = LabelPlacement.Below,
    focused: Boolean? = null,
): Modifier = composed {
    val labels = LocalFocusLabels.current ?: return@composed this
    val owner = remember { Any() }
    val currentText by rememberUpdatedState(text)
    var bounds by remember { mutableStateOf(Rect.Zero) }
    if (focused != null) {
        DisposableEffect(focused) {
            if (focused) labels.show(owner, currentText, bounds, placement)
            onDispose { labels.hide(owner) }
        }
    } else {
        DisposableEffect(Unit) { onDispose { labels.hide(owner) } }
    }
    // Live text for state-dependent labels.
    LaunchedEffect(text) { labels.update(owner, text, bounds) }
    val base = Modifier.onGloballyPositioned {
        bounds = it.boundsInRoot()
        labels.update(owner, currentText, bounds)
    }
    if (focused == null) {
        base.onFocusChanged {
            if (it.hasFocus) labels.show(owner, currentText, bounds, placement) else labels.hide(owner)
        }
    } else {
        base
    }
}
