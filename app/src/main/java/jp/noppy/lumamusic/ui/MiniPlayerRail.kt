package jp.noppy.lumamusic.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.R
import kotlin.math.ceil
import kotlin.math.floor

internal fun miniPlayerFraction(position: Long, duration: Long): Float? =
    if (duration > 0) (position.toDouble() / duration).coerceIn(0.0, 1.0).toFloat() else null

internal data class MiniPlayerStroke(val start: Float, val end: Float, val width: Float)

internal data class MiniPlayerRail(val left: Float, val right: Float, val y: Float, val stroke: Float) {
    val track = MiniPlayerStroke(left + stroke / 2f, right - stroke / 2f, stroke)

    fun filled(fraction: Float, direction: LayoutDirection): MiniPlayerStroke? {
        if (!fraction.isFinite() || fraction <= 0f) return null
        val distance = (track.end - track.start) * fraction.coerceAtMost(1f)
        if (distance <= 0f) return null
        // Shrink the caps of very short strokes so a dot never overstates the progress.
        val width = minOf(stroke, distance)
        return if (direction == LayoutDirection.Ltr) {
            MiniPlayerStroke(track.start, minOf(track.start + distance, track.end), width)
        } else {
            MiniPlayerStroke(maxOf(track.end - distance, track.start), track.end, width)
        }
    }
}

internal fun miniPlayerRail(
    rect: RoundRect,
    stroke: Float,
    cornerGap: Float,
    bottomInset: Float,
): MiniPlayerRail? {
    val left = rect.left + rect.bottomLeftCornerRadius.x + cornerGap
    val right = rect.right - rect.bottomRightCornerRadius.x - cornerGap
    if (right - left <= stroke || rect.height <= bottomInset + stroke) return null
    return MiniPlayerRail(left, right, rect.bottom - bottomInset - stroke / 2f, stroke)
}

private fun Density.railFor(size: Size, layoutDirection: LayoutDirection): MiniPlayerRail? {
    // The outline has already resolved density, direction and corner scaling.
    val outline = DockChromeShape.createOutline(size, layoutDirection, this) as? Outline.Rounded ?: return null
    return miniPlayerRail(outline.roundRect, 1.5.dp.toPx(), 1.dp.toPx(), 2.dp.toPx())
}

@Composable
internal fun BoxScope.MiniPlayerProgress(fraction: State<Float?>, ink: Color) {
    val description = stringResource(R.string.dock_playback_progress)
    Layout(
        modifier = Modifier.matchParentSize().clip(DockChromeShape).drawWithCache {
            val rail = railFor(size, layoutDirection)
            val trackColor = ink.copy(alpha = .21f)
            val playedColor = ink.copy(alpha = .76f)
            onDrawBehind {
                val value = fraction.value
                if (rail != null && value != null) {
                    val track = rail.track
                    drawLine(trackColor, Offset(track.start, rail.y), Offset(track.end, rail.y), track.width, StrokeCap.Round)
                    rail.filled(value, layoutDirection)?.let { played ->
                        drawLine(playedColor, Offset(played.start, rail.y), Offset(played.end, rail.y), played.width, StrokeCap.Round)
                    }
                }
            }
        },
        content = {
            Box(Modifier.semantics {
                fraction.value?.let {
                    contentDescription = description
                    progressBarRangeInfo = ProgressBarRangeInfo(it, 0f..1f)
                }
            })
        },
    ) { measurables, constraints ->
        // Keep the read-only accessibility node at the drawn rail, outside the action targets.
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val rail = railFor(Size(width.toFloat(), height.toFloat()), layoutDirection)
        if (rail == null) {
            layout(width, height) {}
        } else {
            val left = floor(rail.left).toInt()
            val top = floor(rail.y - rail.stroke / 2f).toInt()
            val right = ceil(rail.right).toInt()
            val bottom = ceil(rail.y + rail.stroke / 2f).toInt()
            val semantics = measurables.single().measure(Constraints.fixed(right - left, bottom - top))
            layout(width, height) { semantics.place(left, top) }
        }
    }
}
