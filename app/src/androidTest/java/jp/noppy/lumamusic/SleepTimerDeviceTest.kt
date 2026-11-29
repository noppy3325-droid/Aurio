package jp.noppy.lumamusic

import android.content.ComponentName
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.ListenableFuture
import jp.noppy.lumamusic.playback.PlaybackController
import jp.noppy.lumamusic.playback.PlaybackService
import jp.noppy.lumamusic.playback.SleepTimerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SleepTimerDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun serviceRetainsTheTimerAndPausesBeforeAnyAutomaticTransition() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val wave = createWave()
        val queue = List(2) { index ->
            MediaItem.Builder().setUri(Uri.fromFile(wave)).setMediaId("sleep-timer-$index").build()
        }
        lateinit var ui: PlaybackController
        lateinit var connection: ListenableFuture<MediaController>
        main {
            ui = PlaybackController(context, scope)
            connection = MediaController.Builder(
                context, SessionToken(context, ComponentName(context, PlaybackService::class.java)),
            ).buildAsync()
        }
        val player = connection.get(15, TimeUnit.SECONDS)
        var originalQueue = emptyList<MediaItem>()
        var originalIndex = 0
        var originalPosition = 0L
        var originalRepeat = Player.REPEAT_MODE_OFF
        var originalShuffle = false
        var originalPlayWhenReady = false
        var changedSession = false
        var automaticTransitions = 0
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    automaticTransitions++
                }
            }
        }
        try {
            await("PlaybackController connected") { ui.state.value.connected }
            assumeTrue(ui.sleepTimer.value == SleepTimerState.Off)
            main {
                originalQueue = List(player.mediaItemCount, player::getMediaItemAt)
                originalIndex = player.currentMediaItemIndex
                originalPosition = player.currentPosition
                originalRepeat = player.repeatMode
                originalShuffle = player.shuffleModeEnabled
                originalPlayWhenReady = player.playWhenReady
                changedSession = true
                player.pause()
                player.shuffleModeEnabled = false
                player.addListener(listener)
                ui.setSleepTimer(15)
            }
            await("Timed option reached the service") { ui.sleepTimer.value is SleepTimerState.Countdown }
            val firstTimer = ui.sleepTimer.value as SleepTimerState.Countdown
            main { ui.setSleepTimer(30) }
            await("Replacing the timer reports the new deadline") {
                val current = ui.sleepTimer.value as? SleepTimerState.Countdown
                current != null && current.deadlineElapsedMs > firstTimer.deadlineElapsedMs
            }
            val replacedTimer = ui.sleepTimer.value
            main {
                ui.close()
                ui = PlaybackController(context, scope)
            }
            await("A new UI controller sees the same service deadline") { ui.sleepTimer.value == replacedTimer }
            main { ui.cancelSleepTimer() }
            await("Cancel cleared the service timer") { ui.sleepTimer.value == SleepTimerState.Off }

            for ((index, repeatMode) in listOf(0 to Player.REPEAT_MODE_OFF, 0 to Player.REPEAT_MODE_ONE, 1 to Player.REPEAT_MODE_OFF)) {
                main {
                    player.repeatMode = repeatMode
                    player.setMediaItems(queue, index, 950)
                    player.prepare()
                }
                await("Boundary sample is ready") {
                    player.playbackState == Player.STATE_READY && ui.state.value.mediaId == queue[index].mediaId
                }
                main { ui.sleepAtEndOfTrack() }
                await("Track timer armed") { ui.sleepTimer.value == SleepTimerState.EndOfTrack }
                main { player.play() }
                await("Track timer expired on the last frames") {
                    ui.sleepTimer.value == SleepTimerState.Off && !player.playWhenReady && player.currentPosition >= 1400
                }
                main {
                    assertEquals(index, player.currentMediaItemIndex)
                    assertEquals(queue.map { it.mediaId }, List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId })
                    assertEquals(repeatMode, player.repeatMode)
                    assertEquals(0, automaticTransitions)
                }
            }

            main {
                player.setMediaItems(queue, 0, 0)
                player.prepare()
            }
            await("First track prepared for a skip") { ui.state.value.mediaId == queue.first().mediaId && ui.state.value.nextIndex == 1 }
            main { ui.sleepAtEndOfTrack() }
            await("Skip test timer armed") { ui.sleepTimer.value == SleepTimerState.EndOfTrack }
            main {
                player.play()
                assertTrue(ui.next())
            }
            await("A manual skip clears the timer and keeps playback running") {
                ui.sleepTimer.value == SleepTimerState.Off && player.isPlaying && player.currentMediaItemIndex == 1
            }
        } finally {
            main {
                if (changedSession) {
                    ui.cancelSleepTimer()
                    player.removeListener(listener)
                    player.pause()
                    if (originalQueue.isEmpty()) player.clearMediaItems()
                    else {
                        player.setMediaItems(originalQueue, originalIndex.coerceIn(originalQueue.indices), originalPosition)
                        player.prepare()
                    }
                    player.repeatMode = originalRepeat
                    player.shuffleModeEnabled = originalShuffle
                    player.playWhenReady = originalPlayWhenReady
                }
                ui.close()
                MediaController.releaseFuture(connection)
            }
            scope.cancel()
            wave.delete()
        }
    }

    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(40)
        }
        fail(message)
    }

    private fun createWave(): File {
        val dataSize = 48_000 * 2 * 3 / 2
        val wave = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        wave.put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(48_000).putInt(96_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(dataSize)
        return File.createTempFile("sleep-timer-", ".wav", context.cacheDir).apply { writeBytes(wave.array()) }
    }
}
