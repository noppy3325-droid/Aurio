package jp.noppy.lumamusic.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

internal val sleepTimerCommand = SessionCommand("jp.noppy.lumamusic.SLEEP_TIMER", Bundle.EMPTY)
internal const val SLEEP_TIMER_MINUTES = "minutes"
internal const val SLEEP_TIMER_CANCEL = 0
internal const val SLEEP_TIMER_END_OF_TRACK = -1

private const val DEADLINE = "jp.noppy.lumamusic.SLEEP_TIMER_DEADLINE"
private const val END_OF_TRACK = "jp.noppy.lumamusic.SLEEP_TIMER_END_OF_TRACK"

internal fun SleepTimerState.sessionExtras(): Bundle = Bundle().apply {
    when (this@sessionExtras) {
        is SleepTimerState.Countdown -> putLong(DEADLINE, deadlineElapsedMs)
        SleepTimerState.EndOfTrack -> putBoolean(END_OF_TRACK, true)
        SleepTimerState.Off -> Unit
    }
}

internal fun Bundle.sleepTimerState(): SleepTimerState {
    val deadline = getLong(DEADLINE)
    return when {
        deadline > 0 -> SleepTimerState.Countdown(deadline)
        getBoolean(END_OF_TRACK) -> SleepTimerState.EndOfTrack
        else -> SleepTimerState.Off
    }
}
