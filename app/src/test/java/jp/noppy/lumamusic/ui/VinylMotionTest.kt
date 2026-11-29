package jp.noppy.lumamusic.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VinylMotionTest {
    @Test fun aRevolutionTakesOnePointEightSeconds() {
        assertEquals(0f, advanceVinylRotation(0f, 1_800_000_000L), .001f)
        assertEquals(90f, advanceVinylRotation(0f, 450_000_000L), .001f)
    }

    @Test fun stoppedTimeLeavesTheAngleIntact() {
        val beforePause = advanceVinylRotation(340f, 50_000_000L)
        assertEquals(350f, beforePause, .001f)
        assertEquals(350f, advanceVinylRotation(beforePause, 0L), .001f)
        assertEquals(10f, advanceVinylRotation(beforePause, 100_000_000L), .001f)
    }

    @Test fun artworkLoadAndSameIdRepeatKeepTheDiscInPlace() {
        val initial = VinylExchange(VinylRecord("a", "placeholder"))
        val artwork = initial.show(VinylRecord("a", "cover"), animate = true)
        assertEquals("cover", artwork.current.content)
        assertNull(artwork.outgoing)
        assertSame(artwork, artwork.show(artwork.current, animate = true))
    }

    @Test fun rapidTrackChangesKeepTheOutgoingDiscAndLatestIncomingCover() {
        val initial = VinylExchange(VinylRecord("a", "cover A"))
        val swapping = initial.show(VinylRecord("b", "cover B"), animate = true)
        val skipping = swapping.show(VinylRecord("c", "placeholder"), animate = true)
        val loaded = skipping.show(VinylRecord("c", "cover C"), animate = true)
        assertSame(initial.current, loaded.outgoing)
        assertEquals(VinylRecord("c", "cover C"), loaded.current)
        val finished = loaded.finish(loaded.generation)
        assertNull(finished.outgoing)
        assertSame(loaded.current, finished.current)
    }

    @Test fun reducedMotionAndEmptyPlaybackSkipTheExchange() {
        val initial = VinylExchange(VinylRecord("a", "cover A"))
        val swapping = initial.show(VinylRecord("b", "cover B"), animate = true)
        val replacement = swapping.show(VinylRecord("c", "cover C"), animate = false)
        assertNull(replacement.outgoing)
        assertEquals("c", replacement.current.mediaId)
        val empty = replacement.show(VinylRecord(null, "placeholder"), animate = true)
        assertNull(empty.outgoing)
        assertNull(empty.show(initial.current, animate = true).outgoing)
    }

    @Test fun identicalMediaIdsCanRepresentDifferentQueueItems() {
        val original = VinylRecord("same-uri", "cover", transition = 4)
        val secondCopy = original.copy(transition = 5)
        val swapping = VinylExchange(original).show(secondCopy, animate = true)
        assertSame(original, swapping.outgoing)
        assertSame(secondCopy, swapping.current)
    }

    @Test fun aPreviousTrackMirrorsBothDiscTranslations() {
        val initial = VinylExchange(VinylRecord("a", "cover A"))
        val next = VinylRecord("b", "cover B")
        val forward = initial.show(next, animate = true)
        val backward = initial.show(next, animate = true, backward = true)
        assertEquals(-forward.outgoingX(.5f), backward.outgoingX(.5f), .001f)
        assertEquals(-forward.incomingX(.5f), backward.incomingX(.5f), .001f)
        assertTrue(backward.outgoingX(.5f) > 0f)
        assertTrue(backward.incomingX(.5f) < 0f)
        // Loading the cover during the exchange must not flip its direction.
        val loaded = backward.show(next.copy(content = "loaded"), animate = true)
        assertEquals(backward.incomingX(.5f), loaded.incomingX(.5f), .001f)
    }

    @Test fun anOldCompletionCannotSettleANewerExchange() {
        val initial = VinylExchange(VinylRecord("a", "cover A"))
        val first = initial.show(VinylRecord("b", "cover B"), animate = true)
        val hidden = first.show(VinylRecord("c", "cover C"), animate = false)
        val second = hidden.show(VinylRecord("d", "cover D"), animate = true)
        assertTrue(second.generation > first.generation)
        assertSame(second, second.finish(first.generation))
        assertSame(hidden.current, second.outgoing)
        assertNull(second.finish(second.generation).outgoing)
    }

    @Test fun tonearmLiftsBeforeTheSweepAndLowersAfterIt() {
        assertEquals(0f, tonearmSweep(.12f), .001f)
        assertTrue(tonearmLift(.12f) > .5f)
        assertEquals(1f, tonearmSweep(.80f), .001f)
        assertTrue(tonearmLift(.80f) > .5f)
        assertEquals(0f, tonearmLift(1f), .001f)
    }
}
