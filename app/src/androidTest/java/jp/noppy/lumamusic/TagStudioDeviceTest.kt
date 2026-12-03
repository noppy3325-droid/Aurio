package jp.noppy.lumamusic

import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Color
import android.content.ComponentName
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.noppy.lumamusic.core.LyricsDraft
import jp.noppy.lumamusic.core.editPlainText
import jp.noppy.lumamusic.core.parseLrc
import jp.noppy.lumamusic.data.LyricsDraftStore
import jp.noppy.lumamusic.data.TagArtworkEdit
import jp.noppy.lumamusic.data.TagRecovery
import jp.noppy.lumamusic.data.StudioSessions
import jp.noppy.lumamusic.playback.PlaybackController
import jp.noppy.lumamusic.playback.PlaybackService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/** Run against generated Aurio-Studio fixtures in a dedicated, writable library folder. */
@RunWith(AndroidJUnit4::class)
class TagStudioDeviceTest {
    @Test fun mp3TagsRoundTrip() = verify("mp3")
    @Test fun flacTagsRoundTrip() = verify("flac")
    @Test fun m4aTagsRoundTrip() = verify("m4a")
    @Test fun vorbisTagsRoundTrip() = verify("ogg")

    @Test fun tagEditsKeepTheQueueAndTheActiveTrackPosition() = runBlocking(Dispatchers.IO) {
        val (library, track) = fixture("flac")
        val (_, next) = fixture("m4a")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val (editor, future) = withContext(Dispatchers.Main) {
            PlaybackController(context, scope) to MediaController.Builder(
                context, SessionToken(context, ComponentName(context, PlaybackService::class.java)),
            ).buildAsync()
        }
        val player = future.get(20, TimeUnit.SECONDS)
        suspend fun awaitPlayer(predicate: () -> Boolean) = withTimeout(15_000) {
            while (!withContext(Dispatchers.Main) { predicate() }) delay(40)
        }

        val before = withContext(Dispatchers.Main) {
            Triple((0 until player.mediaItemCount).map(player::getMediaItemAt), player.currentMediaItemIndex, player.currentPosition)
        }
        val wasPlaying = withContext(Dispatchers.Main) { player.playWhenReady }
        val activeTags = library.tagStudio.read(Uri.parse(track.uri))
        val nextTags = library.tagStudio.read(Uri.parse(next.uri))
        try {
            withTimeout(20_000) { editor.state.first { it.connected } }
            withContext(Dispatchers.Main) { assertTrue(editor.play(listOf(track, next), shuffle = false)) }
            awaitPlayer { player.isPlaying && player.currentPosition >= 400 }

            val nextTitle = "Studio Check Upcoming Edit"
            library.saveTrackTags(next, nextTags, nextTags.values + (FieldKey.TITLE to nextTitle), TagArtworkEdit.Keep)
            awaitPlayer { player.isPlaying && player.getMediaItemAt(1).mediaMetadata.title == nextTitle }
            assertEquals(nextTitle, library.tagStudio.read(Uri.parse(next.uri)).values[FieldKey.TITLE])

            val activeTitle = "Studio Check Active Edit"
            val playbackPosition = withContext(Dispatchers.Main) { player.currentPosition }
            library.saveTrackTags(track, activeTags, activeTags.values + (FieldKey.TITLE to activeTitle), TagArtworkEdit.Keep)
            awaitPlayer { player.isPlaying && player.currentMediaItem?.mediaMetadata?.title == activeTitle }
            withContext(Dispatchers.Main) {
                assertTrue(player.currentPosition >= playbackPosition - 100)
                assertEquals(listOf(track.uri, next.uri), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
                player.pause()
            }
            awaitPlayer { !player.playWhenReady && !player.isPlaying }
            val pausedPosition = withContext(Dispatchers.Main) { player.currentPosition }
            library.saveTrackTags(track, library.tagStudio.read(Uri.parse(track.uri)), activeTags.values, TagArtworkEdit.Keep)
            awaitPlayer { player.playbackState == Player.STATE_READY && player.currentMediaItem?.mediaMetadata?.title == activeTags.values[FieldKey.TITLE] }
            withContext(Dispatchers.Main) {
                assertFalse(player.isPlaying)
                assertTrue(kotlin.math.abs(pausedPosition - player.currentPosition) <= 100L)
            }
        } finally {
            withContext(Dispatchers.Main) { player.pause(); player.clearMediaItems() }
            try {
                library.saveTrackTags(track, library.tagStudio.read(Uri.parse(track.uri)), activeTags.values, TagArtworkEdit.Keep)
                library.saveTrackTags(next, library.tagStudio.read(Uri.parse(next.uri)), nextTags.values, TagArtworkEdit.Keep)
            } finally {
                withContext(Dispatchers.Main) {
                    if (before.first.isNotEmpty()) {
                        player.setMediaItems(before.first, before.second.coerceIn(before.first.indices), before.third)
                        player.prepare()
                        if (wasPlaying) player.play()
                    }
                    editor.close()
                    MediaController.releaseFuture(future)
                    scope.cancel()
                }
            }
        }
    }

    @Test fun tagWriteInterruptedAfterReplacingFileCanReconcileAndEditAgain() = runBlocking(Dispatchers.IO) {
        val (library, track) = fixture("mp3")
        val uri = Uri.parse(track.uri)
        val store = library.tagStudio
        val before = store.read(uri)
        val title = if (before.values[FieldKey.TITLE] == "Studio Check Recovery A") {
            "Studio Check Recovery B"
        } else "Studio Check Recovery A"
        try {
            store.write(uri, before, before.values + (FieldKey.TITLE to title), TagArtworkEdit.Keep,
                publish = { _, _, _ -> throw SimulatedInterruption() })
            fail("Expected an interruption")
        } catch (_: SimulatedInterruption) {
            assertEquals(TagRecovery.RECONCILE, store.recovery(uri))
            library.recoverTrackTags(track, restore = false)
            assertEquals(title, library.dao.track(track.uri)?.title)
            val recovered = store.read(uri)
            library.saveTrackTags(track, recovered, before.values, TagArtworkEdit.Keep)
            assertEquals(before.values, store.read(uri).values)
        }
    }

    @Test fun sessionReopensWithTimestampsAndPendingExportForItsOriginalTrack() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = StudioSessions(context)
        val id = java.util.UUID.randomUUID().toString()
        val draft = LyricsDraft.fromText("[00:01.030]first\n[00:02.201]second", true)
            .editPlainText("First\nsecond").draft.copy(selected = 1)
        val lrc = draft.toLrc("Title", "Artist")
        try {
            first.update(id, "fixture") { it.copy(lyrics = draft, picker = "export", exportText = lrc) }
            val reopened = StudioSessions(context).read(id, "fixture")
            assertEquals(draft, reopened.lyrics)
            assertEquals(lrc, reopened.exportText)
            assertEquals("export", reopened.picker)
            assertTrue(runCatching { StudioSessions(context).read(id, "other-track") }.isFailure)
        } finally {
            first.clear(id)
        }
        assertNull(StudioSessions(context).read(id, "fixture").lyrics)
    }

