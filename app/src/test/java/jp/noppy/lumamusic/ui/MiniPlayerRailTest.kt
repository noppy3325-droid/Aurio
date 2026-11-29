package jp.noppy.lumamusic.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.*
import org.junit.Test

class MiniPlayerRailTest {
    @Test fun asymmetricCornersUseTheBottomRadiiOnly() {
        val rect = RoundRect(
            0f, 0f, 130f, 50f,
            topLeftCornerRadius = CornerRadius(20f),
            topRightCornerRadius = CornerRadius(6.25f),
            bottomRightCornerRadius = CornerRadius(43.75f),
            bottomLeftCornerRadius = CornerRadius(16f),
        )
        val rail = miniPlayerRail(rect, 1.5f, 1f, 2f)!!
        assertEquals(17f, rail.left, .001f)
        assertEquals(85.25f, rail.right, .001f)
        assertEquals(48f, rail.y + rail.stroke / 2f, .001f)
    }

    @Test fun progressingStrokeStaysWithinTrackAndMirrorsInRtl() {
        for (size in listOf(Size(328f, 64f), Size(208f, 60f), Size(120f, 56f))) {
            val outline = DockChromeShape.createOutline(size, LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
            val rail = miniPlayerRail(outline.roundRect, 1.5f, 1f, 2f)!!
            assertEquals(size.height / 2f + 1f, rail.left, .001f)
            assertNull(rail.filled(0f, LayoutDirection.Ltr))
            assertNull(rail.filled(Float.NaN, LayoutDirection.Ltr))
            assertNull(rail.filled(-1f, LayoutDirection.Ltr))
            for (fraction in listOf(.00001f, .01f, .25f, .5f, .99f, 1f)) {
                val ltr = rail.filled(fraction, LayoutDirection.Ltr)!!
                val rtl = rail.filled(fraction, LayoutDirection.Rtl)!!
                assertTrue(ltr.width > 0f && ltr.width <= rail.stroke)
                assertTrue(ltr.start - ltr.width / 2f >= rail.left)
                assertTrue(ltr.end + ltr.width / 2f <= rail.right)
                assertTrue(rtl.start - rtl.width / 2f >= rail.left)
                assertTrue(rtl.end + rtl.width / 2f <= rail.right)
                assertEquals(size.width - ltr.end, rtl.start, .001f)
                assertEquals(size.width - ltr.start, rtl.end, .001f)
            }
            val complete = rail.filled(1f, LayoutDirection.Ltr)!!
            assertEquals(rail.left, complete.start - complete.width / 2f, .001f)
            assertEquals(rail.right, complete.end + complete.width / 2f, .001f)
        }
    }

    @Test fun capsuleWithNoSafeStraightSegmentOmitsRail() {
        val round = DockChromeShape.createOutline(Size(56f, 56f), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
        val almostRound = DockChromeShape.createOutline(Size(59f, 56f), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
        assertNull(miniPlayerRail(round.roundRect, 1.5f, 1f, 2f))
        assertNull(miniPlayerRail(almostRound.roundRect, 1.5f, 1f, 2f))
    }

    @Test fun progressOnlyUsesKnownDurationAndClampsPosition() {
        assertNull(miniPlayerFraction(5L, 0L))
        assertNull(miniPlayerFraction(5L, -1L))
        assertEquals(0f, miniPlayerFraction(-50L, 100L)!!, 0f)
        assertEquals(.01f, miniPlayerFraction(1L, 100L)!!, .0001f)
        assertEquals(1f, miniPlayerFraction(150L, 100L)!!, 0f)
    }
}
