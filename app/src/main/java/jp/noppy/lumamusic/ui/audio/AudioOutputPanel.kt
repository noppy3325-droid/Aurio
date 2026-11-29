package jp.noppy.lumamusic.ui.audio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.audio.AudioMessage
import jp.noppy.lumamusic.audio.DeviceReport
import jp.noppy.lumamusic.audio.OutputState
import jp.noppy.lumamusic.audio.RouteSelectionStatus
import jp.noppy.lumamusic.audio.encodingName
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.ui.rateText

@Composable
internal fun AudioOutputPanel(
    output: OutputState,
    track: Track?,
    playing: Boolean,
    onSelect: (Int?) -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val actual = output.actual.takeIf { playing }
    val routeStatus = when {
        output.preferredId == null -> null
        !playing -> stringResource(R.string.audio_output_wait_for_playback)
        output.routeStatus == RouteSelectionStatus.SWITCHING -> stringResource(R.string.audio_output_switching)
        output.routeStatus == RouteSelectionStatus.MISMATCH -> stringResource(R.string.audio_output_route_mismatch)
        output.routeStatus == RouteSelectionStatus.WAITING -> stringResource(R.string.audio_output_route_waiting)
        else -> null
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.audio_output_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutputField(stringResource(R.string.audio_output_actual), actual?.description() ?: stringResource(R.string.audio_output_unconfirmed))
                routeStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                output.routeMessage?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }

                HorizontalDivider()
                Text(stringResource(R.string.audio_output_select), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    OutputChoice(stringResource(R.string.audio_output_automatic), stringResource(R.string.audio_output_automatic_description), output.preferredId == null) { onSelect(null) }
                    output.connected.filter { it.selectable }.forEach { device ->
                        OutputChoice(
                            device.displayName(), if (device.speaker) null else stringResource(device.type), output.preferredId == device.id,
                        ) { onSelect(device.id) }
                    }
                }

                HorizontalDivider()
                Text(stringResource(R.string.audio_output_playback_info), style = MaterialTheme.typography.titleSmall)
                OutputField(stringResource(R.string.audio_output_source), track?.let {
                    val depth = it.bitDepth?.let { bits -> "$bits bit" } ?: stringResource(R.string.audio_output_unknown_bit_depth)
                    "${it.mime}\n${it.sampleRate?.let(::rateText) ?: stringResource(R.string.audio_output_unconfirmed)} / $depth"
                } ?: stringResource(R.string.audio_output_no_track))
                OutputField(stringResource(R.string.audio_output_track_settings), output.track?.let {
                    "${rateText(it.rate)} / ${it.channels} ch / ${encodingName(it.encoding)}"
                } ?: stringResource(R.string.audio_output_unconfirmed))
                OutputField(stringResource(R.string.audio_output_actual_sample_rate), stringResource(R.string.audio_output_unconfirmed))
                OutputField(stringResource(R.string.audio_output_playback_method), stringResource(output.method))
                OutputField(stringResource(R.string.audio_output_bit_perfect_support), stringResource(output.bitPerfect))
                output.message?.let { Text(it.resolve(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                if (output.connected.isNotEmpty()) {
                    HorizontalDivider()
                    Text(stringResource(R.string.audio_output_device_report), style = MaterialTheme.typography.titleSmall)
                    output.connected.forEach { device ->
                        val rates = device.rates.joinToString { rateText(it) }.ifEmpty { stringResource(R.string.audio_output_unlisted) }
                        val channels = device.channels.joinToString().ifEmpty { stringResource(R.string.audio_output_unlisted) }
                        val encodings = device.encodings.joinToString(transform = ::encodingName).ifEmpty { stringResource(R.string.audio_output_unavailable) }
                        OutputField(device.description(), stringResource(R.string.audio_output_device_specs, rates, channels, encodings))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.audio_output_close)) } },
    )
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
private fun OutputChoice(title: String, subtitle: String?, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun OutputField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
