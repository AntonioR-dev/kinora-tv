package it.homecinema.tv.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.components.SecondaryText
import it.homecinema.tv.ui.theme.Light
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The full text of one credit's licence (or the notices), read from the assets: it works offline. */
@Composable
fun LicenseTextScreen(id: String) {
    val credit = CREDITS.first { it.id == id }
    val file = credit.file ?: return
    val assets = LocalContext.current.applicationContext.assets
    val text by produceState(emptyList<String>(), file) {
        value = withContext(Dispatchers.IO) {
            val raw = assets.open("licenses/$file").bufferedReader().use { it.readText() }
            paragraphs(raw, reflow = file != NOTICE_FILE)
        }
    }
    val list = rememberLazyListState()
    val name = stringResource(credit.name)

    ScreenScaffold(
        title = credit.license?.title ?: name,
        subtitle = credit.license?.let { { SecondaryText(name) } },
    ) {
        LazyColumn(
            Modifier.fillMaxSize().keyScroll(list),
            state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(text) {
                Text(
                    it,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Light.copy(alpha = 0.85f),
                )
            }
        }
    }
}
