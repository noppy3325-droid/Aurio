package jp.noppy.lumamusic.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.playback.PlaybackUi
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.isActive

private const val ExchangeMillis = 550
private const val CueMillis = 180
private const val ExchangeCueMillis = 100
private const val MaxSpinFrameNanos = 50_000_000L
private const val ParkedAngle = 83f
private const val PlayingAngle = 106f

private class VinylRotation {
    var angle by mutableFloatStateOf(0f)
}

private data class VinylPrint(val hero: Painter?, val title: String, val rotation: VinylRotation)

@Composable
internal fun VinylTurntable(
    artwork: PlayerArtworkScene?,
    title: String,
    playback: PlaybackUi,
    visible: Boolean,
    toggle: () -> Unit,
    onSkip: (forward: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val systemReduced = remember(context, visible) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val reduced = LocalReducedMotion.current || systemReduced
    val mediaId = playback.mediaId
    val transition = playback.mediaItemTransition
    val rotation = remember(mediaId, transition) { VinylRotation() }
    val target = VinylRecord(mediaId, VinylPrint(artwork?.hero, title, rotation), transition)
    var displayed by remember { mutableStateOf(VinylExchange(target)) }
    val previous = displayed
    val exchange = previous.show(target, animate = visible && !reduced, backward = playback.previousTrackTransition)
    SideEffect {
        if (displayed === previous && exchange !== previous) displayed = exchange
    }

    val departure = exchange.outgoing
    val exchanging = departure != null
    val generation = exchange.generation
    val motion = remember(generation) { Animatable(0f) }
    LaunchedEffect(lifecycle, generation, exchanging) {
        if (exchanging) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    motion.animateTo(1f, tween(ExchangeMillis, easing = LinearEasing))
                } finally {
                    displayed = displayed.finish(generation)
                }
            }
        }
    }

    val playingOnDeck = visible && mediaId != null && playback.playing && !exchanging
    val stylus = animateFloatAsState(
        targetValue = if (playingOnDeck) 1f else 0f,
        animationSpec = if (reduced || !visible) snap() else tween(
            if (exchanging) ExchangeCueMillis else CueMillis,
            easing = LinearEasing,
        ),
        label = "tonearm cue",
    )
    val spinning = playingOnDeck && !reduced
    LaunchedEffect(lifecycle, rotation, spinning) {
        if (!spinning) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (isActive) {
                withFrameNanos { frame ->
                    rotation.angle = advanceVinylRotation(rotation.angle, (frame - last).coerceIn(0L, MaxSpinFrameNanos))
                    last = frame
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight)
        Box(Modifier.size(side).clipToBounds()) {
            TurntableBase(Modifier.matchParentSize())
            val discBounds = Modifier.offset(x = side * .05f, y = side * .11f).size(side * .80f)
            if (departure != null) {
                VinylDisc(
                    departure.content,
                    discBounds.graphicsLayer {
                        val phase = motion.value
                        val lift = vinylPhase(phase, .13f, .32f)
                        translationX = size.width * exchange.outgoingX(phase)
                        translationY = -size.height * .043f * lift
                        scaleX = 1f + .036f * lift
                        scaleY = scaleX
                        shadowElevation = size.width * .05f * lift
                        shape = CircleShape
                    },
                )
            }
            val arrival = if (!exchanging) Modifier else Modifier.graphicsLayer {
                val phase = motion.value
                val lift = 1f - vinylPhase(phase, .83f, 1f)
                translationX = size.width * exchange.incomingX(phase)
                translationY = -size.height * .043f * lift
                scaleX = 1f + .036f * lift
                scaleY = scaleX
                shadowElevation = size.width * .05f * lift
                shape = CircleShape
            }
            val control = if (mediaId != null && visible) {
                val recordLabel = stringResource(R.string.player_vinyl_record)
                val skip by rememberUpdatedState(onSkip)
                Modifier.semantics { contentDescription = recordLabel }
                    .vinylDiscSwipe(mediaId, transition, canSkip = !exchanging) { skip(it) }.clickable(
                    onClickLabel = stringResource(if (playback.playing) R.string.player_pause else R.string.player_play),
                    role = Role.Button,
                    onClick = toggle,
                )
            } else Modifier
            VinylDisc(exchange.current.content, discBounds.then(arrival).clip(CircleShape).then(control))
            Tonearm(Modifier.matchParentSize()) { stylus.value }
        }
    }
}

private fun Modifier.vinylDiscSwipe(
    mediaId: String,
    transition: Long,
    canSkip: Boolean,
    onSkip: (Boolean) -> Unit,
): Modifier = pointerInput(mediaId, transition, canSkip) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val slop = viewConfiguration.touchSlop
        val travel = maxOf(slop * 2, minOf(56.dp.toPx(), size.width * .24f))
        var dragging = false
        var horizontal = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) {
                change.consume()
                break
            }
            val delta = change.position - down.position
            if (!dragging && delta.getDistance() > slop) {
                dragging = true
                horizontal = abs(delta.x) > abs(delta.y) * 1.25f
            }
            if (dragging) change.consume()
            if (!change.pressed) {
                if (canSkip && horizontal && abs(delta.x) >= travel && abs(delta.x) > abs(delta.y) * 1.25f) {
                    onSkip(delta.x < 0f)
                }
                break
            }
        }
    }
}

