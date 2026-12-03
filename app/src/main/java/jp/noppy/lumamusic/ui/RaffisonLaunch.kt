package jp.noppy.lumamusic.ui

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.PathParser
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

@Composable
internal fun RaffisonLaunch(
    visible: Boolean,
    preferences: Flow<Preferences>,
    onFinished: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (visible) Modifier.clearAndSetSemantics {} else Modifier)) {
            content()
        }
        if (visible) {
            BackHandler(onBack = onFinished)
            LaunchOverlay(preferences, onFinished)
        }
    }
}

@Composable
private fun LaunchOverlay(preferences: Flow<Preferences>, onFinished: () -> Unit) {
    val context = LocalContext.current
    val finish by rememberUpdatedState(onFinished)
    val systemDark = isSystemInDarkTheme()
    var theme by remember { mutableStateOf("system") }
    var elapsed by remember { mutableLongStateOf(0L) }
    val dark = theme == "dark" || theme == "system" && systemDark
    val background = if (dark) LumaColors.Dark else LumaColors.Light
    val ink = if (dark) Color(0xFFF5F5F5) else Color(0xFF202023)
    val frame by remember { derivedStateOf { RaffisonLaunchFrame.at(elapsed) } }

    LaunchedEffect(preferences) {
        val animatorScale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (!ValueAnimator.areAnimatorsEnabled() || animatorScale < 1f) {
            finish()
            return@LaunchedEffect
        }
        // DataStore is shared with the screen being prepared behind this layer.
        val prefs = try { withTimeoutOrNull(200) { preferences.first() } } catch (_: IOException) { null }
        if (prefs == null || prefs.reducedMotion || prefs.glassQuality == "REDUCED") {
            finish()
            return@LaunchedEffect
        }
        theme = prefs.theme
        val started = withFrameNanos { it }
        while (elapsed < RaffisonLaunchDurationMillis) {
            elapsed = withFrameNanos { (it - started) / 1_000_000L }
        }
        finish()
    }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .graphicsLayer { alpha = frame.opacity }
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(13.dp)) {
            LaunchSymbol(ink) { frame }
            Text(
                stringResource(R.string.app_name),
                Modifier.widthIn(max = 300.dp).graphicsLayer {
                    alpha = frame.wordmark
                    translationY = 4.dp.toPx() * (1f - frame.wordmark)
                },
                color = ink,
                style = TextStyle(fontFamily = AurioFontFamily, fontWeight = FontWeight.Normal, fontSize = 30.sp, letterSpacing = 2.1.sp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LaunchSymbol(ink: Color, frame: () -> RaffisonLaunchFrame) {
    val outline = stringResource(R.string.raffison_path_outline)
    val leg = stringResource(R.string.raffison_path_leg)
    val waves = stringResource(R.string.raffison_path_waves)
    val strokes = remember(outline, leg, waves) {
        (listOf(outline, leg) + waves.split('M').filter(String::isNotEmpty).map { "M$it" }).map { data ->
            val path = PathParser().parsePathString(data).toPath()
            PathMeasure().apply { setPath(path, forceClosed = false) }
        }
    }
    val segment = remember { Path() }
    Canvas(Modifier.width(96.dp).aspectRatio(100f / 90f)) {
        val values = frame()
        val fit = size.width / 100f
        scale(fit, fit, Offset.Zero) {
            translate(left = -5f, top = -.5f) {
                strokes.forEachIndexed { index, stroke ->
                    val fraction = when (index) {
                        0 -> values.outline
                        1 -> values.leg
                        2 -> values.longWave
                        else -> values.shortWave
                    }
                    if (fraction > 0f) {
                        segment.reset()
                        stroke.getSegment(0f, stroke.length * fraction, segment, startWithMoveTo = true)
                        drawPath(segment, ink, style = Stroke(if (index < 2) 5f else 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        }
    }
}
