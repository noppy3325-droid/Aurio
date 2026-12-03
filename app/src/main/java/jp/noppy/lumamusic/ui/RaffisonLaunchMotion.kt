package jp.noppy.lumamusic.ui

import java.util.concurrent.atomic.AtomicBoolean

internal const val RaffisonLaunchDurationMillis = 1_250L

/** Claimed by the first foreground route of a process, including notification launches. */
internal class RaffisonLaunchSession {
    private val entered = AtomicBoolean(false)

    fun enter(fromLauncher: Boolean, restored: Boolean): Boolean {
        return !entered.getAndSet(true) && fromLauncher && !restored
    }
}

internal data class RaffisonLaunchFrame(
    val outline: Float,
    val leg: Float,
    val longWave: Float,
    val shortWave: Float,
    val wordmark: Float,
    val opacity: Float,
) {
    companion object {
        fun at(millis: Long): RaffisonLaunchFrame {
            fun progress(start: Int, end: Int): Float {
                val t = ((millis - start).toFloat() / (end - start)).coerceIn(0f, 1f)
                return t * t * (3f - 2f * t)
            }
            return RaffisonLaunchFrame(
                outline = progress(0, 480),
                leg = progress(280, 500),
                longWave = progress(500, 680),
                shortWave = progress(550, 700),
                wordmark = progress(500, 750),
                opacity = 1f - progress(1_000, RaffisonLaunchDurationMillis.toInt()),
            )
        }
    }
}
