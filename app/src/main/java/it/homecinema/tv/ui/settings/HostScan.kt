package it.homecinema.tv.ui.settings

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import it.homecinema.tv.data.smb.HostScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress

data class FoundHost(val address: String, val name: String?)

/** State of the search for PCs with an open SMB port; it stops by itself when leaving the screen. */
class HostScan {
    val hosts = mutableStateListOf<FoundHost>()
    var running by mutableStateOf(true)
        internal set
    internal var attempt by mutableIntStateOf(0)

    fun rescan() {
        attempt++
    }
}

/** Starts the search on the local network right away and repeats it on request. */
@Composable
fun rememberHostScan(): HostScan {
    val context = LocalContext.current.applicationContext
    val scan = remember { HostScan() }

    LaunchedEffect(scan.attempt) {
        scan.hosts.clear()
        scan.running = true
        try {
            val targets = ownAddress(context)?.let(HostScanner::neighbours).orEmpty()
            val addresses = withContext(Dispatchers.IO) {
                coroutineScope {
                    val found = mutableListOf<String>()
                    HostScanner.scan(targets, isCancelled = { !isActive }) { found += it }
                    found
                }
            }
            val sorted = addresses.sortedBy { it.substringAfterLast('.').toIntOrNull() ?: 0 }
            scan.hosts.addAll(sorted.map { FoundHost(it, null) })
            scan.running = false
            // Names arrive later: the reverse lookup can be slow or get no answer.
            coroutineScope {
                sorted.forEach { address ->
                    launch {
                        val name = async(Dispatchers.IO) { reverseName(address) }.await()
                        val index = scan.hosts.indexOfFirst { it.address == address }
                        if (name != null && index >= 0) scan.hosts[index] = FoundHost(address, name)
                    }
                }
            }
            Log.i("FilmPerf", "discovery found ${sorted.size} SMB hosts")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FilmPerf", "discovery failed", e)
            scan.running = false
        }
    }
    return scan
}

private fun ownAddress(context: Context): String? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val network = manager.activeNetwork ?: return null
    return manager.getLinkProperties(network)?.linkAddresses
        ?.map { it.address }
        ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        ?.hostAddress
}

internal fun reverseName(address: String): String? =
    runCatching { InetAddress.getByName(address).canonicalHostName }
        .getOrNull()
        ?.takeIf { it != address }
