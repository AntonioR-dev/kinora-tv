package it.homecinema.tv

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.ui.FilmApp
import it.homecinema.tv.ui.player.PlayerKeyRouter
import it.homecinema.tv.ui.settings.LanguagePrefs
import it.homecinema.tv.ui.settings.NetworkPrefill
import it.homecinema.tv.ui.theme.FilmTheme
import it.homecinema.tv.user.UserGraph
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
        setContent {
            FilmTheme {
                FilmApp(prefill())
            }
        }
    }

    /** Media keys go to the open player before they go through focus handling (see [PlayerKeyRouter]). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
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
        lifecycleScope.launch { UserGraph.repository(this@MainActivity).flush() }
    }

    /**
     * Debug builds only: prefills the network form (never the password).
     * It applies only as long as there is no saved login.
     */
    private fun prefill(): NetworkPrefill {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable) return NetworkPrefill()
        return NetworkPrefill(
            host = intent.getStringExtra("smb_host").orEmpty(),
            share = intent.getStringExtra("smb_share").orEmpty(),
            folder = intent.getStringExtra("smb_folder").orEmpty(),
        )
    }
}
