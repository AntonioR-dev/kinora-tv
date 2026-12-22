package it.homecinema.tv.data.local

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.shareIn

/**
 * A volume that appeared or went away. One removal sends several of these, so whoever reacts to them must not mind
 * a repeat. [uuid] and [path] (the mount point) are as far as the system says them.
 */
class VolumeChange(val kind: Kind, val path: String?, val uuid: String? = null, val primary: Boolean = false) {
    enum class Kind { MOUNTED, GONE }

    /** Whether this is the volume [key] ([LocalVolume.key]): its id, or its mount point if it has none. */
    fun matches(key: String): Boolean {
        if (primary) return key == PRIMARY_VOLUME_ID
        val mount = path?.trimEnd('/')
        return key == uuid || key == mount || key == mount?.substringAfterLast('/')
    }

    // The path names the user's drive: it must not end up in a log.
    override fun toString() = "VolumeChange($kind)"
}

/** What the broadcast [action] means; null = nothing to do, or nothing says which volume it is about. */
fun volumeChangeOf(action: String?, path: String?, uuid: String? = null, primary: Boolean = false): VolumeChange? {
    val kind = when (action) {
        Intent.ACTION_MEDIA_MOUNTED -> VolumeChange.Kind.MOUNTED
        Intent.ACTION_MEDIA_EJECT,
        Intent.ACTION_MEDIA_UNMOUNTED,
        Intent.ACTION_MEDIA_REMOVED,
        Intent.ACTION_MEDIA_BAD_REMOVAL,
        -> VolumeChange.Kind.GONE
        else -> return null
    }
    if (path.isNullOrEmpty() && uuid.isNullOrEmpty() && !primary) return null
    return VolumeChange(kind, path, uuid, primary)
}

/** The system's mount and removal broadcasts. */
object VolumeEvents {
    /** Outlives the screens; the receiver is registered only while somebody collects. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var shared: Flow<VolumeChange>? = null

    /**
     * One receiver for the whole process. Collected on `Dispatchers.Main.immediate`, a change is handled while the
     * broadcast is being delivered: files of a volume being ejected must be closed at once.
     */
    fun changes(context: Context): Flow<VolumeChange> = shared ?: synchronized(this) {
        shared ?: received(context.applicationContext)
            .shareIn(scope, SharingStarted.WhileSubscribed())
            .also { shared = it }
    }

    private fun received(app: Context): Flow<VolumeChange> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val volume = IntentCompat.getParcelableExtra(
                    intent, StorageVolume.EXTRA_STORAGE_VOLUME, StorageVolume::class.java,
                )
                volumeChangeOf(intent.action, intent.data?.path, volume?.uuid, volume?.isPrimary == true)
                    ?.let { trySend(it) }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        // Protected broadcasts: only the system can send them.
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        awaitClose { app.unregisterReceiver(receiver) }
    }
}
