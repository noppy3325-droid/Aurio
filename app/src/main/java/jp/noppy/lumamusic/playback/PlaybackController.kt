package jp.noppy.lumamusic.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.localizedText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class PlaybackUi(
    val connected: Boolean = false,
    val playing: Boolean = false,
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val artwork: String? = null,
    val position: Long = 0,
    val duration: Long = 0,
    val queue: List<MediaItem> = emptyList(),
    val index: Int = 0,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val shuffle: Boolean = false,
    val error: String? = null,
    val previousIndex: Int? = null,
    val nextIndex: Int? = null,
    val previousItem: MediaItem? = null,
    val nextItem: MediaItem? = null,
    val upcomingIndices: List<Int> = emptyList(),
    val canShuffle: Boolean = false,
    val canRepeat: Boolean = false,
    val canSeek: Boolean = false,
    val canEndCurrentTrack: Boolean = false,
    val mediaItemTransition: Long = 0,
    val previousTrackTransition: Boolean = false,
)

class PlaybackController(private val context: Context, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(PlaybackUi())
    val state = mutable.asStateFlow()
    private val mutableSleepTimer = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
    val sleepTimer = mutableSleepTimer.asStateFlow()
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private var controller: MediaController? = null
    private var closed = false
    private var poll: Job? = null
    private var lastQuickShuffleAt: Long? = null
    private var mediaItemTransition = 0L
    private var previousTrackTransition = false
    private data class PreviousSeek(val index: Int, val mediaId: String)
    private var previousSeek: PreviousSeek? = null
    private var future = connect()

    private fun connect() = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
        .setListener(object : MediaController.Listener {
            override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                if (!closed) mutableSleepTimer.value = extras.sleepTimerState()
            }

            override fun onDisconnected(controller: MediaController) {
                if (closed || this@PlaybackController.controller !== controller) return
                poll?.cancel()
                poll = null
                controller.removeListener(listener)
                this@PlaybackController.controller = null
                mutable.value = PlaybackUi(error = context.localizedText(R.string.playback_disconnected))
                mutableSleepTimer.value = SleepTimerState.Off
                scope.launch {
                    delay(350)
                    retryConnection()
                }
            }
        })
        .buildAsync()
    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val intendedPrevious = previousSeek
            previousSeek = null
            if (mediaItem == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
            val previous = mutable.value
            val index = controller?.currentMediaItemIndex
            val sameEntry = mediaItem.mediaId == previous.mediaId &&
                index == previous.index
            if (!sameEntry || reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                mediaItemTransition++
                previousTrackTransition = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
                    (intendedPrevious?.let { it.index == index && it.mediaId == mediaItem.mediaId } == true ||
                        (index == previous.previousIndex && index != previous.nextIndex))
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            update(refreshQueue = events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED))
        }
    }
    init {
        observeConnection(future)
    }

    private fun observeConnection(attempt: com.google.common.util.concurrent.ListenableFuture<MediaController>) {
        attempt.addListener({
            if (!closed && future === attempt) {
                runCatching { attempt.get() }.onSuccess {
                    controller = it
                    mutableSleepTimer.value = it.sessionExtras.sleepTimerState()
                    it.addListener(listener)
                    update(refreshQueue = true)
                }.onFailure {
                    mutable.value = PlaybackUi(error = context.localizedText(R.string.playback_connection_failed))
                }
            }
        }, mainExecutor)
    }

    internal fun retryConnection() {
        if (closed || controller?.isConnected == true || !future.isDone) return
        val previous = future
        future = connect()
        MediaController.releaseFuture(previous)
        observeConnection(future)
    }

    private fun update(refreshQueue: Boolean = false) {
        val player = controller ?: return
        if (!player.isConnected) {
            mutable.value = PlaybackUi(error = context.localizedText(R.string.playback_disconnected))
            return
        }
        val previous = mutable.value
        val hasTimeline = player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)
        val queue = if (refreshQueue && hasTimeline) {
            (0 until player.mediaItemCount).map(player::getMediaItemAt)
        } else if (hasTimeline) previous.queue else emptyList()
        val index = player.currentMediaItemIndex.coerceAtLeast(0)
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        val changedOrder = refreshQueue || previous.index != index || previous.shuffle != shuffle || previous.repeat != repeat
        val upcoming = when {
            queue.isEmpty() -> emptyList()
            changedOrder -> player.currentTimeline.upcomingOrder(index, repeat, shuffle)
            else -> previous.upcomingIndices
        }
        val previousIndex = player.neighborIndex(forward = false)?.takeIf { it in queue.indices }
        val nextIndex = player.neighborIndex(forward = true)?.takeIf { it in queue.indices }
        val media = player.currentMediaItem
        val metadata = player.mediaMetadata
        mutable.value = PlaybackUi(
            connected = true,
            playing = player.isPlaying,
            mediaId = media?.mediaId,
            title = metadata.title?.toString() ?: context.localizedText(R.string.playback_no_track),
            artist = metadata.artist?.toString().orEmpty(),
            artwork = metadata.artworkUri?.toString(),
            position = player.currentPosition.coerceAtLeast(0),
            duration = player.duration.coerceAtLeast(0),
            queue = queue,
            index = index,
            repeat = repeat,
            shuffle = shuffle,
            error = player.playerError?.localizedMessage,
            previousIndex = previousIndex,
            nextIndex = nextIndex,
            previousItem = previousIndex?.let(queue::get),
            nextItem = nextIndex?.let(queue::get),
            upcomingIndices = upcoming,
            canShuffle = queue.size > 1 && player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE),
            canRepeat = queue.isNotEmpty() && player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE),
            canSeek = player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) &&
                player.isCurrentMediaItemSeekable && player.duration > 0,
            canEndCurrentTrack = media != null && player.playbackState != Player.STATE_ENDED,
            mediaItemTransition = mediaItemTransition,
            previousTrackTransition = previousTrackTransition,
        )
        if (!player.isPlaying) {
            poll?.cancel()
            poll = null
        } else if (poll?.isActive != true) {
            poll = scope.launch {
                while (isActive) {
                    delay(350)
                    val position = player.currentPosition.coerceAtLeast(0)
                    mutable.value = mutable.value.copy(position = position)
                }
            }
        }
    }

    private fun connectedPlayer(): MediaController? = controller?.takeIf { it.isConnected }

    fun setSleepTimer(minutes: Int, onComplete: (Boolean) -> Unit = {}) {
        if (minutes !in sleepTimerMinutes) onComplete(false) else sendSleepTimerCommand(minutes, onComplete)
    }

    fun sleepAtEndOfTrack(onComplete: (Boolean) -> Unit = {}) = sendSleepTimerCommand(SLEEP_TIMER_END_OF_TRACK, onComplete)

    fun cancelSleepTimer(onComplete: (Boolean) -> Unit = {}) = sendSleepTimerCommand(SLEEP_TIMER_CANCEL, onComplete)

    private fun sendSleepTimerCommand(minutes: Int, onComplete: (Boolean) -> Unit) {
        val player = connectedPlayer()
        if (player == null || !player.availableSessionCommands.contains(sleepTimerCommand)) {
            onComplete(false)
            return
        }
        val args = Bundle().apply { putInt(SLEEP_TIMER_MINUTES, minutes) }
        val request = player.sendCustomCommand(sleepTimerCommand, args)
        request.addListener({
            if (!closed) {
                onComplete(runCatching { request.get().resultCode }.getOrNull() == SessionResult.RESULT_SUCCESS)
            }
        }, mainExecutor)
    }

    internal suspend fun saveForUpdate() {
        val pending = withContext(Dispatchers.Main.immediate) { future }
        val player = withContext(Dispatchers.IO) { pending.get(8, TimeUnit.SECONDS) }
        val request = withContext(Dispatchers.Main.immediate) {
            check(player.isConnected)
            check(player.availableSessionCommands.contains(saveForUpdateCommand))
            player.sendCustomCommand(saveForUpdateCommand, Bundle.EMPTY)
        }
        withContext(Dispatchers.IO) {
            check(request.get(8, TimeUnit.SECONDS).resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS)
        }
    }

    /** Reopening the current item from browsing is independent of the visible list's order. */
    fun playFromBrowse(tracks: List<Track>, index: Int): Boolean {
        val target = tracks.getOrNull(index) ?: return false
        val player = connectedPlayer() ?: return false
        if (player.currentMediaItem?.mediaId == target.uri && player.playbackState != Player.STATE_ENDED && player.playerError == null) return true
        return play(tracks, index)
    }

    fun play(tracks: List<Track>, index: Int = 0, shuffle: Boolean? = null): Boolean {
        val player = connectedPlayer() ?: return false
        if (tracks.isEmpty() || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) ||
            !player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) || !player.isCommandAvailable(Player.COMMAND_PREPARE)) return false
        player.setMediaItems(tracks.map(Track::mediaItem), index.coerceIn(tracks.indices), 0)
        if (shuffle != null && player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) player.shuffleModeEnabled = shuffle
        player.prepare()
        player.play()
        return true
    }

    internal fun quickShuffle(tracks: List<Track>, random: Random = Random.Default): Boolean {
        if (tracks.isEmpty()) return false
        val player = connectedPlayer() ?: return false
        if (tracks.size > 1 && !player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) return false
        val now = SystemClock.elapsedRealtime()
        // Multiple taps before the player opens should not replace the new queue again.
        if (lastQuickShuffleAt?.let { now - it < 350L } == true) return true
        if (!play(tracks, random.nextInt(tracks.size), shuffle = tracks.size > 1)) return false
        // Queue construction can take longer than the tap guard for a large library.
        lastQuickShuffleAt = SystemClock.elapsedRealtime()
        return true
    }

    fun toggle() {
        val player = connectedPlayer() ?: return
        if (!player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) return
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED && !player.shuffleModeEnabled &&
                player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) {
                player.seekToDefaultPosition()
            }
            prepareIfIdle(player)
            player.play()
        }
    }

    fun next(expected: PlaybackUi? = null): Boolean = navigate(forward = true, expected)
    fun previousItem(expected: PlaybackUi? = null): Boolean = navigate(forward = false, expected)
    fun previous(): Boolean = previousItem()

    private fun navigate(forward: Boolean, expected: PlaybackUi?): Boolean {
        val player = connectedPlayer() ?: return false
        val target = player.neighborIndex(forward) ?: return false
        val previousRequest = if (forward) null else PreviousSeek(target, player.getMediaItemAt(target).mediaId)
        if (expected != null) {
            val expectedIndex = if (forward) expected.nextIndex else expected.previousIndex
            val expectedItem = (if (forward) expected.nextItem else expected.previousItem) ?: return false
            if (player.currentMediaItemIndex != expected.index || player.currentMediaItem?.mediaId != expected.mediaId ||
                target != expectedIndex || expectedItem != player.getMediaItemAt(target)) return false
            if (!player.availableSessionCommands.contains(anchoredSkipCommand)) return false
            val anchor = SkipAnchor(expected.index, expected.mediaId ?: return false, target, expectedItem.mediaId)
            previousSeek = previousRequest
            val result = player.sendCustomCommand(anchoredSkipCommand, anchor.arguments(forward))
            if (previousRequest != null) result.addListener({
                val accepted = runCatching { result.get().resultCode == SessionResult.RESULT_SUCCESS }.getOrDefault(false)
                if (!accepted && previousSeek === previousRequest) previousSeek = null
            }, mainExecutor)
            return true
        }
        previousSeek = previousRequest
        if (forward) player.seekToNextMediaItem() else player.seekToPreviousMediaItem()
        return true
    }

    fun seek(position: Long) {
        val current = mutable.value
        seek(position, current.mediaId, current.index)
    }

    internal fun editorPosition(uri: String, requirePlaying: Boolean = false): Long? = connectedPlayer()
        ?.takeIf { it.currentMediaItem?.mediaId == uri && it.duration > 0 && (!requirePlaying || it.isPlaying) }
        ?.currentPosition

    internal fun editorSeek(uri: String, position: Long): Boolean {
        val player = connectedPlayer() ?: return false
        return seek(position, uri, player.currentMediaItemIndex)
    }

    internal fun toggleEditorTrack(uri: String) {
        if (connectedPlayer()?.currentMediaItem?.mediaId == uri) toggle()
    }

    internal fun returnToEditorTrack(track: Track): Boolean {
        val player = connectedPlayer() ?: return false
        if (player.currentMediaItem?.mediaId == track.uri) return true
        if (player.mediaItemCount == 0) return play(listOf(track))
        val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == track.uri }
            ?: return false
        return skip(index)
    }

    internal fun editorTrackIsQueued(uri: String): Boolean? {
        val player = connectedPlayer()?.takeIf { it.isCommandAvailable(Player.COMMAND_GET_TIMELINE) } ?: return null
        return (0 until player.mediaItemCount).any { player.getMediaItemAt(it).mediaId == uri }
    }

    fun seek(position: Long, expectedMediaId: String?, expectedIndex: Int): Boolean {
        val player = connectedPlayer() ?: return false
        if (!player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) ||
            !player.isCurrentMediaItemSeekable || player.duration <= 0 ||
            player.currentMediaItem?.mediaId != expectedMediaId || player.currentMediaItemIndex != expectedIndex
        ) return false
        player.seekTo(position.coerceIn(0, player.duration))
        return true
    }

    fun skip(index: Int, expected: MediaItem? = null): Boolean {
        val player = connectedPlayer() ?: return false
        if (!player.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM) || index !in 0 until player.mediaItemCount) return false
        if (expected != null && expected != player.getMediaItemAt(index)) return false
        player.seekToDefaultPosition(index)
        prepareIfIdle(player)
        return true
    }

    private fun prepareIfIdle(player: Player) {
        if (player.playbackState == Player.STATE_IDLE && player.isCommandAvailable(Player.COMMAND_PREPARE)) player.prepare()
    }

    fun shuffle() {
        val player = connectedPlayer() ?: return
        if (player.mediaItemCount > 1 && player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE)) {
            player.shuffleModeEnabled = !player.shuffleModeEnabled
        }
    }

    fun repeat() {
        val player = connectedPlayer() ?: return
        if (player.mediaItemCount > 0 && player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE)) {
            player.repeatMode = nextRepeatMode(player.repeatMode)
        }
    }

    fun enqueue(track: Track, next: Boolean, onComplete: (Boolean) -> Unit = {}) {
        val player = connectedPlayer()
        if (player == null || !player.availableSessionCommands.contains(addQueueItemCommand)) {
            onComplete(false)
            return
        }
        val arguments = Bundle().apply {
            putString(QUEUE_ITEM_URI, track.uri)
            putBoolean(QUEUE_PLAY_NEXT, next)
        }
        val request = player.sendCustomCommand(addQueueItemCommand, arguments)
        request.addListener({
            if (!closed) {
                onComplete(runCatching { request.get().resultCode }.getOrNull() == SessionResult.RESULT_SUCCESS)
            }
        }, mainExecutor)
    }

    fun remove(index: Int) {
        val player = connectedPlayer() ?: return
        if (player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) && index in 0 until player.mediaItemCount) {
            player.removeMediaItem(index)
        }
    }

    fun move(from: Int, to: Int) {
        val player = connectedPlayer() ?: return
        val indices = 0 until player.mediaItemCount
        if (player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) && from in indices && to in indices && from != to) {
            player.moveMediaItem(from, to)
        }
    }

    fun pause() {
        val player = connectedPlayer() ?: return
        if (player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) player.pause()
    }

    fun close() {
        closed = true
        poll?.cancel()
        controller?.removeListener(listener)
        controller = null
        MediaController.releaseFuture(future)
    }
}

internal fun Player.neighborIndex(forward: Boolean): Int? {
    val command = if (forward) Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM else Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
    if (!isCommandAvailable(command)) return null
    val target = if (forward) nextMediaItemIndex else previousMediaItemIndex
    return target.takeIf { it in 0 until mediaItemCount && it != currentMediaItemIndex }
}
