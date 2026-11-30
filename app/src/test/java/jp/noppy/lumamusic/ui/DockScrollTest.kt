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

    @Test fun compactNavigationReservesOnlyOneButtonAtEachWidth() {
        for (scale in listOf(1f, 1.3f, 2f)) {
            for (pixelsPerDp in listOf(1f, 2.625f, 3f)) {
                with(Density(pixelsPerDp, scale)) {
                    for (width in listOf(320.dp, 360.dp, 377.dp, 393.dp, 412.dp)) {
                        val available = width - 24.dp
                        val layout = compactDockLayout(available)
                        val player = MiniPlayerPresentation(compact = 1f)
                        assertEquals(56.dp.roundToPx(), layout.navigationWidth.roundToPx())
                        assertTrue(layout.titleWidth >= 136.dp)
                        assertEquals(32.dp, player.artworkSize)
                        val total = layout.navigationWidth.roundToPx() + layout.gap.roundToPx() +
                            layout.titleWidth.roundToPx() + player.artworkSize.roundToPx() +
                            player.artworkGap.roundToPx() + DockTouchSize.roundToPx() + 2 * player.contentPadding.roundToPx()
                        assertEquals(available.roundToPx(), total)
                    }
                }
            }
        }
    }

    @Test fun compactDockShowsArtistAtStandardAndLargeTextSizesOnANarrowPhone() {
        with(Density(2.625f, 1f)) {
            assertTrue(compactDockLayout(320.dp - 24.dp).showArtist)
        }
        with(Density(2.625f, 2f)) {
            assertTrue(compactDockLayout(320.dp - 24.dp).showArtist)
        }
    }

    @Test fun manuallyExpandedDockWaitsForANewScrollThreshold() {
        val dock = DockScroll(30f, 18f)
        fun scroll(y: Float) = dock.onPostScroll(Offset(0f, y), Offset.Zero, NestedScrollSource.UserInput)
        scroll(-30f)
        assertTrue(dock.compact)
        scroll(12f)
        dock.expand()
        assertFalse(dock.compact)
        dock.onPostScroll(Offset(0f, -100f), Offset.Zero, NestedScrollSource.SideEffect)
        scroll(-20f)
        assertFalse(dock.compact)
        scroll(-10f)
        assertTrue(dock.compact)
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
}
