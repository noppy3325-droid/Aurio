package jp.noppy.lumamusic

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.WindowCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.noppy.lumamusic.core.dsp.DspConfig
import jp.noppy.lumamusic.core.dsp.SoundMode
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.data.TrackFolder
import jp.noppy.lumamusic.data.PlayHistory
import jp.noppy.lumamusic.data.TrackPlaybackStats
import jp.noppy.lumamusic.data.stableTrackId
import jp.noppy.lumamusic.playback.PlaybackService
import jp.noppy.lumamusic.playback.mediaItem
import jp.noppy.lumamusic.ui.StandbyController
import jp.noppy.lumamusic.update.CheckPhase
import jp.noppy.lumamusic.update.OpenAurioUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Real app routes through its accessibility actions, without shell input injection.
 * Fixtures are private silent PCM/generated artwork. Existing music and settings survive cleanup.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class UiSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app get() = context.applicationContext as LumaApp
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    private fun eventually(description: String, seconds: Long = 15, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(150)
        }
        fail("Timed out: $description; visible=${nodes().mapNotNull { it.text }.joinToString()}")
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        // refresh() updates one node, but a stale accessibility cache can retain removed
        // semantics IDs after tab/IME transitions. Clear the cache before walking the tree.
        if (android.os.Build.VERSION.SDK_INT >= 36) instrumentation.uiAutomation.clearCache()
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            node.refresh()
            result.add(node)
            repeat(node.childCount) { node.getChild(it)?.let(queue::add) }
        }
        return result
    }

    private fun textPresent(text: String) = nodes().any { it.text?.toString() == text || it.contentDescription?.toString() == text }
    private fun click(label: String, tab: Boolean = false) {
        var loggedFailure = false
        eventually("clickable $label") {
            val matches = nodes().filter { it.text?.toString() == label || it.contentDescription?.toString() == label }
                .let { candidates ->
                    if (!tab) candidates else listOfNotNull(candidates.maxByOrNull {
                        val bounds = android.graphics.Rect()
                        it.getBoundsInScreen(bounds)
                        bounds.centerY()
                    })
                }
            val clicked = matches.any { leaf ->
                var current: AccessibilityNodeInfo? = leaf
                var depth = 0
                while (current != null && depth++ < 8) {
                    if (current.isClickable && current.isEnabled && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@any true
                    current = current.parent
                }
                false
            }
            if (!clicked && !loggedFailure) {
                loggedFailure = true
                android.util.Log.w("LumaUiSmoke", "CLICK FAILED $label: " + matches.joinToString { leaf ->
                    val chain = mutableListOf<String>()
                    var node: AccessibilityNodeInfo? = leaf
                    repeat(8) { node?.let { value ->
                        val bounds = android.graphics.Rect(); value.getBoundsInScreen(bounds)
                        chain += "${value.className} text=${value.text} desc=${value.contentDescription} enabled=${value.isEnabled} clickable=${value.isClickable} visible=${value.isVisibleToUser} actions=${value.actionList} bounds=$bounds"
                        node = value.parent
                    } }
                    chain.joinToString(" -> ")
                })
            }
            clicked
        }
        Thread.sleep(850)
    }

    private fun verticalScroller(): AccessibilityNodeInfo? = nodes().filter { node ->
        node.isScrollable && node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id || it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id }
    }.maxByOrNull {
        val bounds = android.graphics.Rect()
        it.getBoundsInScreen(bounds)
        bounds.height()
    }

    private fun screenshot(name: String) {
        Thread.sleep(400)
        val image = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable: $name")
        val directory = File(context.getExternalFilesDir(null), "ui-smoke").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun frameStats(reset: Boolean = false) {
        val command = "dumpsys gfxinfo ${context.packageName}" + if (reset) " reset" else ""
        val stats = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }
        if (!reset) File(context.getExternalFilesDir(null), "v51-gesture-frame-stats.txt").writeText(stats)
    }

    private fun tap(activity: Activity, bounds: android.graphics.Rect) = main {
        val origin = IntArray(2).also(activity.window.decorView::getLocationOnScreen)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX() - origin[0], bounds.exactCenterY() - origin[1], 0,
            )
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun swipe(
        activity: Activity,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        durationMs: Long = 300,
        frame: String? = null,
        cancel: Boolean = false,
        reverse: Boolean = false,
        frameStep: Int = 5,
        simulateFlickTiming: Boolean = false,
        inspect: (() -> Unit)? = null,
    ): Long {
        val view = activity.window.decorView
        val down = SystemClock.uptimeMillis()
        fun dispatch(action: Int, fraction: Float, eventTime: Long = SystemClock.uptimeMillis()) {
            val x = (fromX + (toX - fromX) * fraction) * view.width
            val y = (fromY + (toY - fromY) * fraction) * view.height
            val event = MotionEvent.obtain(down, eventTime, action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { main { activity.dispatchTouchEvent(event) } } finally { event.recycle() }
        }
        dispatch(MotionEvent.ACTION_DOWN, 0f, down)
        for (step in 1..10) {
            Thread.sleep(durationMs / 10)
            val progress = step / 10f
            val eventTime = if (simulateFlickTiming) down + durationMs * step / 10 else SystemClock.uptimeMillis()
            dispatch(MotionEvent.ACTION_MOVE, if (reverse) 1f - kotlin.math.abs(2f * progress - 1f) else progress, eventTime)
            if (step == frameStep) {
                if (frame != null) screenshot(frame)
                inspect?.invoke()
            }
        }
        val releaseTime = if (simulateFlickTiming) down + durationMs + 1 else SystemClock.uptimeMillis()
        dispatch(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, if (reverse) 0f else 1f, releaseTime)
        return releaseTime - down
    }

    private fun tabSelected(label: String): Boolean = nodes().any { node ->
        if (node.text?.toString() != label && node.contentDescription?.toString() != label) return@any false
        generateSequence(node) { it.parent }.take(4).any { it.isSelected }
    }

    @Test fun homeSettingsReturnsToHome() {
        val activity = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        val homeTitle = context.getString(R.string.common_home)
        val settingsTitle = context.getString(R.string.settings_title)
        val volumeLabel = context.getString(R.string.settings_show_player_volume_bar)
        val volumeWasVisible = runBlocking { app.settings.preferences.first().showPlayerVolumeBar }
        fun homeHeaderVisible() = nodes().any { node ->
            node.isVisibleToUser && node.text?.toString() == homeTitle && !node.isClickable &&
                android.graphics.Rect().also(node::getBoundsInScreen).top < activity.window.decorView.height / 3
        }
        try {
            eventually("Home header is visible") { homeHeaderVisible() }
            screenshot("v193-home-settings-entry")
            click(settingsTitle)
            eventually("Home opens the shared settings screen") {
                nodes().any { it.isHeading && it.text?.toString() == settingsTitle }
            }
            for (attempt in 1..3) {
                if (nodes().any { it.isVisibleToUser && it.text?.toString() == volumeLabel }) break
                swipe(activity, .55f, .78f, .55f, .44f)
            }
            click(volumeLabel)
            assertEquals(!volumeWasVisible, runBlocking { app.settings.preferences.first().showPlayerVolumeBar })
            assertTrue(instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            eventually("Closing settings returns to Home") { homeHeaderVisible() }
        } finally {
            main { activity.finish() }
            runBlocking { app.settings.boolean("showPlayerVolumeBar", volumeWasVisible) }
        }
    }

    @Test fun softwareUpdateOpensFromSettingsAndFromItsNotificationRoute() = runBlocking {
        val updates = app.updates
        val original = app.settings.preferences.first()
        val title = context.getString(R.string.update_title)
        val check = context.getString(R.string.update_check)
        var activity: Activity? = null
        try {
            app.settings.text("theme", "light")
            app.settings.text("glassQuality", "BALANCED")
            val intent = Intent(context, AurioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val settingsActivity = instrumentation.startActivitySync(intent)
            activity = settingsActivity
            click("ライブラリ", tab = true)
            click("設定")
            screenshot("v150-settings-light")
            click(title)
            eventually("manual update check is available") { textPresent(check) }
            assertTrue(textPresent(context.getString(R.string.update_current, updates.currentVersion)))
            screenshot("v150-updates-light")

            if (InstrumentationRegistry.getArguments().getString("liveReleaseCheck") == "true") {
                click(check)
                eventually("manual check returns a release or a network error", seconds = 40) {
                    updates.state.value.check in setOf(CheckPhase.Available, CheckPhase.UpToDate, CheckPhase.Failed)
                }
                val result = updates.state.value
                android.util.Log.i("AurioUpdateQA", "manual GitHub check status=${result.check} latest=${result.latestVersion} checked=${result.lastChecked} error=${result.checkProblem}")
                assertTrue("The public GitHub API check should succeed", result.lastChecked > 0 && result.check != CheckPhase.Failed)
            }

            main { settingsActivity.finish() }
            activity = instrumentation.startActivitySync(intent.setAction(OpenAurioUpdate))
            eventually("notification opens update details") { textPresent(title) && textPresent(check) }
            app.settings.text("theme", "dark")
            app.settings.text("glassQuality", "REDUCED")
            screenshot("v150-updates-dark-reduced")
            app.settings.text("glassQuality", "OFF")
            screenshot("v150-updates-dark-off")
        } finally {
            activity?.let { current -> main { current.finish() } }
            app.settings.text("theme", original.theme)
            app.settings.text("glassQuality", original.glassQuality)
        }
    }

    @Test fun opensListeningRecordsAndSwitchesRankingAndHistory() = runBlocking {
        val fixtureId = UUID.randomUUID().toString()
        val folder = "luma-records-test:$fixtureId"
        val directory = File(context.filesDir, "records-fixture-$fixtureId").apply { mkdirs() }
        val (_, fixtureTracks) = fixture(directory, artworkMatrix = true)
        val frequent = fixtureTracks[0].copy(title = "Records Test Frequent")
        val longest = fixtureTracks[1].copy(title = "Records Test Longest")
        val tracks = listOf(frequent, longest)
        val time = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        val prior = java.time.Instant.ofEpochMilli(time).atZone(zone).minusDays(1).toInstant().toEpochMilli()
        var activity: Activity? = null
        try {
            app.database.withTransaction {
                app.library.dao.upsertTracks(tracks)
                app.library.dao.refs(tracks.map { TrackFolder(it.uri, folder) })
                app.library.dao.insertPlaybackStats(TrackPlaybackStats(stableTrackId(frequent.uri), 7, 0, time, time, 130_000))
                app.library.dao.insertPlaybackStats(TrackPlaybackStats(stableTrackId(longest.uri), 3, 0, time, time, 515_000))
                app.library.dao.insertHistory(PlayHistory(trackUri = longest.uri, playedAt = time))
                app.library.dao.insertHistory(PlayHistory(trackUri = longest.uri, playedAt = time))
                app.library.dao.insertHistory(PlayHistory(trackUri = frequent.uri, playedAt = prior))
            }
            activity = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            fun rankingShows(first: String, second: String): Boolean {
                val entries = nodes().filter { it.isVisibleToUser && it.text?.toString() in listOf(first, second) }
                return entries.size == 2 && entries.minBy { node ->
                    android.graphics.Rect().also(node::getBoundsInScreen).top
                }.text?.toString() == first
            }
            eventually("home tab") { tabSelected("ホーム") }
            click("再生記録")
            eventually("listening totals and count ranking") {
                textPresent("合計再生時間") && rankingShows(frequent.title, longest.title)
            }
            screenshot("v120-listening-records")
            click("再生時間順")
            eventually("duration ranking") { rankingShows(longest.title, frequent.title) }
            click("履歴")
            val baseline = InstrumentationRegistry.getArguments().getString("baselineHistory") == "true"
            if (baseline) {
                eventually("history is open") { textPresent(longest.title) && !textPresent("合計再生時間") }
                screenshot("v200-history-before")
            } else {
                eventually("one heading per day and repeated plays on the same day") {
                    val visible = nodes().filter { it.isVisibleToUser }
                    !textPresent("合計再生時間") &&
                        visible.count { it.isHeading && it.text?.startsWith("今日") == true } == 1 &&
                        visible.count { it.isHeading && it.text?.startsWith("昨日") == true } == 1 &&
                        visible.count { it.text?.toString() == longest.title } == 2
                }
                screenshot("v200-grouped-listening-history")
            }
            click("消去")
            eventually("clear confirmation identifies the records") {
                textPresent("再生記録を消去") && textPresent("キャンセル")
            }
            click("キャンセル")
            eventually("cancel keeps listening history") {
                !textPresent("再生記録を消去") && textPresent(longest.title)
            }
            click("戻る")
            eventually("return to home") { textPresent("最近再生した曲") }
            click("再生記録")
            eventually("reopening restores the history section") {
                textPresent(longest.title) && !textPresent("合計再生時間")
            }
            click("まとめ")
            eventually("reopening preserves the independent duration ranking") {
                rankingShows(longest.title, frequent.title)
            }
        } finally {
            activity?.let { current -> main { current.finish() } }
            app.database.withTransaction {
                app.library.dao.clearRefs(folder)
                val database = app.database.openHelper.writableDatabase
                tracks.forEach { track ->
                    database.execSQL("DELETE FROM play_history WHERE trackUri = ?", arrayOf(track.uri))
                    database.execSQL("DELETE FROM track_playback_stats WHERE stableTrackId = ?", arrayOf(stableTrackId(track.uri)))
                    database.execSQL("DELETE FROM tracks WHERE uri = ?", arrayOf(track.uri))
                    database.execSQL("DELETE FROM audio_analysis WHERE uri = ?", arrayOf(track.uri))
                }
            }
            assertTrue(directory.name == "records-fixture-$fixtureId" && directory.parentFile == context.filesDir)
            directory.deleteRecursively()
        }
    }

    @Test fun capturesRegisteredHomeShelfFromStartToEnd() {
        val folderArgument = InstrumentationRegistry.getArguments().getString("studioFixtureFolder")
        org.junit.Assume.assumeTrue(!folderArgument.isNullOrBlank())
        val fixtureFolder = checkNotNull(folderArgument)
        runBlocking {
            val folder = app.library.dao.folderList().single { it.name == fixtureFolder }
            assertEquals(4, app.library.dao.tracksInFolder(folder.uri).size)
        }
        val prefix = if (InstrumentationRegistry.getArguments().getString("baselineHistory") == "true") {
            "v200-registered-home-before"
        } else "v200-registered-home-after"
        val labels = listOf(context.getString(R.string.home_library_picks), context.getString(R.string.home_personalized))
        val activity = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        val scrollRight = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
        val homeLabel = context.getString(R.string.common_home)
        fun nextCardShelf(): AccessibilityNodeInfo? {
            val visible = nodes().filter { it.isVisibleToUser }
            val heading = visible.firstOrNull { it.text?.toString() in labels } ?: return null
            val headingBounds = android.graphics.Rect().also(heading::getBoundsInScreen)
            return visible.filter { node ->
                node.actionList.any { it.id == scrollRight } &&
                    android.graphics.Rect().also(node::getBoundsInScreen).top >= headingBounds.bottom
            }.minByOrNull { android.graphics.Rect().also(it::getBoundsInScreen).top }
        }
        fun scrollOneViewport() {
            assertTrue(checkNotNull(nextCardShelf()).performAction(scrollRight))
            instrumentation.waitForIdleSync()
            eventually("the home page settles in the viewport") {
                nodes().any { node ->
                    if (!node.isVisibleToUser || node.isClickable || node.text?.toString() != homeLabel) return@any false
                    val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
                    bounds.left >= 16 && bounds.top < activity.window.decorView.height / 3
                } && tabSelected(homeLabel)
            }
        }
        try {
            eventually("Home shows the registered test tracks") { nextCardShelf() != null }
            screenshot("$prefix-start")
            scrollOneViewport()
            screenshot("$prefix-middle")
            scrollOneViewport()
            screenshot("$prefix-end")
        } finally {
            main { activity.finish() }
        }
    }

    @Test fun pageSwipeAndDirectLensDragUseTheirOwnDirections() {
        val activity = instrumentation.startActivitySync(
            Intent(context, AurioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        try {
            eventually("home is selected") { tabSelected("ホーム") }
            val view = activity.window.decorView
            fun center(label: String): Pair<Float, Float> {
                val nodesForLabel = nodes().filter { it.text?.toString() == label }
                val area = nodesForLabel.map { node -> android.graphics.Rect().also(node::getBoundsInScreen) }
                    .maxByOrNull { it.centerY() } ?: error("Missing tab: $label")
                return area.centerX().toFloat() / view.width to area.centerY().toFloat() / view.height
            }
            val (homeX, homeY) = center("ホーム")
            val (libraryX, libraryY) = center("ライブラリ")
            val (playlistX, playlistY) = center("プレイリスト")
            screenshot("v56-lens-rest")
            val pressStarted = SystemClock.uptimeMillis()
            fun lensTouch(action: Int) {
                val event = MotionEvent.obtain(pressStarted, SystemClock.uptimeMillis(), action, homeX * view.width, homeY * view.height, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { main { activity.dispatchTouchEvent(event) } } finally { event.recycle() }
            }
            lensTouch(MotionEvent.ACTION_DOWN)
            try {
                screenshot("v56-lens-raised")
            } finally {
                lensTouch(MotionEvent.ACTION_CANCEL)
            }
            swipe(activity, homeX, homeY, playlistX, homeY, 440, cancel = true)
            Thread.sleep(700)
            eventually("cancelled lens drag stays on home") { tabSelected("ホーム") }
            swipe(activity, homeX, homeY, playlistX, homeY, 650, reverse = true, frameStep = 5) {
                assertTrue("Reversing at the far side must not commit an intermediate page", tabSelected("ホーム"))
            }
            eventually("reversal ends back on home") { tabSelected("ホーム") }
            swipe(activity, homeX, homeY, homeX + .032f, homeY, 360)
            eventually("short drag stays on home") { tabSelected("ホーム") }

            withMotionRecording("recordLens", "540x1200", "lens", seconds = 24) {
                swipe(activity, homeX, homeY, playlistX, homeY, 600, frame = "v56-lens-through-search", frameStep = 7) {
                    assertTrue("Crossing Search must only preview, not change the selected page", tabSelected("ホーム"))
                }
                eventually("one right drag from Home reaches Playlists") { tabSelected("プレイリスト") }
                screenshot("v56-lens-playlists")
                swipe(activity, playlistX, playlistY, homeX, playlistY, 600, frame = "v56-lens-return-through-library", frameStep = 7) {
                    assertTrue("Dragging back must keep Playlists selected until release", tabSelected("プレイリスト"))
                }
                eventually("one left drag from Playlists reaches Home") { tabSelected("ホーム") }
            }
            screenshot("v56-lens-home")

            swipe(activity, .79f, .55f, .21f, .55f, 430)
            eventually("ordinary left body swipe lands on the next page, Library") { tabSelected("ライブラリ") }
            swipe(activity, libraryX, libraryY, playlistX, libraryY, 420)
            eventually("one drag from Library passes Search and reaches Playlists") { tabSelected("プレイリスト") }
            swipe(activity, .21f, .55f, .79f, .55f, 430)
            eventually("ordinary right body swipe lands on the previous page, Search") { tabSelected("検索") }
            click("ホーム", tab = true)
            eventually("a tab tap selects Home") { tabSelected("ホーム") }
            swipe(activity, .66f, .55f, .49f, .55f, 30, simulateFlickTiming = true)
            repeat(5) {
                Thread.sleep(180)
                assertFalse("A short, fast body flick must not skip pages", tabSelected("検索") || tabSelected("プレイリスト"))
            }
            if (!tabSelected("ホーム")) click("ホーム", tab = true)
            eventually("Home is selected before the long body flick") { tabSelected("ホーム") }
            swipe(activity, .94f, .55f, .06f, .55f, 80, simulateFlickTiming = true)
            eventually("a strong body flick advances at least two pages") { tabSelected("検索") || tabSelected("プレイリスト") }
            if (!tabSelected("プレイリスト")) click("プレイリスト", tab = true)
            eventually("Playlists is selected before the reverse body flick") { tabSelected("プレイリスト") }
            swipe(activity, .06f, .55f, .94f, .55f, 80, simulateFlickTiming = true)
            eventually("a strong reverse body flick returns at least two pages") { tabSelected("ライブラリ") || tabSelected("ホーム") }
        } finally {
            main { activity.finish() }
        }
    }

    private fun fixture(directory: File, artworkMatrix: Boolean = false): Pair<File, List<Track>> {
        val rate = 44100
        val pcmBytes = rate * 20 * 4
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(pcmBytes)
        val wave = File(directory, "silent-20s.wav").apply { outputStream().use { it.write(header.array()); it.write(ByteArray(pcmBytes)) } }
        val palette = if (artworkMatrix) listOf(
            0xFF183D85L to 0xFF0A1A45L, 0xFFE84074L to 0xFFB42042L, 0xFF27A670L to 0xFF065738L,
            0xFFFFFFFFL to 0xFFF3F1EDL, 0xFF181719L to 0xFF050506L, 0xFFF4C8DCL to 0xFFB9D8EBL,
            0xFF336FC8L to 0xFFFF8651L, 0xFF7D1335L to 0xFF9D1637L,
        ) else listOf(0xFF405A73L, 0xFF89635AL, 0xFF41605BL, 0xFF898274L, 0xFF735779L, 0xFFAC7B5EL)
            .map { it to 0xFF121820L }
        val names = if (artworkMatrix) listOf("Navy", "Rose", "Jade", "Porcelain", "Charcoal", "Pastel", "Blue to coral", "Crimson Bloom", "No cover")
        else listOf("Blue Hour", "Evening Light", "静かな海", "Passing Days", "月のあいだ", "First Light")
        val art = palette.mapIndexed { index, (top, bottom) ->
            val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 512f, 512f, top.toInt(), bottom.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 512f, 512f, paint)
            paint.shader = null
            paint.color = Color.argb(44, 255, 255, 255)
            canvas.drawCircle(380f, 150f, 190f, paint)
            paint.color = Color.argb(32, 255, 255, 255)
            canvas.drawCircle(100f, 390f, 180f, paint)
            if (artworkMatrix && names[index] == "Charcoal") {
                paint.color = Color.WHITE
                canvas.drawRect(350f, 0f, 512f, 52f, paint)
            }
            if (artworkMatrix && names[index] == "Crimson Bloom") {
                paint.shader = android.graphics.RadialGradient(
                    345f, 324f, 180f, intArrayOf(0xFFFFD895.toInt(), 0xEFF0A063.toInt(), 0x00B33F60),
                    floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, 512f, 512f, paint)
                paint.shader = null
                paint.color = 0xD4AB2446.toInt()
                canvas.drawOval(-44f, 176f, 269f, 497f, paint)
                paint.color = 0xFFFF728A.toInt()
                canvas.drawOval(62f, 150f, 252f, 423f, paint)
                paint.color = 0xFF941434.toInt()
                canvas.drawOval(103f, 188f, 227f, 348f, paint)
            }
            paint.color = if (artworkMatrix && index in listOf(3, 5)) Color.rgb(46, 39, 44) else Color.WHITE
            paint.textSize = 36f
            paint.typeface = android.graphics.Typeface.create(context.resources.getFont(jp.noppy.lumamusic.R.font.noto_sans_jp_regular), 400, false)
            canvas.drawText(names[index], 40f, 400f, paint)
            paint.textSize = 16f
            canvas.drawText("Aurio STUDIO  /  GENERATED ARTWORK", 40f, 444f, paint)
            val file = File(directory, "art-$index.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            Uri.fromFile(file).toString()
        }
        val start = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(1)
        // Private hard links give each row a normal file URI while sharing the silent PCM data.
        val tracks = (0 until if (artworkMatrix) names.size else 48).map { index ->
            val song = File(directory, "silent-$index.wav")
            runCatching { android.system.Os.link(wave.absolutePath, song.absolutePath) }.getOrElse { wave.copyTo(song) }
            val uri = Uri.fromFile(song).toString()
            val title = when {
                artworkMatrix -> names[index]
                index == 47 -> "星をつなぐ 48 — 明け方の青い空が続く場所で / Long Session"
                else -> "星をつなぐ ${index + 1}"
            }
            val artist = if (index == 47) "Aurio Studio feat. 月のあいだ・静かな海" else "Aurio Studio"
            val cover = art.getOrNull(index % names.size)
            Track(uri = uri, title = title, artist = artist, album = names[index % names.size], albumArtist = "Aurio Studio",
                duration = 20000, mime = "audio/wav", sampleRate = rate, bitDepth = 16, channels = 2, artwork = cover, artworkThumbnail = cover,
                embeddedLyrics = "[00:00.00]静かな夜に\n[00:05.00]星をつないで\n[00:10.00]明日へ歩く", modified = wave.lastModified(), added = if (index == 0) Long.MIN_VALUE else start + index,
                size = wave.length(), metadataState = "READY", detailState = "READY")
        }
        return wave to tracks
    }

    @Test fun artworkScenesFollowTrackChangesAcrossCoverColors() = runBlocking {
        val id = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "ui-artwork-$id").apply { mkdirs() }
        val folder = "luma-artwork-fixture:$id"
        val (_, tracks) = fixture(directory, artworkMatrix = true)
        val originalSnapshot = app.settings.snapshot.first()
        lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaController>
        main { future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync() }
        val player = future.get(15, TimeUnit.SECONDS)
        var restorePlayer: (() -> Unit)? = null
        var activity: Activity? = null
        try {
            main {
                val queue = (0 until player.mediaItemCount).map(player::getMediaItemAt)
                val index = player.currentMediaItemIndex.coerceAtLeast(0)
                val position = player.currentPosition
                val playing = player.playWhenReady
                val shuffle = player.shuffleModeEnabled
                restorePlayer = {
                    player.pause()
                    if (queue.isEmpty()) player.clearMediaItems() else {
                        player.setMediaItems(queue, index.coerceIn(queue.indices), position)
                        player.prepare()
                    }
                    player.shuffleModeEnabled = shuffle
                    player.playWhenReady = playing
                }
                player.pause()
            }
            app.database.withTransaction {
                app.library.dao.upsertTracks(tracks)
                app.library.dao.refs(tracks.map { TrackFolder(it.uri, folder) })
            }
            main {
                player.setMediaItems(tracks.map(Track::mediaItem), 0, 2500)
                player.shuffleModeEnabled = false
                player.prepare()
            }
            val screen = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            activity = screen
            click(tracks.first().title, tab = true)
            eventually("expanded Now Playing") { textPresent("プレイヤーを閉じる") }
            val menuTarget = (48f * context.resources.displayMetrics.density).toInt()
            eventually("menu keeps a 48dp action target once the player has expanded") {
                val icon = nodes().firstOrNull { it.contentDescription?.toString() == "再生メニュー" && it.isVisibleToUser }
                val menu = generateSequence(icon) { it.parent }.firstOrNull { it.isClickable } ?: return@eventually false
                val menuBounds = android.graphics.Rect().also(menu::getBoundsInScreen)
                menuBounds.width() >= menuTarget && menuBounds.height() >= menuTarget
            }
            click("再生メニュー")
            eventually("menu shows the standby action") { textPresent("横置きスタンバイ") }
            assertTrue(instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            eventually("dismiss the menu while keeping Now Playing open") {
                !textPresent("横置きスタンバイ") && textPresent("プレイヤーを閉じる")
            }
            val playerCovers = tracks.map { "アルバムアート: ${it.title}" }.toSet()
            val heroMinHeight = (160f * context.resources.displayMetrics.density).toInt()
            tracks.forEachIndexed { index, track ->
                main { player.seekTo(index, 2500) }
                eventually("current artwork for ${track.title}") {
                    // The raw automation tree can also contain artwork from the dock and Home.
                    val covers = nodes().mapNotNull { node ->
                        val description = node.contentDescription?.toString()
                        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
                        description?.takeIf { it in playerCovers && node.isVisibleToUser && bounds.height() >= heroMinHeight }
                    }.distinct()
                    textPresent(track.title) && if (track.artwork == null) covers.isEmpty()
                    else covers == listOf("アルバムアート: ${track.title}")
                }
                if (track.title == "Navy" || track.title == "Porcelain") {
                    val expectedDarkIcons = track.title == "Porcelain"
                    eventually("status bar ink follows the ${track.title} artwork") {
                        var darkIcons = false
                        main {
                            darkIcons = WindowCompat.getInsetsController(screen.window, screen.window.decorView)
                                .isAppearanceLightStatusBars
                        }
                        darkIcons == expectedDarkIcons
                    }
                }
                screenshot("v027-artwork-${index + 1}-${track.title.lowercase().replace(' ', '-')}")
                if (track.title in listOf("Porcelain", "Charcoal", "Blue to coral")) {
                    val image = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
                    try {
                        val gutterX = (image.width * .975f).toInt()
                        val header = image.getPixel(gutterX, (image.height * .035f).toInt())
                        if (track.title == "Porcelain") {
                            assertTrue("The bright cover should reach the top without a dark band", Color.luminance(header) > .85f)
                        }
                        val minimumColorDifference = if (track.title == "Charcoal") 10 else 16
                        for (heightFraction in listOf(.82f, .965f)) {
                            val color = image.getPixel(gutterX, (image.height * heightFraction).toInt())
                            val channels = listOf(Color.red(color), Color.green(color), Color.blue(color))
                            assertTrue("${track.title} background lost its color at y=$heightFraction: $channels", channels.max() - channels.min() >= minimumColorDifference)
                            if (track.title == "Blue to coral") {
                                assertTrue("The header and controls should use different parts of the artwork", Color.blue(header) > Color.red(header) && Color.red(color) > Color.blue(color))
                            }
                        }
                    } finally {
                        image.recycle()
                    }
                }
                if (track.title == "Crimson Bloom") {
                    val image = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
                    try {
                        for (fraction in listOf(.70f, .82f, .94f)) {
                            // Sample beyond the title, timeline, and other controls.
                            for (edge in listOf(.02f, .98f)) {
                                val color = image.getPixel((image.width * edge).toInt(), (image.height * fraction).toInt())
                                assertTrue("Artwork red should reach x=$edge y=$fraction: ${Integer.toHexString(color)}",
                                    Color.red(color) >= 115 && Color.red(color) >= Color.green(color) + 40)
                            }
                        }
                    } finally {
                        image.recycle()
                    }
                }
            }
            main { listOf(1, 5, 3, 0).forEach { player.seekTo(it, 2500) } }
            eventually("latest artwork after successive track changes") {
                textPresent("アルバムアート: Navy") && !textPresent("アルバムアート: Porcelain")
            }
        } finally {
            main {
                restorePlayer?.invoke()
                activity?.finish()
                player.release()
            }
            app.database.withTransaction {
                app.library.dao.clearRefs(folder)
                tracks.forEach { track ->
                    app.database.openHelper.writableDatabase.execSQL("DELETE FROM tracks WHERE uri=?", arrayOf(track.uri))
                    app.database.openHelper.writableDatabase.execSQL("DELETE FROM audio_analysis WHERE uri=?", arrayOf(track.uri))
                }
            }
            app.settings.saveSnapshot(originalSnapshot)
            directory.deleteRecursively()
        }
    }

    @Test fun routesSeekThemesAndStandbyPreserveExistingData() = runBlocking {
        val originalPrefs = app.settings.preferences.first()
        val originalSound = app.settings.soundSettings.first()
        val originalSnapshot = app.settings.snapshot.first()
        val fixtureId = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "ui-fixture-$fixtureId").apply { mkdirs() }
        val fixtureFolder = "luma-ui-fixture:$fixtureId"
        val (_, baseTracks) = fixture(directory)
        val captureAlbumDock = InstrumentationRegistry.getArguments().getString("captureAlbumDock") == "true"
        val tracks = if (captureAlbumDock) baseTracks.mapIndexed { index, track ->
            track.copy(album = "Aurio QA Album ${index + 1}")
        } else baseTracks
        val top = tracks.last()
        var future: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
        var controller: MediaController? = null
        var activity: Activity? = null
        var queue = emptyList<MediaItem>()
        var index = 0
        var position = 0L
        var playing = false
        var repeat = Player.REPEAT_MODE_OFF
        var shuffle = false
        var orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        var queueCaptured = false
        try {
            main { future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync() }
            controller = future!!.get(15, TimeUnit.SECONDS)
            val player = controller!!
            main {
                queue = (0 until player.mediaItemCount).map(player::getMediaItemAt)
                index = player.currentMediaItemIndex.coerceAtLeast(0)
                position = player.currentPosition.coerceAtLeast(0)
                playing = player.isPlaying; repeat = player.repeatMode; shuffle = player.shuffleModeEnabled
                queueCaptured = true
                player.pause()
            }
            app.settings.text("theme", "light")
            app.settings.text("glassQuality", "BALANCED")
            app.settings.boolean("motion", false)
            app.settings.boolean("dim", false)
            app.settings.boolean("night", false)
            app.settings.boolean("awake", false)
            app.settings.saveSound(DspConfig())
            app.database.withTransaction {
                app.library.dao.upsertTracks(tracks)
                // No folder entity: automatic SAF rescans never try to enumerate this test-only reference.
                app.library.dao.refs(tracks.map { TrackFolder(it.uri, fixtureFolder) })
            }
            val fixtureQueue = tracks.takeLast(3).map(Track::mediaItem)
            main {
                player.setMediaItems(fixtureQueue, fixtureQueue.lastIndex, 0)
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.prepare()
                player.play()
            }
            activity = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            orientation = activity!!.requestedOrientation
            eventually("home navigation is visible") { tabSelected("ホーム") }
            screenshot("rev2-home")
            click("ライブラリ", tab = true)
            eventually("fixture library") {
                if (textPresent("確認してください")) runCatching { click("閉じる") }
                textPresent(top.title)
            }
            screenshot("01-library-light")
            val upcoming = tracks[tracks.lastIndex - 1]
            main { player.pause(); player.seekTo(1500) }
            eventually("the selected track is visible in the library") {
                val visible = nodes().filter { it.isVisibleToUser }
                val song = visible.firstOrNull { it.text?.toString() == upcoming.title } ?: return@eventually false
                val songBounds = android.graphics.Rect().also(song::getBoundsInScreen)
                val action = visible.filter { it.contentDescription?.toString() == "曲の操作" }.minByOrNull {
                    kotlin.math.abs(android.graphics.Rect().also(it::getBoundsInScreen).centerY() - songBounds.centerY())
                }
                generateSequence(action) { it.parent }.firstOrNull { it.isClickable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            click("次に再生")
            eventually("the library menu queues the song immediately after the paused track") {
                var matches = false
                main {
                    matches = player.mediaItemCount == fixtureQueue.size + 1 && !player.playWhenReady &&
                        player.currentMediaItem?.mediaId == top.uri && player.currentPosition == 1500L &&
                        player.getMediaItemAt(player.currentMediaItemIndex + 1).mediaId == upcoming.uri
                }
                matches
            }
            eventually("the queue confirmation clears the gesture area") {
                !textPresent(context.getString(R.string.feedback_play_next))
            }
            val windowView = activity.window.decorView
            if (InstrumentationRegistry.getArguments().getString("skipQuickShuffle") != "true") {
                val fullLibrary = app.library.tracks.first().map(Track::uri).toSet()
                eventually("glass shuffle control") { textPresent("全曲シャッフル") }
                val shuffleBounds = android.graphics.Rect()
                val sortBounds = android.graphics.Rect()
                val libraryControls = nodes()
                libraryControls.first { it.contentDescription?.toString() == "全曲シャッフル" }.getBoundsInScreen(shuffleBounds)
                libraryControls.first { it.contentDescription?.toString() == "曲の並べ替え" }.getBoundsInScreen(sortBounds)
                assertEquals("Shuffle shares the sort row", sortBounds.centerY(), shuffleBounds.centerY())
                val origin = IntArray(2).also(windowView::getLocationOnScreen)
                val x = (shuffleBounds.exactCenterX() - origin[0]) / windowView.width
                val y = (shuffleBounds.exactCenterY() - origin[1]) / windowView.height
                tap(activity, shuffleBounds)
                instrumentation.waitForIdleSync()
                assertFalse(textPresent("プレイヤーを閉じる"))
                main { assertFalse(player.shuffleModeEnabled) }
                if (InstrumentationRegistry.getArguments().getString("quickShuffleTapOnly") == "true") return@runBlocking
                swipe(activity, x, y, x - .18f, y, durationMs = 3_250)
                assertFalse(textPresent("プレイヤーを閉じる"))
                val holdHint = context.getString(R.string.shuffle_hold_hint)
                if (InstrumentationRegistry.getArguments().getString("captureHoldHint") == "true") {
                    // Capturing and inspecting a screen can extend the hold on a software-rendered emulator.
                    swipe(activity, x, y, x, y, durationMs = 950, frame = "v190-shuffle-hold", frameStep = 5) {
                        assertTrue("The instruction is visible while the shuffle control is pressed", textPresent(holdHint))
                    }
                    return@runBlocking
                }
                val releasedAfter = swipe(activity, x, y, x, y, durationMs = 950)
                assertTrue("The short test hold lasted $releasedAfter ms", releasedAfter < 3_000)
                eventually("releasing the shuffle control hides the instruction") { !textPresent(holdHint) }
                assertFalse("A hold released before three seconds must not start playback", textPresent("プレイヤーを閉じる"))
                main { assertFalse(player.shuffleModeEnabled) }
                click("全曲シャッフル")
                assertTrue(textPresent("全曲をシャッフルしますか？"))
                assertFalse(textPresent("プレイヤーを閉じる"))
                click("キャンセル")
                swipe(activity, x, y, x, y, durationMs = 3_600, frameStep = 9) {
                    main { assertTrue("Playback is requested before the finger is released", player.shuffleModeEnabled) }
                }
                eventually("Library Quick Shuffle starts the displayed song collection") {
                    var active = false
                    main {
                        active = player.isPlaying && player.shuffleModeEnabled &&
                            List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }.toSet() == fullLibrary
                    }
                    active && textPresent("プレイヤーを閉じる")
                }
                screenshot("v140-library-quick-playing")
                click("プレイヤーを閉じる")
            }
            main {
                player.shuffleModeEnabled = false
                player.setMediaItems(fixtureQueue, fixtureQueue.lastIndex, 0)
                player.prepare()
                player.play()
            }
            eventually("Original queue is ready for the navigation checks") {
                var playingFixture = false
                main { playingFixture = player.isPlaying && player.currentMediaItem?.mediaId == top.uri }
                playingFixture
            }
            val density = context.resources.displayMetrics
            fun dockBounds(label: String) = nodes().filter {
                it.isVisibleToUser && (it.text?.toString() == label || it.contentDescription?.toString() == label)
            }.map { android.graphics.Rect().also(it::getBoundsInScreen) }.maxByOrNull { it.centerY() }
            fun expandButtonBounds() = nodes().firstOrNull {
                it.isVisibleToUser && it.contentDescription?.toString() == "タブを表示"
            }?.let { label ->
                generateSequence(label) { it.parent }.firstOrNull { it.isClickable }
                    ?.let { android.graphics.Rect().also(it::getBoundsInScreen) }
            }
            val artLabel = "アルバムアート: ${top.title}"
            run {
                fun playBounds() = dockBounds("一時停止") ?: dockBounds("再生")
                fun assertDockProgressInset() {
                    eventually("playback progress sits inside the rounded chrome") {
                        val rail = dockBounds("再生の進み具合") ?: return@eventually false
                        val play = playBounds() ?: return@eventually false
                        rail.top > play.centerY() &&
                            rail.right <= density.widthPixels - (30 * density.density).toInt()
                    }
                }
                fun dockIsOneRow(): Boolean {
                    val button = expandButtonBounds() ?: return false
                    val play = playBounds() ?: return false
                    val artwork = dockBounds(artLabel) ?: return false
                    return kotlin.math.abs(button.centerY() - play.centerY()) < 5 * density.density &&
                        kotlin.math.abs(button.width() - 56 * density.density) < 2f &&
                        artwork.left > button.right && artwork.right <= play.left &&
                        artwork.width() >= (32 * density.density).toInt() &&
                        !tabSelected("ライブラリ") && dockBounds("プレイリスト") == null
                }
                withMotionRecording("recordDock", "540x1200", "dock", seconds = 24) {
                    swipe(activity, .53f, .60f, .53f, .32f)
                    try {
                        eventually("vertical scrolling leaves one navigation button next to the track") { dockIsOneRow() }
                    } catch (failure: AssertionError) {
                        screenshot("v193-compact-before-validation")
                        throw AssertionError("Compact bounds: button=${expandButtonBounds()}, " +
                            "cover=${dockBounds(artLabel)}, playback=${playBounds()}, density=${density.density}, " +
                            "library=${tabSelected("ライブラリ")}, playlist=${dockBounds("プレイリスト")}", failure)
                    }
                }
                assertDockProgressInset()
                screenshot("v054-compact-dock")
                val play = checkNotNull(playBounds())
                val x = (play.left - 18 * density.density) / activity.window.decorView.width
                val y = play.centerY().toFloat() / activity.window.decorView.height
                withMotionRecording("recordPlayer", "540x1200", "player") {
                    swipe(activity, x, y, x, y - .46f, 380, "v054-compact-artwork-morph")
                    eventually("compact dock opens the player") { textPresent("プレイヤーを閉じる") }
                    click("プレイヤーを閉じる")
                    eventually("player returns to the compact dock") { !textPresent("プレイヤーを閉じる") && dockIsOneRow() }
                }
                click("タブを表示")
                eventually("the round button reveals the tabs without switching pages") {
                    val tab = dockBounds("ライブラリ")
                    val playButton = playBounds()
                    tab != null && playButton != null && tab.centerY() - playButton.centerY() > 35 * density.density &&
                        expandButtonBounds() == null && dockBounds("プレイリスト") != null && textPresent("楽曲")
                }
                screenshot("v193-navigation-expanded")
                swipe(activity, .73f, .69f, .73f, .41f)
                eventually("compacting resumes on the next upward scroll") { dockIsOneRow() }
                swipe(activity, .73f, .42f, .73f, .70f)
                eventually("reverse scrolling expands the dock") {
                    val tab = dockBounds("ライブラリ")
                    val play = playBounds()
                    tab != null && play != null && tab.centerY() - play.centerY() > 35 * density.density
                }
                assertDockProgressInset()
                if (captureAlbumDock) {
                    click("アルバム")
                    eventually("synthetic albums are visible") { nodes().any { it.text?.startsWith("Aurio QA Album ") == true } }
                    swipe(activity, .69f, .72f, .69f, .34f)
                    eventually("albums also collapse the mini-player beside the tabs") { dockIsOneRow() }
                    assertDockProgressInset()
                    screenshot("v192-albums-compact")
                    click("楽曲")
                }
            }
            if (InstrumentationRegistry.getArguments().getString("craftedProofOnly") == "true") return@runBlocking
            eventually("the library is active before testing the final row") {
                textPresent("楽曲") && !textPresent("プレイヤーを閉じる")
            }
            val lastTrack = tracks.first()
            val lastRowIndex = app.library.tracks.first().size // The count and actions share item zero.
            val scrollToPosition = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id
            fun scrollToLibraryIndex(index: Int) = verticalScroller()?.performAction(scrollToPosition, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_ROW_INT, index)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_COLUMN_INT, 0)
            }) == true
            if (!scrollToLibraryIndex(lastRowIndex)) {
                for (page in 0 until 45) {
                    if (verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) != true) break
                    Thread.sleep(270)
                }
            }
            eventually("final library track is visible") { textPresent(lastTrack.title) }
            assertFalse("The shuffle icon scrolls with its row", textPresent("全曲シャッフル"))
            fun bounds(node: AccessibilityNodeInfo) = android.graphics.Rect().also(node::getBoundsInScreen)
            val bottomTrack = nodes().first { it.text?.toString() == lastTrack.title }
            val bottomMenu = nodes().filter { it.contentDescription?.toString() == "曲の操作" }
                .minByOrNull { kotlin.math.abs(bounds(it).centerY() - bounds(bottomTrack).centerY()) }
                ?: error("Final track overflow is not visible")
            val miniArt = nodes().filter { it.contentDescription?.toString() == "アルバムアート: ${top.title}" }
                .maxByOrNull { bounds(it).centerY() }
            if (miniArt != null) {
                val clearance = (10 * context.resources.displayMetrics.density).toInt()
                assertTrue("final row overflow sits above the mini player", bounds(bottomMenu).bottom <= bounds(miniArt).top - clearance)
            }
            screenshot("22-final-library-row")
            tap(activity, bounds(bottomMenu))
            eventually("final row menu actions are available") { textPresent("次に再生") }
            assertTrue(instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            eventually("final row menu is dismissed") { !textPresent("次に再生") && textPresent(lastTrack.title) }
            if (!scrollToLibraryIndex(0)) {
                for (page in 0 until 45) {
                    if (verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) != true) break
                    Thread.sleep(270)
                }
            }
            eventually("list returns to its first rows") {
                nodes().any { it.text?.toString() == top.title && bounds(it).centerY() < windowView.height / 2 }
            }
            assertTrue("library scroll dispatches", verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true)
            eventually("scrolling compacts the dock before dragging between tabs") { expandButtonBounds() != null }
            screenshot("02-library-scroll-glass")
            click("タブを表示")
            eventually("both dock tabs are visible before the drag") {
                expandButtonBounds() == null && tabSelected("ライブラリ") && dockBounds("検索") != null
            }

            frameStats(reset = true)
            val dockView = activity.window.decorView
            fun dragDockTab(from: String, to: String, frame: String? = null) {
                val source = checkNotNull(dockBounds(from)) { "Missing dock tab: $from" }
                val destination = checkNotNull(dockBounds(to)) { "Missing dock tab: $to" }
                val origin = IntArray(2).also(dockView::getLocationOnScreen)
                val y = (source.exactCenterY() - origin[1]) / dockView.height
                val fromX = (source.exactCenterX() - origin[0]) / dockView.width
                val toX = (destination.exactCenterX() - origin[0]) / dockView.width
                swipe(activity, fromX, y, toX, y, 500, frame)
            }
            dragDockTab("ライブラリ", "検索", "19-bottom-navigation-drag")
            eventually("dragging the bottom navigation moves to search") { tabSelected("検索") }
            // Changing pages expands the compact dock and moves all tab centers.
            Thread.sleep(700)
            dragDockTab("検索", "ライブラリ")
            eventually("dragging the bottom navigation back restores library") { tabSelected("ライブラリ") }
            swipe(activity, .82f, .51f, .17f, .51f, frame = "15-tab-drag")
            eventually("search tab settles after horizontal swipe") { tabSelected("検索") }
            eventually("search input") { nodes().any { it.isEditable } }
            val search = nodes().first { it.isEditable }
            assertTrue(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "星をつなぐ") }))
            Thread.sleep(500)
            screenshot("03-search")
            click("プレイリスト", tab = true)
            eventually("playlist route and selected tab") { textPresent("プレイリストを作成") && tabSelected("プレイリスト") }
            click("ライブラリ", tab = true)
            // The mini-player repeats the title even when its list row is off-screen.
            for(page in 0 until 8) { if (verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) != true) break; Thread.sleep(800) }
            eventually("recent fixtures") { textPresent(top.title) }
            // An incomplete, slow upward drag should return to the mini-player.
            val window = activity.window.decorView
            val miniTitle = nodes().filter { it.text?.toString() == top.title }.maxByOrNull {
                val bounds = android.graphics.Rect()
                it.getBoundsInScreen(bounds)
                bounds.centerY()
            } ?: error("Mini-player title not visible")
            val miniBounds = android.graphics.Rect()
            miniTitle.getBoundsInScreen(miniBounds)
            val miniX = miniBounds.centerX().toFloat() / window.width
            val miniY = miniBounds.centerY().toFloat() / window.height
            fun playingItem(id: String): Boolean {
                var matches = false
                main { matches = player.currentMediaItem?.mediaId == id && player.isPlaying }
                return matches
            }
            main { player.seekTo(7000) }
            swipe(activity, .29f, miniY, .57f, miniY, 320, "20-mini-previous-drag")
            eventually("right swipe goes to the previous item while Repeat ONE is on") {
                playingItem(fixtureQueue[1].mediaId) && tabSelected("ライブラリ")
            }
            swipe(activity, .52f, miniY, .22f, miniY, 300, cancel = true)
            Thread.sleep(480)
            assertTrue("cancelled horizontal swipe leaves playback on the current item", playingItem(fixtureQueue[1].mediaId))
            swipe(activity, .52f, miniY, .22f, miniY, 300, "21-mini-next-drag")
            eventually("left swipe moves exactly one item while Repeat ONE is on") {
                playingItem(top.uri) && tabSelected("ライブラリ")
            }
            Thread.sleep(650)
            swipe(activity, .52f, miniY, .22f, miniY, 280)
            Thread.sleep(450)
            assertTrue("no next item at the queue boundary", playingItem(top.uri))
            swipe(activity, miniX, miniY, miniX, miniY - .09f, 650, "16-player-drag-cancel")
            Thread.sleep(700)
            assertFalse("short drag restores collapsed mini-player", textPresent("プレイヤーを閉じる"))
            swipe(activity, miniX, miniY, miniX, miniY - .42f, 360, cancel = true)
            Thread.sleep(500)
            eventually("a system-cancelled drag restores the mini player") {
                !textPresent("プレイヤーを閉じる") && tabSelected("ライブラリ")
            }
            swipe(activity, miniX, miniY, miniX, miniY - .46f, 320)
            swipe(activity, .5f, .54f, .5f, .88f, 280)
            Thread.sleep(500)
            eventually("the moving player can be grabbed and reversed") {
                !textPresent("プレイヤーを閉じる") && tabSelected("ライブラリ")
            }
            swipe(activity, miniX, miniY, miniX, miniY - .48f, 450, "17-player-drag-open")
            eventually("player route") { textPresent("プレイヤーを閉じる") }
            eventually("fixture plays and advances") { var result = false; main { result = player.currentMediaItem?.mediaId == top.uri && player.isPlaying && player.currentPosition > 100 }; result }
            main { assertEquals(fixtureQueue.map { it.mediaId }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }) }
            main { player.repeatMode = Player.REPEAT_MODE_ONE; player.pause() }
            eventually("seek semantic") { textPresent("再生位置") }
            val seek = nodes().first { it.contentDescription?.toString() == "再生位置" }
            assertTrue("accessible seek dispatches", seek.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 5000f) }))
            eventually("seek changes actual player") { var result = false; main { result = player.currentPosition in 4500L..6000L }; result }
            click("シャッフル")
            main {
                assertTrue("shuffle action reaches MediaSession", player.shuffleModeEnabled)
                assertEquals(top.uri, player.currentMediaItem?.mediaId)
                assertTrue(player.currentPosition in 4500L..6000L)
                assertEquals(Player.REPEAT_MODE_ONE, player.repeatMode)
            }
            click("シャッフル")
            main { assertFalse(player.shuffleModeEnabled) }
            for (mode in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_ONE)) {
                click("リピート切替")
                main { assertEquals(mode, player.repeatMode) }
            }
            screenshot("04-player-light")
            click("再生メニュー")
            eventually("anchored player menu shows the standby action") { textPresent("横置きスタンバイ") }
            screenshot("v111-player-menu")
            assertTrue(instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            eventually("back dismisses the menu without closing the player") {
                !textPresent("横置きスタンバイ") && textPresent("プレイヤーを閉じる")
            }
            click("キュー")
            eventually("queue sheet") { textPresent("次はこちら") }
            screenshot("05-queue-glass")
            click("キュー")
            click("歌詞")
            eventually("lyrics panel") { textPresent("歌詞を編集") }
            screenshot("06-lyrics")
            click("歌詞")
            click("サウンド")
            eventually("sound route") { textPresent("Raffison Enhance") }
            click("Raffison Enhance")
            eventually("Enhance saves") { runBlocking { app.settings.soundSettings.first().mode == SoundMode.ENHANCE } }
            app.settings.saveSound(DspConfig(mode = SoundMode.ENHANCE, bands = listOf(-1f, 0f, 0f, .5f, 1f, 1.5f, 1f, .5f, 0f, -1f), preset = "カスタム"))
            main { player.play() }
            Thread.sleep(1000)
            screenshot("07-sound-status")
            val movedToEq=verticalScroller()?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id, Bundle().apply { putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_ROW_INT, 4); putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_COLUMN_INT, 0) }) == true
            if(!movedToEq)verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            Thread.sleep(700)
            screenshot("08-equalizer")
            repeat(6) { if (!textPresent("閉じる")) { verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD); Thread.sleep(300) } }
            click("閉じる")
            eventually("player returns") { textPresent("プレイヤーを閉じる") }
            swipe(activity, .035f, .22f, .035f, .70f, 450, "18-player-drag-close")
            eventually("player collapses to the selected tab") { !textPresent("プレイヤーを閉じる") && tabSelected("ライブラリ") }
            main {
                assertTrue("Playback continues as the sheet closes", player.isPlaying)
                assertEquals(top.uri, player.currentMediaItem?.mediaId)
                assertEquals(fixtureQueue.map { it.mediaId }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            }
            frameStats()
            click("設定")
            eventually("settings route") { textPresent("設定") }
            repeat(4) {
                if (!textPresent("出力先を切り替え")) {
                    verticalScroller()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    Thread.sleep(300)
                }
            }
            click("出力先を切り替え")
            eventually("output picker shows the observed route and available speaker") {
                textPresent("実際の出力先") && textPresent("自動") && textPresent("本体スピーカー")
            }
            screenshot("v120-audio-output")
            click("再生情報")
            eventually("output diagnostics expand") { textPresent("AudioTrack設定") }
            screenshot("v190-audio-diagnostics")
            click("閉じる")
            screenshot("09-settings-light")
            app.settings.text("theme", "dark")
            Thread.sleep(1000)
            screenshot("10-settings-dark")
            click(context.getString(R.string.settings_back))
            eventually("the settings back button returns to Library") {
                tabSelected("ライブラリ") && textPresent("楽曲")
            }
            screenshot("11-library-dark")
            click(top.title)
            screenshot("12-player-dark")
            main { activity!!.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            eventually("landscape") { context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
            Thread.sleep(700)
            screenshot("13-player-landscape")
            main {
                val standby = standbyController(activity!!)
                if (!standby.armed) standby.arm()
                driveStandbyOrientation(standby, 270)
            }
            eventually("standby route") { textPresent("スタンバイを終了") }
            screenshot("14-standby-landscape")
            withVinylRecording {
                exerciseVinylStandby(activity, player)
                InstrumentationRegistry.getArguments().getString("vinylSoakSeconds")
                    ?.toLongOrNull()?.let { soakVinylStandby(player, it) }
            }
            click("スタンバイを終了")
            main { assertNull(player.playerError) }
        } finally {
            if (queueCaptured) controller?.let { player -> main { player.pause() } }
            app.settings.saveSound(originalSound)
            Thread.sleep(200)
            if (queueCaptured) controller?.let { player -> main {
                player.pause()
                if (queue.isEmpty()) player.clearMediaItems() else { player.setMediaItems(queue, index.coerceIn(queue.indices), position); player.prepare() }
                player.repeatMode = repeat; player.shuffleModeEnabled = shuffle
                if (playing && queue.isNotEmpty()) player.play()
            } }
            app.settings.text("theme", originalPrefs.theme)
            app.settings.text("glassQuality", originalPrefs.glassQuality)
            app.settings.boolean("motion", originalPrefs.reducedMotion)
            app.settings.boolean("dim", originalPrefs.dimAfter)
            app.settings.boolean("night", originalPrefs.darkStandby)
            app.settings.boolean("awake", originalPrefs.keepAwake)
            activity?.let { a -> main { a.requestedOrientation = orientation; a.finish() } }
            app.database.withTransaction {
                app.library.dao.clearRefs(fixtureFolder)
                tracks.forEach { track ->
                    app.database.openHelper.writableDatabase.execSQL("DELETE FROM tracks WHERE uri=?", arrayOf(track.uri))
                    app.database.openHelper.writableDatabase.execSQL("DELETE FROM audio_analysis WHERE uri=?", arrayOf(track.uri))
                }
            }
            Thread.sleep(350)
            app.settings.saveSnapshot(originalSnapshot)
            future?.let { saved -> main { MediaController.releaseFuture(saved) } }
            // Exact UUID-owned private directory; never touch registered music folders.
            assertTrue(directory.name == "ui-fixture-$fixtureId" && directory.parentFile == context.filesDir)
            directory.deleteRecursively()
        }
    }

    @Test fun vinylStandbyUsesSharedSeekAndRestoresPortrait() = runBlocking {
        val originalSnapshot = app.settings.snapshot.first()
        val id = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "vinyl-fixture-$id").apply { mkdirs() }
        var activity: Activity? = null
        var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        var restorePlayer: (() -> Unit)? = null
        var future: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
        try {
            val fixtureTracks = fixture(directory, artworkMatrix = true).second
            val tracks = (fixtureTracks.take(2) + fixtureTracks.last()).map { it.copy(title = "Vinyl QA ${it.title}") }
            main { future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync() }
            val player = future!!.get(15, TimeUnit.SECONDS)
            main {
                val queue = (0 until player.mediaItemCount).map(player::getMediaItemAt)
                val index = player.currentMediaItemIndex.coerceAtLeast(0)
                val position = player.currentPosition.coerceAtLeast(0)
                val playing = player.playWhenReady
                val repeatMode = player.repeatMode
                val shuffle = player.shuffleModeEnabled
                restorePlayer = {
                    player.pause()
                    if (queue.isEmpty()) player.clearMediaItems() else {
                        player.setMediaItems(queue, index.coerceIn(queue.indices), position)
                        player.prepare()
                    }
                    player.repeatMode = repeatMode
                    player.shuffleModeEnabled = shuffle
                    player.playWhenReady = playing
                }
                player.pause()
                player.shuffleModeEnabled = false
                // Keep short fixtures from advancing while the slow emulator runs the manual controls.
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.setMediaItems(tracks.map(Track::mediaItem), 0, 5_000)
                player.prepare()
            }
            val screen = instrumentation.startActivitySync(Intent(context, AurioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            activity = screen
            originalOrientation = screen.requestedOrientation
            main { screen.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            val first = tracks.first()
            val second = tracks[1]
            val withoutCover = tracks.last()
            fun playingTrack(track: Track): Boolean {
                var playing = false
                main { playing = player.isPlaying && player.currentMediaItem?.mediaId == track.uri && player.currentPosition > 100 }
                return playing && textPresent(track.title)
            }
            click(first.title, tab = true)
            click("再生メニュー")
            click("横置きスタンバイ")
            val standby = standbyController(screen)
            main { player.play() }
            eventually("fixture plays before rotation") { playingTrack(first) }
            main {
                assertTrue("The player menu arms standby", standby.armed)
                driveStandbyOrientation(standby, 270)
            }
            eventually("standby opens in landscape while playback continues") {
                screen.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                    textPresent("スタンバイを終了") && playingTrack(first)
            }
            withVinylRecording {
                screenshot("v180-vinyl-playing")
                click("スタンバイメニュー")
                eventually("standby menu offers the sleep timer") { textPresent("スリープタイマー") }
                click("スリープタイマー")
                click("この曲の終了時")
                eventually("the timer is active without leaving standby") { textPresent("タイマーを解除") }
                screenshot("v192-vinyl-sleep-timer")
                click("タイマーを解除")
                eventually("the timer can be canceled from standby") { !textPresent("タイマーを解除") }
                instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                eventually("dismissing the timer returns to standby") { textPresent("レコード盤") }
                exerciseVinylStandby(screen, player)
                swipeVinylRecord(screen, forward = true)
                eventually("left swipe advances one track") { playingTrack(second) }
                Thread.sleep(650) // Let the arriving disc return to its touch position.
                swipeVinylRecord(screen, forward = false)
                eventually("right swipe goes back one track") { playingTrack(first) }
                click("次の曲")
                eventually("next track advances while the standby controls show it") { playingTrack(second) }
                screenshot("v180-vinyl-next")
                click("前の曲")
                eventually("previous track advances while the standby controls show it") { playingTrack(first) }
                main { player.repeatMode = Player.REPEAT_MODE_OFF; player.seekTo(19_550) }
                eventually("natural transition updates playback and the standby title") { playingTrack(second) }
                main { player.repeatMode = Player.REPEAT_MODE_ONE }
                repeat(10) { step ->
                    main { player.seekToDefaultPosition(step % 2) }
                    Thread.sleep(55)
                }
                eventually("only the most recent of ten quick skips remains on screen") {
                    playingTrack(second) && !textPresent(first.title) &&
                        nodes().count { it.isVisibleToUser && it.contentDescription?.toString() == "レコード盤" } == 1
                }
                main { player.seekToDefaultPosition(2) }
                eventually("the track without artwork still has a usable disc") {
                    playingTrack(withoutCover) && textPresent("レコード盤")
                }
                main {
                    player.seekToDefaultPosition(1)
                    driveStandbyOrientation(standby, 0)
                }
                eventually("portrait returns to the regular player and playback continues") {
                    screen.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT &&
                        textPresent("プレイヤーを閉じる") && !textPresent("レコード盤") && playingTrack(second)
                }
                main { assertNull(player.playerError) }
                screenshot("v180-vinyl-portrait")
            }
        } finally {
            main {
                activity?.let { screen ->
                    screen.requestedOrientation = originalOrientation
                    screen.finish()
                }
                restorePlayer?.invoke()
            }
            Thread.sleep(350)
            app.settings.saveSnapshot(originalSnapshot)
            future?.let { saved -> main { MediaController.releaseFuture(saved) } }
            assertTrue(directory.name == "vinyl-fixture-$id" && directory.parentFile == context.filesDir)
            directory.deleteRecursively()
        }
    }

    private fun standbyController(activity: Activity): StandbyController {
        val field = AurioActivity::class.java.getDeclaredField("standby").apply { isAccessible = true }
        return field.get(activity) as StandbyController
    }

    private fun driveStandbyOrientation(standby: StandbyController, angle: Int) {
        val field = StandbyController::class.java.getDeclaredField("sensor").apply { isAccessible = true }
        val sensor = field.get(standby) as OrientationEventListener
        sensor.onOrientationChanged(angle)
        sensor.disable() // Keep the physical sensor from overriding the angle supplied by the test.
    }

    private fun withVinylRecording(exercise: () -> Unit) = withMotionRecording("recordVinyl", "1200x540", "vinyl", exercise = exercise)

    private fun swipeVinylRecord(activity: Activity, forward: Boolean) {
        val disc = nodes().single { it.isVisibleToUser && it.contentDescription?.toString() == "レコード盤" }
        val bounds = android.graphics.Rect().also(disc::getBoundsInScreen)
        val view = activity.window.decorView
        val origin = IntArray(2).also(view::getLocationOnScreen)
        val left = (bounds.left - origin[0] + bounds.width() * .2f) / view.width
        val right = (bounds.left - origin[0] + bounds.width() * .8f) / view.width
        val y = (bounds.exactCenterY() - origin[1]) / view.height
        swipe(activity, if (forward) right else left, y, if (forward) left else right, y, 350)
    }

    private fun withMotionRecording(flag: String, videoSize: String, name: String, seconds: Int = 120, exercise: () -> Unit) {
        if (InstrumentationRegistry.getArguments().getString(flag) != "true") {
            exercise()
            return
        }
        instrumentation.uiAutomation.executeShellCommand(
            "screenrecord --time-limit $seconds --bit-rate 2000000 --size $videoSize /data/local/tmp/aurio-v190-$name.mp4",
        ).use {
            Thread.sleep(1_200)
            try {
                exercise()
            } finally {
                instrumentation.uiAutomation.executeShellCommand(
                    "pkill -INT -f '^screenrecord.*aurio-v190-$name[.]mp4$'",
                ).close()
            }
        }
    }

    private fun exerciseVinylStandby(activity: Activity, player: MediaController) {
        fun position(): Long {
            var result = 0L
            main { result = player.currentPosition }
            return result
        }
        val view = activity.window.decorView
        eventually("standby seek bar is ready") {
            nodes().any { node -> node.isVisibleToUser && node.contentDescription?.toString() == "再生位置" &&
                node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id } }
        }
        val visible = nodes().filter { it.isVisibleToUser }
        val disc = visible.single { it.contentDescription?.toString() == "レコード盤" }
        val seek = visible.single { it.contentDescription?.toString() == "再生位置" }
        val rect = android.graphics.Rect().also(disc::getBoundsInScreen)
        val seekBounds = android.graphics.Rect().also(seek::getBoundsInScreen)
        assertTrue("The record is to the left of the shared seek bar", rect.centerX() < seekBounds.centerX())
        val origin = IntArray(2).also(view::getLocationOnScreen)
        fun point(x: Float, y: Float) = Pair(
            (rect.left - origin[0] + x * rect.width()) / view.width,
            (rect.top - origin[1] + y * rect.height()) / view.height,
        )
        main { player.pause(); player.seekTo(5_000) }
        eventually("standby fixture is positioned") { position() in 4_950..5_050 }
        Thread.sleep(450)
        val before = position()
        for ((gesture, points) in listOf(
            "record rim" to (point(.10f, .54f) to point(.28f, .16f)),
            "tonearm" to (point(1.01f, .21f) to point(.69f, .49f)),
        )) {
            val (start, end) = points
            swipe(activity, start.first, start.second, end.first, end.second, 350)
            Thread.sleep(300)
            main { assertFalse("Dragging the $gesture leaves playback paused", player.playWhenReady) }
            assertEquals("Dragging the $gesture leaves playback position unchanged", before, position())
        }
        assertFalse("The tonearm has no accessibility action", textPresent("トーンアーム"))
        assertFalse("The record has no accessibility seek actions", disc.actionList.any { action ->
            action.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id ||
                action.label?.toString() in setOf("10秒戻す", "10秒進める")
        })
        val seekProgress = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 11_000f) }
        eventually("the shared seek bar dispatches seek") {
            nodes().firstOrNull { it.isVisibleToUser && it.contentDescription?.toString() == "再生位置" }
                ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, seekProgress) == true
        }
        eventually("the shared seek bar sets the actual player position") { position() in 10_950..11_050 }
        screenshot("v180-vinyl-seek")
        val middle = point(.5f, .5f)
        val touchTime = SystemClock.uptimeMillis()
        main {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(touchTime, SystemClock.uptimeMillis(), action, middle.first * view.width, middle.second * view.height, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        fun isPlaying(): Boolean {
            var result = false
            main { result = player.isPlaying }
            return result
        }
        eventually("disc tap toggles playback", condition = ::isPlaying)
        click("レコード盤")
        eventually("accessible disc action pauses playback") { !isPlaying() }
        click("レコード盤")
        eventually("accessible disc action resumes playback", condition = ::isPlaying)
    }

    private fun soakVinylStandby(player: MediaController, seconds: Long) {
        val start = SystemClock.elapsedRealtime()
        var nextSample = 0L
        var previous = -1L
        main { player.repeatMode = Player.REPEAT_MODE_ONE }
        while (SystemClock.elapsedRealtime() < start + seconds * 1000) {
            Thread.sleep(2000)
            main {
                assertTrue("Playback stays active during standby", player.isPlaying)
                assertNull(player.playerError)
                val position = player.currentPosition
                val duration = player.duration
                if (previous >= 0 && duration > 0) {
                    val advance = (position - previous + duration) % duration
                    assertTrue("Standby playback keeps advancing (advance=$advance)", advance in 150..12_000)
                }
                previous = position
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            if (elapsed >= nextSample) {
                val memory = android.os.Debug.MemoryInfo().apply { android.os.Debug.getMemoryInfo(this) }
                android.util.Log.i("AurioVinylSoak", "elapsedMs=$elapsed pssKb=${memory.totalPss}")
                nextSample += 60_000
            }
        }
    }
}
