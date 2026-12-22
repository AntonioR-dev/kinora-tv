package it.homecinema.tv.data.local

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File

/**
 * A mounted volume. [id] is [PRIMARY_VOLUME_ID] or the file system's UUID; null if it has none: it can then be
 * browsed and played from, but not saved as a source, because it could not be recognised again.
 */
class LocalVolume(val id: String?, val label: String, val root: File, val removable: Boolean) {
    /** Names the volume while it is mounted, also without a UUID; never saved in that case. Never log it. */
    val key: String get() = id ?: root.path

    // The label and the path are the user's: they must not end up in a log.
    override fun toString() = "LocalVolume"
}

const val PRIMARY_VOLUME_ID = "primary"

fun volumeIdOf(primary: Boolean, uuid: String?): String? = if (primary) PRIMARY_VOLUME_ID else uuid

/**
 * Where a volume's files are, or null if the app cannot get there. From API 30 the system says it ([directory]);
 * before, a volume other than the primary one is under [storageDir] by its UUID, and only counts if readable.
 */
fun volumeRootOf(
    sdk: Int,
    primary: Boolean,
    uuid: String?,
    directory: () -> File?,
    primaryDirectory: () -> File,
    storageDir: File = File("/storage"),
    readable: (File) -> Boolean = File::canRead,
): File? = when {
    sdk >= Build.VERSION_CODES.R -> directory()
    primary -> primaryDirectory()
    uuid.isNullOrEmpty() || uuid.contains('/') || uuid.startsWith(".") -> null
    else -> File(storageDir, uuid).takeIf(readable)
}

/** The volumes of the device. */
class LocalVolumes(context: Context) {
    private val app = context.applicationContext

    fun mounted(): List<LocalVolume> {
        val manager = app.getSystemService(StorageManager::class.java) ?: return emptyList()
        return manager.storageVolumes.mapNotNull(::volumeOf)
    }

    private fun volumeOf(volume: StorageVolume): LocalVolume? {
        val state = volume.state
        if (state != Environment.MEDIA_MOUNTED && state != Environment.MEDIA_MOUNTED_READ_ONLY) return null
        val root = volumeRootOf(
            sdk = Build.VERSION.SDK_INT,
            primary = volume.isPrimary,
            uuid = volume.uuid,
            directory = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) volume.directory else null },
            primaryDirectory = { Environment.getExternalStorageDirectory() },
        ) ?: return null
        return LocalVolume(
            id = volumeIdOf(volume.isPrimary, volume.uuid),
            label = volume.getDescription(app),
            root = root,
            removable = volume.isRemovable,
        )
    }
}
