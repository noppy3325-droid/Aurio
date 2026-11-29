package jp.noppy.lumamusic.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

class PlayerSheetStateTest {
    @Test fun portraitArtworkReachesBothSidesOfTheExpandingSheetBeforeSettling() {
        val thumbnail = Rect(24f, 806f, 66f, 848f)
        val artwork = Rect(0f, 0f, 400f, 710f)
        assertEquals(thumbnail, playerArtworkTransitionBounds(thumbnail, artwork, 0f, wide = false))
        assertEquals(artwork, playerArtworkTransitionBounds(thumbnail, artwork, 1f, wide = false))
        val quarter = playerArtworkTransitionBounds(thumbnail, artwork, .25f, wide = false)
        assertTrue(quarter.width > artwork.width * .94f)
        assertTrue(quarter.center.x > artwork.center.x - 12f)
        val halfway = playerArtworkTransitionBounds(thumbnail, artwork, .5f, wide = false)
        assertEquals(artwork.width, halfway.width)
        assertTrue(halfway.top > artwork.top)
    }

    @Test fun landscapeArtworkKeepsItsOwnColumnAtTheEndOfTheTransition() {
        val thumbnail = Rect(540f, 270f, 582f, 312f)
        val artwork = Rect(0f, 0f, 350f, 340f)
        assertEquals(artwork, playerArtworkTransitionBounds(thumbnail, artwork, 1f, wide = true))
        val halfway = playerArtworkTransitionBounds(thumbnail, artwork, .5f, wide = true)
        assertTrue(halfway.left > artwork.left)
        assertTrue(halfway.center.x > artwork.center.x)
    }

    @Test fun cancelledOpeningReturnsToMiniPlayerEvenAfterCrossingTheThreshold() {
        val sheet = sheet(initiallyExpanded = false)
        assertTrue(sheet.beginDrag())
        sheet.dragBy(-450f)
        sheet.finishDrag(-1000f, minFlingVelocity = 730f, cancelled = true)
        assertFalse(sheet.active)
    }

    @Test fun dismissedSheetStaysMountedUntilTheDragEnds() {
        val sheet = sheet(initiallyExpanded = true)
        assertTrue(sheet.beginDrag())
        sheet.dragBy(900f)
        assertTrue(sheet.active)
        assertFalse(sheet.expanded)
        assertFalse(sheet.beginDrag())
        sheet.finishDrag(0f, minFlingVelocity = 730f, cancelled = false)
        assertFalse(sheet.active)
    }

    private fun sheet(initiallyExpanded: Boolean) =
        PlayerSheetState(CoroutineScope(EmptyCoroutineContext), initiallyExpanded).apply {
            reducedMotion = true
            layout(Offset.Zero, 1000)
            miniBounds = Rect(16f, 800f, 384f, 862f)
        }
}
