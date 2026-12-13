package it.homecinema.tv.ui.launch

/**
 * Process-wide state shared by MainActivity and the launch overlay. Primitives only so it is JVM-testable.
 * The animation is not skippable: while [active] every key-down except the volume keys is consumed with no effect. The matching
 * key-up and held-key repeats are consumed even after the overlay is gone (Back acts on key-up and would
 * otherwise leave the app from Home).
 */
object LaunchIntroGate {
    private const val ACTION_DOWN = 0
    private const val ACTION_UP = 1
    private const val KEYCODE_VOLUME_UP = 24
    private const val KEYCODE_VOLUME_DOWN = 25
    private const val KEYCODE_VOLUME_MUTE = 164

    /** True once the intro was decided for this process (played or not): never again until the process dies. */
    @Volatile var shownThisProcess = false

    /** True while the overlay is on screen (including its exit fade). */
    @Volatile var active = false

    private val pendingUps = HashSet<Int>()

    /** Returns true if the key event was consumed. Call before any other key handling. */
    fun onKey(action: Int, keyCode: Int, repeatCount: Int = 0): Boolean {
        // Volume keys always pass: the animation does not take them away from the user.
        if (keyCode == KEYCODE_VOLUME_UP || keyCode == KEYCODE_VOLUME_DOWN || keyCode == KEYCODE_VOLUME_MUTE) return false
        if (action == ACTION_UP) return pendingUps.remove(keyCode)
        if (action != ACTION_DOWN) return false
        // A held key keeps repeating after the overlay is gone: swallow it until its key-up.
        if (repeatCount > 0 && keyCode in pendingUps) return true
        if (!active) {
            // A fresh press: any remembered key-up for this key is stale.
            if (repeatCount == 0) pendingUps.remove(keyCode)
            return false
        }
        pendingUps.add(keyCode)
        return true
    }

    /** Called when the overlay leaves the composition. Pending key-ups stay so they are still swallowed. */
    fun finish() {
        active = false
    }

    /** Test helper: back to the initial state. */
    fun reset() {
        finish()
        shownThisProcess = false
        pendingUps.clear()
    }
}
