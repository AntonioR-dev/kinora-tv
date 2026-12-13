package it.homecinema.tv.ui.launch

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import kotlin.math.abs

// Pure timeline of the launch animation (docs/UI_DESIGN.md, "Launch animation (Dec 2026)"). All times in ms.

const val MARK_IN_END = 400L
const val RING_START = 150L
const val RING_END = 400L

/** The strip scrolls three positions; step k runs from STEP_STARTS[k] to STEP_ENDS[k]. */
val STEP_STARTS = longArrayOf(550L, 1250L, 1950L)
val STEP_ENDS = longArrayOf(1100L, 1800L, 2550L)
const val SCROLL_END = 2550L
const val STEPS = 3
const val NEIGHBOUR_START = 550L
const val NEIGHBOUR_END = 950L
const val WORD_START = 2550L
const val WORD_END = 3050L
const val HOLD_START = 3050L

/** Home is composed from here: the wordmark slide is over and the screen is static. */
const val HOME_READY = HOLD_START
const val EXIT_START = 3700L
const val TOTAL = 4100L

/** Wall-clock time after which the overlay is removed whatever the animation clock says. */
const val HARD_CAP = 5000L
const val FORCED_EXIT_MS = 300L

/** Raw frame deltas count at most this much toward wall time (returning from the background must not hit the cap at once). */
const val MAX_WALL_STEP = 1000L

/** A frame longer than this advances the clock by this much only (stall guard). */
const val MAX_FRAME_STEP = 50L

const val SIDE_ALPHA = 0.27f
const val STRIP_SIZE = 5

private const val TILE_START_SCALE = 0.92f
private const val RING_START_SCALE = 1.04f
private const val EXIT_END_SCALE = 1.03f

private val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** Cold start only: the animation plays on the first launch of the process, never on a recreate or restore. */
fun shouldPlay(enabled: Boolean, firstInProcess: Boolean, restored: Boolean, animationsEnabled: Boolean): Boolean =
    enabled && firstInProcess && !restored && animationsEnabled

/** One frame. [scroll] is 0..3 (strip position), [lockupShift] 1 = lone tile centred on screen, 0 = full lockup centred. */
data class LaunchFrame(
    val tileAlpha: Float,
    val tileScale: Float,
    val neighbourAlpha: Float,
    val scroll: Float,
    val ringAlpha: Float,
    val ringScale: Float,
    val wordAlpha: Float,
    val lockupShift: Float,
    val lockupScale: Float,
    val overlayAlpha: Float,
)

private fun linear(ms: Long, start: Long, end: Long): Float = ((ms - start).toFloat() / (end - start)).coerceIn(0f, 1f)

private fun progress(ms: Long, start: Long, end: Long, easing: Easing): Float = easing.transform(linear(ms, start, end))

/** Offset in pitches of strip tile [i] from the centre. */
fun tileX(i: Int, scroll: Float): Float = i - scroll

/** Fill alpha of a tile at offset [d]: 1 at the centre, [SIDE_ALPHA] one pitch or more away. */
fun tileFill(d: Float): Float {
    val a = abs(d)
    return if (a < 1f) SIDE_ALPHA + (1f - SIDE_ALPHA) * (1f - a) else SIDE_ALPHA
}

/** Alpha of the progress bar of a tile at offset [d]. */
fun tileBar(d: Float): Float = maxOf(0f, 1f - abs(d))

private fun scrollAt(ms: Long): Float {
    var s = 0f
    for (k in 0 until STEPS) {
        if (ms >= STEP_ENDS[k]) {
            s = (k + 1).toFloat()
        } else {
            if (ms > STEP_STARTS[k]) s = k + progress(ms, STEP_STARTS[k], STEP_ENDS[k], Emphasized)
            break
        }
    }
    return s
}

/** The forced-exit time if it still counts (before the exit starts), else null. */
fun effectiveForcedExit(forcedExitAt: Long?, ms: Long): Long? =
    forcedExitAt?.takeIf { it in 0 until EXIT_START && it <= ms }

