package jp.noppy.lumamusic

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as PixelColor
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.noppy.lumamusic.ui.DockChromeShape
import jp.noppy.lumamusic.ui.LumaTheme
import jp.noppy.lumamusic.ui.MiniPlayerProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class MiniPlayerRailDeviceTest {
    @Test fun drawsZeroHalfAndFullInsideTheActualDockOutline() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val layout = listOf(320, 210, 120)
        val fractions = listOf(0f, .5f, 1f)
        val samples = layout.flatMap { width -> fractions.map { fraction -> width to fraction } }
        val bounds = arrayOfNulls<Rect>(samples.size)
        val ready = CountDownLatch(samples.size)
        val activity = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) as AurioActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    LumaTheme("light") {
                        Column(Modifier.fillMaxSize().background(Color(0xFFECEDEF)).padding(16.dp, 30.dp)) {
                            samples.forEachIndexed { index, (width, fraction) ->
                                Text("$width dp · ${(fraction * 100).toInt()}%")
                                Box(Modifier.width(width.dp).height(56.dp)
                                    .onGloballyPositioned {
                                        val placed = it.boundsInWindow()
                                        if (bounds[index] == null && placed.width > 0f && placed.height > 0f) {
                                            bounds[index] = placed
                                            ready.countDown()
                                        }
                                    }
                                    .clip(DockChromeShape)
                                    .background(Color.White)) {
                                    val progress = remember(fraction) { mutableStateOf<Float?>(fraction) }
                                    MiniPlayerProgress(progress, Color(0xFF55555C), Color(0xFFE6E6E9))
                                }
                            }
                        }
                    }
                }
            }
            assertTrue("Nine rail samples are visible", ready.await(8, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            Thread.sleep(350)
            val frame = checkNotNull(automation.takeScreenshot())
            try {
                val density = context.resources.displayMetrics.density
                samples.forEachIndexed { index, (_, fraction) ->
                    val rect = checkNotNull(bounds[index])
                    val corner = rect.height / 2f
                    val centerY = (rect.bottom - density * 2.75f).roundToInt()
                    val left = rect.left + corner
                    val right = rect.right - corner
                    fun darkAt(x: Float): Boolean = (-1..1).any { offset ->
                        PixelColor.red(frame.getPixel(x.roundToInt(), centerY + offset)) < 145
                    }
                    assertEquals("Start segment at ${samples[index]}", fraction > 0f, darkAt(left + (right - left) * .25f))
                    assertEquals("End segment at ${samples[index]}", fraction == 1f, darkAt(left + (right - left) * .75f))
                    assertTrue("Progress must stop before either corner", !darkAt(left - 3 * density) && !darkAt(right + 3 * density))
                }
                File(context.getExternalFilesDir(null), "v191-dock-rail.png").outputStream().use {
                    assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                frame.recycle()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
