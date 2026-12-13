package it.homecinema.tv.ui.player

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import it.homecinema.tv.R
import java.util.Locale
import it.homecinema.tv.ui.components.ComponentImages
import it.homecinema.tv.ui.components.FocusLabelHost
import it.homecinema.tv.ui.components.LabelPlacement
import it.homecinema.tv.ui.components.focusLabel
import it.homecinema.tv.ui.theme.Dark
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.ui.theme.PopupGlass
import it.homecinema.tv.ui.theme.SelectedFaint
import kotlinx.coroutines.delay

private const val FADE_MS = 220
private const val AUDIO_NOTICE_MS = 8_000L
private const val BUFFERING_DELAY_MS = 400L

/** Bottom of the title block (y 444 of 540). */
private val TITLE_BOTTOM = 96.dp

/** Bottom of the button row: 40 dp centered on the last title line (y 408–448). */
private val BUTTONS_BOTTOM = 92.dp

/** Bottom of the bar + times block: the bar is centered at y 460, the times start at y 472. */
private val PROGRESS_BOTTOM = 540.dp - 450.dp - PROGRESS_BLOCK_HEIGHT

/**
 * Player controls drawn in Compose on top of the PlayerView (which stays for HDR, with the Media3
 * controls turned off). It is the only element with focus: keys go to [PlayerUiState.onKey], everything
 * else is highlighted from the state. Menu, panel (Info, Episodes), notices, "Next episode" card and
 * error are all in the same Box (never a Popup/Dialog). With the panel open the controls block moves up by
 * [PANEL_SHIFT] and an extra scrim darkens the lower part.
 *
 * [error]: playback error code (null = none): shows the card and turns the controls off.
 * [audioUnsupported]: notice for 8 s. [onZoom]: applies the chosen format (PlayerView.resizeMode); it is
 * also called at the start with [ZoomMode.FIT]. [fromBrowser]: title = file name, in a smaller font size.
 */
@Composable
fun PlayerOverlay(
    player: Player,
    ui: PlayerUiState,
    info: PlaybackInfo,
    error: String?,
    audioUnsupported: Boolean,
    onZoom: (ZoomMode) -> Unit,
    modifier: Modifier = Modifier,
    fromBrowser: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val zoomCallback by rememberUpdatedState(onZoom)
    LaunchedEffect(error != null) { ui.updateError(error != null) }
    LaunchedEffect(ui.zoom) { zoomCallback(ui.zoom) }
    // Focus returns here at startup and when the app comes back to the foreground.
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    val lifecycleOwner = LocalActivity.current as? LifecycleOwner
    DisposableEffect(lifecycleOwner, player) {
        val observer = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                runCatching { focusRequester.requestFocus() }
                // Coming back from Home the video is paused (PlayerScreen's onStop): the controls show it.
                // playWhenReady and not isPlaying: at startup onStart arrives right away, while the file is opening.
                if (!player.playWhenReady) ui.show()
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    Box(
        modifier
            .fillMaxSize()
            // Before focusable: this way it receives the keys of the node that has focus.
            .onPreviewKeyEvent { ui.onKey(it) }
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        FocusLabelHost {
            // Derived state: the overlay recomposes when the controls appear or disappear, not on every key.
            val visible by remember(ui) { derivedStateOf { ui.visible } }
            val panelOpen by remember(ui) { derivedStateOf { ui.panelOpen } }
            // Delay adjust mode: controls, menu and scrims fade out; only the pill and the subtitles stay.
            val adjusting by remember(ui) { derivedStateOf { ui.delayAdjusting } }
            val panelShift by animateDpAsState(if (panelOpen) PANEL_SHIFT else 0.dp, tween(FADE_MS), label = "panelShift")
            val panelScrim by animateFloatAsState(if (panelOpen) 1f else 0f, tween(FADE_MS), label = "panelScrim")
            AnimatedVisibility(visible = visible && !adjusting, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS))) {
                val slide = with(LocalDensity.current) { 16.dp.roundToPx() }
                Box(Modifier.fillMaxSize().drawBehind { drawScrims(panelScrim) }) {
                    info.logoUrl?.let { TopLogo(it, Modifier.align(Alignment.TopStart)) }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .animateEnterExit(
                                enter = slideInVertically(tween(FADE_MS)) { slide },
                                exit = slideOutVertically(tween(FADE_MS)) { slide },
                            )
                            .graphicsLayer { translationY = -panelShift.toPx() },
                    ) {
                        TitleBlock(
                            info,
                            fromBrowser,
                            Modifier.align(Alignment.BottomStart).padding(start = SIDE_MARGIN, bottom = TITLE_BOTTOM).widthIn(max = 540.dp),
                        )
                        ButtonRow(
                            ui,
                            labelsOn = visible && !panelOpen,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = SIDE_MARGIN, bottom = BUTTONS_BOTTOM),
                        )
                        PlayerProgressBar(
                            player,
                            ui,
                            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = SIDE_MARGIN, end = SIDE_MARGIN, bottom = PROGRESS_BOTTOM),
                        )
                        PlayerTabRow(ui, Modifier.align(Alignment.BottomStart).padding(start = SIDE_MARGIN, bottom = TABS_BOTTOM))
                    }
                    PlayerPanel(ui, info, Modifier.align(Alignment.BottomStart))
                    PlayerMenuLayer(ui, Modifier.align(Alignment.BottomEnd))
                }
            }
            NextUpCard(ui, player, Modifier.align(Alignment.BottomEnd).padding(end = SIDE_MARGIN, bottom = 48.dp))
            // Never together with "Next episode": skipShown is off while the card is armed.
            SkipCard(ui, Modifier.align(Alignment.BottomEnd).padding(end = SIDE_MARGIN, bottom = 48.dp))
            BufferingRing(ui, show = error == null, modifier = Modifier.align(Alignment.Center))
            // The delay pill takes the place of the notices at the top.
            if (!adjusting) Notices(ui, audioUnsupported, Modifier.align(Alignment.TopCenter).padding(top = 32.dp))
            DelayPill(ui, adjusting, Modifier.align(Alignment.TopCenter).padding(top = 32.dp))
            error?.let { ErrorCard(it, Modifier.align(Alignment.Center)) }
        }
    }
}

