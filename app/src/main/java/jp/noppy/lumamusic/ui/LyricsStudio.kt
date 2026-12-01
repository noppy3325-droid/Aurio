package jp.noppy.lumamusic.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.*
import jp.noppy.lumamusic.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class StudioRoute(val track: Track, val lyrics: Boolean = false)
private enum class LyricsMode { TEXT, TIMING, PREVIEW }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LyricsStudio(vm: LumaViewModel, track: Track, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = LocalHapticFeedback.current
    val playback by vm.playback.state.collectAsStateWithLifecycle()
    val matchesTrack = playback.mediaId == track.uri
    val duration = if (matchesTrack && playback.duration > 0) playback.duration else track.duration
    var draft by remember { mutableStateOf(LyricsDraft()) }
    var persisted by remember { mutableStateOf(LyricsDraft()) }
    var undo by remember { mutableStateOf<LyricsDraft?>(null) }
    var mode by remember { mutableStateOf(LyricsMode.TEXT) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var discard by remember { mutableStateOf(false) }
    var lineEditor by remember { mutableStateOf<Int?>(null) }
    var textEditor by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var sidecarExists by remember { mutableStateOf<Boolean?>(null) }
    val issues = remember(draft.lines, duration) { draft.issues(duration) }
    val valid = issues.isEmpty()
    fun change(next: LyricsDraft) {
        if (next != draft) {
            undo = draft
            draft = next
            notice = null
        }
    }
    fun runFileOperation(error: Int, operation: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = error }
            finally { busy = false }
        }
    }
    fun finish() {
        if (!busy) {
            if (persisted.copy(selected = draft.selected) != draft) discard = true else close()
        }
    }
    BackHandler { finish() }
    LaunchedEffect(track.uri) {
        try {
            val saved = vm.lyricsDrafts.load(track.uri) ?: LyricsDraft.fromText(vm.library.lyrics(track), lrc = true)
            draft = saved
            persisted = saved
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { notice = R.string.player_lyrics_load_failed }
        finally { loading = false }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runFileOperation(R.string.studio_import_failed) {
            change(LyricsDraft.fromText(vm.lyricsDrafts.import(uri), lrc = true))
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri != null && text != null) runFileOperation(R.string.studio_save_failed) {
            vm.lyricsDrafts.export(uri, text)
            notice = R.string.studio_exported
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = LumaSpacing.Page)) {
        StudioHeader(stringResource(R.string.studio_lyrics), ::finish)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Artwork(track.artworkThumbnail ?: track.artwork, track.album, Modifier.size(48.dp), 10)
            Column(Modifier.weight(1f)) {
                TrackText(track.title, style = MaterialTheme.typography.titleMedium)
                TrackText(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.studio_progress, draft.timedCount, draft.lines.size), style = MaterialTheme.typography.labelMedium)
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
            return@Column
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(LyricsMode.TEXT to R.string.studio_lines, LyricsMode.TIMING to R.string.studio_timing,
                LyricsMode.PREVIEW to R.string.studio_preview).forEach { (value, label) ->
                FilterChip(selected = mode == value, onClick = { mode = value }, label = { Text(stringResource(label)) })
            }
        }
        notice?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
        issues.forEach { issue ->
            Text(stringResource(when (issue) {
                LyricsIssue.OUT_OF_RANGE -> R.string.studio_out_of_range
                LyricsIssue.OUT_OF_ORDER -> R.string.studio_out_of_order
                LyricsIssue.UNTIMED -> R.string.studio_untimed
            }), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        when (mode) {
            LyricsMode.TEXT -> {
                FlowRow {
                    TextButton({ textEditor = true }, enabled = !busy) { Text(stringResource(R.string.studio_enter_text)) }
                    TextButton({
                        scope.launch {
                            clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()?.let {
                                change(LyricsDraft.fromText(it, lrc = true))
                            }
                        }
                    }, enabled = !busy) { Text(stringResource(R.string.studio_paste)) }
                    TextButton({ import.launch(arrayOf("*/*")) }, enabled = !busy) { Text(stringResource(R.string.studio_import)) }
                    TextButton({
                        runFileOperation(R.string.player_lyrics_load_failed) {
                            change(LyricsDraft.fromText(vm.library.embeddedLyrics(track), lrc = true))
                        }
                    }, enabled = !busy) { Text(stringResource(R.string.studio_load_embedded)) }
                }
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(draft.lines) { index, line ->
                        ListItem(
                            headlineContent = { Text(line.text.ifBlank { "—" }) },
                            leadingContent = { Text((index + 1).toString()) },
                            trailingContent = {
                                TextButton({ lineEditor = index }, enabled = !busy) {
                                    Text(line.timeMs?.let(::formatLyricTime) ?: stringResource(R.string.player_lyrics_edit))
                                }
                            },
                        )
                    }
                    item {
                        TextButton({
                            change(draft.copy(lines = draft.lines + LyricLine(null, "")))
                            lineEditor = draft.lines.lastIndex
                        }, enabled = !busy) { Text(stringResource(R.string.studio_add_line)) }
                    }
                }
            }
            LyricsMode.TIMING -> {
                val list = rememberLazyListState()
                val reducedMotion = LocalReducedMotion.current
                LaunchedEffect(draft.selected, draft.lines.size) {
                    if (draft.lines.isNotEmpty()) {
                        val index = (draft.selected - 1).coerceIn(0, draft.lines.lastIndex)
                        if (reducedMotion) list.scrollToItem(index) else list.animateScrollToItem(index)
                    }
                }
                LazyColumn(Modifier.weight(1f), state = list) {
                    itemsIndexed(draft.lines) { index, line ->
                        val selected = index == draft.selected
                        TextButton({
                            draft = draft.copy(selected = index)
                            if (line.timeMs != null) lineEditor = index
                        }, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(line.text.ifBlank { "—" }, style = if (selected) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                Text(line.timeMs?.let(::formatLyricTime) ?: stringResource(R.string.studio_no_timestamp), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                FlowRow {
                    TextButton({
                        draft = draft.copy(selected = (draft.selected - 1).coerceAtLeast(0))
                    }, enabled = draft.selected > 0 && !busy) { Text(stringResource(R.string.studio_previous_line)) }
                    TextButton({
                        undo?.let { draft = it }
                        undo = null
                    }, enabled = undo != null && !busy) { Text(stringResource(R.string.studio_undo)) }
                    TextButton({ change(draft.shift(-100)) }, enabled = draft.timedCount > 0 && !busy) { Text(stringResource(R.string.studio_shift_earlier)) }
                    TextButton({ change(draft.shift(100)) }, enabled = draft.timedCount > 0 && !busy) { Text(stringResource(R.string.studio_shift_later)) }
                }
                Button({
                    val captured = vm.playback.editorPosition(track.uri, requirePlaying = true)
                    if (captured == null) notice = R.string.studio_wrong_track
                    else {
                        change(draft.setTime(draft.selected, captured, advance = true))
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                }, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = matchesTrack && playback.playing && duration > 0 && draft.lines.isNotEmpty() && !busy) {
                    Text(stringResource(R.string.studio_now), style = MaterialTheme.typography.titleLarge)
                }
            }
            LyricsMode.PREVIEW -> SyncedLyricsList(
                draft.lines, if (matchesTrack) playback.position else -1L, Modifier.weight(1f),
                seek = { vm.playback.editorSeek(track.uri, it) }, canSeek = matchesTrack,
            )
        }
        if (mode != LyricsMode.TEXT) {
            if (matchesTrack) LyricsTransport(vm, track, playback.position, duration, playback.playing)
            else TextButton({
                if (!vm.playback.returnToEditorTrack(track)) notice = R.string.studio_wrong_track
            }) { Text(stringResource(R.string.studio_return_track)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            TextButton({
                runFileOperation(R.string.studio_save_failed) {
                    vm.lyricsDrafts.save(track.uri, draft)
                    persisted = draft
                    notice = R.string.studio_draft_saved
                }
            }, enabled = !busy) { Text(stringResource(R.string.studio_save_draft)) }
            TextButton({
                pendingExport = draft.toLrc(track.title, track.artist)
                export.launch(track.title.replace(Regex("[/\\\\]"), "_") + ".lrc")
            }, enabled = !busy && valid && draft.timedCount > 0) { Text(stringResource(R.string.studio_export)) }
            TextButton({
                runFileOperation(R.string.studio_sidecar_failed) {
                    sidecarExists = vm.library.lyricsSidecarExists(track)
                }
            }, enabled = !busy && valid && draft.timedCount > 0) {
                Text(stringResource(R.string.studio_sidecar))
            }
            Button({
                runFileOperation(R.string.studio_save_failed) {
                    val text = if (draft.timedCount == 0) draft.plainText() else draft.toLrc(track.title, track.artist)
                    vm.library.saveLyrics(track.uri, text)
                    vm.lyricsDrafts.delete(track.uri)
                    close()
                }
            }, enabled = !busy && valid) { Text(stringResource(R.string.player_lyrics_save)) }
        }
    }
    if (textEditor) {
        var text by remember { mutableStateOf(draft.plainText()) }
        CraftedDialog(stringResource(R.string.studio_enter_text), onDismiss = { textEditor = false },
            confirmLabel = stringResource(R.string.studio_apply), onConfirm = {
                if (text != draft.plainText()) change(LyricsDraft.fromText(text, lrc = true))
                textEditor = false
            }, dismissLabel = stringResource(R.string.common_cancel)) {
            StudioField(text, { text = it }, stringResource(R.string.studio_lyrics), singleLine = false)
        }
    }
    lineEditor?.let { index ->
        draft.lines.getOrNull(index)?.let { line ->
            LyricsLineEditor(
                line, index, draft, vm, track, matchesTrack,
                apply = { change(it); lineEditor = null }, close = { lineEditor = null },
            )
        }
    }
    sidecarExists?.let { exists ->
        CraftedDialog(stringResource(R.string.studio_sidecar), onDismiss = { sidecarExists = null },
            confirmLabel = stringResource(if (exists) R.string.studio_sidecar_replace else R.string.player_lyrics_save), onConfirm = {
                sidecarExists = null
                runFileOperation(R.string.studio_sidecar_failed) {
                    vm.library.saveLyricsBesideTrack(track, draft.toLrc(track.title, track.artist), overwrite = exists)
                    vm.lyricsDrafts.delete(track.uri)
                    persisted = draft
                    notice = R.string.studio_exported
                }
            }, dismissLabel = stringResource(R.string.common_cancel)) {
            Text(stringResource(if (exists) R.string.studio_sidecar_replace_note else R.string.studio_sidecar_note))
        }
    }
    if (discard) CraftedDialog(stringResource(R.string.studio_discard), onDismiss = { discard = false },
        confirmLabel = stringResource(R.string.studio_discard_action), onConfirm = close,
        dismissLabel = stringResource(R.string.common_cancel)) {
        Text(stringResource(R.string.studio_discard_detail))
    }
}

@Composable
private fun LyricsTransport(vm: LumaViewModel, track: Track, position: Long, duration: Long, playing: Boolean) {
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    Text(formatLyricTime(scrubbing?.let { (it * duration).toLong() } ?: position), style = MaterialTheme.typography.labelMedium)
    Slider(
        scrubbing ?: (position.toDouble() / duration.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f),
        onValueChange = { scrubbing = it },
        onValueChangeFinished = {
            scrubbing?.let { vm.playback.editorSeek(track.uri, (it * duration).toLong()) }
            scrubbing = null
        }, enabled = duration > 0,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        IconButton({ vm.playback.editorPosition(track.uri)?.let { vm.playback.editorSeek(track.uri, it - 5000) } }) {
            Icon(Icons.Rounded.Replay5, stringResource(R.string.studio_back_five))
        }
        IconButton({ vm.playback.toggleEditorTrack(track.uri) }) {
            Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(R.string.studio_play_pause))
        }
        IconButton({ vm.playback.editorPosition(track.uri)?.let { vm.playback.editorSeek(track.uri, it + 5000) } }) {
            Icon(Icons.Rounded.Forward5, stringResource(R.string.studio_forward_five))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricsLineEditor(
    line: LyricLine, index: Int, draft: LyricsDraft, vm: LumaViewModel, track: Track,
    matchesTrack: Boolean, apply: (LyricsDraft) -> Unit, close: () -> Unit,
) {
    var text by remember(index) { mutableStateOf(line.text) }
    var stamp by remember(index) { mutableStateOf(line.timeMs?.let(::formatLyricTime).orEmpty()) }
    val time = parseLyricTime(stamp)
    val valid = stamp.isBlank() || time != null
    fun commit(replacement: List<LyricLine>, count: Int = 1) {
        val lines = draft.lines.take(index) + replacement + draft.lines.drop(index + count)
        apply(draft.copy(lines = lines, selected = index.coerceAtMost(lines.lastIndex.coerceAtLeast(0))))
    }
    CraftedDialog(stringResource(R.string.studio_edit_line), onDismiss = close,
        confirmLabel = stringResource(R.string.studio_apply), confirmEnabled = valid && text.lines().size == 1,
        onConfirm = { commit(listOf(LyricLine(time, text))) },
        dismissLabel = stringResource(R.string.common_cancel)) {
        StudioField(text, { text = it }, stringResource(R.string.studio_line_text), singleLine = false)
        StudioField(stamp, { stamp = it }, stringResource(R.string.studio_timestamp))
        if (!valid) Text(stringResource(R.string.studio_invalid_timestamp), color = MaterialTheme.colorScheme.error)
        FlowRow {
            listOf(-500L to "−0.5 s", -100L to "−0.1 s", 100L to "+0.1 s", 500L to "+0.5 s").forEach { (delta, label) ->
                TextButton({ time?.let { stamp = formatLyricTime(it.coerceIn(Long.MIN_VALUE + 500, Long.MAX_VALUE - 500) + delta) } }, enabled = time != null) { Text(label) }
            }
            TextButton({ vm.playback.editorPosition(track.uri)?.let { stamp = formatLyricTime(it) } },
                enabled = matchesTrack) { Text(stringResource(R.string.studio_current_position)) }
            TextButton({ time?.let { vm.playback.editorSeek(track.uri, it) } }, enabled = time != null && matchesTrack) {
                Text(stringResource(R.string.studio_listen_here))
            }
            TextButton({ stamp = "" }, enabled = stamp.isNotEmpty()) { Text(stringResource(R.string.studio_clear_timestamp)) }
            TextButton({ commit(text.lines().mapIndexed { i, value -> LyricLine(time.takeIf { i == 0 }, value) }) },
                enabled = text.lines().size > 1 && valid) { Text(stringResource(R.string.studio_split)) }
            TextButton({
                val next = draft.lines[index + 1]
                commit(listOf(LyricLine(time ?: next.timeMs, text + next.text)), count = 2)
            }, enabled = index < draft.lines.lastIndex && valid && text.lines().size == 1) { Text(stringResource(R.string.studio_merge)) }
            TextButton({ commit(emptyList()) }) { Text(stringResource(R.string.studio_delete_line)) }
        }
    }
}

@Composable
internal fun StudioHeader(title: String, close: () -> Unit) {
    Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_close)) }
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun StudioField(value: String, change: (String) -> Unit, label: String, singleLine: Boolean = true, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).background(scheme.surfaceVariant.copy(alpha = .42f), RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        BasicTextField(value, change, Modifier.fillMaxWidth().heightIn(min = if (singleLine) 24.dp else 72.dp, max = 240.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            cursorBrush = SolidColor(scheme.primary), singleLine = singleLine, enabled = enabled)
    }
}
