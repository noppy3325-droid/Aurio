package jp.noppy.lumamusic.ui

import org.junit.Assert.*
import org.junit.Test

class RaffisonLaunchMotionTest {
    @Test fun brandIsFullyDrawnAndStillBetween750And1000Milliseconds() {
        val start = RaffisonLaunchFrame.at(0)
        assertEquals(0f, start.outline, 0f)
        assertTrue(RaffisonLaunchFrame.at(250).outline in 0.01f..0.99f)
        val initial = RaffisonLaunchFrame.at(500)
        assertEquals(1f, initial.outline, 0f)
        assertEquals(1f, initial.leg, 0f)
        assertEquals(0f, initial.wordmark, 0f)
        assertEquals(0f, RaffisonLaunchFrame.at(540).shortWave, 0f)
        val complete = RaffisonLaunchFrame.at(750)
        assertEquals(1f, complete.longWave, 0f)
        assertEquals(1f, complete.shortWave, 0f)
        assertEquals(1f, complete.wordmark, 0f)
        assertEquals(complete, RaffisonLaunchFrame.at(1_000))
        assertTrue(RaffisonLaunchFrame.at(1_125).opacity in 0.01f..0.99f)
        assertEquals(0f, RaffisonLaunchFrame.at(1_250).opacity, 0f)
        assertEquals(1_250L, RaffisonLaunchDurationMillis)
    }

    @Test fun onlyTheFirstActivityInAProcessCanPlayTheLauncherMotion() {
        val cold = RaffisonLaunchSession()
        assertTrue(cold.enter(fromLauncher = true, restored = false))
        assertFalse(cold.enter(fromLauncher = true, restored = false))
        val notificationFirst = RaffisonLaunchSession()
        assertFalse(notificationFirst.enter(fromLauncher = false, restored = false))
        assertFalse(notificationFirst.enter(fromLauncher = true, restored = false))
        assertFalse(RaffisonLaunchSession().enter(fromLauncher = true, restored = true))
    }
}
