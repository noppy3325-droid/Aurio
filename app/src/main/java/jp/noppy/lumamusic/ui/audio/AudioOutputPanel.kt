package jp.noppy.lumamusic.ui.audio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.audio.AudioMessage
import jp.noppy.lumamusic.audio.DeviceReport
import jp.noppy.lumamusic.audio.OutputState
import jp.noppy.lumamusic.audio.RouteSelectionStatus
import jp.noppy.lumamusic.audio.encodingName
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.ui.CraftedCheckRow
import jp.noppy.lumamusic.ui.CraftedDivider
import jp.noppy.lumamusic.ui.CraftedGroup
import jp.noppy.lumamusic.ui.CraftedNote
import jp.noppy.lumamusic.ui.CraftedRow
import jp.noppy.lumamusic.ui.CraftedSheet
import jp.noppy.lumamusic.ui.rateText

@Composable
internal fun AudioOutputPanel(
    output: OutputState,
    track: Track?,
    playing: Boolean,
    onSelect: (Int?) -> Unit,
    onClose: () -> Unit,
) {
    var details by rememberSaveable { mutableStateOf(false) }
    val actual = output.actual.takeIf { playing }
    val routeStatus = when {
        output.preferredId == null -> null
        !playing -> R.string.audio_output_wait_for_playback
        output.routeStatus == RouteSelectionStatus.SWITCHING -> R.string.audio_output_switching
        output.routeStatus == RouteSelectionStatus.MISMATCH -> R.string.audio_output_route_mismatch
        output.routeStatus == RouteSelectionStatus.WAITING -> R.string.audio_output_route_waiting
        else -> null
    }

    CraftedSheet(stringResource(R.string.audio_output_title), onClose) {
        CraftedGroup {
            OutputField(
                stringResource(R.string.audio_output_actual),
                actual?.description() ?: stringResource(R.string.audio_output_unconfirmed),
            )
            if (routeStatus != null) {
                CraftedNote(stringResource(routeStatus), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            }
            output.routeMessage?.let { message ->
                CraftedNote(stringResource(message), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            }
        }
        CraftedGroup(stringResource(R.string.audio_output_select), Modifier.selectableGroup()) {
            CraftedCheckRow(
                stringResource(R.string.audio_output_automatic),
                selected = output.preferredId == null,
                onClick = { onSelect(null) },
                subtitle = stringResource(R.string.audio_output_automatic_description),
                icon = Icons.Rounded.Tune,
            )
            output.connected.filter { it.selectable }.forEach { device ->
                CraftedDivider()
                val icon = when {
                    device.speaker -> Icons.Rounded.Speaker
                    device.usb -> Icons.Rounded.Usb
                    device.type == R.string.audio_device_bluetooth -> Icons.Rounded.BluetoothAudio
                    else -> Icons.Rounded.Headphones
                }
                CraftedCheckRow(
                    device.displayName(), selected = output.preferredId == device.id,
                    onClick = { onSelect(device.id) },
                    subtitle = if (device.speaker) null else stringResource(device.type),
                    icon = icon,
                )
            }
        }
        CraftedGroup {
            CraftedRow(
                stringResource(R.string.audio_output_playback_info),
                value = stringResource(if (details) R.string.crafted_hide_details else R.string.crafted_show_details),
                onClick = { details = !details },
                trailing = { Icon(if (details) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null) },
            )
            if (details) OutputDetails(output, track)
        }
    }
}

@Composable
private fun OutputDetails(output: OutputState, track: Track?) {
    val unknown = stringResource(R.string.audio_output_unconfirmed)
    val source = if (track != null) {
        val rate = track.sampleRate?.let(::rateText) ?: unknown
        val depth = track.bitDepth?.let { "$it bit" } ?: stringResource(R.string.audio_output_unknown_bit_depth)
        "${track.mime}\n$rate / $depth"
    } else stringResource(R.string.audio_output_no_track)
    val audioTrack = output.track
    val trackFormat = if (audioTrack != null) {
        "${rateText(audioTrack.rate)} / ${audioTrack.channels} ch / ${encodingName(audioTrack.encoding)}"
    } else unknown
    CraftedDivider()
    OutputField(stringResource(R.string.audio_output_source), source)
    CraftedDivider()
    OutputField(stringResource(R.string.audio_output_track_settings), trackFormat)
    CraftedDivider()
    OutputField(stringResource(R.string.audio_output_actual_sample_rate), unknown)
    CraftedDivider()
    OutputField(stringResource(R.string.audio_output_playback_method), stringResource(output.method))
    CraftedDivider()
    OutputField(stringResource(R.string.audio_output_bit_perfect_support), stringResource(output.bitPerfect))
    output.message?.let {
        CraftedNote(it.resolve(), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    }
    if (output.connected.isNotEmpty()) {
        CraftedDivider()
        Text(
            stringResource(R.string.audio_output_device_report),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        output.connected.forEach { device ->
            val unlisted = stringResource(R.string.audio_output_unlisted)
            val rates = device.rates.joinToString { rateText(it) }.ifEmpty { unlisted }
            val channels = device.channels.joinToString().ifEmpty { unlisted }
            val encodings = device.encodings.joinToString(transform = ::encodingName)
                .ifEmpty { stringResource(R.string.audio_output_unavailable) }
            OutputField(device.description(), stringResource(R.string.audio_output_device_specs, rates, channels, encodings))
        }
    }
}

@Composable
internal fun DeviceReport.displayName(): String =
    if (speaker) stringResource(R.string.audio_device_speaker) else name

@Composable
private fun DeviceReport.description(): String =
    if (speaker) displayName() else stringResource(R.string.audio_device_description, name, stringResource(type))

@Composable
internal fun AudioMessage.resolve(): String =
    if (arguments.isEmpty()) stringResource(resource) else stringResource(resource, *arguments.toTypedArray())

@Composable
private fun OutputField(label: String, value: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CraftedNote(label)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
