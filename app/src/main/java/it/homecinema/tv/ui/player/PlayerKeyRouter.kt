package it.homecinema.tv.ui.player

import android.view.KeyEvent

/**
 * Remote-control media keys (play/pause, fast forward, rewind). `MainActivity` passes them here
 * before any other handling, so they work even with the controls hidden, whatever has focus. The
 * open player sets [handler] and clears it when it closes.
 */
object PlayerKeyRouter {
    @Volatile
    var handler: ((KeyEvent) -> Boolean)? = null

    fun dispatch(event: KeyEvent): Boolean = handler?.invoke(event) == true

    fun isMediaKey(keyCode: Int): Boolean = keyCode in MEDIA_KEYS

    private val MEDIA_KEYS = setOf(
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        KeyEvent.KEYCODE_MEDIA_REWIND,
    )
}
