package jp.noppy.lumamusic.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Handler
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.MixerOption
import jp.noppy.lumamusic.core.PcmSpec
internal data class MixerResult(val applied: Boolean, @StringRes val bitPerfect: Int, val message: AudioMessage?)

@RequiresApi(34)
internal class MixerApi34(
    private val audio: AudioManager, private val attributes: AudioAttributes, handler: Handler, onInvalidated: (Int) -> Unit,
) {
    private var device: AudioDeviceInfo? = null
    private var selected: AudioMixerAttributes? = null
    private val listener = AudioManager.OnPreferredMixerAttributesChangedListener { attrs, changedDevice, mixer ->
        if (attrs.usage == attributes.usage && changedDevice.id == device?.id && mixer != selected) onInvalidated(changedDevice.id)
    }
    init { audio.addOnPreferredMixerAttributesChangedListener({ runnable -> handler.post(runnable) }, listener) }
    fun apply(target: AudioDeviceInfo, spec: PcmSpec, mask: Int, engine: AudioOutputEngine, unchanged: Boolean): MixerResult {
        return try {
            val supported = audio.getSupportedMixerAttributes(target)
            val candidates = supported.map { MixerOption(PcmSpec(it.format.sampleRate, it.format.channelCount, it.format.encoding), it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) }
            val support = if (candidates.any { it.bitPerfect }) R.string.audio_mixer_format_supported else R.string.audio_mixer_format_not_supported
            val choice = engine.select(spec, candidates, unchanged)
            val attribute = choice?.let { chosen -> supported.firstOrNull { candidate ->
                PcmSpec(candidate.format.sampleRate, candidate.format.channelCount, candidate.format.encoding) == chosen.spec &&
                    (candidate.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) == chosen.bitPerfect &&
                    candidate.format.channelMask == mask
            } }
            if (attribute == null) {
                clear()
                MixerResult(false, support, AudioMessage(R.string.audio_mixer_could_not_apply))
            } else if (selected == attribute && device?.id == target.id && audio.getPreferredMixerAttributes(attributes, target) == attribute) {
                MixerResult(true, if (choice.bitPerfect) R.string.audio_mixer_config_set else support, null)
            } else {
                clear()
                val accepted = audio.setPreferredMixerAttributes(attributes, target, attribute)
                if (accepted && audio.getPreferredMixerAttributes(attributes, target) == attribute) {
                    device = target; selected = attribute
                    MixerResult(true, if (choice.bitPerfect) R.string.audio_mixer_config_set else support, null)
                } else {
                    audio.clearPreferredMixerAttributes(attributes, target)
                    MixerResult(false, support, AudioMessage(R.string.audio_mixer_rejected))
                }
            }
        } catch (e: RuntimeException) {
            runCatching { audio.clearPreferredMixerAttributes(attributes, target) }
            clear()
            MixerResult(false, R.string.audio_output_unconfirmed, AudioMessage(R.string.audio_mixer_unavailable, listOf(e.localizedMessage ?: e.javaClass.simpleName)))
        }
    }
    fun clear() {
        val old = device
        device = null; selected = null
        if (old != null) runCatching { audio.clearPreferredMixerAttributes(attributes, old) }
    }
    fun close() { clear(); audio.removeOnPreferredMixerAttributesChangedListener(listener) }
}
