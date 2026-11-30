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
private val CompactNavigationSize = 56.dp
private val CompactPanelGap = 6.dp

internal data class MiniPlayerPresentation(
    val compact: Float = 0f,
    val showArtist: Boolean = true,
) {
    val contentPadding get() = lerp(10.dp, 4.dp, compact)
    val artworkSize get() = lerp(42.dp, 32.dp, compact)
    val artworkGap get() = lerp(12.dp, 6.dp, compact)
}

internal data class CompactDockLayout(
    val navigationWidth: Dp, val gap: Dp, val titleWidth: Dp, val showArtist: Boolean,
)

internal fun Density.compactDockLayout(width: Dp): CompactDockLayout {
    val player = MiniPlayerPresentation(compact = 1f)
    val fixedPlayerWidth = 2 * player.contentPadding.roundToPx() + player.artworkSize.roundToPx() +
        player.artworkGap.roundToPx() + DockTouchSize.roundToPx()
    val title = (width.roundToPx() - CompactNavigationSize.roundToPx() - CompactPanelGap.roundToPx() - fixedPlayerWidth)
        .coerceAtLeast(0).toDp()
    return CompactDockLayout(CompactNavigationSize, CompactPanelGap, title, title >= 66.dp * fontScale)
}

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
    onExpandNavigation: () -> Unit,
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
        val compactLayout = remember(availableWidth, density) { density.compactDockLayout(availableWidth) }
        val progress by animateFloatAsState(
            if (compact && miniPlayer != null) 1f else 0f,
            if (reduced) snap() else spring(dampingRatio = .92f, stiffness = Spring.StiffnessMedium),
            label = "dock collapse",
        )
        val amount = progress.coerceIn(0f, 1f)
        val expandedNavWidth = minOf(416.dp, availableWidth)
        fun phase(start: Float, end: Float): Float {
            val t = ((amount - start) / (end - start)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        // Close the vertical gap only after the two capsules have disjoint X bounds.
        val resize = phase(0f, .60f)
        val descend = phase(.60f, 1f)
        val navWidth = lerp(expandedNavWidth, compactLayout.navigationWidth, resize)
        val navX = lerp((availableWidth - expandedNavWidth) / 2, 0.dp, resize)
        val rowHeight = lerp(navHeight, compactHeight, amount)
        val miniX = (compactLayout.navigationWidth + compactLayout.gap) * resize
        miniPlayer?.invoke(
            Modifier.align(Alignment.BottomStart)
                .offset(x = miniX, y = -(navHeight + gap) * (1f - descend))
                .width((availableWidth - miniX).coerceAtLeast(1.dp))
                .height(lerp(miniHeight, compactHeight, amount)),
            MiniPlayerPresentation(compact = resize, showArtist = compactLayout.showArtist || resize < .92f),
        )
        val navigation = Modifier.align(Alignment.BottomStart).offset(x = navX).width(navWidth)
        if (resize < .5f) {
            LumaGlassTabBar(
                pager, swipeEnabled && !compact, selectTab,
                navigation.height(rowHeight), compact = resize * 2f,
                onLensOwnershipChanged = onLensOwnershipChanged,
            )
        } else {
            val buttonHeight = lerp(rowHeight, CompactNavigationSize, resize)
            CompactNavigationButton(
                navigation.offset(y = -(rowHeight - buttonHeight) / 2).height(buttonHeight),
                onExpandNavigation,
            )
        }
    }
}
