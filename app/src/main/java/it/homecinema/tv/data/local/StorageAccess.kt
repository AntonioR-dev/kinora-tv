package it.homecinema.tv.data.local

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment

/** What the app may read of the local storage. */
enum class StorageAccess {
    /** Every file. */
    FULL,

    /** Only the videos the system has indexed. */
    LIMITED,

    /** Nothing yet; the user can be asked. */
    ASK,

    /** Nothing, and the system no longer shows its dialog: only the system settings can grant it. */
    BLOCKED,
    ;

    val canRead: Boolean get() = this == FULL || this == LIMITED
}

/**
 * [granted]: the runtime permission of [sdk] (see [mediaPermission]). [manager]: "all files" access, which exists
 * from API 30. [asked]: that permission has been requested before. [rationale]: the system says it would show its
 * dialog again with an explanation.
 */
fun storageAccess(sdk: Int, granted: Boolean, manager: Boolean, asked: Boolean, rationale: Boolean): StorageAccess = when {
    sdk >= Build.VERSION_CODES.R && manager -> StorageAccess.FULL
    granted -> if (sdk >= Build.VERSION_CODES.R) StorageAccess.LIMITED else StorageAccess.FULL
    asked && !rationale -> StorageAccess.BLOCKED
    else -> StorageAccess.ASK
}

/** The runtime permission to request on [sdk]. */
@SuppressLint("InlinedApi") // a plain string, chosen by version
fun mediaPermission(sdk: Int): String =
    if (sdk >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_VIDEO
    else Manifest.permission.READ_EXTERNAL_STORAGE

/**
 * The access as it is now. [asked] and [rationale] come from the screen that requests the permission; without
 * them ASK also stands for BLOCKED, which is enough to know whether something can be read.
 */
fun currentStorageAccess(context: Context, asked: Boolean = false, rationale: Boolean = false): StorageAccess {
    val sdk = Build.VERSION.SDK_INT
    return storageAccess(
        sdk = sdk,
        granted = context.checkSelfPermission(mediaPermission(sdk)) == PackageManager.PERMISSION_GRANTED,
        manager = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager(),
        asked = asked,
        rationale = rationale,
    )
}
