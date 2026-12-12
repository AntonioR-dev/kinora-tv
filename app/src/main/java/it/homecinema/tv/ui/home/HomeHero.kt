package it.homecinema.tv.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import it.homecinema.tv.R
import it.homecinema.tv.ui.catalog.rememberFormatStrings
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.Formats
import it.homecinema.tv.ui.components.ComponentImages
import it.homecinema.tv.ui.components.MetaLine
import it.homecinema.tv.ui.components.TitleLogo
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hero area of the Home (HOME section only, y 96-280): title logo in a 380x120 box at the bottom
 * left and, 12 dp below it, the data row. It never takes focus. The change of [item] is a
 * crossfade of [fadeMs], like the backdrop.
 */
@Composable
internal fun HomeHero(item: CatalogItem?, fadeMs: Int, modifier: Modifier = Modifier) {
    val fmt = rememberFormatStrings()
    val resources = LocalResources.current
    Crossfade(targetState = item, animationSpec = tween(fadeMs), label = "hero", modifier = modifier) { shown ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.Bottom),
        ) {
            if (shown != null) {
                TitleLogo(
                    logoUrl = shown.logoUrl,
                    title = shown.title,
                    maxWidth = 380.dp,
                    maxHeight = 120.dp,
                )
                MetaLine(
                    parts = HomeLogic.heroMetaParts(
                        shown,
                        runtime = { Formats.runtime(it, fmt) },
                        seasons = { n -> resources.getQuantityString(R.plurals.home_seasons, n, n) },
                    ),
                )
            }
        }
    }
}

/**
 * Rotator engine: while [active] is true it waits, preloads the backdrop and logo of the next item
 * ([HeroRotator.PRELOAD_LEAD_MS] before the change, with the same requests as `BackdropLayer` and
 * `TitleLogo`) and advances; [onAdvance] is called after each change. When it stops (pause) the countdown restarts from scratch.
 */
@Composable
internal fun HeroRotation(rotator: HeroRotator, active: Boolean, onAdvance: () -> Unit) {
    val context = LocalPlatformContext.current
    val advanced by rememberUpdatedState(onAdvance)
    LaunchedEffect(rotator, active) {
        if (!active || !rotator.canRotate) return@LaunchedEffect
        while (isActive) {
            delay(HeroRotator.waitBeforePreload(rotator.intervalMs))
            rotator.upcoming?.let { next ->
                // Preloading does not delay the change: BackdropLayer only swaps once the image is ready anyway.
                next.backdropUrl?.let { url -> launch { ComponentImages.preload(context, ComponentImages.backdrop(context, url)) } }
                next.logoUrl?.let { url -> launch { ComponentImages.preload(context, ComponentImages.logo(context, url)) } }
            }
            delay(HeroRotator.preloadLead(rotator.intervalMs))
            rotator.advance()
            advanced()
        }
    }
}
