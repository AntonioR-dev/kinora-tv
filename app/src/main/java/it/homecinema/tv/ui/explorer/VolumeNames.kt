package it.homecinema.tv.ui.explorer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import it.homecinema.tv.R
import it.homecinema.tv.data.local.PRIMARY_VOLUME_ID
import it.homecinema.tv.source.LibrarySource
import it.homecinema.tv.source.LocalSource
import it.homecinema.tv.source.ServerSource
import it.homecinema.tv.source.SmbSource
import it.homecinema.tv.ui.settings.FolderPlace
import it.homecinema.tv.ui.settings.folderName
import it.homecinema.tv.ui.settings.serverTitle
import it.homecinema.tv.ui.settings.sourceLabel

/**
 * The name of a volume to display. The internal storage is named in the language of the app; [label] is what the
 * system calls another volume.
 */
@Composable
fun volumeName(volumeId: String?, label: String): String = when {
    volumeId == PRIMARY_VOLUME_ID -> stringResource(R.string.local_internal_storage)
    label.isBlank() -> stringResource(R.string.local_usb_drive)
    else -> label
}

/** Name of a local folder: its last folder, or the volume for the whole volume. */
@Composable
fun localName(source: LocalSource): String =
    source.folder.substringAfterLast('/').ifEmpty { volumeName(source.volumeId, source.volumeLabel) }

/** The name of a source and where it is, for the confirmation that replaces it. */
@Composable
fun folderPlace(source: LibrarySource?): FolderPlace? = when (source) {
    null -> null
    is SmbSource -> FolderPlace(folderName(source.server), source.server.host)
    is LocalSource -> {
        val volume = volumeName(source.volumeId, source.volumeLabel)
        val name = source.folder.substringAfterLast('/').ifEmpty { stringResource(R.string.local_whole_drive) }
        FolderPlace(name, volume)
    }
    is ServerSource -> FolderPlace(serverTitle(source), source.type.label)
}

/** A source in one line, as the value of a settings row. */
@Composable
fun sourceName(source: LibrarySource?): String? = when (source) {
    null -> null
    is SmbSource -> sourceLabel(source.server)
    is LocalSource -> {
        val volume = volumeName(source.volumeId, source.volumeLabel)
        if (source.folder.isEmpty()) volume else "${localName(source)} · $volume"
    }
    is ServerSource -> serverTitle(source)
}
