package jp.noppy.lumamusic.ui

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.playback.PlaybackController
import jp.noppy.lumamusic.playback.SleepTimerState
import jp.noppy.lumamusic.playback.sleepTimerMinutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

private val timerPresets = listOf(15, 30, 45, 60, 90)
private val allMinutes = sleepTimerMinutes.toList()

@Composable
fun SleepTimerSheet(playback: PlaybackController, onDismiss: () -> Unit) {
    val transport by playback.state.collectAsStateWithLifecycle()
    val timer by playback.sleepTimer.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var customOpen by rememberSaveable { mutableStateOf(false) }
    var numericEntry by rememberSaveable { mutableStateOf(false) }
    var wheelValue by rememberSaveable { mutableIntStateOf(30) }
    var input by rememberSaveable { mutableStateOf("30") }
    var failed by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val available = transport.connected && !busy
    val minutes = if (numericEntry) input.trim().toIntOrNull()?.takeIf { it in sleepTimerMinutes } else wheelValue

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

    CraftedSheet(stringResource(R.string.sleep_timer_title), onDismiss) {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val status = sleepTimerSummary(timer)
            Text(status, style = MaterialTheme.typography.headlineMedium)
            when (val setting = timer) {
                SleepTimerState.Off -> Unit
                is SleepTimerState.Countdown -> {
                    val stopTime = System.currentTimeMillis() + setting.remainingMs(SystemClock.elapsedRealtime())
                    CraftedNote(stringResource(R.string.sleep_timer_deadline, DateFormat.getTimeFormat(LocalContext.current).format(Date(stopTime))))
                }
                SleepTimerState.EndOfTrack -> {
                    if (transport.duration > 0) {
                        CraftedNote(stringResource(
                            R.string.sleep_timer_remaining,
                            timeRemaining((transport.duration - transport.position).coerceAtLeast(0)),
                        ))
                    }
                }
            }
        }
        if (timer != SleepTimerState.Off) {
            CraftedButton(stringResource(R.string.sleep_timer_cancel), { request(playback::cancelSleepTimer) },
                enabled = available, destructive = true)
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            timerPresets.forEach { preset ->
                CraftedButton(
                    pluralStringResource(R.plurals.sleep_timer_preset, preset, preset),
                    { setDuration(preset) },
                    enabled = available,
                )
            }
        }
        CraftedGroup {
            CraftedCheckRow(
                stringResource(R.string.sleep_timer_end_of_track),
                selected = timer == SleepTimerState.EndOfTrack,
                onClick = { request(playback::sleepAtEndOfTrack) },
                subtitle = stringResource(R.string.sleep_timer_end_of_track_hint),
                enabled = available && transport.canEndCurrentTrack,
            )
            CraftedDivider()
            CraftedRow(
                stringResource(R.string.crafted_timer_custom),
                onClick = {
                    if (customOpen) keyboard?.hide()
                    customOpen = !customOpen
                },
                trailing = { Icon(if (customOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null) },
            )
            if (customOpen) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val first = sleepTimerMinutes.first
                    val last = sleepTimerMinutes.last
                    if (numericEntry) {
                        CraftedInput(
                            input, { input = it }, stringResource(R.string.sleep_timer_custom_minutes),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = available,
                            error = minutes == null,
                            supportingText = {
                                CraftedNote(stringResource(
                                    if (minutes == null) R.string.crafted_timer_invalid else R.string.sleep_timer_range,
                                    first, last,
                                ), error = minutes == null)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { if (available && minutes != null) setDuration(minutes) }),
                        )
                    } else {
                        SleepMinuteWheel(wheelValue, available) { wheelValue = it }
                        CraftedNote(stringResource(R.string.sleep_timer_range, first, last))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CraftedButton(
                            stringResource(if (numericEntry) R.string.crafted_timer_wheel else R.string.crafted_timer_numeric),
                            {
                                if (numericEntry) {
                                    keyboard?.hide()
                                    if (minutes != null) wheelValue = minutes
                                } else input = wheelValue.toString()
                                numericEntry = !numericEntry
                            },
                        )
                        CraftedButton(stringResource(R.string.sleep_timer_set), { minutes?.let(::setDuration) },
                            primary = true, enabled = available && minutes != null)
                    }
                }
            }
        }
        if (failed) CraftedNote(stringResource(R.string.sleep_timer_error), error = true)
    }
}

@Composable
private fun SleepMinuteWheel(value: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = value - sleepTimerMinutes.first)
    val scope = rememberCoroutineScope()
    val updatedOnChange by rememberUpdatedState(onChange)
    val label = stringResource(R.string.crafted_timer_minutes_label)
    val selection = pluralStringResource(R.plurals.sleep_timer_preset, value, value)
    val colors = MaterialTheme.colorScheme
    val reduced = LocalReducedMotion.current

    fun moveTo(minutes: Int) {
        val index = minutes.coerceIn(sleepTimerMinutes) - sleepTimerMinutes.first
        scope.launch {
            if (reduced) state.scrollToItem(index) else state.animateScrollToItem(index)
        }
    }

    LaunchedEffect(state) {
        snapshotFlow { state.centeredMinute() }.collect { current ->
            if (current != null) updatedOnChange(current)
        }
    }
    Box(
        Modifier.fillMaxWidth().height(144.dp).clip(LumaShapes.Search)
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown, Key.DirectionRight -> { moveTo(value + 1); true }
                    Key.DirectionUp, Key.DirectionLeft -> { moveTo(value - 1); true }
                    else -> false
                }
            }.focusable(enabled)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = selection
                progressBarRangeInfo = ProgressBarRangeInfo(
                    value.toFloat(), sleepTimerMinutes.first.toFloat()..sleepTimerMinutes.last.toFloat(),
                    sleepTimerMinutes.last - sleepTimerMinutes.first - 1,
                )
                if (enabled) setProgress { minutes -> moveTo(minutes.roundToInt()); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(48.dp).background(colors.onSurface.copy(alpha = .07f), LumaShapes.Search))
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(vertical = 48.dp),
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
            userScrollEnabled = enabled,
        ) {
            items(allMinutes, key = { it }) { minute ->
                Box(
                    Modifier.fillMaxWidth().height(48.dp).clickable(enabled = enabled) { moveTo(minute) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        pluralStringResource(R.plurals.sleep_timer_preset, minute, minute),
                        style = if (minute == value) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
                        color = if (minute == value) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun LazyListState.centeredMinute(): Int? {
    val layout = layoutInfo
    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
    return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.key as? Int
}

@Composable
internal fun sleepTimerSummary(setting: SleepTimerState): String = when (setting) {
    SleepTimerState.Off -> stringResource(R.string.crafted_timer_off)
    SleepTimerState.EndOfTrack -> stringResource(R.string.sleep_timer_end_of_track)
    is SleepTimerState.Countdown -> {
        var elapsed by remember(setting) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(setting) {
            while (setting.remainingMs(elapsed) > 0) {
                delay(1000)
                elapsed = SystemClock.elapsedRealtime()
            }
        }
        stringResource(R.string.sleep_timer_remaining, timeRemaining(setting.remainingMs(elapsed)))
    }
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
