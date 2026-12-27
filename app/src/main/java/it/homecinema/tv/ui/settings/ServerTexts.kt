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
    /** Null for a server that keeps the device on no account to be told about. */
    @StringRes val removeDevices: Int?,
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

/*
 * Strings named for Plex are used here where they name no server type. The report notes and the notices before a
 * source is used may take the server's user as their second argument.
 */
private val JELLYFIN = ServerTexts(
    playUnreachableTitle = R.string.plex_play_unreachable_title,
    playUnreachableMovie = R.string.plex_play_unreachable_movie,
    playUnreachableEpisode = R.string.plex_play_unreachable_episode,
    playRefusedTitle = R.string.jellyfin_forbidden_title,
    playRefusedBody = R.string.jellyfin_forbidden_body,
    playGone = R.string.plex_play_gone,
    signInExpired = R.string.jellyfin_sign_in_again,
    signInAgain = R.string.plex_again_button,
    librariesRow = R.string.plex_libraries_row,
    reportRow = R.string.jellyfin_report_row,
    reportNoteGuest = R.string.jellyfin_report_note_guest,
    reportNoteOn = R.string.jellyfin_report_note_on,
    reportNoteOff = R.string.jellyfin_report_note_off,
    useTitleGuest = R.string.plex_use_title_guest,
    useTitle = R.string.plex_use_title,
    useBodyGuest = R.string.jellyfin_use_body_guest,
    useBodyReporting = R.string.jellyfin_use_body_reporting,
    useBody = R.string.jellyfin_use_body,
    useConfirm = R.string.plex_use_confirm,
    verified = R.string.plex_verify_ok,
    leftOut = R.plurals.jellyfin_left_out,
    titlesRead = R.plurals.jellyfin_titles_read,
    removeAccess = R.string.jellyfin_remove_access,
    removeFiles = R.string.plex_remove_files,
    removeDevices = null,
)

fun serverTexts(type: ServerType): ServerTexts = when (type) {
    ServerType.PLEX -> PLEX
    ServerType.JELLYFIN -> JELLYFIN
}
