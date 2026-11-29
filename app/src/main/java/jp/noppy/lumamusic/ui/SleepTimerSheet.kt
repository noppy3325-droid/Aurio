package jp.noppy.lumamusic.ui

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.playback.PlaybackController
import jp.noppy.lumamusic.playback.SleepTimerState
import jp.noppy.lumamusic.playback.sleepTimerMinutes
import kotlinx.coroutines.delay
import java.util.Date

private val timerPresets = listOf(15, 30, 45, 60, 90)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(playback: PlaybackController, onDismiss: () -> Unit) {
    val transport by playback.state.collectAsStateWithLifecycle()
    val timer by playback.sleepTimer.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var input by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val available = transport.connected && !busy
    val minutes = input.trim().toIntOrNull()?.takeIf { it in sleepTimerMinutes }
    val invalidDuration = input.isNotEmpty() && minutes == null

    fun request(send: ((Boolean) -> Unit) -> Unit) {
        keyboard?.hide()
        busy = true
        failed = false
        send { success ->
            busy = false
            failed = !success
        }
    }

    fun setDuration(value: Int) = request { playback.setSleepTimer(value, it) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.sleep_timer_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            when (val setting = timer) {
                SleepTimerState.Off -> Text(stringResource(R.string.sleep_timer_off))
                is SleepTimerState.Countdown -> CountdownStatus(setting)
                SleepTimerState.EndOfTrack -> {
                    Text(stringResource(R.string.sleep_timer_track_active))
                    if (transport.duration > 0) {
                        Text(stringResource(
                            R.string.sleep_timer_remaining,
                            timeRemaining((transport.duration - transport.position).coerceAtLeast(0)),
                        ))
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                timerPresets.forEach { preset ->
                    OutlinedButton(onClick = { setDuration(preset) }, enabled = available) {
                        Text(pluralStringResource(R.plurals.sleep_timer_preset, preset, preset))
                    }
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = available,
                label = { Text(stringResource(R.string.sleep_timer_custom_minutes)) },
                isError = invalidDuration,
                supportingText = {
                    Text(stringResource(R.string.sleep_timer_range, sleepTimerMinutes.first, sleepTimerMinutes.last))
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (available && minutes != null) setDuration(minutes) }),
            )
            OutlinedButton(onClick = { minutes?.let(::setDuration) }, enabled = available && minutes != null) {
                Text(stringResource(R.string.sleep_timer_set))
            }
            OutlinedButton(
                onClick = { request(playback::sleepAtEndOfTrack) },
                enabled = available && transport.canEndCurrentTrack,
            ) {
                Text(stringResource(R.string.sleep_timer_end_of_track))
            }
            Text(stringResource(R.string.sleep_timer_end_of_track_hint), style = MaterialTheme.typography.bodySmall)
            if (timer != SleepTimerState.Off) {
                TextButton(onClick = { request(playback::cancelSleepTimer) }, enabled = available) {
                    Text(stringResource(R.string.sleep_timer_cancel))
                }
            }
            if (failed) {
                Text(stringResource(R.string.sleep_timer_error), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun CountdownStatus(setting: SleepTimerState.Countdown) {
    val context = LocalContext.current
    var elapsed by remember(setting) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(setting) {
        while (setting.remainingMs(elapsed) > 0) {
            delay(1000)
            elapsed = SystemClock.elapsedRealtime()
        }
    }
    val remaining = setting.remainingMs(elapsed)
    val stopTime = System.currentTimeMillis() + setting.remainingMs(SystemClock.elapsedRealtime())
    Text(stringResource(R.string.sleep_timer_deadline, DateFormat.getTimeFormat(context).format(Date(stopTime))))
    Text(stringResource(R.string.sleep_timer_remaining, timeRemaining(remaining)))
}

@Composable
private fun timeRemaining(milliseconds: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val seconds = (milliseconds + 999) / 1000
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    return if (hours > 0) String.format(locale, "%d:%02d:%02d", hours, minutes, seconds % 60)
    else String.format(locale, "%d:%02d", minutes, seconds % 60)
}
