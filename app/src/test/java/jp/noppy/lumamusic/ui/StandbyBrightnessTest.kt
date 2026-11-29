package jp.noppy.lumamusic.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StandbyBrightnessTest {
    @Test fun deviceBrightnessIsUsedEvenWhenTheStandbyDisplayIsDimmed() {
        assertNull(standbyWindowBrightness(fixed = false, dimmed = false, preferred = .35f))
        assertNull(standbyWindowBrightness(fixed = false, dimmed = true, preferred = .35f))
    }

    @Test fun onlyAnExplicitOverrideUsesThePreferredOrDimmedBrightness() {
        assertEquals(.62f, standbyWindowBrightness(fixed = true, dimmed = false, preferred = .62f)!!, .001f)
        assertEquals(.02f, standbyWindowBrightness(fixed = true, dimmed = true, preferred = .62f)!!, .001f)
    }
}
