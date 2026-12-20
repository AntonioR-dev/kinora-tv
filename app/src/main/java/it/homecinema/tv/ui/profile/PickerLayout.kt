package it.homecinema.tv.ui.profile

import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileRules

/** One circle of the profile picker. [key] identifies it for focus. */
sealed interface PickerItem {
    val key: String

    data class User(val profile: Profile) : PickerItem {
        override val key: String get() = profile.id
    }

    data object Add : PickerItem {
        override val key: String = "add"
    }

    data object Guest : PickerItem {
        override val key: String = "guest"
    }
}

/** Pure arrangement of the picker: profiles, "Add Profile" while there is room, then the guest. */
object PickerLayout {
    private const val MAX_IN_ONE_ROW = 6

    fun items(profiles: List<Profile>): List<PickerItem> = buildList {
        profiles.forEach { add(PickerItem.User(it)) }
        if (profiles.size < ProfileRules.MAX_PROFILES) add(PickerItem.Add)
        add(PickerItem.Guest)
    }

    /** One row up to 6 items, otherwise two, the first one with the larger half. */
    fun <T> rows(items: List<T>): List<List<T>> =
        if (items.size <= MAX_IN_ONE_ROW) listOf(items) else items.chunked((items.size + 1) / 2)

    /** The item focused on entry: [preferred] if present, then the last profile used, then "Add Profile". */
    fun initialKey(items: List<PickerItem>, preferred: String?, lastProfileId: String?): String {
        val keys = items.map { it.key }
        return listOfNotNull(preferred, lastProfileId, items.firstOrNull { it is PickerItem.User }?.key, PickerItem.Add.key).firstOrNull { it in keys } ?: keys.first()
    }
}