/** Overlay alpha of the forced fade, timed on wall time so a long frame cannot cut it short. */
fun forcedFadeAlpha(wallMs: Long, forcedWallAt: Long): Float =
    1f - ((wallMs - forcedWallAt).toFloat() / FORCED_EXIT_MS).coerceIn(0f, 1f)

/**
 * [forcedExitAt] is the clock value at which a forced fade started; [forcedWallAt] / [wallMs] are the wall times
 * used to time that fade (by default the clock itself).
 */
fun frameAt(ms: Long, forcedExitAt: Long?, wallMs: Long = ms, forcedWallAt: Long = forcedExitAt ?: 0L): LaunchFrame {
    val forced = effectiveForcedExit(forcedExitAt, ms)
    val overlay: Float
    val lockupScale: Float
    if (forced != null) {
        overlay = forcedFadeAlpha(wallMs, forcedWallAt)
        lockupScale = 1f
    } else {
        val exit = progress(ms, EXIT_START, TOTAL, FastOutSlowInEasing)
        overlay = 1f - exit
        lockupScale = 1f + (EXIT_END_SCALE - 1f) * exit
    }
    val tile = progress(ms, 0, MARK_IN_END, Emphasized)
    val ring = progress(ms, RING_START, RING_END, FastOutSlowInEasing)
    return LaunchFrame(
        tileAlpha = tile,
        tileScale = TILE_START_SCALE + (1f - TILE_START_SCALE) * tile,
        neighbourAlpha = progress(ms, NEIGHBOUR_START, NEIGHBOUR_END, FastOutSlowInEasing),
        scroll = scrollAt(ms),
        ringAlpha = ring,
        ringScale = RING_START_SCALE + (1f - RING_START_SCALE) * ring,
        wordAlpha = progress(ms, WORD_START, WORD_END, LinearOutSlowInEasing),
        lockupShift = 1f - progress(ms, WORD_START, WORD_END, Emphasized),
        lockupScale = lockupScale,
        overlayAlpha = overlay,
    )
}

/**
 * True when the overlay must be removed: the normal end, the end of a forced fade, or the hard cap.
 * [wallMs] is the real time since the first frame (the clock [ms] can lag behind it after stalls).
 */
fun isDone(ms: Long, forcedExitAt: Long?, wallMs: Long = ms, forcedWallAt: Long = forcedExitAt ?: 0L): Boolean {
    if (wallMs >= HARD_CAP) return true
    val forced = effectiveForcedExit(forcedExitAt, ms)
    return if (forced != null) wallMs - forcedWallAt >= FORCED_EXIT_MS else ms >= TOTAL
}

/** Near the hard cap, while the clock is still before the exit, returns the clock value to start a forced fade. */
fun forcedExitAt(wallMs: Long, elapsedMs: Long, current: Long?): Long? =
    if (current == null && wallMs >= HARD_CAP - FORCED_EXIT_MS && elapsedMs < EXIT_START) elapsedMs else null

/**
 * Home is composed only once the screen is static ([HOME_READY], the start of the hold) or the animation is done (including a forced
 * exit): the stick cannot animate and load Home at the same time.
 */
fun isHomeReady(elapsedMs: Long, forcedExitAt: Long?, done: Boolean): Boolean =
    done || forcedExitAt != null || elapsedMs >= HOME_READY

/** Wall time advances by the raw frame delta, clamped to [MAX_WALL_STEP]. */
fun advanceWall(wall: Long, rawDelta: Long): Long = wall + rawDelta.coerceIn(0L, MAX_WALL_STEP)

/**
 * Advances the animation clock by one frame. Before [HOLD_START] (the animation-critical part) the step is clamped
 * to [MAX_FRAME_STEP] so a stall does not skip it; from [HOLD_START] on the real delta counts (up to
 * [MAX_WALL_STEP]), so a stall in the static hold (Home composing) does not stretch the total.
 */
fun advance(elapsed: Long, rawDelta: Long): Long {
    val limit = if (elapsed < HOLD_START) MAX_FRAME_STEP else MAX_WALL_STEP
    return elapsed + rawDelta.coerceIn(0L, limit)
}
