package it.homecinema.tv.ui.settings

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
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
import it.homecinema.tv.data.smb.Announced
import it.homecinema.tv.data.smb.FoundHost
import it.homecinema.tv.data.smb.HostName
import it.homecinema.tv.data.smb.HostScanner
import it.homecinema.tv.data.smb.NameOrigin
import it.homecinema.tv.data.smb.NetBiosName
import it.homecinema.tv.data.smb.RecentHostNames
import it.homecinema.tv.data.smb.cleanHostName
import it.homecinema.tv.data.smb.offer
import it.homecinema.tv.data.smb.smbAnnouncements
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress

private const val DNS_DELAY_MS = 1_500L
private const val MAX_LOOKUPS = 16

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
        // A cancelled attempt is not joined: the list is only touched on this dispatcher, after a
        // cancellable suspension, so that an old attempt cannot add to the new one.
        ensureActive()
        scan.hosts.clear()
        RecentHostNames.clear()
        scan.running = true
        try {
            search(context, scan)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            Log.w("FilmPerf", "discovery failed: ${e.javaClass.simpleName}")
            scan.running = false
        }
    }
    return scan
}

/**
 * Port scan and mDNS together. The list appears when the scan ends, never later because of mDNS; names are
 * asked to each computer itself (mDNS, then NetBIOS) and to the router's reverse DNS only as a last resort.
 */
private suspend fun search(context: Context, scan: HostScan) = coroutineScope {
    val own = ownAddress(context)
    // Announcements that arrive while scanning wait here.
    val early = mutableListOf<Announced>()
    var published = false

    fun announce(host: Announced) {
        val name = cleanHostName(host.name, host.address)?.let { HostName(it, NameOrigin.MDNS) }
        scan.hosts.offer(host.address, name, mayAdd = true)
        name?.let { RecentHostNames.put(host.address, it) }
    }

    val lookups = Semaphore(MAX_LOOKUPS)
    var publishedAt = 0L

    /** NetBIOS, then reverse DNS, for a listed computer that has no name yet. */
    fun lookUp(address: String) {
        launch {
            fun unnamed() = scan.hosts.any { it.address == address && it.name == null }

            fun rename(text: String, origin: NameOrigin) {
                val name = HostName(text, origin)
                scan.hosts.offer(address, name, mayAdd = false)
                RecentHostNames.put(address, name)
            }

            try {
                val netBios = lookups.withPermit {
                    if (unnamed()) withContext(Dispatchers.IO) { NetBiosName.query(address) } else null
                }
                if (netBios != null) {
                    rename(netBios, NameOrigin.NETBIOS)
                    return@launch
                }
                // A moment for mDNS, which is more reliable than what the router remembers.
                delay(DNS_DELAY_MS - (SystemClock.elapsedRealtime() - publishedAt))
                if (!unnamed()) return@launch
                val dns = withContext(Dispatchers.IO) { cleanHostName(reverseName(address), address) }
                if (dns != null) rename(dns, NameOrigin.DNS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FilmPerf", "name lookup failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** A computer the scan did not find is listed only once its SMB port answers. */
    fun addIfOpen(host: Announced) {
        launch {
            try {
                if (!withContext(Dispatchers.IO) { acceptsSmb(host.address) }) return@launch
                announce(host)
                // Without a usable announced name it still needs one.
                lookUp(host.address)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FilmPerf", "port check failed: ${e.javaClass.simpleName}")
            }
        }
    }

    val mdns = launch {
        try {
            smbAnnouncements(context, own).collect { host ->
                when {
                    !published -> early += host
                    scan.hosts.any { it.address == host.address } -> announce(host)
                    else -> addIfOpen(host)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FilmPerf", "mdns failed: ${e.javaClass.simpleName}")
        }
    }

    val targets = own?.let(HostScanner::neighbours).orEmpty()
    val addresses = withContext(Dispatchers.IO) {
        val found = mutableListOf<String>()
        HostScanner.scan(targets, isCancelled = { !isActive }) { found += it }
        found
    }

    // From here to running = false there is no suspension: the list appears complete.
    ensureActive()
    val all = addresses.distinct()
        .sortedBy { it.substringAfterLast('.').toIntOrNull() ?: 0 }
    scan.hosts.addAll(all.map { FoundHost(it, null) })
    val (listed, unlisted) = early.partition { it.address in all }
    listed.forEach(::announce)
    published = true
    publishedAt = SystemClock.elapsedRealtime()
    scan.running = false
    Log.i("FilmPerf", "discovery found ${all.size} SMB hosts")
    all.forEach(::lookUp)
    unlisted.forEach(::addIfOpen)
    mdns.join()
}

/** Blocking: whether [address] accepts a connection on the SMB port. */
private suspend fun acceptsSmb(address: String): Boolean = coroutineScope {
    var open = false
    HostScanner.scan(listOf(address), isCancelled = { !isActive }) { open = true }
    open
}

/** This device's IPv4 address on the home network; null without one. */
internal fun ownAddress(context: Context): String? {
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
