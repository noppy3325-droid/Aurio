package jp.noppy.lumamusic

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.ui.HomeShelf
import jp.noppy.lumamusic.ui.LumaViewModel
import jp.noppy.lumamusic.ui.LumaTheme
import jp.noppy.lumamusic.ui.DockMarqueeText
import jp.noppy.lumamusic.ui.LocalReducedMotion
import jp.noppy.lumamusic.ui.MarqueeText
import jp.noppy.lumamusic.ui.TrackText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

@RunWith(AndroidJUnit4::class)
class TrackTextDeviceTest {
    @Test fun homeShelfScrollsLastCardFullyIntoViewWithAnEndInset() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        ) as AurioActivity
        val state = LazyListState()
        val shown = CountDownLatch(1)
        val tracks = List(4) { index ->
            Track("file:///test-home-card-$index.wav", "曲 $index",
                if (index == 0) "短い名前" else "日本語 English · 長いアーティストの名前 $index")
        }
        fun screenshot(name: String) {
            instrumentation.waitForIdleSync()
            Thread.sleep(400)
            val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally { image.recycle() }
        }
        try {
            instrumentation.runOnMainSync {
                val vm = ViewModelProvider(activity)[LumaViewModel::class.java]
                activity.setContent {
                    val density = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.6f)) {
                        LumaTheme("light") {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                                Box(Modifier.width(320.dp).onGloballyPositioned { shown.countDown() }) {
                                    HomeShelf("おすすめ", tracks, state, 190.dp, vm) {}
                                }
                            }
                        }
                    }
                }
            }
            assertTrue(shown.await(10, TimeUnit.SECONDS))
            screenshot("v200-home-shelf-start")
            val initial = state.layoutInfo
            val next = initial.visibleItemsInfo.first { it.index == 1 }
            assertTrue("The following card peeks into the viewport", next.offset < initial.viewportEndOffset)
            assertTrue("Part of the following card lies outside the viewport", next.offset + next.size > initial.viewportEndOffset)
            withContext(Dispatchers.Main) { state.scrollToItem(1) }
            screenshot("v200-home-shelf-middle")
            withContext(Dispatchers.Main) { state.scrollToItem(tracks.lastIndex) }
            screenshot("v200-home-shelf-end")
            val end = state.layoutInfo
            val last = end.visibleItemsInfo.single { it.index == tracks.lastIndex }
            assertTrue(last.offset >= end.viewportStartOffset)
            assertEquals(end.beforeContentPadding, end.viewportEndOffset - last.offset - last.size)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun shortDockTextDoesNotDrawALoopCopyInAWideViewport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        ) as AurioActivity
        val lines = AtomicReference<Rect>()
        val positioned = CountDownLatch(1)
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    Box(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding()) {
                        Column(Modifier.width(264.dp).onGloballyPositioned { coordinates ->
                            val area = coordinates.boundsInWindow()
                            val rect = Rect(area.left.toInt(), area.top.toInt(), area.right.toInt(), area.bottom.toInt())
                            if (!rect.isEmpty && lines.getAndSet(rect) == null) positioned.countDown()
                        }) {
                            DockMarqueeText("天ノ弱", MaterialTheme.typography.titleMedium.copy(color = Color.Black))
                            DockMarqueeText("Akie", MaterialTheme.typography.bodyMedium.copy(color = Color.Black))
                        }
                    }
                }
            }
            assertTrue("The title and artist are laid out", positioned.await(10, TimeUnit.SECONDS))
            Thread.sleep(450)
            val area = checkNotNull(lines.get())
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                instrumentation.targetContext.getExternalFilesDir(null)?.let { directory ->
                    java.io.File(directory, "rev4-short-dock-text.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
                val pixels = IntArray(area.width() * area.height())
                bitmap.getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
                val darkColumns = pixels.indices.mapNotNull { index ->
                    (index % area.width()).takeIf { android.graphics.Color.red(pixels[index]) < 128 }
                }
                assertTrue("The text is visible", darkColumns.any { it < area.width() / 4 })
                assertTrue("The rest of the row has no second copy", darkColumns.none { it >= area.width() / 4 })
            } finally {
                bitmap.recycle()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun playbackMarqueeMovesLongTitleInReducedMotionButKeepsShortTitleStill() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        ) as AurioActivity
        val short = AtomicReference<Rect>()
        val long = AtomicReference<Rect>()
        val layout = AtomicReference<TextLayoutResult>()
        val positioned = CountDownLatch(2)
        val full = "長い曲名 🎵 A long title e\u0301 " + "最後まで読めるタイトル ".repeat(14) + "FIN"
        fun Modifier.saveBounds(destination: AtomicReference<Rect>) = onGloballyPositioned {
            val area = it.boundsInWindow()
            val rect = Rect(area.left.toInt(), area.top.toInt(), area.right.toInt(), area.bottom.toInt())
            if (!rect.isEmpty && destination.getAndSet(rect) == null) positioned.countDown()
        }
        fun ink(bitmap: Bitmap, area: Rect): List<Int> {
            require(area.width() > 0 && area.height() > 0)
            val pixels = IntArray(area.width() * area.height())
            bitmap.getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
            return pixels.indices.filter { index ->
                val color = pixels[index]
                android.graphics.Color.red(color) < 128 && android.graphics.Color.green(color) < 128 &&
                    android.graphics.Color.blue(color) < 128
            }
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    val currentDensity = LocalDensity.current.density
                    CompositionLocalProvider(
                        LocalDensity provides Density(currentDensity, fontScale = 1.6f),
                        LocalReducedMotion provides true,
                    ) {
                        LumaTheme("light") {
                            val blackTitle = MaterialTheme.typography.titleMedium.copy(color = Color.Black)
                            Box(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding()) {
                                Column(Modifier.width(170.dp)) {
                                    Box(Modifier.saveBounds(short)) { MarqueeText("短い曲名", style = blackTitle) }
                                    Box(Modifier.saveBounds(long)) { MarqueeText(full, style = blackTitle, onTextLayout = layout::set) }
                                }
                            }
                        }
                    }
                }
            }
            assertTrue("Both titles have bounds", positioned.await(10, TimeUnit.SECONDS))
            val clip = checkNotNull(long.get())
            val still = checkNotNull(short.get())
            fun getInk(): Pair<List<Int>, List<Int>> {
                val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                return try { ink(image, still) to ink(image, clip) } finally { image.recycle() }
            }
            Thread.sleep(500)
            val (shortPixels, longPixels) = getInk()
            assertTrue("Both titles have been drawn", shortPixels.isNotEmpty() && longPixels.isNotEmpty())
            var moved = false
            val deadline = SystemClock.elapsedRealtime() + 4_000
            while (!moved && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(200)
                val (nextShort, nextLong) = getInk()
                assertEquals("Short title keeps the same position", shortPixels, nextShort)
                moved = longPixels != nextLong
            }
            assertTrue("Long title scrolls while reduced motion is active", moved)
            val textLayout = checkNotNull(layout.get())
            assertEquals(full, textLayout.layoutInput.text.text)
            assertEquals(1, textLayout.lineCount)
            assertTrue("The full title reaches its final character", textLayout.getLineEnd(0) == full.length)
            assertTrue("A marquee title does not ellipsize", !textLayout.isLineEllipsized(0))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun longMixedTitleEllipsizesAtLargerScaleAndKeepsFullAccessibilityText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        ) as AurioActivity
        val title = "あなたの夜が明けるまで (feat. ＩＡ) / A long mixed-language title"
        val result = AtomicReference<TextLayoutResult>()
        val laidOut = CountDownLatch(1)
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    val deviceDensity = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(deviceDensity, fontScale = 1.6f)) {
                        LumaTheme("light") {
                            Column(Modifier.width(170.dp)) {
                                TrackText(title, onTextLayout = { layout ->
                                    result.set(layout)
                                    laidOut.countDown()
                                })
                            }
                        }
                    }
                }
            }
            assertTrue("Compose text was laid out", laidOut.await(5, TimeUnit.SECONDS))
            val layout = result.get()
            assertEquals(1, layout.lineCount)
            assertTrue("The line has an ellipsis", layout.isLineEllipsized(0))

            val automation = instrumentation.uiAutomation
            val until = SystemClock.elapsedRealtime() + 5000
            var semantics: String? = null
            while (semantics == null && SystemClock.elapsedRealtime() < until) {
                if (Build.VERSION.SDK_INT >= 36) automation.clearCache()
                val nodes = ArrayDeque<AccessibilityNodeInfo>()
                automation.rootInActiveWindow?.let(nodes::add)
                while (nodes.isNotEmpty()) {
                    val node = nodes.removeFirst()
                    val text = node.text?.toString()
                    if (text == title) {
                        semantics = text
                        break
                    }
                    repeat(node.childCount) { node.getChild(it)?.let(nodes::add) }
                }
                if (semantics == null) Thread.sleep(100)
            }
            assertNotNull("Full title is available to accessibility", semantics)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
