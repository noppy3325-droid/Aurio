package jp.noppy.lumamusic

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.noppy.lumamusic.ui.LumaTheme
import jp.noppy.lumamusic.ui.UpdateScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class UpdateTypographyDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val updates get() = (context.applicationContext as LumaApp).updates
    private val density get() = Density(context.resources.displayMetrics.density)

    @Test fun japaneseTitleStartsOnItsOwnRowAlignedWithTheVersionCard() {
        onNarrowUpdateScreen(Locale.JAPANESE, fontScale = 1f) { closed ->
            val versionText = "現在のバージョン ${updates.currentVersion}"
            val title = awaitNode { it.isHeading && it.text?.toString() == "ソフトウェアアップデート" }
            val version = awaitNode { it.text?.toString() == versionText }
            val back = visibleNodes().filter { it.isClickable }.minBy { it.bounds().top }
            capture("ja-320dp")

            assertTrue("The back target ends above the title", back.bounds().bottom <= title.bounds().top)
            assertTrue("The back target is at least 48dp tall and wide", with(density) {
                back.bounds().height() >= 48.dp.roundToPx() && back.bounds().width() >= 48.dp.roundToPx()
            })
            assertEquals("The title starts at the card edge", version.bounds().left - with(density) { 16.dp.roundToPx() }, title.bounds().left)
            assertTrue(back.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue("The back action closes the update screen", closed.await(5, TimeUnit.SECONDS))
        }
    }

    @Test fun englishTitleAndWifiSwitchKeepTheirFullAccessibleLabelsAtLargeTextScale() {
        onNarrowUpdateScreen(Locale.ENGLISH, fontScale = 1.6f) {
            awaitNode { it.isHeading && it.text?.toString() == "Software update" }
            capture("en-320dp-large")
            val wifiLabel = "Download only on Wi-Fi"
            val scroller = awaitNode { it.isScrollable }
            assertTrue(scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            val label = awaitNode {
                it.text?.toString() == wifiLabel && it.bounds().bottom < scroller.bounds().bottom
            }
            val toggle = generateSequence(label) { it.parent }.first { it.isCheckable }
            capture("en-320dp-large-wifi")
            assertEquals("The Wi-Fi label identifies the switch", updates.state.value.wifiOnly, toggle.isChecked)
            assertTrue("The switch stays within the screen width", with(density) { toggle.bounds().width() <= 320.dp.roundToPx() })
        }
    }

    private fun onNarrowUpdateScreen(locale: Locale, fontScale: Float, verify: (CountDownLatch) -> Unit) {
        val activity = instrumentation.startActivitySync(
            Intent(context, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        ) as AurioActivity
        val closed = CountDownLatch(1)
        try {
            val configuration = Configuration(activity.resources.configuration).apply {
                setLocale(locale)
                this.fontScale = fontScale
            }
            val localized = activity.createConfigurationContext(configuration)
            instrumentation.runOnMainSync {
                activity.setContent {
                    CompositionLocalProvider(
                        LocalActivityResultRegistryOwner provides activity,
                        LocalConfiguration provides configuration,
                        LocalContext provides localized,
                        LocalDensity provides Density(localized),
                        LocalResources provides localized.resources,
                    ) {
                        LumaTheme("light") {
                            Box(
                                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                Box(Modifier.width(320.dp)) {
                                    UpdateScreen(updates, savePlayback = {}) { closed.countDown() }
                                }
                            }
                        }
                    }
                }
            }
            verify(closed)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun awaitNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            visibleNodes().firstOrNull(matches)?.let { return it }
            Thread.sleep(50)
        }
        error("Expected update element is missing. Visible text: ${visibleNodes().mapNotNull { it.text }}")
    }

    private fun visibleNodes(): List<AccessibilityNodeInfo> {
        if (android.os.Build.VERSION.SDK_INT >= 36) instrumentation.uiAutomation.clearCache()
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return emptyList()
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        return buildList {
            while (nodes.isNotEmpty()) {
                val node = nodes.removeFirst()
                node.refresh()
                if (node.isVisibleToUser) add(node)
                repeat(node.childCount) { node.getChild(it)?.let(nodes::add) }
            }
        }
    }

    private fun AccessibilityNodeInfo.bounds() = Rect().also(this::getBoundsInScreen)

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureUpdateTypography") != "true") return
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val directory = File(context.getExternalFilesDir(null), "rev4-update").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }
}
