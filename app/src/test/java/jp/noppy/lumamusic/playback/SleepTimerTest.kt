package jp.noppy.lumamusic.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    private var elapsedMs = 1_000L
    private val timer = SleepTimer { elapsedMs }

    @Test fun elapsedDeadlineFiresExactlyOnce() {
        val countdown = requireNotNull(timer.startCountdown(15))
        assertEquals(901_000L, countdown.deadlineElapsedMs)
        elapsedMs = 900_999L
        assertFalse(timer.expire(countdown))
        elapsedMs++
        assertTrue(timer.expire(countdown))
        assertEquals(SleepTimerState.Off, timer.state)
        assertFalse(timer.expire(countdown))
    }

    @Test fun invalidInputLeavesTheExistingTimerArmed() {
        val countdown = requireNotNull(timer.startCountdown(1))
        assertNull(timer.startCountdown(0))
        assertNull(timer.startCountdown(721))
        assertEquals(countdown, timer.state)
        assertEquals(43_201_000L, requireNotNull(timer.startCountdown(720)).deadlineElapsedMs)
    }

    @Test fun replacementAndCancellationDiscardOldDeadlines() {
        val first = requireNotNull(timer.startCountdown(15))
        val replacement = requireNotNull(timer.startCountdown(15))
        elapsedMs = replacement.deadlineElapsedMs
        assertFalse(timer.expire(first))
        assertEquals(replacement, timer.state)
        timer.clear()
        assertFalse(timer.expire(replacement))
    }

    @Test fun replacingCountdownWithTrackModeDiscardsTheOldDeadline() {
        val countdown = requireNotNull(timer.startCountdown(30))
        timer.startEndOfTrack()
        elapsedMs = countdown.deadlineElapsedMs
        assertFalse(timer.expire(countdown))
        assertEquals(SleepTimerState.EndOfTrack, timer.state)
    }

    @Test fun leavingTheTrackOnlyClearsTheEndOfTrackTimer() {
        val countdown = requireNotNull(timer.startCountdown(30))
        assertFalse(timer.clearEndOfTrack())
        assertEquals(countdown, timer.state)
        timer.startEndOfTrack()
        assertTrue(timer.clearEndOfTrack())
        assertEquals(SleepTimerState.Off, timer.state)
        assertFalse(timer.clearEndOfTrack())
    }
}
