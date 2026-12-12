@file:OptIn(UnstableApi::class)

package it.homecinema.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** Texts of the Info tab, derived from the tracks being played (not from the catalog). */
object PlayerInfoText {
    /**
     * Video being played: resolution and dynamic range, e.g. "4K · HDR10", "1080p". Null without a
     * selected video track or without useful data.
     */
    fun video(tracks: Tracks): String? {
        val format = tracks.groups.asSequence()
            .filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            .firstNotNullOfOrNull { group ->
                (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
            } ?: return null
        return listOfNotNull(resolution(format), dynamicRange(format)).joinToString(" · ").ifEmpty { null }
    }

    private fun resolution(f: Format): String? = when {
        f.height >= 2000 || f.width >= 3800 -> "4K"
        f.height >= 1000 || f.width >= 1900 -> "1080p"
        f.height >= 700 -> "720p"
        f.height > 0 -> "${f.height}p"
        else -> null
    }

    private fun dynamicRange(f: Format): String? = when {
        f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
        else -> null
    }
}
