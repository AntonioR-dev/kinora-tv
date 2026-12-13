package it.homecinema.tv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.FormatStrings
import it.homecinema.tv.ui.catalog.Formats
import it.homecinema.tv.ui.catalog.SeasonUi
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.TechInfo
import it.homecinema.tv.ui.components.MetaBadge
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.RoundIconButton
import it.homecinema.tv.ui.theme.Light
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import java.util.Locale

/** Pure logic of the detail screens (tested in `DetailLogicTest`). */
object DetailLogic {
    /** Round buttons shown next to Play/Resume. */
    data class MovieActions(val resume: Boolean, val showRestart: Boolean, val showVersions: Boolean)

    /** There is a position to resume from. */
    fun canResume(p: Progress?): Boolean = p != null && p.positionMs > 0

    /** Start position of "Resume" (0 without progress). */
    fun resumeMs(p: Progress?): Long = if (p != null && p.positionMs > 0) p.positionMs else 0L

    /** Minutes left until the end, rounded up; null if the duration is unknown or playback has finished. */
    fun remainingMinutes(p: Progress?): Int? {
        if (p == null || p.durationMs <= 0) return null
        val left = p.durationMs - p.positionMs
        if (left <= 0) return null
        return ((left + 59_999L) / 60_000L).toInt()
    }

    /** Text after "left " ("42 min", "1 h 2 min"); null if it cannot be computed. */
    fun remainingText(p: Progress?, fmt: FormatStrings): String? = remainingMinutes(p)?.let { Formats.runtime(it, fmt) }

    /** "Restart" only with progress; "Versions" only with more than one file. */
    fun movieActions(progress: Progress?, fileCount: Int): MovieActions {
        val resume = canResume(progress)
        return MovieActions(resume = resume, showRestart = resume, showVersions = fileCount > 1)
    }

    /** Items of the movie data row: year, runtime, at most 3 genres. */
    fun movieMetaParts(item: CatalogItem, fmt: FormatStrings): List<String> = buildList {
        item.year?.let { add(it.toString()) }
        item.runtimeMin?.takeIf { it > 0 }?.let { add(Formats.runtime(it, fmt)) }
        addAll(item.genres.filter { it.isNotBlank() }.take(MAX_GENRES))
    }

    /** Technical badges: resolution + HDR ("4K DV"), audio + channels ("DD 5.1"). */
    fun techBadges(t: TechInfo): List<String> = listOfNotNull(
        joinNonBlank(t.resolution, t.hdr),
        joinNonBlank(t.audio, t.channels),
    )

    /** "IT, EN"; null if empty. */
    fun languages(codes: List<String>): String? =
        codes.filter { it.isNotBlank() }.distinct().joinToString(", ").ifEmpty { null }

    /** File name without folders (separators / and \). */
    fun fileName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

    /**
     * Human-readable size ("4.2 GB", "700 MB"; the decimal separator follows [locale]); null if unknown.
     * [locale] defaults to the device locale; tests pass an explicit one to stay deterministic.
     */
    fun sizeText(bytes: Long, locale: Locale = Locale.getDefault()): String? {
        if (bytes <= 0) return null
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) return String.format(locale, "%.1f GB", gb)
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(locale, "%.0f MB", mb.coerceAtLeast(1.0))
    }

    /** The chosen season, or the first one if it no longer exists. */
    fun seasonOrFirst(seasons: List<SeasonUi>, number: Int): SeasonUi? =
        seasons.firstOrNull { it.number == number } ?: seasons.firstOrNull()

    /** Index of the starting episode if it is in this season, otherwise 0. */
    fun targetEpisodeIndex(season: SeasonUi, startEpisodeKey: String?): Int =
        season.episodes.indexOfFirst { it.ref.mediaKey == startEpisodeKey }.takeIf { it >= 0 } ?: 0

    /** All local episodes (for "Mark show as watched/unwatched"). */
    fun allEpisodeRefs(seasons: List<SeasonUi>): List<MediaRef> = seasons.flatMap { s -> s.episodes.map { it.ref } }

    /** Icon of the show-detail "mark as watched" round button: plain check, filled when every episode is watched. */
    fun showWatchedIcon(allWatched: Boolean): Int =
        if (allWatched) R.drawable.ic_check_circle_fill else R.drawable.ic_check

    /** "S1 E3 · Title" (or just "S1 E3"). */
    fun episodeHeadline(ep: EpisodeUi, fmt: FormatStrings): String {
        val code = Formats.shortCode(ep.season, ep.episode, fmt)
        return ep.title?.takeIf { it.isNotBlank() }?.let { "$code · $it" } ?: code
    }

    /** Line under the code: "Title · Watched", "Title", "Watched" or null. */
    fun episodeSubtitle(ep: EpisodeUi, watchedWord: String): String? =
        listOfNotNull(ep.title?.takeIf { it.isNotBlank() }, watchedWord.takeIf { ep.watched })
            .joinToString(" · ").ifEmpty { null }

    /** Text in the middle of a tile without a still: "E5" (without a number: the code). */
    fun episodeFallbackText(ep: EpisodeUi, fmt: FormatStrings): String =
        ep.episode?.let { Formats.episodeOnly(it, fmt) } ?: ep.code

    /** Start position on OK on an episode: resumes from the saved progress, otherwise 0. */
    fun episodeStartMs(ep: EpisodeUi): Long = ep.resumeMs?.takeIf { it > 0 } ?: 0L

    /** File for Play/Resume/Restart: `Progress` does not say which file, so the first one is used. */
    fun mainFile(files: List<FileRef>): FileRef? = files.firstOrNull()

    private fun joinNonBlank(a: String?, b: String?): String? =
        listOfNotNull(a?.takeIf { it.isNotBlank() }, b?.takeIf { it.isNotBlank() })
            .joinToString(" ").ifEmpty { null }

    const val MAX_GENRES = 3
    const val CAST_MAX = 15
}

