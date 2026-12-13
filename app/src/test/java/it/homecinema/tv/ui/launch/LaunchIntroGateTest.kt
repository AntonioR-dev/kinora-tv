package it.homecinema.tv.ui.launch

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LaunchIntroGateTest {
    private val down = 0
    private val up = 1
    private val back = 4

    @Before fun setUp() = LaunchIntroGate.reset()

    @After fun tearDown() = LaunchIntroGate.reset()

    @Test fun activeConsumesEveryDown() {
        LaunchIntroGate.active = true
        assertTrue(LaunchIntroGate.onKey(down, back))
        assertTrue(LaunchIntroGate.onKey(down, 23))
    }

    @Test fun matchingUpConsumedAfterOverlayGone() {
        LaunchIntroGate.active = true
        LaunchIntroGate.onKey(down, back)
        LaunchIntroGate.finish()
        assertTrue(LaunchIntroGate.onKey(up, back))
        assertFalse(LaunchIntroGate.onKey(up, back))
    }

    @Test fun heldKeyRepeatsSwallowedAfterOverlay() {
        LaunchIntroGate.active = true
        LaunchIntroGate.onKey(down, back)
        LaunchIntroGate.finish()
        assertTrue(LaunchIntroGate.onKey(down, back, 3))
        assertTrue(LaunchIntroGate.onKey(up, back))
        assertFalse(LaunchIntroGate.onKey(down, back))
    }

    @Test fun freshDownDropsStaleUp() {
        LaunchIntroGate.active = true
        LaunchIntroGate.onKey(down, back)
        LaunchIntroGate.finish()
        assertFalse(LaunchIntroGate.onKey(down, back))
        assertFalse(LaunchIntroGate.onKey(up, back))
    }

    @Test fun volumeKeysAlwaysPass() {
        LaunchIntroGate.active = true
        for (k in intArrayOf(24, 25, 164)) {
            assertFalse(LaunchIntroGate.onKey(down, k))
            assertFalse(LaunchIntroGate.onKey(up, k))
        }
    }

    @Test fun upWithoutDownPasses() {
        LaunchIntroGate.active = true
        assertFalse(LaunchIntroGate.onKey(up, back))
    }

    @Test fun inactivePassesKeys() {
        assertFalse(LaunchIntroGate.onKey(down, back))
        assertFalse(LaunchIntroGate.onKey(up, back))
    }
}
