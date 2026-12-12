package it.homecinema.tv.ui.player

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerInfoTextTest {
    private fun video(width: Int, height: Int, transfer: Int? = null, mime: String = MimeTypes.VIDEO_H265): Format =
        Format.Builder()
            .setSampleMimeType(mime)
            .setWidth(width)
            .setHeight(height)
            .apply { transfer?.let { setColorInfo(ColorInfo.Builder().setColorTransfer(it).build()) } }
            .build()

    private fun tracks(format: Format, selected: Boolean = true) = Tracks(
        listOf(Tracks.Group(trackGroup(C.TRACK_TYPE_VIDEO, format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))),
    )

    @Test fun fourKHdr10() =
        assertEquals("4K · HDR10", PlayerInfoText.video(tracks(video(3840, 2160, C.COLOR_TRANSFER_ST2084))))

    @Test fun fullHdWithoutHdr() = assertEquals("1080p", PlayerInfoText.video(tracks(video(1920, 1080))))

    @Test fun widescreenWithBlackBars() = assertEquals("1080p", PlayerInfoText.video(tracks(video(1920, 800))))

    @Test fun sevenTwentyAndOthers() {
        assertEquals("720p", PlayerInfoText.video(tracks(video(1280, 720))))
        assertEquals("480p", PlayerInfoText.video(tracks(video(720, 480))))
    }

    @Test fun dolbyVision() =
        assertEquals("4K · Dolby Vision", PlayerInfoText.video(tracks(video(3840, 2160, mime = MimeTypes.VIDEO_DOLBY_VISION))))

    @Test fun hlg() = assertEquals("4K · HLG", PlayerInfoText.video(tracks(video(3840, 2160, C.COLOR_TRANSFER_HLG))))

    @Test fun unknownSizeRangeOnly() =
        assertEquals("HDR10", PlayerInfoText.video(tracks(video(Format.NO_VALUE, Format.NO_VALUE, C.COLOR_TRANSFER_ST2084))))

    @Test fun withoutUsefulData() = assertNull(PlayerInfoText.video(tracks(video(Format.NO_VALUE, Format.NO_VALUE))))

    @Test fun withoutSelectedVideo() {
        assertNull(PlayerInfoText.video(tracks(video(1920, 1080), selected = false)))
        assertNull(PlayerInfoText.video(Tracks.EMPTY))
    }
}
