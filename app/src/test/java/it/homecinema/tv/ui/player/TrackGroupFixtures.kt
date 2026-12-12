package it.homecinema.tv.ui.player

import androidx.media3.common.Format
import androidx.media3.common.TrackGroup

/**
 * TrackGroup without its constructor: on the JVM the constructor calls android.text.TextUtils (not available),
 * so the group is allocated and the same fields the constructor would set are set directly.
 */
internal fun trackGroup(type: Int, vararg formats: Format): TrackGroup {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    val group = unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, TrackGroup::class.java) as TrackGroup
    fun set(name: String, value: Any) {
        TrackGroup::class.java.getDeclaredField(name).apply { isAccessible = true }.set(group, value)
    }
    set("id", formats.joinToString("+") { it.id.orEmpty() })
    set("formats", arrayOf(*formats))
    set("length", formats.size)
    set("type", type)
    return group
}
