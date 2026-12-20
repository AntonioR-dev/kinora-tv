@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.player.SubtitleStyle
import it.homecinema.tv.ui.player.applyKinoraStyle
import it.homecinema.tv.ui.theme.GlassStroke
import it.homecinema.tv.ui.theme.GlassStrokeWidth
import it.homecinema.tv.ui.theme.Light

private val PreviewSky = Color(0xFF6F8FB5)
private val PreviewGround = Color(0xFF1E1A16)

/** Settings > Audio & Subtitles > Style: five rows (OK = next value, saved at once) and a live preview of the look. */
@Composable
fun SubtitlesScreen() {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    var style by remember { mutableStateOf(SubtitlePrefs.load(ctx)) }
    fun change(next: SubtitleStyle) {
        style = next
        SubtitlePrefs.save(ctx, next)
    }
    ScreenScaffold(stringResource(R.string.settings_subtitle_style_title)) {
        Row {
            Column(Modifier.width(420.dp)) {
                MenuRow(
                    stringResource(R.string.settings_sub_style),
                    { change(SubtitlesLogic.cycleStyle(style)) },
                    Modifier.focusRequester(focus),
                    value = stringResource(SubtitlesLogic.styleLabel(style)),
                )
                MenuRow(
                    stringResource(R.string.settings_sub_size),
                    { change(SubtitlesLogic.cycleSize(style)) },
                    value = stringResource(SubtitlesLogic.sizeLabel(style.size)),
                )
                MenuRow(
                    stringResource(R.string.settings_sub_color),
                    { change(SubtitlesLogic.cycleColor(style)) },
                    value = stringResource(SubtitlesLogic.colorLabel(style.color)),
                )
                MenuRow(
                    stringResource(R.string.settings_sub_background),
                    { change(SubtitlesLogic.cycleBackground(style)) },
                    value = stringResource(SubtitlesLogic.backgroundLabel(style.background)),
                )
                MenuRow(
                    stringResource(R.string.settings_sub_edge),
                    { change(SubtitlesLogic.cycleEdge(style)) },
                    value = stringResource(SubtitlesLogic.edgeLabel(style.edge)),
                )
            }
            Spacer(Modifier.width(22.dp))
            Column {
                SubtitlePreview(style)
                Text(
                    stringResource(R.string.settings_sub_note),
                    modifier = Modifier.width(432.dp).padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Light.copy(alpha = 0.6f),
                )
            }
        }
    }
    InitialFocus(focus)
}

/** 432x243 dp card: sky-to-ground gradient and a real Media3 SubtitleView with one sample cue, styled as in the player. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun SubtitlePreview(style: SubtitleStyle) {
    val ctx = LocalContext.current
    val typeface = remember { ResourcesCompat.getFont(ctx, R.font.inter_semibold) }
    val text = stringResource(R.string.settings_sub_preview)
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .size(432.dp, 243.dp)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(PreviewSky, PreviewGround)))
            .border(GlassStrokeWidth, GlassStroke, shape),
    ) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { c ->
                SubtitleView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                view.applyKinoraStyle(style, typeface)
                view.setCues(listOf(Cue.Builder().setText(text).build()))
            },
        )
    }
}
