package jp.noppy.lumamusic.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.playback.PlaybackUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

@Stable
internal class PlayerSheetState(private val scope: CoroutineScope, initiallyExpanded: Boolean) {
    var progress by mutableFloatStateOf(if (initiallyExpanded) 1f else 0f)
        private set
    var miniBounds by mutableStateOf<Rect?>(null)
    var miniArtworkBounds by mutableStateOf<Rect?>(null)
    var miniPresentation by mutableStateOf(MiniPlayerPresentation())
    var lightStatusBarIcons by mutableStateOf(true)
    private var hostOrigin by mutableStateOf(Offset.Zero)
    private var hostHeight by mutableFloatStateOf(1f)
    private var targetExpanded by mutableStateOf(initiallyExpanded)
    private var dragging by mutableStateOf(false)
    private var dragFromExpanded = initiallyExpanded
    private var animation: Job? = null
    private var springVelocity = 0f
    var reducedMotion = false

    val active: Boolean get() = targetExpanded || progress > 0f || dragging
    val expanded: Boolean get() = !dragging && targetExpanded && progress == 1f
    private val travel: Float get() = ((miniBounds?.top?.minus(hostOrigin.y) ?: (hostHeight * .85f))).coerceAtLeast(1f)

    fun layout(origin: Offset, height: Int) {
        hostOrigin = origin
        hostHeight = height.toFloat()
    }

    fun miniInHost(): Rect? = miniBounds?.translate(-hostOrigin)
    fun miniArtworkInHost(): Rect? = miniArtworkBounds
        ?.takeIf { it.width > 0f && it.height > 0f }
        ?.translate(-hostOrigin)

    fun visibleBounds(size: Size): Rect {
        val mini = miniInHost() ?: Rect(0f, size.height * .85f, size.width, size.height)
        return interpolateBounds(mini, Rect(Offset.Zero, size), progress, playerSurfaceSpread(progress))
    }

    fun open() = settle(expand = true, velocity = springVelocity)
    fun close() = settle(expand = false, velocity = springVelocity)

    fun canDrag(opening: Boolean?) = !dragging && when (opening) {
        true -> !active
        false -> expanded
        null -> active && !expanded
    }

    fun beginDrag(): Boolean {
        if (dragging) return false
        animation?.cancel()
        springVelocity = 0f
        dragFromExpanded = targetExpanded
        dragging = true
        return true
    }

    fun dragBy(deltaY: Float) {
        if (dragging) progress = (progress - deltaY / travel).coerceIn(0f, 1f)
    }

    fun finishDrag(velocityY: Float, minFlingVelocity: Float, cancelled: Boolean) {
        if (!dragging) return
        val expand = when {
            cancelled -> dragFromExpanded
            velocityY < -minFlingVelocity -> true
            velocityY > minFlingVelocity -> false
            dragFromExpanded -> progress > .72f
            else -> progress >= .28f
        }
        settle(expand, if (cancelled) 0f else -velocityY / travel)
    }

    private fun settle(expand: Boolean, velocity: Float = 0f) {
        dragging = false
        animation?.cancel()
        targetExpanded = expand
        val end = if (expand) 1f else 0f
        if (reducedMotion || progress == end) {
            progress = end
            springVelocity = 0f
            return
        }
        animation = scope.launch {
            AnimationState(progress, initialVelocity = velocity.coerceIn(-4f, 4f)).animateTo(
                targetValue = end,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 440f, visibilityThreshold = .002f)
            ) {
                progress = value.coerceIn(0f, 1f)
                springVelocity = this.velocity
            }
            progress = end
            springVelocity = 0f
        }
    }

    companion object {
        fun saver(scope: CoroutineScope): Saver<PlayerSheetState, Boolean> = Saver(
            save = { it.targetExpanded },
            restore = { PlayerSheetState(scope, it) }
        )
    }
}

@Composable
internal fun rememberPlayerSheetState(): PlayerSheetState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = remember(scope) { PlayerSheetState.saver(scope) }) {
        PlayerSheetState(scope, initiallyExpanded = false)
    }
}

/**
 * The settled mini player and full player accept drags in designated areas.
 * During a transition the visible sheet can be grabbed in either direction.
 */
internal fun Modifier.playerSheetDrag(
    state: PlayerSheetState,
    opening: Boolean?,
): Modifier = pointerInput(state, opening) {
    val minFlingVelocity = 730.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!state.canDrag(opening)) return@awaitEachGesture
        if (opening == null && !state.visibleBounds(Size(size.width.toFloat(), size.height.toFloat())).contains(down.position)) {
            return@awaitEachGesture
        }
        var distanceY = 0f
        var axisChosen = false
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, Offset.Zero)
        val start = awaitTouchSlopOrCancellation(down.id) { change, overSlop ->
            val allowedDirection = when (opening) {
                true -> overSlop.y < 0f
                false -> overSlop.y > 0f
                null -> true
            }
            if (!axisChosen && allowedDirection && abs(overSlop.y) > abs(overSlop.x)) {
                change.consume()
                distanceY = overSlop.y
            }
            axisChosen = true
        } ?: return@awaitEachGesture
        tracker.addPosition(start.uptimeMillis, Offset(0f, distanceY))
        if (!state.beginDrag()) return@awaitEachGesture
        state.dragBy(distanceY)
        try {
            val completed = drag(start.id) { change ->
                val deltaY = change.positionChange().y
                distanceY += deltaY
                tracker.addPosition(change.uptimeMillis, Offset(0f, distanceY))
                state.dragBy(deltaY)
                change.consume()
            }
            // Include release time so a quick pull followed by a pause is not a fling.
            currentEvent.changes.firstOrNull { it.id == start.id }?.let {
                tracker.addPosition(it.uptimeMillis, Offset(0f, distanceY))
            }
            state.finishDrag(tracker.calculateVelocity().y, minFlingVelocity, !completed)
        } finally {
            state.finishDrag(0f, minFlingVelocity, cancelled = true)
        }
    }
}

