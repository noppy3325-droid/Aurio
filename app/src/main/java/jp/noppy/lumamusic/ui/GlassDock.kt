package jp.noppy.lumamusic.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import kotlin.math.abs

internal val DockTouchSize = 48.dp
internal val DockNavPadding = 4.dp
internal val MiniContentPadding = 10.dp
internal val CompactMiniPadding = 6.dp
internal val CompactMiniArtworkSize = 30.dp
internal val CompactMiniArtworkGap = 6.dp
private val CompactMiniMinTextWidth = 64.dp

internal data class MiniPlayerPresentation(
    val compact: Float = 0f,
    val artworkFraction: Float = 1f,
    val surfaceOpacity: Float = 1f,
)

internal fun Density.compactDockNavWidth(tabCount: Int): Dp =
    (tabCount * DockTouchSize.roundToPx() + 2 * DockNavPadding.roundToPx()).toDp()

internal fun Density.compactDockFits(width: Dp, tabCount: Int): Boolean {
    val miniWidth = compactMiniTextAndControlsWidth()
    return fontScale <= 1.3f &&
        width.roundToPx() >= compactDockNavWidth(tabCount).roundToPx() + miniWidth
}

internal fun Density.compactMiniFitsArtwork(width: Dp): Boolean = width.roundToPx() >=
    compactMiniTextAndControlsWidth() + CompactMiniArtworkSize.roundToPx() + CompactMiniArtworkGap.roundToPx()

private fun Density.compactMiniTextAndControlsWidth() =
    2 * CompactMiniPadding.roundToPx() + DockTouchSize.roundToPx() + (CompactMiniMinTextWidth * fontScale).roundToPx()

/** Observes vertical travel already handled by the page without consuming any input. */
internal class DockScroll(private val collapseDistance: Float, private val expandDistance: Float) : NestedScrollConnection {
    var compact by mutableStateOf(false)
        private set
    var enabled = true
    private var travel = 0f

    fun expand() {
        travel = 0f
        compact = false
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (enabled && source == NestedScrollSource.UserInput && abs(consumed.y) > abs(consumed.x)) {
            val delta = consumed.y
            val canChange = if (compact) delta > 0f else delta < 0f
            travel = if (canChange) travel + abs(delta) else 0f
            if (travel >= if (compact) expandDistance else collapseDistance) {
                compact = !compact
                travel = 0f
            }
        }
        return Offset.Zero
    }
}

@Composable
internal fun PlaybackDock(
    pager: PagerState,
    compact: Boolean,
    swipeEnabled: Boolean,
    selectTab: (Int) -> Unit,
    modifier: Modifier,
    miniPlayer: (@Composable (Modifier, MiniPlayerPresentation) -> Unit)?,
    onLensOwnershipChanged: (Boolean) -> Unit = {},
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val navHeight = maxOf(64.dp, (48 + 16 * fontScale).dp)
    val miniHeight = maxOf(64.dp, (10 + 42 * fontScale).dp)
    val compactHeight = maxOf(56.dp, (10 + 38 * fontScale).dp)
    val gap = LumaDock.PanelGap
    // Keep the list clearance stable while the visual dock changes height.
    val reservedHeight = if (miniPlayer != null) navHeight + gap + miniHeight else navHeight

    BoxWithConstraints(modifier.widthIn(max = 540.dp).fillMaxWidth().height(reservedHeight)) {
        val availableWidth = maxWidth
        val tabRowWidth = density.compactDockNavWidth(LumaTabs.size)
        val split = density.compactMiniFitsArtwork(availableWidth - tabRowWidth - LumaSpacing.Small)
        val capsuleGap = if (split) LumaSpacing.Small else 0.dp
        val showArtwork = density.compactMiniFitsArtwork(availableWidth - tabRowWidth - capsuleGap)
        val hasRoom = density.compactDockFits(availableWidth, LumaTabs.size)
        val progress by animateFloatAsState(
            if (compact && hasRoom && miniPlayer != null) 1f else 0f,
            if (reduced) snap() else spring(dampingRatio = .92f, stiffness = Spring.StiffnessMedium),
            label = "dock collapse",
        )
        val amount = if (hasRoom) progress.coerceIn(0f, 1f) else 0f
        val expandedNavWidth = minOf(416.dp, availableWidth)
        fun phase(start: Float, end: Float): Float {
            val t = ((amount - start) / (end - start)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        // Close the vertical gap only after the two capsules have disjoint X bounds.
        val resize = phase(0f, .60f)
        val descend = phase(.60f, 1f)
        val navWidth = lerp(expandedNavWidth, tabRowWidth, resize)
        val navX = lerp((availableWidth - expandedNavWidth) / 2, 0.dp, resize)
        val rowHeight = lerp(navHeight, compactHeight, amount)
        val miniX = (tabRowWidth + capsuleGap) * resize
        val merged = if (split) 0f else phase(.82f, 1f)
        if (merged > 0f) {
            DockChrome(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(rowHeight).graphicsLayer { alpha = merged })
        }
        miniPlayer?.invoke(
            Modifier.align(Alignment.BottomStart)
                .offset(x = miniX, y = -(navHeight + gap) * (1f - descend))
                .width((availableWidth - miniX).coerceAtLeast(1.dp))
                .height(lerp(miniHeight, compactHeight, amount)),
            MiniPlayerPresentation(resize, if (showArtwork) 1f else 1f - resize, surfaceOpacity = 1f - merged),
        )
        LumaGlassTabBar(
            pager, swipeEnabled, selectTab,
            Modifier.align(Alignment.BottomStart).offset(x = navX).width(navWidth).height(rowHeight),
            compact = resize,
            surfaceOpacity = 1f - merged,
            onLensOwnershipChanged = onLensOwnershipChanged,
        )
    }
}
