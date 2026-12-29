package it.homecinema.tv.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.segments.SkipKind
import it.homecinema.tv.segments.SkipRange
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.delay

/** How often the position is checked against the skippable ranges. */
private const val TICK_MS = 500L

private const val CARD_FADE_MS = 220

/**
 * When the "Skip intro / Skip recap" pill shows: the first [SHOW_MS] of a range, or until [END_GUARD_MS] before
 * its end if that comes sooner.
 */
internal object SkipRules {
    const val SHOW_MS = 10_000L
    const val END_GUARD_MS = 1_000L
}

/**
 * Decides which range (if any) has its pill showing at a given position. Pure: fed with the position on
 * every tick. Per range it remembers where the position entered it, so the pill shows for [SkipRules.SHOW_MS]
 * from there; leaving the range and coming back (or a first tick inside it, e.g. when resuming) starts over.
 * A dismissed range stays hidden until the position leaves it.
 *
 * The ranges may be published again with other bounds while playing (a slower source answered): a new range takes
 * over from one of the same kind that overlaps it. A dismissed one stays hidden until the position leaves both;
 * otherwise the time already shown is kept, if the position is inside the new range.
 */
internal class SkipTracker {
    /** [spanStartMs] until [spanEndMs]: where the position has to stay for this state to be remembered. */
    private class State(val fromMs: Long, var dismissed: Boolean, val spanStartMs: Long, val spanEndMs: Long)

    private val states = HashMap<SkipRange, State>()

    /** The range whose pill is visible at [positionMs], or null. The first of [ranges] wins if several qualify. */
    fun update(positionMs: Long, ranges: List<SkipRange>): SkipRange? {
        carryOver(positionMs, ranges)
        var active: SkipRange? = null
        for (r in ranges) {
            var state = states[r]
            if (state != null && (positionMs < state.spanStartMs || positionMs >= state.spanEndMs)) {
                // Left: forget it, so coming back re-arms it.
                states.remove(r)
                state = null
            }
            if (positionMs < r.startMs || positionMs >= r.endMs) continue
            val current = state ?: State(positionMs, false, r.startMs, r.endMs).also { states[r] = it }
            if (active == null && !current.dismissed &&
                positionMs < current.fromMs + SkipRules.SHOW_MS && positionMs < r.endMs - SkipRules.END_GUARD_MS
            ) {
                active = r
            }
        }
        return active
    }

    /** Moves the state of the ranges that are gone to the new ones that replace them. */
    private fun carryOver(positionMs: Long, ranges: List<SkipRange>) {
        val old = states.filterKeys { it !in ranges }
        if (old.isEmpty()) return
        states.keys.removeAll(old.keys)
        for (r in ranges) {
            if (r in states) continue
            val replaced = old.filterKeys { it.kind == r.kind && it.startMs < r.endMs && r.startMs < it.endMs }.values
            val dismissed = replaced.filter { it.dismissed }
            if (dismissed.isNotEmpty()) {
                states[r] = State(
                    fromMs = positionMs,
                    dismissed = true,
                    spanStartMs = minOf(r.startMs, dismissed.minOf { it.spanStartMs }),
                    spanEndMs = maxOf(r.endMs, dismissed.maxOf { it.spanEndMs }),
                )
            } else if (positionMs >= r.startMs && positionMs < r.endMs) {
                replaced.firstOrNull()?.let { states[r] = State(it.fromMs, false, r.startMs, r.endMs) }
            }
        }
    }

    /** Hides [range] until the position leaves it. */
    fun dismiss(range: SkipRange) {
        states.getOrPut(range) { State(range.startMs, false, range.startMs, range.endMs) }.dismissed = true
    }
}

/**
 * Checks every 500 ms which skip range is active ([PlayerUiState.skipActive]). Always on while there are ranges:
 * unlike [NextUpTicker] it also runs for movies and the last episode.
 */
@Composable
internal fun SkipTicker(player: Player, ui: PlayerUiState) {
    LaunchedEffect(player) {
        while (true) {
            ui.updateSkip(player.currentPosition)
            delay(TICK_MS)
        }
    }
}

/**
 * White pill at the bottom right ([PlayerUiState.skipShown]), in the place of the "Next episode" card (which wins
 * over it). OK skips to the end of the range, Back dismisses it (see [PlayerInput]); the focus stays virtual.
 */
@Composable
internal fun SkipCard(ui: PlayerUiState, modifier: Modifier = Modifier) {
    // During the closing fade the last label is still needed.
    val last = remember { arrayOfNulls<SkipKind>(1) }
    ui.skipActive?.let { last[0] = it.kind }
    AnimatedVisibility(
        visible = ui.skipShown,
        enter = fadeIn(tween(CARD_FADE_MS)),
        exit = fadeOut(tween(CARD_FADE_MS)),
        modifier = modifier,
    ) {
        val kind = ui.skipActive?.kind ?: last[0] ?: return@AnimatedVisibility
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.height(40.dp).background(Light, CircleShape).padding(horizontal = 22.dp),
        ) {
            Text(
                stringResource(if (kind == SkipKind.INTRO) R.string.player_skip_intro else R.string.player_skip_recap),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                color = Dark,
                maxLines = 1,
            )
        }
    }
}