/**
 * Technical row: badges ("4K DV", "DD 5.1"), audio and subtitle languages, "N versions".
 * No PC name or shared folder name.
 */
@Composable
internal fun TechRow(tech: TechInfo, fileCount: Int, modifier: Modifier = Modifier) {
    val badges = DetailLogic.techBadges(tech)
    val audio = DetailLogic.languages(tech.audioLangs)
    val subs = DetailLogic.languages(tech.subLangs)
    if (badges.isEmpty() && audio == null && subs == null && fileCount <= 1) return
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        badges.forEach { MetaBadge(it) }
        if (audio != null) LangLabel(R.drawable.ic_audio, stringResource(R.string.detail_audio_langs), audio)
        if (subs != null) LangLabel(R.drawable.ic_subtitles, stringResource(R.string.detail_sub_langs), subs)
        if (fileCount > 1) {
            Text(
                pluralStringResource(R.plurals.detail_version_count, fileCount, fileCount),
                style = MaterialTheme.typography.labelMedium,
                color = Light,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LangLabel(icon: Int, description: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = description, tint = Light, modifier = Modifier.size(16.dp))
        Text(" $text", style = MaterialTheme.typography.labelMedium, color = Light, maxLines = 1)
    }
}

/**
 * Movie actions: [Play | Resume "X left"] (favorite) (watched) (restart) (versions).
 * Up from any action = [upFocus] ("..."); down = [downFocus] (cast) if present.
 */
@Composable
internal fun MovieActionRow(
    progress: Progress?,
    fileCount: Int,
    isFavorite: Boolean,
    isWatched: Boolean,
    playFocus: FocusRequester,
    versionsFocus: FocusRequester,
    upFocus: FocusRequester,
    downFocus: FocusRequester?,
    onPlay: () -> Unit,
    onRestart: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleWatched: () -> Unit,
    onVersions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val actions = DetailLogic.movieActions(progress, fileCount)
    val fmt = rememberFormatStrings()
    val nav = Modifier.focusProperties {
        up = upFocus
        down = downFocus ?: FocusRequester.Cancel
    }
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val remaining = if (actions.resume) DetailLogic.remainingText(progress, fmt) else null
        PillButton(
            text = stringResource(if (actions.resume) R.string.detail_resume else R.string.detail_play),
            icon = R.drawable.ic_play,
            onClick = onPlay,
            modifier = Modifier.focusRequester(playFocus).then(nav),
            supporting = remaining?.let { stringResource(R.string.detail_remaining, it) },
        )
        RoundIconButton(
            icon = if (isFavorite) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark,
            contentDescription = stringResource(
                if (isFavorite) R.string.detail_favorite_remove else R.string.detail_favorite_add,
            ),
            onClick = onToggleFavorite,
            modifier = nav,
        )
        RoundIconButton(
            icon = if (isWatched) R.drawable.ic_check_circle_fill else R.drawable.ic_check_circle,
            contentDescription = stringResource(
                if (isWatched) R.string.detail_mark_unwatched else R.string.detail_mark_watched,
            ),
            onClick = onToggleWatched,
            modifier = nav,
        )
        if (actions.showRestart) {
            RoundIconButton(
                icon = R.drawable.ic_restart,
                contentDescription = stringResource(R.string.detail_restart),
                onClick = onRestart,
                modifier = nav,
            )
        }
        if (actions.showVersions) {
            RoundIconButton(
                icon = R.drawable.ic_stack,
                contentDescription = stringResource(R.string.detail_versions),
                onClick = onVersions,
                modifier = Modifier.focusRequester(versionsFocus).then(nav),
            )
        }
    }
}
