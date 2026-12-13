package it.homecinema.tv.ui.player

import androidx.media3.ui.CaptionStyleCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleStyleTest {
    @Test fun eachPresetResolvesToItself() {
        for (p in SubPreset.entries) assertEquals(p, SubtitleStyles.resolve(p.style))
    }

    @Test fun oneChangedFieldIsCustom() {
        val d = SubPreset.DEFAULT.style
        assertNull(SubtitleStyles.resolve(d.copy(color = SubColor.YELLOW)))
        assertNull(SubtitleStyles.resolve(d.copy(size = SubSize.XLARGE)))
        assertNull(SubtitleStyles.resolve(d.copy(background = SubBackground.TRANSLUCENT)))
        assertNull(SubtitleStyles.resolve(d.copy(edge = SubEdge.NONE)))
    }

    @Test fun presetDefinitions() {
        assertEquals(SubtitleStyle(SubSize.MEDIUM, SubColor.WHITE, SubBackground.NONE, SubEdge.SHADOW), SubPreset.DEFAULT.style)
        assertEquals(SubtitleStyle(SubSize.LARGE, SubColor.WHITE, SubBackground.NONE, SubEdge.SHADOW), SubPreset.LARGE.style)
        assertEquals(SubtitleStyle(SubSize.MEDIUM, SubColor.WHITE, SubBackground.SOLID, SubEdge.NONE), SubPreset.CLASSIC.style)
        assertEquals(SubtitleStyle(SubSize.MEDIUM, SubColor.WHITE, SubBackground.NONE, SubEdge.OUTLINE), SubPreset.OUTLINE.style)
        assertEquals(SubPreset.DEFAULT.style, SubtitleStyle())
    }

    @Test fun nextPresetOrderAndWrap() {
        assertEquals(SubPreset.LARGE, SubtitleStyles.nextPreset(SubPreset.DEFAULT))
        assertEquals(SubPreset.CLASSIC, SubtitleStyles.nextPreset(SubPreset.LARGE))
        assertEquals(SubPreset.OUTLINE, SubtitleStyles.nextPreset(SubPreset.CLASSIC))
        assertEquals(SubPreset.DEFAULT, SubtitleStyles.nextPreset(SubPreset.OUTLINE))
    }

    @Test fun nextPresetFromCustomGoesToDefault() = assertEquals(SubPreset.DEFAULT, SubtitleStyles.nextPreset(null))

    @Test fun nextWrapsAround() {
        assertEquals(SubSize.MEDIUM, SubtitleStyles.next(SubSize.SMALL))
        assertEquals(SubSize.SMALL, SubtitleStyles.next(SubSize.XLARGE))
        assertEquals(SubColor.YELLOW, SubtitleStyles.next(SubColor.WHITE))
        assertEquals(SubColor.WHITE, SubtitleStyles.next(SubColor.YELLOW))
        assertEquals(SubEdge.NONE, SubtitleStyles.next(SubEdge.OUTLINE))
        assertEquals(SubBackground.NONE, SubtitleStyles.next(SubBackground.SOLID))
    }

    @Test fun fromStoredDefaultsForNullAndGarbage() {
        assertEquals(SubtitleStyle(), SubtitleStyles.fromStored(null, null, null, null))
        assertEquals(SubtitleStyle(), SubtitleStyles.fromStored("HUGE", "", "blue", "glow"))
        assertEquals(
            SubtitleStyle(SubSize.XLARGE, SubColor.YELLOW, SubBackground.SOLID, SubEdge.OUTLINE),
            SubtitleStyles.fromStored("XLARGE", "YELLOW", "SOLID", "OUTLINE"),
        )
        // One bad field does not spoil the others.
        assertEquals(SubtitleStyle(color = SubColor.YELLOW), SubtitleStyles.fromStored("??", "YELLOW", null, null))
    }

    @Test fun valuesOfColoursAndSizes() {
        assertEquals(0.045f, SubSize.SMALL.fraction, 0f)
        assertEquals(0.0533f, SubSize.MEDIUM.fraction, 0f)
        assertEquals(0.065f, SubSize.LARGE.fraction, 0f)
        assertEquals(0.080f, SubSize.XLARGE.fraction, 0f)
        assertEquals(0xFFFFFFFF.toInt(), SubColor.WHITE.argb)
        assertEquals(0xFFFFD60A.toInt(), SubColor.YELLOW.argb)
        assertEquals(0x00000000, SubBackground.NONE.argb)
        assertEquals(0x99000000.toInt(), SubBackground.TRANSLUCENT.argb)
        assertEquals(0xFF000000.toInt(), SubBackground.SOLID.argb)
    }

    @Test fun edgeTypes() {
        assertEquals(CaptionStyleCompat.EDGE_TYPE_NONE, SubtitleStyles.edgeTypeOf(SubEdge.NONE))
        assertEquals(CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, SubtitleStyles.edgeTypeOf(SubEdge.SHADOW))
        assertEquals(CaptionStyleCompat.EDGE_TYPE_OUTLINE, SubtitleStyles.edgeTypeOf(SubEdge.OUTLINE))
    }
}
