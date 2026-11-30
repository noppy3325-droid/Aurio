package jp.noppy.lumamusic.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

internal data class ArtworkLuminance(val shadow: Float, val highlight: Float, val chroma: Float = 0f) {
    fun merge(other: ArtworkLuminance) = ArtworkLuminance(
        minOf(shadow, other.shadow), maxOf(highlight, other.highlight), maxOf(chroma, other.chroma),
    )
}

/** Retained with the downsampled artwork palette, never sampled from the screen. */
internal class ArtworkLuminanceMap(pixels: IntArray, private val width: Int, private val height: Int) {
    private val values = FloatArray(pixels.size) { index ->
        val color = Color(pixels[index])
        if (color.alpha < .75f) .06f else color.copy(alpha = 1f).luminance()
    }
    private val chroma = ByteArray(pixels.size) { index ->
        val color = Color(pixels[index])
        if (color.alpha < .75f) 0 else (artworkChroma(color) * 100f).toInt().toByte()
    }

    fun sampleTopCrop(bounds: Rect, display: Size): ArtworkLuminance = sample(
        bounds, playerArtworkProjection(Size(width.toFloat(), height.toFloat()), Rect(0f, 0f, display.width, display.height), false),
    )

    fun sample(bounds: Rect, projection: Rect, mirrored: Boolean = false): ArtworkLuminance {
        val scaleX = (projection.width / width).coerceAtLeast(.001f)
        val scaleY = (projection.height / height).coerceAtLeast(.001f)
        val x0 = floor((bounds.left - projection.left) / scaleX).toInt().let { if (mirrored) it else it.coerceIn(0, width - 1) }
        val x1 = ceil((bounds.right - projection.left) / scaleX).toInt().let { if (mirrored) it.coerceAtLeast(x0 + 1) else it.coerceIn(x0 + 1, width) }
        val y0 = floor((bounds.top - projection.top) / scaleY).toInt().let { if (mirrored) it else it.coerceIn(0, height - 1) }
        val y1 = ceil((bounds.bottom - projection.top) / scaleY).toInt().let { if (mirrored) it.coerceAtLeast(y0 + 1) else it.coerceIn(y0 + 1, height) }
        val columns = x1 - x0
        var totalChroma = 0
        val sample = FloatArray(columns * (y1 - y0)) { index ->
            val x = x0 + index % columns
            val y = y0 + index / columns
            val source = if (mirrored) mirror(y, height) * width + mirror(x, width) else y * width + x
            totalChroma += chroma[source].toInt()
            values[source]
        }
        sample.sort()
        val last = sample.lastIndex
        return ArtworkLuminance(sample[last / 12], sample[last - last / 12], totalChroma / (sample.size * 100f))
    }

    private fun mirror(index: Int, count: Int): Int {
        val tile = Math.floorMod(index, count * 2)
        return minOf(tile, count * 2 - 1 - tile)
    }
}

internal fun playerArtworkProjection(source: Size, viewport: Rect, centerVertically: Boolean): Rect {
    val scale = max(viewport.width / source.width, viewport.height / source.height)
    val width = source.width * scale
    val height = source.height * scale
    val left = viewport.left + (viewport.width - width) / 2f
    val top = viewport.top + if (centerVertically) (viewport.height - height) / 2f else 0f
    return Rect(left, top, left + width, top + height)
}

internal data class PlayerControlInk(val light: Boolean = true, val protection: Float = 0f) {
    val foreground get() = if (light) Color.White else DarkPlayerInk
    val background get() = (if (light) Color.Black else Color.White).copy(alpha = protection)
}

private val DarkPlayerInk = Color(0xFF17151B)

internal fun artworkChroma(color: Color): Float =
    maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue)

internal fun playerControlInk(
    patch: ArtworkLuminance?,
    contrast: Float,
    preferLight: Boolean,
    icon: Boolean = false,
): PlayerControlInk {
    if (patch == null) return PlayerControlInk()
    val darkening = playerControlProtection(patch, contrast, light = true)
    val lightening = playerControlProtection(patch, contrast, light = false)
    // Keep the previous ink when either treatment needs nearly the same protection.
    val useLight = if (preferLight) darkening <= lightening + .06f else darkening + .06f < lightening
    val busyArtwork = patch.chroma >= .40f || patch.highlight - patch.shadow >= .30f
    val localProtection = if (icon && busyArtwork) .08f else 0f
    return PlayerControlInk(useLight, maxOf(localProtection, if (useLight) darkening else lightening))
}

internal fun playerControlProtection(patch: ArtworkLuminance, contrast: Float, light: Boolean): Float {
    if (light) {
        val highlight = encodedLuminance(patch.highlight)
        val whiteLimit = encodedLuminance(1.05f / contrast - .05f)
        return ((highlight - whiteLimit) / highlight.coerceAtLeast(.01f)).coerceIn(0f, 1f)
    }
    val shadow = encodedLuminance(patch.shadow)
    val inkFloor = encodedLuminance(contrast * (DarkPlayerInk.luminance() + .05f) - .05f)
    return ((inkFloor - shadow) / (1f - shadow).coerceAtLeast(.01f)).coerceIn(0f, 1f)
}

@Composable
internal fun rememberPlayerControlInk(patch: ArtworkLuminance?, contrast: Float, icon: Boolean = false): PlayerControlInk {
    var preferLight by remember { mutableStateOf(true) }
    val ink = remember(patch, contrast, preferLight, icon) { playerControlInk(patch, contrast, preferLight, icon) }
    SideEffect { preferLight = ink.light }
    return ink
}

private fun encodedLuminance(value: Float): Float = if (value <= .0031308f) value * 12.92f
else 1.055f * value.pow(1f / 2.4f) - .055f