/**
 * Dark scrims: at the top 0–150 dp from 60% to nothing; at the bottom from y 300 (nothing) to 420 (50%) to 540 (80%).
 * With the panel open ([panel] from 0 to 1) an extra scrim from y 100 (nothing) to 300 (85%) to 540 (90%).
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawScrims(panel: Float) {
    val top = 150.dp.toPx()
    drawRect(
        Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.6f), 1f to Color.Transparent, startY = 0f, endY = top),
        size = Size(size.width, top),
    )
    val bottomStart = size.height - 240.dp.toPx()
    drawRect(
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.5f to Color.Black.copy(alpha = 0.5f),
            1f to Color.Black.copy(alpha = 0.8f),
            startY = bottomStart,
            endY = size.height,
        ),
        topLeft = Offset(0f, bottomStart),
        size = Size(size.width, size.height - bottomStart),
    )
    if (panel > 0f) {
        val panelStart = 100.dp.toPx()
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent,
                (300.dp.toPx() - panelStart) / (size.height - panelStart) to Color.Black.copy(alpha = 0.85f * panel),
                1f to Color.Black.copy(alpha = 0.9f * panel),
                startY = panelStart,
                endY = size.height,
            ),
            topLeft = Offset(0f, panelStart),
            size = Size(size.width, size.height - panelStart),
        )
    }
}

/** Logo at the top left (same request as the detail screen: it is already cached). Never text up there. */
@Composable
private fun TopLogo(url: String, modifier: Modifier) {
    val context = LocalPlatformContext.current
    val request = remember(url) { ComponentImages.logo(context, url) }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alignment = Alignment.TopStart,
        modifier = modifier.padding(start = SIDE_MARGIN, top = 32.dp).size(280.dp, 96.dp),
    )
}

/** Episode: small "Show · S1 E3" above the title; movie: just the title; file from the Browser: smaller font size. */
@Composable
private fun TitleBlock(info: PlaybackInfo, fromBrowser: Boolean, modifier: Modifier) {
    Column(modifier) {
        PlayerTitles.smallLine(info)?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                color = Light.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
        }
        Text(
            info.title,
            style = if (fromBrowser) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
            color = Light,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ButtonRow(ui: PlayerUiState, labelsOn: Boolean, modifier: Modifier) {
    val focus = ui.focus
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP)) {
        PlayerButton.entries.forEach { b ->
            ControlButton(
                b,
                focused = focus == PlayerFocus.Button(b),
                owner = (focus as? PlayerFocus.Menu)?.b == b,
                labelsOn = labelsOn,
            )
        }
    }
}

