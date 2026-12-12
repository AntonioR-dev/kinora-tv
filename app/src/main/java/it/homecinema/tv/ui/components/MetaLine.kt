package it.homecinema.tv.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.ui.theme.Light

/** Separator between the entries of the data line. */
internal const val META_SEPARATOR = " · "

/**
 * Technical or rating label ("PG-13", "4K", "DD 5.1"): rectangle with 4 dp corners,
 * 1 dp light border at 70%, `labelMedium` text (12 sp).
 */
@Composable
fun MetaBadge(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(4.dp)
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Light,
        maxLines = 1,
        modifier = modifier
            .border(1.dp, Light.copy(alpha = 0.7f), shape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/**
 * Data line: optional [badge] (rating), then "★ [rating]" with a gray star, then
 * [parts] joined by " · " (e.g. "2025", "1 h 34 min", "Thriller"). `bodyMedium` text on one line.
 */
@Composable
fun MetaLine(
    parts: List<String>,
    badge: String? = null,
    rating: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (badge != null) MetaBadge(badge)
        if (rating != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_star),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    " $rating",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Light,
                    maxLines = 1,
                )
            }
        }
        val text = parts.filter { it.isNotBlank() }.joinToString(META_SEPARATOR)
        if (text.isNotEmpty()) {
            Text(
                if (rating != null) META_SEPARATOR.trimStart() + text else text,
                style = MaterialTheme.typography.bodyMedium,
                color = Light,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
