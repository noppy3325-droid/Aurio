package jp.noppy.lumamusic

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.noppy.lumamusic.playback.PlaybackUi
import jp.noppy.lumamusic.ui.LiquidBackdropHost
import jp.noppy.lumamusic.ui.LumaColors
import jp.noppy.lumamusic.ui.LumaDock
import jp.noppy.lumamusic.ui.LumaGlassMiniPlayer
import jp.noppy.lumamusic.ui.LumaTabs
import jp.noppy.lumamusic.ui.LumaTheme
import jp.noppy.lumamusic.ui.LumaViewModel
import jp.noppy.lumamusic.ui.MiniPlayerMotion
import jp.noppy.lumamusic.ui.MiniPlayerTracks
import jp.noppy.lumamusic.ui.PlaybackDock
import jp.noppy.lumamusic.ui.PlayerSheet
import jp.noppy.lumamusic.ui.PlayerSheetState
import jp.noppy.lumamusic.ui.StandbyController
import jp.noppy.lumamusic.ui.rememberPlayerSheetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PlayerTransitionDeviceTest {
    @Test fun capturesBothDirectionsFromTheNormalMiniPlayer() = capture(compact = false, theme = "light")

    @Test fun capturesBothDirectionsFromTheCompactMiniPlayer() = capture(compact = true, theme = "light")

    @Test fun capturesDarkNormalDock() = capture(compact = false, theme = "dark")

    @Test fun capturesDarkCompactDock() = capture(compact = true, theme = "dark")

    private fun capture(compact: Boolean, theme: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val cover = File.createTempFile("transition-artwork", ".png", context.cacheDir)
        val directory = File(context.getExternalFilesDir(null), "v194-player-frames").apply { mkdirs() }
        val mode = if (compact) "compact" else "normal"
        fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
        val activity = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) as AurioActivity
        var measuredSheet: PlayerSheetState? = null
        var standby: StandbyController? = null
        try {
            val fixture = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            try {
                val paint = Paint().apply {
                    shader = LinearGradient(0f, 0f, 512f, 512f, 0xFFF4D19D.toInt(), 0xFF864491.toInt(), Shader.TileMode.CLAMP)
                }
                Canvas(fixture).drawRect(0f, 0f, 512f, 512f, paint)
                cover.outputStream().use { assertTrue(fixture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                fixture.recycle()
            }
            val playback = PlaybackUi(mediaId = "rev4-transition-fixture", title = "明け方の風", artist = "Aurio Studio",
                artwork = Uri.fromFile(cover).toString(), duration = 20_000)
            main {
                val standbyController = StandbyController(activity).also { standby = it }
                val viewModel = ViewModelProvider(activity)[LumaViewModel::class.java]
                activity.setContent {
                    val player = rememberPlayerSheetState()
                    val pager = rememberPagerState { LumaTabs.size }
                    val scope = rememberCoroutineScope()
                    val motion = remember(scope) { MiniPlayerMotion(scope) }
                    val playbackFraction = remember { mutableStateOf<Float?>(.3f) }
                    SideEffect { measuredSheet = player }
                    LumaTheme(theme) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            LiquidBackdropHost(Modifier.fillMaxSize(), content = {}, overlay = {
                                PlaybackDock(pager, compact, swipeEnabled = true, selectTab = {},
                                    onExpandNavigation = {},
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                                        .padding(horizontal = LumaDock.HorizontalMargin, vertical = LumaDock.BottomMargin),
                                    miniPlayer = { modifier, presentation ->
                                        SideEffect { player.miniPresentation = presentation }
                                        LumaGlassMiniPlayer(playback, playbackFraction,
                                            modifier.onGloballyPositioned { player.miniBounds = it.boundsInRoot() }
                                                .graphicsLayer { alpha = if (player.progress == 0f) 1f else 0f },
                                            Modifier, player::open, {}, { false }, { false }, presentation) { idle ->
                                            MiniPlayerTracks(playback, motion, true, presentation, idle) { player.miniArtworkBounds = it }
                                        }
                                    })
                            })
                            PlayerSheet(player, viewModel, playback, null, false, standbyController, {}, {},
                                Modifier.matchParentSize(), showVolumeBar = !compact)
                        }
                    }
                }
            }

            fun await(description: String, predicate: () -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 8_000
                do {
                    var matched = false
                    main { matched = predicate() }
                    if (matched) return
                    SystemClock.sleep(30)
                } while (SystemClock.uptimeMillis() < deadline)
                throw AssertionError(description)
            }
            await("The $mode mini-player and its artwork must both be measured") {
                val sheet = measuredSheet ?: return@await false
                sheet.miniArtworkInHost() != null && sheet.miniInHost() != null &&
                    sheet.miniPresentation.compact == (if (compact) 1f else 0f)
            }
            val sheet = checkNotNull(measuredSheet)
            var travel = 0f
            main { travel = checkNotNull(sheet.miniInHost()).top }
            val pageColor = (if (theme == "dark") LumaColors.Dark else LumaColors.Light).toArgb()
            fun backgroundPixel(bitmap: Bitmap) = bitmap.getPixel(bitmap.width / 8, bitmap.height / 4)
            fun frame(direction: String, index: Int) {
                val fraction = index / 4f
                main { assertEquals(fraction, sheet.progress, .001f) }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(80)
                var screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                if (direction == "open" && index == 0) {
                    // Composition coordinates can be ready before the activity's launch surface disappears.
                    val deadline = SystemClock.uptimeMillis() + 5_000
                    while (backgroundPixel(screenshot) != pageColor && SystemClock.uptimeMillis() < deadline) {
                        screenshot.recycle()
                        SystemClock.sleep(100)
                        screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    }
                }
                try {
                    // The upper quarter lies outside the growing artwork at this progress.
                    if (index <= 1) assertEquals("The page stays visible around the transition surface", pageColor, backgroundPixel(screenshot))
                    File(directory, "$theme-$mode-$direction-${index * 25}.png").outputStream().use {
                        assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally {
                    screenshot.recycle()
                }
            }
            frame("open", 0)
            main { assertTrue(sheet.beginDrag()) }
            for (index in 1..4) {
                main { sheet.dragBy(-travel / 4f) }
                frame("open", index)
            }
            main { sheet.finishDrag(0f, 730f, cancelled = false) }
            await("Opening must settle at the full player") { sheet.expanded }
            frame("close", 4)
            main { assertTrue(sheet.beginDrag()) }
            for (index in 3 downTo 0) {
                main { sheet.dragBy(travel / 4f) }
                frame("close", index)
            }
            main { sheet.finishDrag(0f, 730f, cancelled = false) }
            await("Closing must settle at the mini-player") { !sheet.active }
            main {
                assertTrue(sheet.beginDrag())
                sheet.dragBy(-travel / 4f)
                sheet.finishDrag(0f, 730f, cancelled = true)
            }
            await("Cancelling an opening drag returns to the mini-player") { !sheet.active }
        } finally {
            main {
                standby?.close()
                activity.finish()
            }
            cover.delete()
        }
    }
}
