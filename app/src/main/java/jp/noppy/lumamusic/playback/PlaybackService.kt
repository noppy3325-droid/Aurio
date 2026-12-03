@file:Suppress("DEPRECATION")
package jp.noppy.lumamusic.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.audio.*
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.session.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import jp.noppy.lumamusic.LumaApp
import jp.noppy.lumamusic.AurioActivity
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.PcmSpec
import jp.noppy.lumamusic.core.SmartShuffleCheckpoint
import jp.noppy.lumamusic.core.dsp.SoundMode
import jp.noppy.lumamusic.audio.*
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import jp.noppy.lumamusic.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var transport: SessionQueuePlayer
    private lateinit var shuffle: PlaybackShuffle
    private var session: MediaSession? = null
    private val app get() = application as LumaApp
    private var restored = false
    private var retryUsed = false
    private val disconnecting = AtomicBoolean(false)
    private var skipResumeBlocked = false
    private val dsp = LumaAudioProcessor()
    private val analysis by lazy { AnalysisRepository(this, app.library.dao) }
    private var analysisJob: Job? = null
    private var libraryIndex: Map<String, Track> = emptyMap()
    private var lastScheduledSnapshot: PlaybackSnapshot? = null
    private val queueEdits = Mutex()
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val fixedStreamVolume by lazy { audioManager?.isVolumeFixed == true }
    private var listening: ListeningSession? = null
    private var historyGeneration = 0L
    private val sleepTimer = SleepTimer(SystemClock::elapsedRealtime)
    private var sleepDeadlineJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        app.launchMotion.enter(fromLauncher = false, restored = false)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(R.drawable.raffison_notification)
            },
        )
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
                val provider = DefaultAudioSink.AudioTrackProvider { config, attributes, sessionId, trackContext ->
                    app.output.configure(PcmSpec(config.sampleRate, Integer.bitCount(config.channelConfig), config.encoding), config.channelConfig)
                    try {
                        DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, sessionId, trackContext).also(app.output::observe)
                    } catch (e: RuntimeException) {
                        app.output.fallback(R.string.audio_output_usb_start_fallback)
                        DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, sessionId, trackContext).also(app.output::observe)
                    }
                }
                // Keep a shared PCM path for Direct and Enhance. The Media3 float-output
                // and offload paths can skip custom processors.
                return DefaultAudioSink.Builder().setAudioTrackProvider(provider)
                    .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                    .setAudioOffloadSupportProvider { _, _ -> AudioOffloadSupport.DEFAULT_UNSUPPORTED }
                    .setEnableFloatOutput(false).setAudioProcessors(arrayOf(dsp)).build()
            }
        }.setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(app.playbackFiles.wrap(DefaultDataSource.Factory(this))))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        app.playbackFiles.releasePlayback = ::releaseFileForTagWrite
        app.output.start(
            onDisconnect = {
                disconnecting.set(true)
                player.pause()
                save()
            },
            applyPreferred = player::setPreferredAudioDevice,
        )
        shuffle = PlaybackShuffle(player)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setAudioOffloadPreferences(
            TrackSelectionParameters.AudioOffloadPreferences.Builder().setAudioOffloadMode(
                TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED).build()).build()
        // Remain conservative before asynchronous preferences arrive.
        app.output.processingIsUnchanged(false)
        val activity = PendingIntent.getActivity(this, 0, Intent(this, AurioActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        transport = SessionQueuePlayer(
            player, shuffle::beforePlay, ::clearTrackSleepTimer,
        ) { !skipResumeBlocked && !disconnecting.get() }
        session = MediaSession.Builder(this, transport)
            .setSessionActivity(activity)
            .setCallback(SessionCallbacks())
            .build()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                android.util.Log.w("LumaAudioHealth", "underrun bytes=$bufferSize bufferMs=$bufferSizeMs feedGapMs=$elapsedSinceLastFeedMs")
            }
            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
                app.output.noteSource(PcmSpec(format.sampleRate, format.channelCount, format.pcmEncoding))
                readGainMetadata(format.metadata)
            }
        })
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                checkSleepDeadline()
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) {
                    completeTrackSleepTimer(naturalEnd = true)
                }
                val transportChanged = events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                )
                if (transportChanged || events.contains(Player.EVENT_TIMELINE_CHANGED)) shuffle.update()
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_VOLUME_CHANGED, Player.EVENT_TIMELINE_CHANGED
                    )
                ) sampleListening()
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) refreshQueueMetadata()
                if (transportChanged || events.containsAny(Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) save()
                else if (events.contains(Player.EVENT_TIMELINE_CHANGED)) save(queueOnly = true)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                resetListeningAfterClear()
                val current = listening ?: return
                if (oldPosition.mediaItem?.mediaId != current.trackUri) return
                val now = System.currentTimeMillis()
                val naturalEnd = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                val replaced = oldPosition.mediaItemIndex != newPosition.mediaItemIndex ||
                    oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId ||
                    reason == Player.DISCONTINUITY_REASON_REMOVE
                app.playbackHistory.record(current.sample(
                    SystemClock.elapsedRealtime(), oldPosition.positionMs, now, false, 1f,
                    isOutputEnabled = isMediaStreamAudible(),
                ))
                if (naturalEnd || replaced) {
                    app.playbackHistory.record(current.finish(now, naturalEnd))
                    listening = null
                } else {
                    current.seek(newPosition.positionMs, oldPosition.positionMs)
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                    Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> clearTrackSleepTimer()
                    // The renderer normally pauses first. Cover a transition already in flight when armed.
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> completeTrackSleepTimer(naturalEnd = false)
                }
                retryUsed = false
                app.output.newSource()
                DspRuntime.source(mediaItem?.mediaId)
                loadAnalysis()
            }
            override fun onMetadata(metadata: Metadata) { readGainMetadata(metadata) }
            override fun onVolumeChanged(volume: Float) = updateProcessing()
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = updateProcessing()
            override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = updateProcessing()
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    completeTrackSleepTimer(naturalEnd = true)
                }
                if (playWhenReady) {
                    disconnecting.set(false)
                    skipResumeBlocked = false
                } else if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                ) {
                    skipResumeBlocked = true
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val wasMixer = app.output.state.value.mixerApplied
                if (wasMixer && !retryUsed && !disconnecting.get()) {
                    retryUsed = true
                    app.output.fallback(R.string.audio_output_usb_retry_fallback)
                    player.prepare()
                }
            }
        })
        scope.launch { restorePlayback() }
        scope.launch { app.settings.preferences.collect { app.output.mode(it.mode) } }
        scope.launch {
            app.settings.soundSettings
                .onEach {
                    DspRuntime.settings(it)
                    updateProcessing()
                }
                .distinctUntilChangedBy { it.analysisNormalizationMode }
                .collect { loadAnalysis() }
        }
        scope.launch { DspRuntime.state.collect { updateProcessing() } }
        scope.launch {
            app.library.tracks.conflate().collect { tracks ->
                libraryIndex = withContext(Dispatchers.Default) { tracks.associateBy { it.uri } }
                refreshQueueMetadata()
            }
        }
        scope.launch { while (isActive) { delay(5000); save() } }
        scope.launch {
            while (isActive) {
                delay(1000)
                // Handler delays use uptime. Recheck elapsed time after device sleep.
                checkSleepDeadline()
                sampleListening()
            }
        }
    }

    private fun setSleepTimer(minutes: Int): SessionResult {
        val previous = sleepTimer.state
        when (minutes) {
            SLEEP_TIMER_CANCEL -> sleepTimer.clear()
            SLEEP_TIMER_END_OF_TRACK -> {
                if (player.currentMediaItem == null || player.playbackState == Player.STATE_ENDED) {
                    return SessionResult(SessionError.ERROR_INVALID_STATE)
                }
                sleepTimer.startEndOfTrack()
            }
            else -> if (sleepTimer.startCountdown(minutes) == null) return SessionResult(SessionError.ERROR_BAD_VALUE)
        }
        updateSleepTimer(previous)
        return SessionResult(SessionResult.RESULT_SUCCESS)
    }

    private fun updateSleepTimer(previous: SleepTimerState) {
        val state = sleepTimer.state
        val endOfTrack = state == SleepTimerState.EndOfTrack
        if ((previous == SleepTimerState.EndOfTrack) != endOfTrack) {
            // Arm the playback thread before the boundary, including when Repeat One is active.
            player.setPauseAtEndOfMediaItems(endOfTrack)
        }
        sleepDeadlineJob?.cancel()
        sleepDeadlineJob = (state as? SleepTimerState.Countdown)?.let { countdown ->
            scope.launch {
                delay(countdown.remainingMs(SystemClock.elapsedRealtime()))
                checkSleepDeadline(countdown)
            }
        }
        session?.setSessionExtras(state.sessionExtras())
    }

    private fun checkSleepDeadline(countdown: SleepTimerState.Countdown? = sleepTimer.state as? SleepTimerState.Countdown) {
        if (countdown != null && sleepTimer.expire(countdown)) pauseForSleepTimer(countdown)
    }

    private fun clearTrackSleepTimer() {
        if (sleepTimer.clearEndOfTrack()) updateSleepTimer(SleepTimerState.EndOfTrack)
    }

    private fun completeTrackSleepTimer(naturalEnd: Boolean) {
        if (!sleepTimer.clearEndOfTrack()) return
        pauseForSleepTimer(SleepTimerState.EndOfTrack)
        if (naturalEnd) sampleListening(naturalEnd = true)
    }

    private fun pauseForSleepTimer(previous: SleepTimerState) {
        skipResumeBlocked = true
        if (player.playWhenReady) player.pause()
        updateSleepTimer(previous)
    }

    private fun resetListeningAfterClear() {
        val generation = app.playbackHistory.generation.value
        if (generation != historyGeneration) {
            listening = null
            historyGeneration = generation
        }
    }

    private fun isMediaStreamAudible(): Boolean {
        val audio = audioManager ?: return true
        return fixedStreamVolume || (!audio.isStreamMute(AudioManager.STREAM_MUSIC) &&
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0)
    }

    private fun sampleListening(releasing: Boolean = false, naturalEnd: Boolean = false) {
        resetListeningAfterClear()
        val now = System.currentTimeMillis()
        val uri = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() }
        val audible = player.isPlaying && player.volume > 0f
        if (listening?.trackUri != uri) {
            app.playbackHistory.record(listening?.finish(now, naturalEnd = false))
            listening = null
        }
        if (listening == null && uri != null && audible && !releasing) {
            listening = ListeningSession(uri, player.currentPosition, player.duration)
        }
        val current = listening ?: return
        if (player.duration > 0) current.durationMs = player.duration
        app.playbackHistory.record(current.sample(
            SystemClock.elapsedRealtime(), player.currentPosition, now, audible, player.playbackParameters.speed,
            isOutputEnabled = isMediaStreamAudible(),
        ))
        val ended = naturalEnd || player.playbackState == Player.STATE_ENDED
        if (ended || releasing) {
            app.playbackHistory.record(current.finish(now, naturalEnd = ended))
            listening = null
        }
    }

    private inner class SessionCallbacks : MediaSession.Callback {
        private fun isOwnController(controller: MediaSession.ControllerInfo): Boolean =
            controller.uid == Process.myUid() && controller.packageName == packageName

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (!isOwnController(controller)) return super.onConnect(session, controller)
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(addQueueItemCommand).add(anchoredSkipCommand).add(saveForUpdateCommand).add(sleepTimerCommand).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val action = customCommand.customAction
            if (action != addQueueItemCommand.customAction && action != anchoredSkipCommand.customAction &&
                action != saveForUpdateCommand.customAction && action != sleepTimerCommand.customAction
            ) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }
            if (!isOwnController(controller)) return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            if (action == sleepTimerCommand.customAction) {
                return Futures.immediateFuture(setSleepTimer(args.getInt(SLEEP_TIMER_MINUTES, Int.MIN_VALUE)))
            }
            if (action == saveForUpdateCommand.customAction) {
                if (!restored && player.mediaItemCount == 0) {
                    // Until restore finishes, the saved snapshot is the authoritative queue.
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                val checkpoint = app.playbackCheckpoints.submit(snapshot())
                val saved = SettableFuture.create<SessionResult>()
                val job = scope.launch {
                    try {
                        val result = if (checkpoint.await()) SessionResult.RESULT_SUCCESS else SessionError.ERROR_IO
                        saved.set(SessionResult(result))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        saved.set(SessionResult(SessionError.ERROR_IO))
                    }
                }
                job.invokeOnCompletion { if (!saved.isDone) saved.cancel(false) }
                return saved
            }
            if (action == anchoredSkipCommand.customAction) {
                val anchor = SkipAnchor.read(args)
                val moved = anchor != null && transport.navigate(args.getBoolean("forward"), anchor)
                return Futures.immediateFuture(SessionResult(if (moved) SessionResult.RESULT_SUCCESS else SessionError.ERROR_BAD_VALUE))
            }
            val uri = args.getString(QUEUE_ITEM_URI)
                ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
            val playNext = args.getBoolean(QUEUE_PLAY_NEXT)
            val result = SettableFuture.create<SessionResult>()
            val job = scope.launch {
                try {
                    val response = queueEdits.withLock {
                        val track = withContext(Dispatchers.IO) { app.library.dao.track(uri)?.takeIf(::isReadable) }
                        if (track == null) SessionResult(SessionError.ERROR_IO) else insertIntoQueue(track, playNext)
                    }
                    result.set(response)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("LumaPlayback", "Queue insertion failed", error)
                    result.set(SessionResult(SessionError.ERROR_IO))
                }
            }
            job.invokeOnCompletion { if (!result.isDone) result.cancel(false) }
            return result
        }
    }

    private fun isReadable(track: Track): Boolean = runCatching {
        contentResolver.openFileDescriptor(Uri.parse(track.uri), "r")?.use { true } == true
    }.getOrDefault(false)

    private fun insertIntoQueue(track: Track, playNext: Boolean): SessionResult {
        val count = player.mediaItemCount
        val current = player.currentMediaItemIndex.takeIf { it in 0 until count }
        val insertAfter = current.takeIf { playNext }
        val insertionIndex = insertAfter?.plus(1) ?: count
        val order = if (player.shuffleModeEnabled) player.currentTimeline.shuffledOrder() else null
        if (order != null && !order.isWindowPermutation(count)) return SessionResult(SessionError.ERROR_INVALID_STATE)
        player.addMediaItem(insertionIndex, track.mediaItem())
        if (order != null) {
            player.setShuffleOrder(DefaultShuffleOrder(order.afterQueueInsertion(insertionIndex, insertAfter), Random.nextLong()))
        }
        if (insertAfter != null) shuffle.rememberPlayNext(insertionIndex)
        save()
        return SessionResult(SessionResult.RESULT_SUCCESS)
    }

    private suspend fun restorePlayback() {
        app.playbackCheckpoints.submit().await()
        val saved = app.settings.snapshot.first()
        // A new queue from the UI wins if it arrives while SAF files are being checked.
        if (player.mediaItemCount == 0) {
            val readable = withContext(Dispatchers.IO) {
                saved.uris.mapIndexedNotNull { index, uri ->
                    app.library.dao.track(uri)?.takeIf(::isReadable)?.let { index to it }
                }
            }
            if (player.mediaItemCount == 0) {
                player.repeatMode = when (saved.repeat) {
                    Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_ONE -> saved.repeat
                    else -> Player.REPEAT_MODE_OFF
                }
                player.shuffleModeEnabled = saved.shuffle
            }
            if (readable.isNotEmpty() && player.mediaItemCount == 0) {
                val selected = readable.indexOfFirst { (index, _) -> index >= saved.index }.let { if (it < 0) readable.lastIndex else it }
                val position = if (readable[selected].first == saved.index) saved.position.coerceAtLeast(0) else 0
                player.setMediaItems(readable.map { (_, track) -> track.mediaItem() }, selected, position)
                val remappedIndices = readable.mapIndexed { index, (oldIndex, _) -> oldIndex to index }.toMap()
                val validOrder = saved.shuffleOrder.isWindowPermutation(saved.uris.size)
                if (validOrder) {
                    val restoredOrder = saved.shuffleOrder.mapNotNull(remappedIndices::get).toIntArray()
                    player.setShuffleOrder(DefaultShuffleOrder(restoredOrder, Random.nextLong()))
                }
                val checkpoint = saved.shuffleCheckpoint ?: SmartShuffleCheckpoint(
                    // Existing installs already store the order and cursor. Migrate that prefix as the current round.
                    visited = if (saved.shuffle && validOrder) saved.shuffleOrder.take(saved.shuffleOrder.indexOf(saved.index) + 1) else emptyList(),
                )
                shuffle.restore(checkpoint, saved.index, remappedIndices, reconcileOrder = saved.shuffleCheckpoint == null)
                player.prepare()
            }
        }
        restored = true
        if (player.mediaItemCount > 0) save()
    }

    private fun updateProcessing() { app.output.processingIsUnchanged(DspRuntime.snapshot.get().config.mode == SoundMode.DIRECT && !DspRuntime.state.value.applied && player.volume == 1f && player.playbackParameters == PlaybackParameters.DEFAULT && !player.skipSilenceEnabled) }
    /** Metadata-only updates keep the exact existing LocalConfiguration and clipping/queue state. */
    private fun refreshQueueMetadata() {
        for (index in 0 until player.mediaItemCount) {
            val current = player.getMediaItemAt(index)
            val track = libraryIndex[current.mediaId] ?: continue
            if (!current.mediaMetadata.matches(track)) {
                player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(track.sessionMetadata()).build())
            }
        }
    }
    private fun readGainMetadata(metadata:Metadata?) {
        if(metadata==null)return
        val values=mutableMapOf<String,String>()
        for(i in 0 until metadata.length()){when(val entry=metadata[i]){
            is VorbisComment -> values[entry.key]=entry.value
            is TextInformationFrame -> if(entry.id=="TXXX")entry.description?.let{values[it]=entry.values.firstOrNull().orEmpty()}
        }}
        if(values.isNotEmpty())DspRuntime.metadata(values)
    }
    private fun loadAnalysis() {
        analysisJob?.cancel()
        val uri = player.currentMediaItem?.mediaId ?: return
        analysisJob = scope.launch {
            val track = withContext(Dispatchers.IO) { app.library.dao.track(uri) } ?: return@launch
            val config = DspRuntime.snapshot.get().config
            val (profile, message) = analysis.cached(track, config)
            if (player.currentMediaItem?.mediaId == uri &&
                DspRuntime.snapshot.get().config.analysisNormalizationMode == config.analysisNormalizationMode
            ) DspRuntime.analysis(profile, message)
        }
    }
    private fun snapshot() = PlaybackSnapshot(
        uris = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId },
        index = player.currentMediaItemIndex.coerceAtLeast(0),
        position = player.currentPosition.coerceAtLeast(0),
        repeat = player.repeatMode,
        shuffle = player.shuffleModeEnabled,
        shuffleOrder = player.currentTimeline.shuffledOrder(),
        shuffleCheckpoint = shuffle.checkpoint(System.currentTimeMillis()),
    )
    private fun save(queueOnly: Boolean = false) {
        if (!restored) return
        val value = snapshot()
        val last = lastScheduledSnapshot
        // Enrichment changes Timeline metadata, not the queue. Keep position writes on the
        // normal timer/transport events rather than writing DataStore for every artwork tag.
        if (value == last) return
        if (queueOnly && last != null && value.copy(
                position = last.position,
                shuffleCheckpoint = value.shuffleCheckpoint?.copy(inactiveSinceMillis = last.shuffleCheckpoint?.inactiveSinceMillis),
            ) == last) return
        lastScheduledSnapshot = value
        app.playbackCheckpoints.enqueue(value)
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    private fun releaseFileForTagWrite(uri: Uri, hasReaders: Boolean): (() -> Unit)? {
        val currentFile = player.currentMediaItem?.localConfiguration?.uri
        if (player.playbackState == Player.STATE_IDLE ||
            (!hasReaders && (currentFile == null || !app.playbackFiles.isSameFile(uri, currentFile)))) return null

        // Stop releases the source. The playlist, position and playWhenReady stay on this player.
        player.stop()
        return {
            if (session != null && player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                player.prepare()
            }
        }
    }

    override fun onDestroy() {
        app.playbackFiles.releasePlayback = null
        if (::player.isInitialized) sampleListening(releasing = true)
        scope.cancel()
        if (::player.isInitialized && (restored || player.mediaItemCount > 0)) {
            val value = snapshot()
            app.playbackCheckpoints.enqueue(value)
        }
        session?.release(); session = null
        if (::player.isInitialized) player.release()
        app.output.close()
        DspRuntime.stopped()
        super.onDestroy()
    }
}

