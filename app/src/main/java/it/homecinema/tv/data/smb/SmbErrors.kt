package it.homecinema.tv.data.smb

import androidx.annotation.StringRes
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import it.homecinema.tv.R
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/** The saved password could not be read, so no login was attempted. */
class SignInAgainException : java.io.IOException("sign in again")

/** What the app was doing when the error happened: the same status reads differently in each step. */
enum class SmbStage {
    /** Connecting and signing in, or opening a share. */
    CONNECT,

    /** Listing the shares of the PC. */
    SHARES,

    /** Listing the content of a folder. */
    FOLDER,
}

/** Raw NTSTATUS codes: smbj's enum does not know them all. */
internal object SmbStatus {
    const val ACCESS_DENIED = 0xC0000022L
    const val BAD_NETWORK_NAME = 0xC00000CCL
    const val OBJECT_NAME_NOT_FOUND = 0xC0000034L
    const val OBJECT_PATH_NOT_FOUND = 0xC000003AL
    const val LOGON_FAILURE = 0xC000006DL
    const val ACCOUNT_RESTRICTION = 0xC000006EL
    const val PASSWORD_EXPIRED = 0xC0000071L
    const val ACCOUNT_DISABLED = 0xC0000072L
    const val ACCOUNT_LOCKED_OUT = 0xC0000234L
}

/**
 * Translates a network error into an understandable message.
 * [guestChosen]: the user asked for guest access (a refusal then means "guest not allowed", not "wrong password").
 */
@StringRes
fun smbErrorMessage(error: Throwable, guestChosen: Boolean = false, stage: SmbStage = SmbStage.CONNECT): Int {
    generateSequence(error) { it.cause }.take(8).forEach { cause ->
        when (cause) {
            is GuestSessionException -> return R.string.error_guest
            is SignInAgainException -> return R.string.error_login
            is UnknownHostException -> return R.string.error_host
            is SMB2GuestSigningRequiredException -> return R.string.error_guest_refused
            is SocketTimeoutException, is TimeoutException ->
                return if (stage == SmbStage.CONNECT) R.string.error_unreachable else R.string.error_slow
            is ConnectException, is NoRouteToHostException -> return R.string.error_unreachable
            is SMBApiException -> return when (cause.statusCode) {
                SmbStatus.LOGON_FAILURE, SmbStatus.ACCOUNT_DISABLED ->
                    if (guestChosen) R.string.error_guest_refused else R.string.error_login
                SmbStatus.ACCOUNT_LOCKED_OUT -> R.string.error_locked
                SmbStatus.ACCOUNT_RESTRICTION -> R.string.error_blank_password
                SmbStatus.PASSWORD_EXPIRED -> R.string.error_password_expired
                SmbStatus.ACCESS_DENIED ->
                    if (stage == SmbStage.FOLDER) R.string.error_denied_folder else R.string.error_denied
                SmbStatus.BAD_NETWORK_NAME -> R.string.error_share
                SmbStatus.OBJECT_NAME_NOT_FOUND, SmbStatus.OBJECT_PATH_NOT_FOUND -> R.string.error_folder
                else -> if (stage == SmbStage.SHARES) R.string.error_shares else R.string.error_generic
            }
        }
    }
    return if (stage == SmbStage.SHARES) R.string.error_shares else R.string.error_generic
}

/** What may be logged about a failure: the class and the SMB status in hex, never the message (it can hold names). */
fun smbLogDescription(error: Throwable): String {
    val status = generateSequence(error) { it.cause }.take(8).filterIsInstance<SMBApiException>().firstOrNull()?.statusCode
    return error.javaClass.simpleName + (status?.let { " 0x" + it.toString(16) } ?: "")
}
