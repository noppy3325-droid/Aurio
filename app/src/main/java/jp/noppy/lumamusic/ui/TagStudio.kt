package jp.noppy.lumamusic.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jaudiotagger.tag.FieldKey

@Composable
internal fun EditTrackMenuItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.studio_tag_menu)) },
        leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(20.dp)) },
        onClick = onClick,
    )
}

@Composable
internal fun StudioScreen(vm: LumaViewModel, route: StudioRoute, close: () -> Unit) {
    if (route.lyrics) LyricsStudio(vm, route.track, route.id, close)
    else TagStudio(vm, route.track, route.id, close)
}

@Composable
private fun TagStudio(vm: LumaViewModel, track: Track, session: String, close: () -> Unit) {
    val uri = remember(track.uri) { Uri.parse(track.uri) }
    val store = vm.library.tagStudio
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val savedText = stringResource(R.string.studio_tag_saved)
    var snapshot by remember { mutableStateOf<TagSnapshot?>(null) }
    var values by remember { mutableStateOf(emptyMap<FieldKey, String>()) }
    var artwork by remember { mutableStateOf<TagArtworkEdit>(TagArtworkEdit.Keep) }
    var coverMenu by remember { mutableStateOf(false) }
    var canWrite by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var recovery by remember { mutableStateOf(TagRecovery.NONE) }
    var confirmRestore by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val initialLoad = remember(session) { CompletableDeferred<Unit>() }
    val changed = snapshot?.let { it.values != values || artwork != TagArtworkEdit.Keep } == true
    val enabled = snapshot != null && recovery == TagRecovery.NONE && !loading && !busy
    val containsTimedLyrics = Regex("(?m)^\\[\\d+:[0-5]?\\d(?:[.:]\\d{1,3})?]")
    val editedLyrics = values[FieldKey.LYRICS].orEmpty()
    val invalidLyrics = snapshot != null && editedLyrics != snapshot?.values?.get(FieldKey.LYRICS) &&
        containsTimedLyrics.containsMatchIn(editedLyrics)
    val invalidNumbers = listOf(FieldKey.TRACK, FieldKey.DISC_NO).any { key ->
        val value = values[key].orEmpty()
        value != snapshot?.values?.get(key).orEmpty() && value.isNotEmpty() && (value.toIntOrNull() ?: 0) <= 0
    }
    fun perform(fallbackError: Int, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: TagStudioException) { notice = error.messageId }
            catch (_: SecurityException) { notice = R.string.studio_tag_access }
            catch (_: Exception) { notice = fallbackError }
            finally { busy = false }
        }
    }
    fun finish() {
        if (!busy) {
            if (changed) discard = true else close()
        }
    }
    suspend fun checkPlayback() = withContext(Dispatchers.Main.immediate) {
        when (vm.playback.editorTrackIsQueued(track.uri)) {
            true -> throw TagStudioException(R.string.studio_tag_active)
            null -> throw TagStudioException(R.string.studio_tag_connection)
            false -> Unit
        }
    }
    suspend fun checkpoint(picker: String? = null) {
        val source = snapshot
        val fields = values.mapKeys { it.key.name }
        val cover = (artwork as? TagArtworkEdit.Replace)?.uri?.toString()
        val removed = artwork == TagArtworkEdit.Remove
        val editingLyrics = lyrics
        vm.studioSessions.update(session, track.uri) {
            it.copy(tagSnapshot = source, tags = fields, cover = cover, removeCover = removed,
                editingLyrics = editingLyrics, picker = picker ?: it.picker)
        }
    }
    suspend fun consumePicker(picker: String): Boolean {
        initialLoad.await()
        if (vm.studio.value?.id != session || vm.studioSessions.read(session, track.uri).picker != picker) return false
        vm.studioSessions.update(session, track.uri) { it.copy(picker = null) }
        return true
    }
    LaunchedEffect(session, retry) {
        try {
            loading = true
            recovery = withContext(Dispatchers.IO) { store.recovery(uri) }
            canWrite = withContext(Dispatchers.IO) { store.canWrite(uri) }
            if (recovery != TagRecovery.NONE) {
                notice = R.string.studio_tag_recovery_pending
                return@LaunchedEffect
            }
            val loaded = withContext(Dispatchers.IO) { store.read(uri) }
            val state = vm.studioSessions.read(session, track.uri)
            val savedSnapshot = state.tagSnapshot
            snapshot = savedSnapshot ?: loaded
            values = state.tags?.takeIf { savedSnapshot != null }?.let { fields ->
                editableFields.associateWith { fields[it.name].orEmpty() }
            } ?: loaded.values
            if (savedSnapshot != null && savedSnapshot.sourceDigest != loaded.sourceDigest) {
                notice = R.string.studio_tag_external_change
            }
            if (state.removeCover) artwork = TagArtworkEdit.Remove
            else if (state.cover != null) {
                val cover = Uri.parse(state.cover)
                if (resolver.persistedUriPermissions.any { it.uri == cover && it.isReadPermission }) {
                    artwork = TagArtworkEdit.Replace(cover)
                } else notice = R.string.studio_cover_pick_again
            }
            lyrics = state.editingLyrics
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: TagStudioException) { notice = error.messageId }
        catch (_: SecurityException) { notice = R.string.studio_tag_access }
        catch (_: Exception) { notice = R.string.studio_tag_read_failed }
        finally { loading = false; initialLoad.complete(Unit) }
    }
    LaunchedEffect(values, artwork, lyrics, loading) {
        if (!loading && snapshot != null && recovery == TagRecovery.NONE) {
            try { checkpoint() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = R.string.studio_save_failed }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        perform(R.string.studio_cover_pick_again) {
            if (consumePicker("cover") && selected != null) {
                resolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                artwork = TagArtworkEdit.Replace(selected)
                vm.studioSessions.update(session, track.uri) { it.copy(cover = selected.toString(), removeCover = false) }
            }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { selected ->
        perform(R.string.studio_tag_access) {
            if (!consumePicker("folder") || selected == null) return@perform
            canWrite = withContext(Dispatchers.IO) { store.grantWrite(uri, selected) }
            if (!canWrite) notice = R.string.studio_tag_access
        }
    }
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { selected ->
        perform(R.string.studio_tag_recovery_failed) {
            if (!consumePicker("backup") || selected == null) return@perform
            withContext(Dispatchers.IO) { store.exportRecovery(uri, selected) }
            notice = R.string.studio_tag_recovery_exported
        }
    }
    if (lyrics) {
        LyricsStudio(vm, track, session) {
            lyrics = false
            scope.launch {
                vm.studioSessions.update(session, track.uri) {
                    it.copy(lyrics = null, bulkText = null, lyricsMode = null, editingLyrics = false,
                        pendingTimingEdit = null, lineInput = null)
                }
            }
        }
        return
    }
    BackHandler { finish() }
    val fallback = remember(track) {
        mapOf(FieldKey.TITLE to track.title, FieldKey.ARTIST to track.artist, FieldKey.ALBUM to track.album,
            FieldKey.ALBUM_ARTIST to track.albumArtist, FieldKey.GENRE to track.genre, FieldKey.YEAR to track.year,
            FieldKey.TRACK to track.trackNumber.takeIf { it > 0 }?.toString().orEmpty(),
            FieldKey.DISC_NO to track.discNumber.takeIf { it > 0 }?.toString().orEmpty(),
            FieldKey.LYRICS to track.embeddedLyrics.orEmpty())
    }
    @Composable fun Field(key: FieldKey, label: Int, singleLine: Boolean = true) {
        StudioField(
            (if (snapshot == null) fallback else values)[key].orEmpty(),
            { values = values + (key to it) }, stringResource(label),
            singleLine = singleLine, enabled = enabled,
        )
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = LumaSpacing.Page)) {
        StudioHeader(stringResource(R.string.studio_tag_menu), ::finish)
        if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 14.dp)) {
                val image = when (val edit = artwork) {
                    TagArtworkEdit.Keep -> track.artwork ?: track.artworkThumbnail
                    TagArtworkEdit.Remove -> null
                    is TagArtworkEdit.Replace -> edit.uri.toString()
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Artwork(image, stringResource(R.string.studio_artwork), Modifier.size(126.dp), 20)
                    TextButton({ coverMenu = true }, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                        Text(stringResource(if (image == null) R.string.studio_artwork_add else R.string.studio_artwork_change))
                    }
                }
                AurioMenu(coverMenu, { coverMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.studio_artwork_change)) }, onClick = {
                        coverMenu = false
                        perform(R.string.studio_cover_pick_again) {
                            checkpoint("cover")
                            imagePicker.launch(arrayOf("image/jpeg", "image/png"))
                        }
                    })
                    if (image != null) DropdownMenuItem(text = { Text(stringResource(R.string.studio_artwork_remove)) }, onClick = {
                        coverMenu = false
                        artwork = TagArtworkEdit.Remove
                    })
                }
            }
            notice?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (notice == R.string.studio_tag_connection) TextButton({
                vm.playback.retryConnection()
            }, enabled = !busy) { Text(stringResource(R.string.studio_retry)) }
            if (recovery != TagRecovery.NONE) {
                if (canWrite && recovery == TagRecovery.RESTORE) {
                    TextButton({ confirmRestore = true }, enabled = !busy) { Text(stringResource(R.string.studio_tag_restore)) }
                }
                if (recovery == TagRecovery.RECONCILE) TextButton({
                    perform(R.string.studio_tag_recovery_failed) {
                        vm.library.recoverTrackTags(track, restore = false, ::checkPlayback)
                        vm.studioSessions.update(session, track.uri) { it.copy(tagSnapshot = null, tags = null) }
                        snapshot = null
                        retry++
                    }
                }, enabled = !busy) { Text(stringResource(R.string.studio_tag_reconcile)) }
                TextButton({ retry++ }, enabled = !busy) { Text(stringResource(R.string.studio_retry)) }
                TextButton({
                    perform(R.string.studio_tag_recovery_failed) {
                        val ext = store.extension(uri).orEmpty()
                        val title = track.title.replace(Regex("[/\\\\]"), "_")
                        checkpoint("backup")
                        backupPicker.launch("$title-backup.$ext")
                    }
                }, enabled = !busy) { Text(stringResource(R.string.studio_tag_recovery_export)) }
            }
            if (!canWrite && (snapshot != null || recovery != TagRecovery.NONE)) {
                Text(stringResource(R.string.studio_tag_access), style = MaterialTheme.typography.bodySmall)
                TextButton({
                    perform(R.string.studio_tag_access) { checkpoint("folder"); folderPicker.launch(null) }
                }, enabled = !busy) { Text(stringResource(R.string.studio_tag_grant)) }
            }
            Text(stringResource(R.string.studio_basic), style = MaterialTheme.typography.titleMedium)
            Field(FieldKey.TITLE, R.string.studio_title)
            Field(FieldKey.ARTIST, R.string.studio_artist)
            Field(FieldKey.ALBUM, R.string.studio_album)
            Field(FieldKey.ALBUM_ARTIST, R.string.studio_album_artist)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.studio_details), style = MaterialTheme.typography.titleMedium)
            Field(FieldKey.GENRE, R.string.studio_genre)
            Field(FieldKey.YEAR, R.string.studio_year)
            Field(FieldKey.TRACK, R.string.studio_track_number)
            Field(FieldKey.DISC_NO, R.string.studio_disc_number)
            if (invalidNumbers) Text(stringResource(R.string.studio_tag_number_error), color = MaterialTheme.colorScheme.error)
            Field(FieldKey.LYRICS, R.string.studio_embedded_plain, singleLine = false)
            if (invalidLyrics) Text(stringResource(R.string.studio_tag_lrc_error), color = MaterialTheme.colorScheme.error)
            TextButton({ lyrics = true }, enabled = !busy && !loading) {
                Icon(Icons.Rounded.Lyrics, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.studio_lyrics))
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(::finish, enabled = !busy) { Text(stringResource(R.string.common_cancel)) }
            Button({
                val source = snapshot ?: return@Button
                perform(R.string.studio_tag_save_failed) {
                    checkpoint()
                    try { vm.library.saveTrackTags(track, source, values, artwork, ::checkPlayback) }
                    finally { recovery = withContext(Dispatchers.IO) { store.recovery(uri) } }
                    vm.notifyStudio(savedText)
                    close()
                }
            }, enabled = enabled && canWrite && changed && !invalidLyrics && !invalidNumbers) {
                Text(stringResource(R.string.player_lyrics_save))
            }
        }
    }
    if (confirmRestore) CraftedDialog(stringResource(R.string.studio_tag_restore), onDismiss = { confirmRestore = false },
        confirmLabel = stringResource(R.string.studio_tag_restore), onConfirm = {
            confirmRestore = false
            perform(R.string.studio_tag_recovery_failed) {
                vm.library.recoverTrackTags(track, restore = true, ::checkPlayback)
                vm.studioSessions.update(session, track.uri) { it.copy(tagSnapshot = null, tags = null) }
                snapshot = null
                retry++
            }
        }, dismissLabel = stringResource(R.string.common_cancel)) {
        Text(stringResource(R.string.studio_tag_restore_note))
    }
    if (discard) CraftedDialog(stringResource(R.string.studio_discard), onDismiss = { discard = false },
        confirmLabel = stringResource(R.string.studio_discard_action), onConfirm = close,
        dismissLabel = stringResource(R.string.common_cancel)) {
        Text(stringResource(R.string.studio_discard_detail))
    }
}