/** Translate generic notification and headset skip commands to explicit media-item navigation. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class SessionQueuePlayer(
    private val engine: Player,
    private val beforePlay: () -> Unit,
    private val beforeLeavingItem: () -> Unit,
    private val allowSkipResume: () -> Boolean,
) : ForwardingPlayer(engine) {
    override fun seekToPrevious() = seekToPreviousMediaItem()
    override fun seekToNext() = seekToNextMediaItem()

    override fun play() {
        beforePlay()
        engine.play()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) beforePlay()
        engine.playWhenReady = playWhenReady
    }

    override fun seekToPreviousMediaItem() {
        navigate(forward = false)
    }

    override fun seekToNextMediaItem() {
        navigate(forward = true)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        clearTimerBeforeSeek(mediaItemIndex)
        engine.seekTo(mediaItemIndex, positionMs)
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        clearTimerBeforeSeek(mediaItemIndex)
        engine.seekToDefaultPosition(mediaItemIndex)
    }

    private fun clearTimerBeforeSeek(mediaItemIndex: Int) {
        if (mediaItemIndex in 0 until engine.mediaItemCount && mediaItemIndex != engine.currentMediaItemIndex) {
            beforeLeavingItem()
        }
    }

    fun navigate(forward: Boolean, anchor: SkipAnchor? = null): Boolean {
        val target = engine.neighborIndex(forward) ?: return false
        if (anchor != null && (engine.currentMediaItemIndex != anchor.from ||
            engine.currentMediaItem?.mediaId != anchor.fromId || target != anchor.to ||
            engine.getMediaItemAt(target).mediaId != anchor.toId)
        ) return false
        val mayResume = !engine.playWhenReady && engine.playbackState != Player.STATE_IDLE &&
            engine.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            engine.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
        beforeLeavingItem()
        if (forward) engine.seekToNextMediaItem() else engine.seekToPreviousMediaItem()
        if (mayResume && allowSkipResume()) engine.play()
        return true
    }
}

private fun MediaMetadata.matches(track: Track): Boolean =
    title?.toString() == track.title && artist?.toString() == track.artist && albumTitle?.toString() == track.album &&
        albumArtist?.toString() == track.albumArtist.ifBlank { track.artist } && artworkUri?.toString() == track.artwork &&
        trackNumber == track.trackNumber && discNumber == track.discNumber

private fun Track.sessionMetadata(): MediaMetadata =
    MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album).setAlbumArtist(albumArtist.ifBlank { artist })
        .setArtworkUri(artwork?.let(Uri::parse)).setTrackNumber(trackNumber).setDiscNumber(discNumber).build()

fun Track.mediaItem(): MediaItem = MediaItem.Builder().setMediaId(uri).setUri(uri).setMediaMetadata(sessionMetadata()).build()
