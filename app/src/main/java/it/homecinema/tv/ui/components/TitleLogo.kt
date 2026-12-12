package it.homecinema.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import it.homecinema.tv.ui.theme.Light

/**
 * Title logo in a fixed [maxWidth] x [maxHeight] box (no layout jumps),
 * aligned bottom-left by default. The `original` logo is decoded within 840x280 (see
 * [ComponentImages.logo]) and tinted white if too dark (once, cached). Without a logo, or if loading fails, the
 * title appears in `displaySmall` (max 2 lines); while loading the box stays empty.
 */
@Composable
fun TitleLogo(
    logoUrl: String?,
    title: String,
    maxWidth: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.BottomStart,
) {
    val context = LocalPlatformContext.current
    var failed by remember(logoUrl) { mutableStateOf(false) }
    Box(modifier.size(maxWidth, maxHeight), contentAlignment = alignment) {
        if (logoUrl == null || failed) {
            Text(
                title,
                style = MaterialTheme.typography.displaySmall,
                color = Light,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            val request = remember(logoUrl) { ComponentImages.logo(context, logoUrl) }
            AsyncImage(
                model = request,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                alignment = alignment,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
