package it.homecinema.tv.source

/** What the library needs after a change of profile. */
sealed interface SwitchAction {
    data class Activate(val source: LibrarySource?) : SwitchAction

    /** Same source, other metadata language. */
    data object Rematch : SwitchAction

    data object None : SwitchAction
}

/**
 * [started]: a source has been activated in this process; before that the first activation does it all.
 * [active]: the source of the library in memory. [now]: the source of the new profile. Activating a source
 * also applies the metadata language, so it is never followed by a rematch.
 */
fun switchAction(started: Boolean, active: LibrarySource?, now: CurrentSource, metadataChanged: Boolean): SwitchAction {
    if (!started) return SwitchAction.None
    if (now is CurrentSource.Known) {
        val source = now.source
        val same = if (source == null) active == null else active?.sameAccess(source) == true
        if (!same) return SwitchAction.Activate(source)
    }
    return if (metadataChanged) SwitchAction.Rematch else SwitchAction.None
}
