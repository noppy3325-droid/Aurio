package jp.noppy.lumamusic.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlAppearanceTest {
    @Test fun vividArtworkGetsLocalIconProtectionWithoutTintingAQuietBackground() {
        val quiet = ArtworkLuminance(.08f, .12f)
        val vivid = quiet.copy(chroma = .75f)
        assertEquals(0f, playerControlInk(quiet, 3.8f, preferLight = true, icon = true).protection, 0f)
        assertEquals(.08f, playerControlInk(vivid, 3.8f, preferLight = true, icon = true).protection, 0f)
        assertEquals(0f, playerControlInk(vivid, 3.8f, preferLight = true).protection, 0f)
    }

    @Test fun uniformCoversUseInkWithoutActiveProtection() {
        val light = playerControlInk(ArtworkLuminance(.85f, .98f), 4.5f, preferLight = true)
        val dark = playerControlInk(ArtworkLuminance(.0f, .039f), 4.5f, preferLight = false)
        assertFalse(light.light)
        assertTrue(dark.light)
        assertEquals(0f, light.protection, 0f)
        assertEquals(0f, dark.protection, 0f)
    }

    @Test fun mixedArtworkKeepsTheCurrentInkWhenBothChoicesAreReadable() {
        val patch = ArtworkLuminance(.25f, .29f)
        assertTrue(playerControlInk(patch, 3f, preferLight = true).light)
        assertFalse(playerControlInk(patch, 3f, preferLight = false).light)
        val highContrast = playerControlInk(ArtworkLuminance(.0f, 1f), 4.5f, preferLight = true)
        assertTrue(highContrast.protection in 0.35f..0.65f)
    }

    @Test fun cropSamplingDistinguishesLeftAndRightAndUsesTheTopOfPortraitArt() {
        val pixels = IntArray(8 * 8) { index ->
            if (index / 8 < 4 && index % 8 < 4) 0xffffffff.toInt() else 0xff000000.toInt()
        }
        val artwork = ArtworkLuminanceMap(pixels, 8, 8)
        val area = Size(60f, 100f)
        assertEquals(ArtworkLuminance(1f, 1f), artwork.sampleTopCrop(Rect(0f, 0f, 17f, 16f), area))
        assertEquals(ArtworkLuminance(0f, 0f), artwork.sampleTopCrop(Rect(45f, 0f, 60f, 16f), area))
    }
}
