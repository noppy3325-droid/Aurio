package jp.noppy.lumamusic.playback

import jp.noppy.lumamusic.data.PlaybackSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCheckpointsTest {
    @Test fun slowWriteDoesNotBlockCallerOrAllowLaterSaveToOvertakeIt() = runBlocking {
        val firstWrite = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val saved = mutableListOf<Long>()
        val checkpoints = PlaybackCheckpoints {
            if (it.position == 1L) {
                firstWrite.complete(Unit)
                release.await()
            }
            saved += it.position
        }
        try {
            checkpoints.enqueue(PlaybackSnapshot(listOf("track"), position = 1))
            withTimeout(3000) { firstWrite.await() }
            val next = checkpoints.submit(PlaybackSnapshot(listOf("track"), position = 2))
            val nextServiceRestore = checkpoints.submit()
            assertFalse(next.isCompleted)
            assertFalse(nextServiceRestore.isCompleted)
            release.complete(Unit)
            assertTrue(withTimeout(3000) { nextServiceRestore.await() })
            assertTrue(next.await())
            assertEquals(listOf(1L, 2L), saved)
        } finally {
            release.complete(Unit)
        }
    }
}
