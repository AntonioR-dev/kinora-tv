@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SectionHeader
import it.homecinema.tv.ui.theme.Light
import java.util.Locale

private const val AUDIO_ROW = 0
private const val MODE_ROW = 1
private const val LANGUAGE_ROW = 2
private const val STYLE_ROW = 3

/** Settings > Audio & Subtitles: the profile's languages, when subtitles appear and their look. */
@Composable
fun AudioSubtitlesScreen(onAudioLanguage: () -> Unit, onSubtitleLanguage: () -> Unit, onStyle: () -> Unit) {
    val requesters = remember { List(4) { FocusRequester() } }
    // The row that opened a screen: Back returns to it.
    var opened by rememberSaveable { mutableIntStateOf(MODE_ROW) }
    val ctx = LocalContext.current
    var settings by remember { mutableStateOf(PlaybackPrefs.loadTracks(ctx)) }
    val style = remember { SubtitlePrefs.load(ctx) }
    val ui = rememberInterfaceLocale()

    fun row(index: Int) = Modifier.focusRequester(requesters[index])
    fun open(index: Int, action: () -> Unit): () -> Unit = {
        opened = index
        action()
    }

    ScreenScaffold(stringResource(R.string.settings_audio_subtitles)) {
        SectionHeader(stringResource(R.string.settings_audio_header))
        MenuRow(
            stringResource(R.string.settings_audio_language),
            open(AUDIO_ROW, onAudioLanguage),
            row(AUDIO_ROW),
            value = audioLabel(settings.audioLang, ui),
        )
        SectionHeader(stringResource(R.string.settings_subtitles))
        MenuRow(
            stringResource(R.string.settings_sub_show),
            {
                settings = settings.copy(subMode = settings.subMode.next())
                PlaybackPrefs.saveTracks(ctx, settings)
            },
            row(MODE_ROW),
            value = stringResource(subModeLabel(settings.subMode)),
        )
        MenuRow(
            stringResource(R.string.settings_sub_language),
            open(LANGUAGE_ROW, onSubtitleLanguage),
            row(LANGUAGE_ROW),
            value = subtitleLanguageLabel(settings.subLang, ui),
            // "As in file" does not look at any language.
            enabled = settings.subMode != SubMode.FILE,
        )
        MenuRow(
            stringResource(R.string.settings_sub_style),
            open(STYLE_ROW, onStyle),
            row(STYLE_ROW),
            value = stringResource(SubtitlesLogic.styleLabel(style)),
        )
        Spacer(Modifier.height(16.dp))
        val language = LanguageNames.inSentence(settings.subtitleLanguage(ui.language), ui)
        Note(
            when (settings.subMode) {
                SubMode.FILE -> stringResource(R.string.settings_sub_note_file)
                SubMode.AUTO -> stringResource(R.string.settings_sub_note_auto, language)
                SubMode.ALWAYS -> stringResource(R.string.settings_sub_note_always, language)
                SubMode.FORCED -> stringResource(R.string.settings_sub_note_forced)
            },
        )
        Note(stringResource(R.string.settings_sub_note_player))
    }
    InitialFocus(requesters[opened])
}

/** Audio language list, with what "Original" and a missing language mean. */
@Composable
fun AudioLanguageScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val settings = remember { PlaybackPrefs.loadTracks(ctx) }
    val ui = rememberInterfaceLocale()
    val values = listOf(TrackSettings.AUDIO_FILE, TrackSettings.ORIGINAL) + TrackSettings.LANGUAGES
    ChoiceList(
        title = stringResource(R.string.settings_audio_language),
        labels = values.map { audioLabel(it, ui) },
        current = values.indexOf(settings.audioLang),
        onChosen = {
            PlaybackPrefs.saveTracks(ctx, settings.copy(audioLang = values[it]))
            onDone()
        },
        help = listOf(
            stringResource(R.string.settings_audio_help_video),
            stringResource(R.string.settings_audio_help_original),
            stringResource(R.string.settings_audio_help_missing),
            stringResource(R.string.settings_audio_help_player),
        ),
    )
}

/** Subtitle language list; the first entry follows the interface language. */
@Composable
fun SubtitleLanguageScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val settings = remember { PlaybackPrefs.loadTracks(ctx) }
    val ui = rememberInterfaceLocale()
    val values = listOf(TrackSettings.SUB_UI) + TrackSettings.LANGUAGES
    ChoiceList(
        title = stringResource(R.string.settings_sub_language),
        labels = values.map { subtitleLanguageLabel(it, ui) },
        current = values.indexOf(settings.subLang),
        onChosen = {
            PlaybackPrefs.saveTracks(ctx, settings.copy(subLang = values[it]))
            onDone()
        },
    )
}

/** A column of choices, the current one checked and focused, with an optional text at its right. */
@Composable
private fun ChoiceList(
    title: String,
    labels: List<String>,
    current: Int,
    onChosen: (Int) -> Unit,
    help: List<String> = emptyList(),
) {
    val focus = remember { FocusRequester() }
    ScreenScaffold(title) {
        Row {
            Column(Modifier.width(420.dp)) {
                labels.forEachIndexed { i, label ->
                    MenuRow(
                        label,
                        { onChosen(i) },
                        if (i == current) Modifier.focusRequester(focus) else Modifier,
                        trailingContent = if (i == current) {
                            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp)) }
                        } else {
                            null
                        },
                    )
                }
            }
            Spacer(Modifier.width(22.dp))
            Column {
                help.forEach {
                    Text(
                        it,
                        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = Light.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
    InitialFocus(focus)
}

/** The language the interface really shows: language names are written in it. */
@Composable
private fun rememberInterfaceLocale(): Locale {
    val ctx: Context = LocalContext.current
    return remember(ctx) { LanguagePrefs.effectiveLocale(ctx) }
}

@Composable
private fun audioLabel(value: String, ui: Locale): String = when (value) {
    TrackSettings.AUDIO_FILE -> stringResource(R.string.settings_as_in_file)
    TrackSettings.ORIGINAL -> stringResource(R.string.settings_audio_original)
    else -> LanguageNames.standalone(value, ui)
}

@Composable
private fun subtitleLanguageLabel(value: String, ui: Locale): String =
    if (value == TrackSettings.SUB_UI) {
        stringResource(R.string.settings_sub_lang_ui, LanguageNames.standalone(ui.language, ui))
    } else {
        LanguageNames.standalone(value, ui)
    }

private fun subModeLabel(mode: SubMode): Int = when (mode) {
    SubMode.FILE -> R.string.settings_as_in_file
    SubMode.AUTO -> R.string.settings_sub_mode_auto
    SubMode.ALWAYS -> R.string.settings_sub_mode_always
    SubMode.FORCED -> R.string.settings_sub_mode_forced
}

/** Value of the Settings row: "<audio> · <mode>", or just "As in file" when both are the default. */
@Composable
internal fun audioSubtitlesValue(settings: TrackSettings): String {
    if (settings.audioLang == TrackSettings.AUDIO_FILE && settings.subMode == SubMode.FILE) {
        return stringResource(R.string.settings_as_in_file)
    }
    val ui = rememberInterfaceLocale()
    return "${audioLabel(settings.audioLang, ui)} · ${stringResource(subModeLabel(settings.subMode))}"
}