@Composable
private fun VinylDisc(print: VinylPrint, modifier: Modifier) {
    Box(modifier) {
        Box(Modifier.matchParentSize().graphicsLayer {
            rotationZ = print.rotation.angle
            clip = true
            shape = CircleShape
        }) {
            val image = print.hero
            val surface = Modifier.matchParentSize().background(Color(0xFF17151A))
            if (image != null) {
                Image(image, null, surface, contentScale = ContentScale.Crop)
            } else {
                Artwork(null, print.title, surface, radius = 0)
            }
            Box(Modifier.matchParentSize().drawWithCache {
                val radius = size.minDimension / 2f
                val grooves = (1..30).map { radius * (.24f + it * .022f) }
                val light = Color.White.copy(alpha = .065f)
                val dark = Color.Black.copy(alpha = .085f)
                val stroke = Stroke((radius * .0045f).coerceAtLeast(.55f))
                onDrawBehind {
                    grooves.forEachIndexed { i, ring ->
                        drawCircle(if (i % 3 == 0) light else dark, ring, style = stroke)
                    }
                    drawCircle(Color(0xFF151518), radius * .977f, style = Stroke(radius * .048f))
                    drawCircle(light, radius * .957f, style = stroke)
                    drawCircle(dark, radius * .14f, style = stroke)
                    drawCircle(Color(0xFF302C30), radius * .044f)
                    drawCircle(Color(0xFF100F12), radius * .026f)
                    drawCircle(Color(0xFFA9A2A5), radius * .026f, style = Stroke(radius * .0035f))
                }
            })
        }
        Box(Modifier.matchParentSize().drawWithCache {
            val radius = size.minDimension / 2f
            val highlight = Brush.linearGradient(
                .16f to Color.Transparent,
                .43f to Color.White.copy(alpha = .09f),
                .59f to Color.Transparent,
                .91f to Color.Black.copy(alpha = .09f),
                start = Offset(0f, size.height * .23f), end = Offset(size.width, size.height * .82f),
            )
            onDrawBehind {
                drawCircle(highlight, radius * .97f)
            }
        })
    }
}

@Composable
private fun TurntableBase(modifier: Modifier) {
    Box(modifier.drawWithCache {
        val side = size.minDimension
        val bodyPosition = Offset(side * .015f, side * .047f)
        val bodySize = Size(side * .97f, side * .912f)
        val corner = CornerRadius(side * .052f)
        val center = Offset(side * .45f, side * .51f)
        val radius = side * .40f
        val plinth = Brush.verticalGradient(listOf(Color(0xFF302F34), Color(0xFF1D1C20), Color(0xFF17171A)))
        val rest = Offset(side * .927f, side * .649f)
        onDrawBehind {
            drawRoundRect(Color.Black.copy(alpha = .42f), bodyPosition + Offset(0f, side * .022f), bodySize, corner)
            drawRoundRect(plinth, bodyPosition, bodySize, corner)
            drawRoundRect(Color.White.copy(alpha = .09f), bodyPosition, bodySize, corner, style = Stroke(side * .003f))
            drawCircle(Color(0xFF111113), radius + side * .026f, center + Offset(0f, side * .008f))
            drawCircle(Color(0xFF3A393D), radius + side * .018f, center)
            drawCircle(Color(0xFF141417), radius + side * .010f, center)
            drawCircle(Color.White.copy(alpha = .10f), radius + side * .015f, center, style = Stroke(side * .0025f))
            drawCircle(Color(0xFFBEB8B9), radius * .023f, center)
            drawRoundRect(Color(0xFF101013), rest, Size(side * .028f, side * .036f), CornerRadius(side * .005f))
        }
    })
}

@Composable
private fun Tonearm(modifier: Modifier, cueProgress: () -> Float) {
    Box(modifier.drawWithCache {
        val side = size.minDimension
        val pivot = Offset(side * .87f, side * .15f)
        val armLength = side * .50f
        onDrawBehind {
            val progress = cueProgress()
            val angle = ParkedAngle + (PlayingAngle - ParkedAngle) * tonearmSweep(progress)
            val radians = Math.toRadians(angle.toDouble())
            val tip = pivot + Offset(cos(radians).toFloat(), sin(radians).toFloat()) * armLength
            drawTonearm(pivot, tip, tonearmLift(progress), side)
        }
    })
}

private fun DrawScope.drawTonearm(pivot: Offset, contact: Offset, lift: Float, side: Float) {
    val tip = contact - Offset(0f, side * .034f * lift)
    val shaft = tip - pivot
    val bend = pivot + shaft * .76f + Offset(side * .014f, 0f)
    val headshell = tip - shaft * .085f
    val shadow = Offset(side * .006f, side * .013f)
    val metal = Color(0xFFB8B3B4)
    val dark = Color(0xFF242327)
    drawCircle(dark, side * .049f, pivot)
    drawCircle(Color.White.copy(alpha = .17f), side * .043f, pivot, style = Stroke(side * .003f))
    drawLine(Color.Black.copy(alpha = .34f), pivot + shadow, contact + shadow, side * .027f, cap = StrokeCap.Round)
    drawLine(dark, pivot - shaft * .115f, pivot, side * .035f, cap = StrokeCap.Round)
    drawLine(metal, pivot, bend, side * .014f, cap = StrokeCap.Round)
    drawLine(metal, bend, headshell, side * .014f, cap = StrokeCap.Round)
    drawCircle(Color(0xFFD2CBCB), side * .018f, pivot)
    drawLine(dark, headshell, tip, side * .032f, cap = StrokeCap.Round)
    drawCircle(Color(0xFFEBE3DC), side * .006f, tip)
}
