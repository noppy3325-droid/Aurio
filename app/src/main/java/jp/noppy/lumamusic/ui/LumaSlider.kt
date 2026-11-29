package jp.noppy.lumamusic.ui

import jp.noppy.lumamusic.R

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp

/** A 3dp visual track inside a 48dp gesture/assistive-technology target. */
@Composable
fun LumaSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    label: String = stringResource(R.string.common_track_position),
    trackAlpha: Float = .20f,
    showThumb: Boolean = false,
    onFinished: () -> Unit = {},
) {
    val currentValue by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    val finish by rememberUpdatedState(onFinished)
    var pressed by remember { mutableStateOf(false) }
    val trackSize by animateDpAsState(
        if (pressed) 5.dp else 3.dp,
        if (LocalReducedMotion.current) snap() else tween(AurioMotion.PressMillis),
        label = "slider pressure",
    )
    val color = LocalContentColor.current.copy(alpha = if (enabled) .82f else .3f)
    val span = (range.endInclusive - range.start).coerceAtLeast(.001f)
    Canvas(modifier.fillMaxWidth().height(48.dp)
        .semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range)
            if (enabled) setProgress { change(it.coerceIn(range)); finish(); true }
        }
        .onKeyEvent { event ->
            if (!enabled || event.type != KeyEventType.KeyDown) false
            else when (event.key) {
                Key.DirectionLeft, Key.DirectionDown -> { change((currentValue - span / 20).coerceIn(range)); finish(); true }
                Key.DirectionRight, Key.DirectionUp -> { change((currentValue + span / 20).coerceIn(range)); finish(); true }
                else -> false
            }
        }
        .focusable(enabled)
        .pointerInput(enabled, range) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                pressed = true
                fun update(x: Float) { change(range.start + (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * span) }
                update(down.position.x)
                try {
                    drag(down.id) { event -> update(event.position.x); event.consume() }
                    finish()
                } finally {
                    pressed = false
                }
            }
        }) {
        val trackHeight = trackSize.toPx()
        val top = (size.height - trackHeight) / 2
        val fraction = ((currentValue - range.start) / span).coerceIn(0f, 1f)
        drawRoundRect(color.copy(alpha = trackAlpha), Offset(0f, top), Size(size.width, trackHeight), CornerRadius(trackHeight))
        drawRoundRect(color, Offset(0f, top), Size(size.width * fraction, trackHeight), CornerRadius(trackHeight))
        if (showThumb && enabled) {
            val radius = minOf((if (pressed) 5.dp else 4.dp).toPx(), size.width / 2f)
            val x = (size.width * fraction).coerceIn(radius, size.width - radius)
            drawCircle(color, radius, Offset(x, size.height / 2f))
        }
    }
}
