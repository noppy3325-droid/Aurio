package jp.noppy.lumamusic.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

private val TitleLineBreaks = Regex("[\r\n\u0085\u2028\u2029]+")

/** The title keeps its full text for accessibility and never moves neighboring controls. */
@Composable
internal fun MarqueeText(
    text: String,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val line = remember(text) { text.replace(TitleLineBreaks, " ") }
    val marquee = if (lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
        Modifier.basicMarquee(
            iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 1500,
            spacing = MarqueeSpacing(40.dp), velocity = 28.dp,
        )
    } else Modifier
    key(line, style) {
        Text(
            line, Modifier.clipToBounds().then(marquee), style = style,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, onTextLayout = onTextLayout,
        )
    }
}

/** The dock changes its viewport during the morph, while the text's travel stays in one coordinate space. */
@Composable
internal fun DockMarqueeText(text: String, style: TextStyle) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val density = LocalDensity.current
    val ink = style.color.takeOrElse { LocalContentColor.current }
    val label = remember(text) { AnnotatedString(text.replace(TitleLineBreaks, " ")) }
    val measurer = rememberTextMeasurer()
    val line = remember(measurer, label, style) {
        measurer.measure(label, style = style, maxLines = 1, softWrap = false)
    }
    val lineWidth = line.size.width
    val cycleWidth = with(density) { lineWidth + 40.dp.toPx() }
    val duration = with(density) { (1000f * cycleWidth / 28.dp.toPx()).roundToInt() }
    val offset = remember(label) { Animatable(0f) }
    var viewport by remember { mutableIntStateOf(0) }
    val overflowing by remember(lineWidth) { derivedStateOf { viewport in 1 until lineWidth } }
    LaunchedEffect(offset, overflowing, resumed, cycleWidth) {
        if (!overflowing || !resumed) {
            offset.snapTo(0f)
            return@LaunchedEffect
        }
        while (isActive) {
            delay(1500)
            offset.animateTo(cycleWidth, tween(duration, easing = LinearEasing))
            offset.snapTo(0f)
        }
    }
    Box(
        Modifier.fillMaxWidth()
            .height(with(density) { line.size.height.toDp() })
            .onSizeChanged { viewport = it.width }
            .semantics { this.text = label }
            .clipToBounds()
            .drawWithCache {
                val ltr = layoutDirection == LayoutDirection.Ltr
                val start = if (ltr) 0f else size.width - lineWidth
                val direction = if (ltr) 1f else -1f
                onDrawBehind {
                    val travel = if (resumed && size.width < lineWidth) offset.value else 0f
                    val x = start - travel * direction
                    drawText(line, color = ink, topLeft = Offset(x, 0f))
                    if (travel > cycleWidth - size.width) {
                        drawText(line, color = ink, topLeft = Offset(x + cycleWidth * direction, 0f))
                    }
                }
            },
    )
}

/** An overflowed compact title gets one short pan after the player has been idle. */
@Composable
internal fun CompactDockTitle(text: String, style: TextStyle, idle: Boolean) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val density = LocalDensity.current
    val ink = style.color.takeOrElse { LocalContentColor.current }
    val label = remember(text) { AnnotatedString(text.replace(TitleLineBreaks, " ")) }
    val measurer = rememberTextMeasurer()
    val line = remember(measurer, label, style) {
        measurer.measure(label, style = style, maxLines = 1, softWrap = false)
    }
    val offset = remember(label) { Animatable(0f) }
    var viewport by remember { mutableIntStateOf(0) }
    var played by remember(label) { mutableStateOf(false) }
    val travel = (line.size.width - viewport).toFloat().coerceIn(0f, with(density) { 110.dp.toPx() })
    LaunchedEffect(offset, travel, viewport, idle, resumed, density) {
        offset.snapTo(0f)
        if (viewport <= 0 || travel == 0f || !idle || !resumed || played) return@LaunchedEffect
        delay(3_500)
        val duration = with(density) { (1000f * travel / 28.dp.toPx()).roundToInt() }
        played = true
        offset.animateTo(travel, tween(duration, easing = LinearEasing))
        delay(550)
        offset.snapTo(0f)
    }
    TrackText(
        label.text,
        Modifier.fillMaxWidth().onSizeChanged { viewport = it.width }.clipToBounds().drawWithCache {
            val ltr = layoutDirection == LayoutDirection.Ltr
            onDrawWithContent {
                val displacement = if (idle && resumed) offset.value else 0f
                if (displacement == 0f) {
                    drawContent()
                } else {
                    val x = if (ltr) -displacement else size.width - line.size.width + displacement
                    drawText(line, color = ink, topLeft = Offset(x, (size.height - line.size.height) / 2f))
                }
            }
        },
        style = style,
    )
}
