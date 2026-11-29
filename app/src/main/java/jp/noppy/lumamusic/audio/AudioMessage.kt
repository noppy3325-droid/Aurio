package jp.noppy.lumamusic.audio

import androidx.annotation.StringRes

/** A status message resolved against the locale of the UI that renders it. */
data class AudioMessage(@StringRes val resource: Int, val arguments: List<Any> = emptyList())