    private class SimulatedInterruption : Error()

    @Test fun sidecarInterruptedBeforePublishRestoresOldLyricsOnRetry() = runBlocking(Dispatchers.IO) {
        val (library, track) = fixture("ogg")
        val first = "[00:01.234] original"
        val second = "[00:02.345] replacement"
        library.saveLyricsBesideTrack(track, first, overwrite = library.lyricsSidecarExists(track))
        try {
            library.saveLyricsBesideTrack(track, second, overwrite = true,
                expectedDigest = library.lyricsSidecarVersion(track), beforePublish = { throw SimulatedInterruption() })
            fail("Expected an interruption")
        } catch (_: SimulatedInterruption) {
            assertNotNull(library.sidecarRecovery(track))
            library.retryLyricsSidecar(track)
            library.retryLyricsSidecar(track)
            assertNull(library.sidecarRecovery(track))
            assertEquals(first, library.lyrics(track))
            val restored = Uri.parse(library.dao.track(track.uri)?.externalLyrics)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assertEquals(first, context.contentResolver.openInputStream(restored)?.bufferedReader()?.use { it.readText() })
        }
    }

    @Test fun sidecarWriteAndOverwriteRequireConfirmation() = runBlocking(Dispatchers.IO) {
        val (library, track) = fixture("ogg")
        val first = "[ti:Local test]\n[00:01.234] 一行目\n"
        val second = "[ti:Local test]\n[00:02.345] 第二行\n"
        library.saveLyricsBesideTrack(track, first, overwrite = library.lyricsSidecarExists(track))
        assertTrue(library.lyricsSidecarExists(track))
        assertEquals(first, library.lyrics(track))
        assertTrue(runCatching { library.saveLyricsBesideTrack(track, second, overwrite = false) }.isFailure)
        assertEquals(first, library.lyrics(track))
        library.saveLyricsBesideTrack(track, second, overwrite = true)
        val updated = library.dao.track(track.uri)!!
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val document = Uri.parse(updated.externalLyrics)
        assertEquals(second, context.contentResolver.openInputStream(document)?.bufferedReader()?.use { it.readText() })
        assertEquals(second, library.lyrics(updated))
    }

