package it.homecinema.tv.data.smb

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetSocketAddress

/** The multicast group and port of mDNS. */
private const val MDNS_GROUP = "224.0.0.251"
private const val MDNS_PORT = 5353

/**
 * The SMB computers of the local network as they are found, for a few seconds. Empty where mDNS is not
 * available. [own] is this device's address, left out of the results.
 */
fun smbAnnouncements(context: Context, own: String?): Flow<Announced> = callbackFlow {
    val application = context.applicationContext
    val socket = try {
        DatagramSocket()
    } catch (e: IOException) {
        logFailure(e)
        close()
        return@callbackFlow
    }
    // The query leaves by the same network that is scanned.
    try {
        application.getSystemService(ConnectivityManager::class.java)?.activeNetwork?.bindSocket(socket)
    } catch (e: IOException) {
        logFailure(e)
    } catch (e: RuntimeException) {
        logFailure(e)
    }
    // Some devices drop multicast packets unless this is held.
    val multicast = try {
        application.getSystemService(WifiManager::class.java)
            ?.createMulticastLock("smb-discovery")
            ?.apply {
                setReferenceCounted(false)
                acquire()
            }
    } catch (e: RuntimeException) {
        logFailure(e)
        null
    }

    // In a child, so that cancelling the collection reaches awaitClose, which stops the blocking search.
    launch {
        try {
            MdnsClient.search(socket, InetSocketAddress(MDNS_GROUP, MDNS_PORT), own) { trySend(it) }
        } catch (e: RuntimeException) {
            logFailure(e)
        }
        close()
    }

    awaitClose {
        socket.close()
        runCatching { multicast?.release() }
    }
}.flowOn(Dispatchers.IO)

/** Only the class: never names or addresses. */
private fun logFailure(e: Exception) {
    Log.w("FilmPerf", "mdns unavailable: ${e.javaClass.simpleName}")
}
