package it.homecinema.tv.ui.settings

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import it.homecinema.tv.R
import it.homecinema.tv.source.ServerType

/** The texts that name, or depend on, the type of a server. */
class ServerTexts(
    @StringRes val playUnreachableTitle: Int,
    @StringRes val playUnreachableMovie: Int,
    @StringRes val playUnreachableEpisode: Int,
    @StringRes val playRefusedTitle: Int,
    @StringRes val playRefusedBody: Int,
    @StringRes val playGone: Int,
    @StringRes val signInExpired: Int,
    @StringRes val signInAgain: Int,
    @StringRes val librariesRow: Int,
    @StringRes val reportRow: Int,
    @StringRes val reportNoteGuest: Int,
    @StringRes val reportNoteOn: Int,
    @StringRes val reportNoteOff: Int,
    @StringRes val useTitleGuest: Int,
    @StringRes val useTitle: Int,
    @StringRes val useBodyGuest: Int,
    @StringRes val useBodyReporting: Int,
    @StringRes val useBody: Int,
    @StringRes val useConfirm: Int,
    @StringRes val verified: Int,
    @PluralsRes val leftOut: Int,
    @PluralsRes val titlesRead: Int,
    @StringRes val removeAccess: Int,
    @StringRes val removeFiles: Int,
    @StringRes val removeDevices: Int,
)

private val PLEX = ServerTexts(
    playUnreachableTitle = R.string.plex_play_unreachable_title,
    playUnreachableMovie = R.string.plex_play_unreachable_movie,
    playUnreachableEpisode = R.string.plex_play_unreachable_episode,
    playRefusedTitle = R.string.plex_play_refused_title,
    playRefusedBody = R.string.plex_play_refused_body,
    playGone = R.string.plex_play_gone,
    signInExpired = R.string.plex_sign_in_again,
    signInAgain = R.string.plex_again_button,
    librariesRow = R.string.plex_libraries_row,
    reportRow = R.string.plex_report_row,
    reportNoteGuest = R.string.plex_report_note_guest,
    reportNoteOn = R.string.plex_report_note_on,
    reportNoteOff = R.string.plex_report_note_off,
    useTitleGuest = R.string.plex_use_title_guest,
    useTitle = R.string.plex_use_title,
    useBodyGuest = R.string.plex_use_body_guest,
    useBodyReporting = R.string.plex_use_body_reporting,
    useBody = R.string.plex_use_body,
    useConfirm = R.string.plex_use_confirm,
    verified = R.string.plex_verify_ok,
    leftOut = R.plurals.plex_left_out,
    titlesRead = R.plurals.plex_titles_read,
    removeAccess = R.string.plex_remove_access,
    removeFiles = R.string.plex_remove_files,
    removeDevices = R.string.plex_remove_devices,
)

fun serverTexts(type: ServerType): ServerTexts = when (type) {
    ServerType.PLEX -> PLEX
    // No Jellyfin source can be added yet, so none of these is shown; its own texts come with its screens.
    ServerType.JELLYFIN -> PLEX
}
