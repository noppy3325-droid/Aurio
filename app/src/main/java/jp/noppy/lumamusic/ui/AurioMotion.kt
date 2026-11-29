package jp.noppy.lumamusic.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

internal object AurioMotion {
    const val PressMillis = 100
    const val ControlMillis = 150
    const val ArtworkMillis = 260
}

@Composable
internal fun Modifier.aurioPressScale(interactions: InteractionSource): Modifier {
    val reduced = LocalReducedMotion.current
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && !reduced) .96f else 1f,
        if (reduced) snap() else tween(AurioMotion.PressMillis),
        label = "control press",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}
