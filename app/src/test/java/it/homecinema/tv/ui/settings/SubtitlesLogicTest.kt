package it.homecinema.tv.ui.settings

import it.homecinema.tv.R
import it.homecinema.tv.ui.player.SubBackground
import it.homecinema.tv.ui.player.SubColor
import it.homecinema.tv.ui.player.SubEdge
import it.homecinema.tv.ui.player.SubPreset
import it.homecinema.tv.ui.player.SubSize
import it.homecinema.tv.ui.player.SubtitleStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitlesLogicTest {
    @Test fun styleCycleFollowsPresetsAndWraps() {
        var s = SubPreset.DEFAULT.style
        val seen = mutableListOf<SubPreset>()
        repeat(4) { s = SubtitlesLogic.cycleStyle(s); seen += SubPreset.entries.first { p -> p.style == s } }
        assertEquals(listOf(SubPreset.LARGE, SubPreset.CLASSIC, SubPreset.OUTLINE, SubPreset.DEFAULT), seen)
    }

    @Test fun styleCycleFromCustomGoesToDefault() {
        val custom = SubtitleStyle(color = SubColor.YELLOW)
        assertEquals(SubPreset.DEFAULT.style, SubtitlesLogic.cycleStyle(custom))
    }

    @Test fun styleLabelIsCustomAfterSingleFieldChange() {
        assertEquals(R.string.settings_sub_style_default, SubtitlesLogic.styleLabel(SubPreset.DEFAULT.style))
        assertEquals(R.string.settings_sub_style_classic, SubtitlesLogic.styleLabel(SubPreset.CLASSIC.style))
        val changed = SubtitlesLogic.cycleSize(SubPreset.DEFAULT.style)
        assertEquals(SubSize.LARGE, changed.size)
        assertEquals(R.string.settings_sub_style_large, SubtitlesLogic.styleLabel(changed))
        assertEquals(R.string.settings_sub_style_custom, SubtitlesLogic.styleLabel(SubtitlesLogic.cycleColor(changed)))
    }

    @Test fun fieldCyclesWrapAndTouchOnlyTheirField() {
        val base = SubtitleStyle(size = SubSize.XLARGE, color = SubColor.YELLOW, background = SubBackground.SOLID, edge = SubEdge.OUTLINE)
        assertEquals(base.copy(size = SubSize.SMALL), SubtitlesLogic.cycleSize(base))
        assertEquals(base.copy(color = SubColor.WHITE), SubtitlesLogic.cycleColor(base))
        assertEquals(base.copy(background = SubBackground.NONE), SubtitlesLogic.cycleBackground(base))
        assertEquals(base.copy(edge = SubEdge.NONE), SubtitlesLogic.cycleEdge(base))
    }

    @Test fun everyValueHasALabel() {
        SubSize.entries.forEach { SubtitlesLogic.sizeLabel(it) }
        SubColor.entries.forEach { SubtitlesLogic.colorLabel(it) }
        SubBackground.entries.forEach { SubtitlesLogic.backgroundLabel(it) }
        assertEquals(R.string.settings_sub_edge_shadow, SubtitlesLogic.edgeLabel(SubEdge.SHADOW))
    }
}