    @Test fun timingUsesMedia3PositionAndKeepsTheQueue() = runBlocking(Dispatchers.IO) {
        val (library, track) = fixture("flac")
        val (_, next) = fixture("m4a")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val (editor, future) = withContext(Dispatchers.Main) {
            PlaybackController(context, scope) to MediaController.Builder(
                context, SessionToken(context, ComponentName(context, PlaybackService::class.java)),
            ).buildAsync()
        }
        val player = future.get(20, TimeUnit.SECONDS)
        val before = withContext(Dispatchers.Main) {
            Triple((0 until player.mediaItemCount).map(player::getMediaItemAt), player.currentMediaItemIndex, player.currentPosition)
        }
        val wasPlaying = withContext(Dispatchers.Main) { player.playWhenReady }
        val drafts = LyricsDraftStore(context)
        val previousDraft = drafts.load(track.uri)
        try {
            withTimeout(20_000) { editor.state.first { it.connected } }
            withContext(Dispatchers.Main) { assertTrue(editor.play(listOf(track, next), shuffle = null)) }
            withTimeout(20_000) { editor.state.first { it.mediaId == track.uri && it.playing && it.position >= 200L } }
            val first = withContext(Dispatchers.Main) {
                assertNull(editor.editorPosition(next.uri, requirePlaying = true))
                requireNotNull(editor.editorPosition(track.uri, requirePlaying = true))
            }
            withContext(Dispatchers.Main) { assertTrue(editor.editorSeek(track.uri, 5000L)) }
            withTimeout(12_000) { editor.state.first { it.mediaId == track.uri && it.playing && it.position >= 4900L } }
            val second = withContext(Dispatchers.Main) { requireNotNull(editor.editorPosition(track.uri, requirePlaying = true)) }
            val draft = LyricsDraft.fromText("一行目\nSecond line ♪", lrc = false)
                .setTime(0, first, advance = true).setTime(1, second, advance = true)
            assertTrue(draft.issues(track.duration).isEmpty())
            drafts.save(track.uri, draft)
            assertEquals(draft, LyricsDraftStore(context).load(track.uri))
            val lrc = draft.toLrc(track.title, track.artist)
            assertEquals(draft.lines, LyricsDraft.fromText(lrc, lrc = true).lines)
            library.saveLyrics(track.uri, lrc)
            assertEquals(draft.lines, parseLrc(library.lyrics(track)))
            withContext(Dispatchers.Main) {
                assertEquals(listOf(track.uri, next.uri), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
                assertTrue(player.isPlaying)
            }
        } finally {
            if (previousDraft == null) drafts.delete(track.uri) else drafts.save(track.uri, previousDraft)
            withContext(Dispatchers.Main) {
                player.pause()
                if (before.first.isEmpty()) player.clearMediaItems() else {
                    player.setMediaItems(before.first, before.second.coerceIn(before.first.indices), before.third)
                    player.prepare()
                    if (wasPlaying) player.play()
                }
                editor.close()
                MediaController.releaseFuture(future)
                scope.cancel()
            }
        }
    }

    private fun verify(extension: String) = runBlocking(Dispatchers.IO) {
        val (library, track) = fixture(extension)
        val uri = Uri.parse(track.uri)
        val store = library.tagStudio
        assertTrue(store.canWrite(uri))
        val before = store.read(uri)
        assertTrue(before.values[FieldKey.TITLE]?.let { it == "Studio Fixture" || it.startsWith("Studio Check") } == true)
        val user = library.dao.userTrack(track.uri)
        val title = "Studio Check $extension 音♪ " + if (before.values[FieldKey.TITLE]?.endsWith("A") == true) "B" else "A"
        val edits = before.values + mapOf(
            FieldKey.TITLE to title, FieldKey.ARTIST to "Aurio QA・検証",
            FieldKey.ALBUM to "テスト & Test", FieldKey.LYRICS to "一行目\nSecond line ♪",
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = File.createTempFile("studio-cover-", ".jpg", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.rgb(31, 95, 141))
                image.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            } finally { bitmap.recycle() }
            library.saveTrackTags(track, before, edits, TagArtworkEdit.Replace(Uri.fromFile(image)))
        } finally { image.delete() }
        val after = store.read(uri)
        assertEquals(edits, after.values)
        assertNotEquals(before.sourceDigest, after.sourceDigest)
        val refreshed = library.dao.track(track.uri)!!
        assertEquals(title, refreshed.title)
        assertEquals(track.duration, refreshed.duration)
        assertEquals(edits[FieldKey.LYRICS], refreshed.embeddedLyrics)
        assertEquals(user, library.dao.userTrack(track.uri))
        assertNotNull(refreshed.artwork)
        library.saveTrackTags(refreshed, after, after.values, TagArtworkEdit.Remove)
        assertNull(library.dao.track(track.uri)?.artwork)
    }

    private suspend fun fixture(extension: String): Pair<jp.noppy.lumamusic.data.LibraryRepository, jp.noppy.lumamusic.data.Track> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fixtureFolder = InstrumentationRegistry.getArguments().getString("studioFixtureFolder")
        assumeTrue(!fixtureFolder.isNullOrBlank())
        val library = (instrumentation.targetContext.applicationContext as LumaApp).library
        val folder = library.dao.folderList().single { it.name == fixtureFolder }
        return library to library.dao.tracksInFolder(folder.uri).single {
            Uri.decode(it.uri).endsWith("/Aurio-Studio.$extension")
        }
    }
}
