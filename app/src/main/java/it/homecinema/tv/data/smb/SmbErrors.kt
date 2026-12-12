package it.homecinema.tv.data.smb

import androidx.annotation.StringRes
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import it.homecinema.tv.R
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Translates a network error into an understandable message. */
@StringRes
fun smbErrorMessage(error: Throwable): Int {
    generateSequence(error) { it.cause }.take(8).forEach { cause ->
        when (cause) {
            is GuestSessionException -> return R.string.error_guest
            is UnknownHostException -> return R.string.error_host
            is ConnectException, is NoRouteToHostException, is SocketTimeoutException ->
                return R.string.error_unreachable
            is SMBApiException -> return when (cause.status) {
                NtStatus.STATUS_LOGON_FAILURE -> R.string.error_login
                NtStatus.STATUS_ACCESS_DENIED -> R.string.error_denied
                NtStatus.STATUS_BAD_NETWORK_NAME -> R.string.error_share
                NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
                NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
                -> R.string.error_folder
                else -> R.string.error_generic
            }
        }
    }
    return R.string.error_generic
}
