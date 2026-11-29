package jp.noppy.lumamusic.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class DockScrollTest {
    @Test fun ignoresSideEffectsAndHorizontalGestures() {
        val dock = DockScroll(30f, 18f)
        dock.onPostScroll(Offset(0f, -80f), Offset.Zero, NestedScrollSource.SideEffect)
        dock.onPostScroll(Offset(175f, -80f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(dock.compact)
    }

    @Test fun ignoresUnconsumedOverscrollInBothDirections() {
        val dock = DockScroll(30f, 18f)
        dock.onPostScroll(Offset.Zero, Offset(0f, -100f), NestedScrollSource.UserInput)
        assertFalse(dock.compact)
        dock.onPostScroll(Offset(0f, -30f), Offset.Zero, NestedScrollSource.UserInput)
        dock.onPostScroll(Offset.Zero, Offset(0f, 100f), NestedScrollSource.UserInput)
        assertTrue(dock.compact)
    }

    @Test fun standardWidthFitsFourTabsAndOneMiniPlayerAction() {
        for (scale in listOf(1f, 1.3f)) {
            for (pixelsPerDp in listOf(1f, 2.625f, 3f)) {
                val density = Density(pixelsPerDp, scale)
                with(density) {
                    assertEquals(
                        4 * DockTouchSize.roundToPx() + 2 * DockNavPadding.roundToPx(),
                        compactDockNavWidth(4).roundToPx(),
                    )
                    assertEquals(scale == 1f, compactDockFits(328.dp, 4))
                    assertTrue(compactDockFits(368.dp, 4))
                    assertFalse(compactDockFits(288.dp, 4))
                }
            }
        }
        assertFalse(Density(1f, 2f).compactDockFits(368.dp, 4))
    }

    @Test fun collapseAndExpandRequireTravelInTheSameDirection() {
        val dock = DockScroll(30f, 18f)
        fun scroll(y: Float) = dock.onPostScroll(Offset(0f, y), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(Offset.Zero, scroll(-22f))
        scroll(2f)
        scroll(-10f)
        assertFalse(dock.compact)
        scroll(-25f)
        assertTrue(dock.compact)
        scroll(12f)
        assertTrue(dock.compact)
        dock.enabled = false
        scroll(18f)
        assertTrue(dock.compact)
        dock.enabled = true
        scroll(7f)
        assertFalse(dock.compact)
    }

    @Test fun artworkUsesOnlySpaceLeftAfterTheTitleAndPlayButton() {
        with(Density(2.625f, 1f)) {
            val narrow = 328.dp - compactDockNavWidth(4)
            val wide = 400.dp - compactDockNavWidth(4) - LumaSpacing.Small
            assertTrue(compactDockFits(328.dp, 4))
            assertFalse(compactMiniFitsArtwork(narrow))
            assertTrue(compactMiniFitsArtwork(wide))
        }
    }
}