/** The route beneath the sheet stays composed and keeps its scroll/search state. */
@Composable
internal fun PlayerSheet(
    sheet: PlayerSheetState,
    vm: LumaViewModel,
    playback: PlaybackUi,
    track: Track?,
    favorite: Boolean,
    standby: StandbyController,
    output: () -> Unit,
    sound: () -> Unit,
    modifier: Modifier = Modifier,
    onSleepTimer: (() -> Unit)? = null,
    showVolumeBar: Boolean = true,
) {
    val reducedMotion = LocalReducedMotion.current
    SideEffect { sheet.reducedMotion = reducedMotion }
    val title = track?.title ?: playback.title
    val artist = track?.artist ?: playback.artist
    val artwork = track?.artwork ?: playback.artwork ?: track?.artworkThumbnail
    val dockColors = dockMatteColors()
    val miniSurface = dockColors.surface
    val miniText = dockColors.foreground
    val artworkScene = rememberPlayerArtwork(artwork)
    var panel by rememberSaveable { mutableStateOf("player") }
    val mounted by remember(sheet) { derivedStateOf { sheet.active } }
    val expanded by remember(sheet) { derivedStateOf { sheet.expanded } }
    BoxWithConstraints(modifier.onGloballyPositioned { sheet.layout(it.positionInRoot(), it.size.height) }) {
        if (!mounted) return@BoxWithConstraints
        val wide = maxWidth > maxHeight
        val panelModifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (sheet.progress > 0f) 1f else 0f }
            .then(if (expanded) Modifier else Modifier.clearAndSetSemantics {})
        Box(panelModifier) {
            PlayerScreen(vm, playback, track, favorite, standby, output, sheet::close, sound, sheet, artworkScene,
                miniSurface, wide, expanded, panel, onSleepTimer, showVolumeBar) { panel = it }
            // The miniature text follows its starting plate before the expanded
            // information and transport become visible. Artwork stays in one layer.
            val presentation = sheet.miniPresentation
            MiniPlayerContents(
                presentation,
                modifier = Modifier.morphBounds { width, height ->
                    val mini = sheet.miniInHost() ?: Rect(0f, height * .85f, width, height)
                    val top = lerp(mini.top, 0f, sheet.progress)
                    Rect(mini.left, top, mini.right, top + mini.height)
                }.graphicsLayer { alpha = 1f - playerReveal(sheet.progress, 0f, .28f) }
                    .clearAndSetSemantics {},
                tracks = {
                    MiniTrackContents(Modifier.matchParentSize(), presentation, artwork = {}) {
                        CompositionLocalProvider(LocalContentColor provides miniText) {
                            MiniTrackText(title, artist, presentation, animate = false, idle = false)
                        }
                    }
                },
                play = {
                    Icon(if (playback.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(27.dp), tint = miniText)
                },
                next = { space ->
                    val enabledAlpha = if (playback.nextItem == null) .38f else 1f
                    Icon(Icons.Rounded.SkipNext, null, Modifier.size(25.dp), tint = miniText.copy(alpha = enabledAlpha * space))
                },
            )
            // The moving surface can be grabbed again. Its hidden controls must not take touches.
            if (!expanded) Box(Modifier.matchParentSize().playerSheetDrag(sheet, opening = null))
        }
    }
}

private fun interpolateBounds(start: Rect, end: Rect, progress: Float, horizontalProgress: Float): Rect = Rect(
    lerp(start.left, end.left, horizontalProgress),
    lerp(start.top, end.top, progress),
    lerp(start.right, end.right, horizontalProgress),
    lerp(start.bottom, end.bottom, progress)
)

private fun playerSurfaceSpread(progress: Float): Float {
    val spread = (progress / .38f).coerceIn(0f, 1f)
    return 1f - (1f - spread).pow(2.8f)
}

/** The artwork keeps its own crop while the surface follows the same vertical drag. */
internal fun playerArtworkTransitionBounds(start: Rect, end: Rect, progress: Float, wide: Boolean): Rect =
    interpolateBounds(start, end, progress, if (wide) progress else playerSurfaceSpread(progress))

internal fun playerReveal(progress: Float, start: Float, end: Float): Float {
    val fraction = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}

/** A small dynamic layout for the artwork crop; other controls animate in their layers. */
internal fun Modifier.morphBounds(bounds: androidx.compose.ui.unit.Density.(Float, Float) -> Rect): Modifier =
    layout { measurable, constraints ->
        val rect = bounds(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val placeable = measurable.measure(Constraints.fixed(rect.width.roundToInt().coerceAtLeast(0), rect.height.roundToInt().coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
        }
    }
