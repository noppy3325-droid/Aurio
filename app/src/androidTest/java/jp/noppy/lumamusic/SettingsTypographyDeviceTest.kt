package jp.noppy.lumamusic

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.noppy.lumamusic.ui.CraftedRow
import jp.noppy.lumamusic.ui.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SettingsTypographyDeviceTest {
    @Test fun shortValueKeepsTheTitleOnOneLineAndLongValueGetsMoreSpace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        ) as AurioActivity
        val heights = IntArray(3)
        val laidOut = CountDownLatch(heights.size)
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                        LumaTheme("light") {
                            Column(Modifier.width(240.dp)) {
                                listOf(null, "オフ", "接続中のヘッドホン ".repeat(6)).forEachIndexed { index, value ->
                                    Box(Modifier.onSizeChanged {
                                        val firstLayout = heights[index] == 0
                                        heights[index] = it.height
                                        if (firstLayout) laidOut.countDown()
                                    }) {
                                        CraftedRow("スリープタイマー", value = value, onClick = {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
            assertTrue("All three settings rows are laid out", laidOut.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals("A short value does not force the label to wrap", heights[0], heights[1])
            assertTrue("A long value receives additional lines", heights[2] > heights[1])
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
