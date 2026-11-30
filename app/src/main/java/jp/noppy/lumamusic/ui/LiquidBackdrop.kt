package jp.noppy.lumamusic.ui

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import java.util.concurrent.atomic.AtomicBoolean

enum class GlassQuality(@param:androidx.annotation.StringRes val label: Int) {
    HIGH(jp.noppy.lumamusic.R.string.settings_glass_high),
    BALANCED(jp.noppy.lumamusic.R.string.settings_glass_balanced),
    REDUCED(jp.noppy.lumamusic.R.string.settings_glass_reduced),
    OFF(jp.noppy.lumamusic.R.string.settings_glass_off),
}

internal data class GlassEffects(
    val blur: Boolean = true,
    val refraction: Boolean = true,
    val highlight: Boolean = true,
    val tint: Boolean = true,
    val shadow: Boolean = true,
)

internal val LocalGlassEffects = staticCompositionLocalOf { GlassEffects() }
internal data class GlassSample(
    val surfaceId: Any,
    val sampleBounds: Rect,
    val sourceBounds: Rect,
    val sourceRevision: Long,
    val selectionLens: Boolean,
)

internal val LocalGlassSampleObserver = staticCompositionLocalOf<((GlassSample) -> Unit)?> { null }

// Diagnostics only. Reporting a recording must not invalidate composition.
private class GlassCaptureProbe {
    var revision = 0L
    var coordinates: LayoutCoordinates? = null
}

private class GlassSurfaceProbe {
    val id = Any()
    var coordinates: LayoutCoordinates? = null
}

private val LocalGlassCaptureProbe = staticCompositionLocalOf<GlassCaptureProbe?> { null }

private fun LayoutCoordinates.unclippedRootBounds(): Rect {
    val origin = positionInRoot()
    return Rect(origin.x, origin.y, origin.x + size.width, origin.y + size.height)
}

val LocalLiquidBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LocalGlassQuality = staticCompositionLocalOf { GlassQuality.BALANCED }
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable fun effectiveGlassQuality(saved: String, reducedMotion: Boolean): GlassQuality {
    val context = LocalContext.current
    val hardwareCanvas = LocalView.current.isHardwareAccelerated
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var batterySaver by remember(power) { mutableStateOf(power.isPowerSaveMode) }
    val uiMode = remember(context) { context.getSystemService(UiModeManager::class.java) }
    var highContrast by remember(uiMode) {
        mutableStateOf(Build.VERSION.SDK_INT >= 34 && uiMode.contrast >= .5f)
    }
    DisposableEffect(context, power, uiMode) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { batterySaver = power.isPowerSaveMode }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        val contrastListener = if (Build.VERSION.SDK_INT >= 34) {
            UiModeManager.ContrastChangeListener { contrast -> highContrast = contrast >= .5f }
                .also { uiMode.addContrastChangeListener(ContextCompat.getMainExecutor(context), it) }
        } else null
        onDispose {
            context.unregisterReceiver(receiver)
            if (Build.VERSION.SDK_INT >= 34 && contrastListener != null) uiMode.removeContrastChangeListener(contrastListener)
        }
    }
    val requested = remember(saved) { GlassQuality.entries.find { it.name == saved } ?: GlassQuality.BALANCED }
    return when {
        !hardwareCanvas || highContrast || Build.VERSION.SDK_INT < 31 -> GlassQuality.OFF
        (batterySaver || reducedMotion || Build.VERSION.SDK_INT < 33) && requested != GlassQuality.OFF -> GlassQuality.REDUCED
        else -> requested
    }
}

/** Capture the live page once. The dock and the lifted lens independently read that page. */
@Composable fun LiquidBackdropHost(
    modifier: Modifier = Modifier,
    capture: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val canCapture = capture && LocalGlassQuality.current != GlassQuality.OFF && Build.VERSION.SDK_INT >= 31
    val probe = if (canCapture && LocalGlassSampleObserver.current != null) remember { GlassCaptureProbe() } else null
    val source = when {
        !canCapture -> null
        probe == null -> rememberLayerBackdrop()
        else -> {
            val record: ContentDrawScope.() -> Unit = remember(probe) {
                {
                    drawContent()
                    probe.revision++
                }
            }
            rememberLayerBackdrop(onDraw = record)
        }
    }
    CompositionLocalProvider(LocalLiquidBackdrop provides source, LocalGlassCaptureProbe provides probe) {
        Box(modifier) {
            val sourceLayer = if (source == null) Modifier else Modifier.layerBackdrop(source)
            val observedSource = if (probe == null) sourceLayer else {
                sourceLayer.onGloballyPositioned { probe.coordinates = it }
            }
            // Keep the base in the recording. Every glass layer samples the same opaque
            // page, even while its content is translating or changing pages.
            Box(
                Modifier.matchParentSize().then(observedSource).background(MaterialTheme.colorScheme.background),
                content = content,
            )
            overlay()
        }
    }
}

