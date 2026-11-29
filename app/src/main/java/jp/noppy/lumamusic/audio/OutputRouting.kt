package jp.noppy.lumamusic.audio

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import androidx.annotation.StringRes
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.shouldPauseOnRouteChange

data class DeviceReport(
    val id: Int,
    val name: String,
    @StringRes val type: Int,
    val usb: Boolean,
    val rates: List<Int>,
    val channels: List<Int>,
    val encodings: List<Int>,
    val selectable: Boolean,
    val speaker: Boolean,
)

internal fun isUsb(device: AudioDeviceInfo): Boolean = when (device.type) {
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_ACCESSORY -> true
    else -> false
}

internal fun AudioDeviceInfo.mediaOutputType(): Int? = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> R.string.audio_device_speaker
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST,
    AudioDeviceInfo.TYPE_HEARING_AID -> R.string.audio_device_bluetooth
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL,
    AudioDeviceInfo.TYPE_AUX_LINE -> R.string.audio_device_wired
    AudioDeviceInfo.TYPE_HDMI,
    AudioDeviceInfo.TYPE_HDMI_ARC,
    AudioDeviceInfo.TYPE_HDMI_EARC -> R.string.audio_device_hdmi
    else -> if (isUsb(this)) R.string.audio_device_usb else null
}

internal fun AudioDeviceInfo.toReport(): DeviceReport {
    val speaker = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
    val outputType = mediaOutputType()
    return DeviceReport(
        id = id,
        name = productName.toString(),
        type = if (speaker) R.string.audio_device_speaker else outputType ?: R.string.audio_device_android,
        usb = isUsb(this),
        rates = sampleRates.toList(),
        channels = channelCounts.toList(),
        encodings = encodings.toList(),
        selectable = outputType != null,
        speaker = speaker,
    )
}

enum class RouteSelectionStatus { AUTOMATIC, WAITING, SWITCHING, ACTIVE, MISMATCH }

internal fun routeSelectionStatus(preferredId: Int?, actualId: Int?, switching: Boolean): RouteSelectionStatus = when {
    preferredId == null -> RouteSelectionStatus.AUTOMATIC
    preferredId == actualId -> RouteSelectionStatus.ACTIVE
    switching -> RouteSelectionStatus.SWITCHING
    actualId == null -> RouteSelectionStatus.WAITING
    else -> RouteSelectionStatus.MISMATCH
}

internal fun pauseAfterUsbRouteChange(
    previousWasUsb: Boolean,
    previousId: Int?,
    currentId: Int?,
    previousConnected: Boolean,
    switching: Boolean,
): Boolean = shouldPauseOnRouteChange(previousWasUsb, previousId, currentId) && (!switching || !previousConnected)
fun encodingName(encoding: Int): String = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT -> "PCM 8 bit"
    AudioFormat.ENCODING_PCM_16BIT -> "PCM 16 bit"
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24 bit"
    AudioFormat.ENCODING_PCM_32BIT -> "PCM 32 bit"
    AudioFormat.ENCODING_PCM_FLOAT -> "PCM float 32 bit"
    else -> "encoding=$encoding"
}
