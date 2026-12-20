package it.homecinema.tv

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.profile.ProfileGraph
import it.homecinema.tv.ui.FilmApp
import it.homecinema.tv.ui.launch.LaunchIntroGate
import it.homecinema.tv.ui.launch.LaunchOverlay
import it.homecinema.tv.ui.launch.shouldPlay
import it.homecinema.tv.ui.player.PlayerKeyRouter
import it.homecinema.tv.ui.settings.LanguagePrefs
import it.homecinema.tv.ui.settings.NetworkPrefill
import it.homecinema.tv.ui.settings.UiPrefs
import it.homecinema.tv.ui.theme.FilmTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguagePrefs.wrap(newBase))
    }

    /**
     * This activity handles keyboard, navigation, orientation and screen size changes itself (a Bluetooth
     * remote connecting, for example), and Android may reset the JVM default locale to the system one on
     * such a change. Reapply the chosen language. This does not recreate the activity or change the
     * configuration, so it cannot loop.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LanguagePrefs.applyDefaultLocale(this, newConfig.locales.get(0))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cold start only, decided synchronously: not on a recreate (language change), a restored instance,
        // or any later launch while the process lives.
        val playIntro = shouldPlay(
            enabled = UiPrefs.launchAnimation(this),
            firstInProcess = !LaunchIntroGate.shownThisProcess,
            restored = savedInstanceState != null,
            animationsEnabled = ValueAnimator.areAnimatorsEnabled(),
        )
        LaunchIntroGate.shownThisProcess = true
        LaunchIntroGate.active = playIntro
        // A new access (not a recreate or a restored instance): ask again who is watching. Done here rather than
        // when the previous activity finishes, whose onStop may run after this one has already been shown.
        if (savedInstanceState == null) {
            ProfileGraph.session(this).signOut()?.let { previous -> lifecycleScope.launch { previous.flush() } }
        }
        setContent {
            FilmTheme {
                var intro by remember { mutableStateOf(playIntro) }
                // With the intro, Home is composed only once the scroll is over (the stick cannot animate and
                // load at once); without it, immediately.
                var homeReady by remember { mutableStateOf(!playIntro) }
                Box(Modifier.fillMaxSize()) {
                    if (homeReady) FilmApp(prefill())
                    if (intro) {
                        LaunchOverlay(
                            onHomeReady = { homeReady = true },
                            onFinished = {
                                homeReady = true
                                intro = false
                            },
                        )
                    }
                }
            }
        }
    }

    /**
     * The launch animation sees keys first: while it plays every key is consumed and nothing happens, it is not
     * skippable (see [LaunchIntroGate]). Media keys then go to the open player before they go through focus
     * handling (see [PlayerKeyRouter]).
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        LaunchIntroGate.onKey(event.action, event.keyCode, event.repeatCount) ||
            PlayerKeyRouter.dispatch(event) || super.dispatchKeyEvent(event)

    override fun onStart() {
        super.onStart()
        // On returning to the app: refresh if the last attempt is more than 15 minutes old. On first launch it
        // does nothing (the library is started from FilmApp with start()), so the two starts do not overlap.
        LibraryGraph.repository(this).refreshIfStale()
    }

    override fun onStop() {
        super.onStop()
        // Writes favorites, watched flags and progress right away (the player has already reported the position in ON_STOP).
        // lifecycleScope runs on Main.immediate: flush() starts immediately, the actual save runs on IO and is
        // not interrupted (NonCancellable) even if the activity is destroyed. No runBlocking: it would block
        // the main thread waiting for any save already in progress (ANR risk).
        lifecycleScope.launch { ProfileGraph.session(this@MainActivity).userRepo.value?.flush() }
    }

    /**
     * Debug builds only: prefills the PC address of "Add manually" (never the password).
     */
    private fun prefill(): NetworkPrefill {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable) return NetworkPrefill()
        return NetworkPrefill(host = intent.getStringExtra("smb_host").orEmpty())
    }
}
