package it.homecinema.tv.ui.settings

import it.homecinema.tv.ui.player.NextUpRules
import it.homecinema.tv.ui.player.SeekAccumulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSettingsTest {
    @Test fun defaultsAreTheBehaviourWithoutSettings() {
        val s = PlaybackSettings.fromStored(null, null, null)
        assertEquals(PlaybackSettings(), s)
        assertTrue(s.autoplay)
        assertEquals(NextUpRules.LEAD_MS, s.leadMs)
        assertEquals(10_000L, s.seekStep.backMs)
        assertEquals(30_000L, s.seekStep.forwardMs)
    }

    @Test fun unknownStoredValuesFallBack() {
        assertEquals(PlaybackSettings(), PlaybackSettings.fromStored(null, 25, "60"))
        assertEquals(PlaybackSettings(false, 10, SeekStep.S15), PlaybackSettings.fromStored(false, 10, "15"))
    }

    @Test fun countdownCycles() {
        val seen = generateSequence(PlaybackSettings()) { it.nextLead() }.take(5).map { it.leadSeconds }.toList()
        assertEquals(listOf(40, 30, 20, 10, 40), seen)
    }

    @Test fun seekStepCyclesAndIsSymmetricExceptTheDefault() {
        val seen = generateSequence(SeekStep.DEFAULT) { it.next() }.take(5).toList()
        assertEquals(listOf(SeekStep.DEFAULT, SeekStep.S10, SeekStep.S15, SeekStep.S30, SeekStep.DEFAULT), seen)
        SeekStep.entries.drop(1).forEach { assertEquals(it.backMs, it.forwardMs) }
    }

    @Test fun chosenStepMovesTheSeekAndGrowsWhileHeld() {
        val seek = SeekAccumulator(SeekStep.S15.backMs, SeekStep.S15.forwardMs)
        seek.step(1, 0, 100_000, 3_600_000)
        assertEquals(115_000L, seek.targetMs)
        repeat(4) { seek.step(1, (it + 1) * SeekAccumulator.REPEAT_EVERY, 100_000, 3_600_000) }
        // Four steps of 15 s, then the fifth is triple.
        assertEquals(100_000L + 4 * 15_000 + 45_000, seek.targetMs)
    }

    @Test fun chosenCountdownMovesTheCard() {
        val duration = 45 * 60_000L
        for (seconds in PlaybackSettings.LEADS) {
            val lead = seconds * 1000L
            assertTrue(NextUpRules.armed(duration - lead, duration, lead))
            assertFalse(NextUpRules.armed(duration - lead - 1, duration, lead))
        }
        // Short file: never more than a tenth.
        assertEquals(6_000L, NextUpRules.lead(60_000L, 40_000L))
    }
}