/** 40 dp circle: transparent; with focus, light and enlarged; with its menu open, light at 22%. */
@Composable
private fun ControlButton(b: PlayerButton, focused: Boolean, owner: Boolean, labelsOn: Boolean) {
    val scale by animateFloatAsState(if (focused) 1.1f else 1f, tween(150), label = "buttonScale")
    val fill by animateColorAsState(
        when {
            focused -> Light
            owner -> SelectedFaint
            else -> Color.Transparent
        },
        tween(150),
        label = "buttonFill",
    )
    val tint = when {
        focused -> Dark
        owner -> Light
        else -> Light.copy(alpha = 0.85f)
    }
    val (icon, label) = when (b) {
        PlayerButton.SPEED -> R.drawable.ic_speed to R.string.player_menu_speed
        PlayerButton.SUBTITLES -> R.drawable.ic_subtitles to R.string.player_menu_subtitles
        PlayerButton.AUDIO -> R.drawable.ic_audio to R.string.player_menu_audio
        PlayerButton.ZOOM -> R.drawable.ic_aspect_ratio to R.string.player_menu_zoom
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(BUTTON_SIZE)
            .focusLabel(stringResource(label), LabelPlacement.Above, focused = focused && labelsOn)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(fill, CircleShape),
    ) {
        Image(
            painterResource(icon),
            contentDescription = stringResource(label),
            colorFilter = ColorFilter.tint(tint),
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Loading spinner: only after 400 ms of buffering while playback is wanted. */
@Composable
private fun BufferingRing(ui: PlayerUiState, show: Boolean, modifier: Modifier) {
    var late by remember { mutableStateOf(false) }
    val buffering = ui.buffering && show
    LaunchedEffect(buffering) {
        late = false
        if (buffering) {
            delay(BUFFERING_DELAY_MS)
            late = true
        }
    }
    if (!late) return
    val rotation = rememberInfiniteTransition(label = "buffering")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "bufferingAngle")
    Canvas(modifier.size(44.dp).graphicsLayer { rotationZ = rotation.value }) {
        val stroke = 3.dp.toPx()
        drawArc(
            Light,
            startAngle = 0f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

/** Notices at the top center: speed unavailable (4 s), audio unsupported (8 s). */
@Composable
private fun Notices(ui: PlayerUiState, audioUnsupported: Boolean, modifier: Modifier) {
    var audioExpired by remember { mutableStateOf(false) }
    LaunchedEffect(audioUnsupported) {
        if (audioUnsupported) {
            audioExpired = false
            delay(AUDIO_NOTICE_MS)
            audioExpired = true
        }
    }
    val text = when {
        ui.speedUnavailable -> stringResource(R.string.player_speed_unavailable)
        audioUnsupported && !audioExpired -> stringResource(R.string.error_audio)
        else -> null
    }
    val last = remember { arrayOfNulls<String>(1) }
    if (text != null) last[0] = text
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(FADE_MS)),
        exit = fadeOut(tween(FADE_MS)),
        modifier = modifier,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(36.dp)
                .background(PopupGlass, CircleShape)
                .border(1.dp, GlassStroke, CircleShape)
                .padding(horizontal = 18.dp),
        ) {
            Text(
                text ?: last[0].orEmpty(),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                color = Light,
                maxLines = 1,
            )
        }
    }
}

/** Error card in the center: title, code, "Press Back to go back". The controls are off. */
@Composable
private fun ErrorCard(code: String, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .width(520.dp)
            .background(PopupGlass, shape)
            .border(1.dp, GlassStroke, shape)
            .padding(24.dp),
    ) {
        Text(
            stringResource(R.string.player_error_title),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
            color = Light,
        )
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.player_error_code, code), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = Light.copy(alpha = 0.8f))
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.player_error_hint),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = Light.copy(alpha = 0.8f),
        )
    }
}

/** Pill at the top center for the subtitle delay adjust mode: title, (−) value (+), explanation and key hint. */
@Composable
private fun DelayPill(ui: PlayerUiState, visible: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    // -1 / +1 while the pressed circle flashes (150 ms), 0 otherwise.
    var flash by remember { mutableIntStateOf(0) }
    val tick = ui.delayPressTick
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        flash = ui.delayPressDir
        delay(150)
        flash = 0
    }
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS)), modifier = modifier) {
        val ms = ui.subtitleDelayMs
        val value = stringResource(R.string.player_sub_delay_value, SubtitleDelayRules.label(ms, Locale.getDefault()))
        val explanation = stringResource(
            when {
                ms > 0 -> R.string.player_sub_delay_later
                ms < 0 -> R.string.player_sub_delay_earlier
                else -> R.string.player_sub_delay_none
            },
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(320.dp)
                .background(PopupGlass, shape)
                .border(1.dp, GlassStroke, shape)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                stringResource(R.string.player_sub_delay_title),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                color = Light.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DelayCircle("\u2212", pressed = flash < 0)
                Text(
                    value,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    ),
                    color = Light,
                    maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(120.dp),
                )
                DelayCircle("+", pressed = flash > 0)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                explanation,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = Light.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.player_sub_delay_hint),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                color = Light.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 28 dp circle, Light at 15%; while pressed, Light with a dark glyph. */
@Composable
private fun DelayCircle(glyph: String, pressed: Boolean) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(28.dp).background(if (pressed) Light else Light.copy(alpha = 0.15f), CircleShape),
    ) {
        Text(
            glyph,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
            color = if (pressed) Dark else Light,
            maxLines = 1,
        )
    }
}