@Composable fun Modifier.liquidSurface(
    radius: Int = 28,
    highlight: Highlight = Highlight.Default,
    shadow: Shadow? = Shadow.Default,
    selectionLens: Boolean = false,
    lensLift: () -> Float = { 0f },
    shape: Shape = if (selectionLens) CircleShape else RoundedCornerShape(radius.dp),
    protectForeground: Boolean = false,
): Modifier {
    val source = LocalLiquidBackdrop.current
    val quality = LocalGlassQuality.current
    val effects = LocalGlassEffects.current
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val neutral = if (dark) Color(0xFF24262B) else Color(0xFFF9FAFB)
    val selected = if (dark) Color(0xFF373A41) else Color(0xFFE6E9EF)
    if (source == null || quality == GlassQuality.OFF || Build.VERSION.SDK_INT < 31) {
        return clip(shape).background(if (selectionLens) selected else neutral)
    }
    val observer = LocalGlassSampleObserver.current
    val captureProbe = LocalGlassCaptureProbe.current
    val surfaceProbe = if (observer != null && captureProbe != null) remember { GlassSurfaceProbe() } else null
    val positioned = if (surfaceProbe == null) this else onGloballyPositioned { surfaceProbe.coordinates = it }
    val optical = quality != GlassQuality.REDUCED && Build.VERSION.SDK_INT >= 33
    val opticsFailed = remember { AtomicBoolean(false) }
    return positioned.drawBackdrop(
        backdrop = source,
        shape = { shape },
        highlight = if (!optical && effects.highlight) ({ highlight.copy(blurRadius = 0.dp, alpha = .32f) }) else null,
        // The library draws its drop shadow outside the backdrop's rounded clip.
        shadow = if (!selectionLens && effects.shadow && shadow != null) ({ shadow.copy(alpha = .24f) }) else null,
        effects = {
            if (size.isSpecified && size.minDimension > 0f) {
                val useOptics = optical && !opticsFailed.get()
                if (effects.blur) {
                    // Keep the same filter under the dock and its moving lens.
                    val frost = when {
                        !useOptics -> 5.dp
                        quality == GlassQuality.HIGH -> 4.75.dp
                        else -> 4.dp
                    }.toPx()
                    // The blur needs neighboring content outside the clipped lens. The
                    // refraction pass shares these coordinates and reads the softened page.
                    padding = maxOf(padding, frost * 1.5f)
                    blur(frost)
                }
                if (useOptics && Build.VERSION.SDK_INT >= 33) {
                    val corner = if (selectionLens) size.minDimension / 2f else radius.dp.toPx().coerceAtMost(size.minDimension / 2f)
                    val press = if (selectionLens) 0f else lensLift().coerceIn(0f, 1f)
                    try {
                        glassOptics(corner, dark, quality == GlassQuality.HIGH, selectionLens, press, effects, protectForeground)
                    } catch (_: IllegalArgumentException) {
                        // Drivers can reject AGSL at creation. Keep the recorded background and use its lightweight tint.
                        opticsFailed.set(true)
                    }
                }
                if ((!useOptics || opticsFailed.get()) && effects.tint) {
                    val lift = if (selectionLens) .025f else 0f
                    colorControls(
                        brightness = (if (dark) -.29f else .205f) + lift,
                        contrast = if (dark) .35f else .46f,
                    )
                }
            }
        },
        onDrawBackdrop = { sample ->
            sample()
            if (observer != null && captureProbe != null && surfaceProbe != null) {
                val coordinates = surfaceProbe.coordinates
                val sourceCoordinates = captureProbe.coordinates
                if (coordinates?.isAttached == true && sourceCoordinates?.isAttached == true) {
                    observer(GlassSample(
                        surfaceProbe.id,
                        coordinates.unclippedRootBounds(),
                        sourceCoordinates.unclippedRootBounds(),
                        captureProbe.revision,
                        selectionLens,
                    ))
                }
            }
        },
    )
}
