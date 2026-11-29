package jp.noppy.lumamusic.playback

sealed interface SleepTimerState {
    data object Off : SleepTimerState
    data class Countdown(val deadlineElapsedMs: Long) : SleepTimerState {
        fun remainingMs(elapsedMs: Long): Long = (deadlineElapsedMs - elapsedMs).coerceAtLeast(0L)
    }
    data object EndOfTrack : SleepTimerState
}

internal val sleepTimerMinutes = 1..720

/** All changes are serialized by PlaybackService on the player application thread. */
internal class SleepTimer(private val elapsedRealtime: () -> Long) {
    var state: SleepTimerState = SleepTimerState.Off
        private set

    fun startCountdown(minutes: Int): SleepTimerState.Countdown? {
        if (minutes !in sleepTimerMinutes) return null
        return SleepTimerState.Countdown(elapsedRealtime() + minutes * 60_000L).also { state = it }
    }

    fun startEndOfTrack() {
        state = SleepTimerState.EndOfTrack
    }

    fun clear() {
        state = SleepTimerState.Off
    }

    fun expire(countdown: SleepTimerState.Countdown): Boolean {
        if (state !== countdown || countdown.remainingMs(elapsedRealtime()) > 0) return false
        clear()
        return true
    }

    fun clearEndOfTrack(): Boolean {
        if (state != SleepTimerState.EndOfTrack) return false
        clear()
        return true
    }
}
