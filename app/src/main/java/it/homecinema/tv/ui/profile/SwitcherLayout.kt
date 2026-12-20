package it.homecinema.tv.ui.profile

import it.homecinema.tv.profile.Active
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileRules

/** The [PickerItem.key] of who is using the app. */
val Active.key: String
    get() = when (this) {
        is Active.User -> profile.id
        Active.Guest -> PickerItem.Guest.key
    }

/** Pure arrangement of the quick switcher: profiles, the guest, then "Add Profile" while there is room. */
object SwitcherLayout {
    const val COLUMNS = 3

    fun items(profiles: List<Profile>): List<PickerItem> = buildList {
        profiles.forEach { add(PickerItem.User(it)) }
        add(PickerItem.Guest)
        if (profiles.size < ProfileRules.MAX_PROFILES) add(PickerItem.Add)
    }

    fun rows(items: List<PickerItem>): List<List<PickerItem>> = items.chunked(COLUMNS)

    /** The item focused when the panel opens: the one in use, else the first. */
    fun initialKey(items: List<PickerItem>, activeKey: String): String =
        items.firstOrNull { it.key == activeKey }?.key ?: items.first().key
}
