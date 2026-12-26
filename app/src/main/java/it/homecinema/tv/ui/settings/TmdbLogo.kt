package it.homecinema.tv.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import it.homecinema.tv.R

/**
 * The official TMDB logo, which TMDB requires here: unmodified, and less prominent than the app's own.
 * "Alt short" (blue) from themoviedb.org/about/logos-attribution, rendered from its SVG to a PNG (the Fire TV
 * Stick drew the same paths as a vector with cuts in the letters). A TMDB trademark, not under the app's licence.
 */
@Composable
internal fun TmdbLogo(modifier: Modifier = Modifier) {
    Image(
        painterResource(R.drawable.tmdb_logo),
        contentDescription = "TMDB",
        modifier = modifier.size(width = 112.dp, height = 14.55.dp),
    )
}
