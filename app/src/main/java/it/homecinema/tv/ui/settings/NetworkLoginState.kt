package it.homecinema.tv.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.homecinema.tv.data.smb.SmbServer

/** What was used to sign in; kept for saving the folder that is picked in the explorer. Not a data class: no password in toString(). */
class SmbLogin(val username: String, val password: String, val domain: String, val guest: Boolean) {
    override fun toString() = "SmbLogin"
}

/**
 * Values of the sign-in screen. Held by FilmApp, not by the screen, so they survive while the explorer is on
 * top, and in plain memory (never in saved state: the password must not end up there).
 */
class LoginFields(
    val host: String,
    username: String = "",
    domain: String = "",
    guest: Boolean = false,
) {
    var username by mutableStateOf(username)
    var password by mutableStateOf("")
    var domain by mutableStateOf(domain)
    var guest by mutableStateOf(guest)

    /** PC name (mDNS, NetBIOS or reverse DNS) once known; null until then, and the title shows the address. */
    var label by mutableStateOf<String?>(null)

    /** The explorer was opened from here: when coming back, Connect gets the focus. */
    var connected by mutableStateOf(false)

    override fun toString() = "LoginFields"

    companion object {
        /** Starts from the saved login only if it is for the same PC (user, domain, guest; never the password). */
        fun forHost(host: String, saved: SmbServer?): LoginFields =
            if (saved != null && saved.host == host) {
                LoginFields(host, saved.username, saved.domain, saved.guest)
            } else {
                LoginFields(host)
            }
    }
}

/** Non-secret value offered by debug builds when adding a PC by hand. */
data class NetworkPrefill(val host: String = "")
