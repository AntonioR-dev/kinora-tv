package it.homecinema.tv.profile

/**
 * True while the guest is in use: the personal preferences (language, subtitles, catalog view) must not be
 * written. In memory only: a new process always starts at the profile picker.
 */
object GuestMode {
    @Volatile var active: Boolean = false
}
