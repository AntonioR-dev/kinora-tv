package it.homecinema.tv.library.model

import androidx.annotation.StringRes

sealed interface ScanStatus {
    data object Idle : ScanStatus
    data class Scanning(val folders: Int) : ScanStatus
    data class Matching(val done: Int, val total: Int) : ScanStatus
    data class Done(val atMs: Long, val added: Int, val removed: Int) : ScanStatus
    data class Offline(val atMs: Long, @StringRes val message: Int) : ScanStatus // from smbErrorMessage()
}

enum class TmdbAvailability { AVAILABLE, NO_KEY, INVALID_KEY, UNREACHABLE }
