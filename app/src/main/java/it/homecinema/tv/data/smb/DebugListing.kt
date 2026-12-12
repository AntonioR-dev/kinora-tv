package it.homecinema.tv.data.smb

import android.util.Log
import it.homecinema.tv.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Debug-only and temporary: writes to Log.d("FilmScan", ...) the tree of a folder down to
 * [MAX_DEPTH] levels (relative path, size, date). Read it with
 * `adb logcat -d -s FilmScan`. It never writes the host, user or password; the names are personal:
 * the output stays local. Blocking: call it off the main thread.
 */
object DebugListing {
    private const val TAG = "FilmScan"
    private const val MAX_DEPTH = 4

    fun dump(server: SmbServer, folder: String = server.folder) {
        if (!BuildConfig.DEBUG) return
        dump(folder) { path -> SmbManager.list(server, path) }
    }

    /** Variant with an injectable lister (for testing against fake sources). */
    internal fun dump(folder: String, lister: (String) -> List<SmbEntry>) {
        if (!BuildConfig.DEBUG) return
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT)
        var folders = 0
        var files = 0
        val started = System.currentTimeMillis()

        fun walk(path: String, relative: String, depth: Int) {
            val entries = try {
                lister(path)
            } catch (e: Exception) {
                Log.i(TAG, "[$relative] unreadable: ${e.javaClass.simpleName}")
                return
            }
            for (e in entries) {
                val rel = if (relative.isEmpty()) e.name else "$relative/${e.name}"
                val date = if (e.modifiedMs > 0) fmt.format(Date(e.modifiedMs)) else "-"
                if (e.isFolder) {
                    folders++
                    Log.i(TAG, "D $rel  $date")
                    if (depth < MAX_DEPTH) walk(e.path, rel, depth + 1)
                } else {
                    files++
                    Log.i(TAG, "F $rel  ${e.size}  $date")
                }
            }
        }

        Log.i(TAG, "listing start (max $MAX_DEPTH levels)")
        walk(folder, "", 1)
        Log.i(TAG, "listing end: $folders folders, $files files, ${System.currentTimeMillis() - started} ms")
    }
}
