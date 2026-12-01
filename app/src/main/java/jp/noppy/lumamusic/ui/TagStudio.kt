package jp.noppy.lumamusic.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.*
import kotlinx.coroutines.CancellationException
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
    if (route.lyrics) LyricsStudio(vm, route.track, close)
    else TagStudio(vm, route.track, close)
}

@Composable
private fun TagStudio(vm: LumaViewModel, track: Track, close: () -> Unit) {
    val uri = remember(track.uri) { Uri.parse(track.uri) }
    val store = vm.library.tagStudio
    val scope = rememberCoroutineScope()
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
    val changed = snapshot?.let { it.values != values || artwork != TagArtworkEdit.Keep } == true
    val enabled = snapshot != null && !loading && !busy
    val containsTimedLyrics = Regex("(?m)^\\[\\d+:[0-5]?\\d(?:[.:]\\d{1,3})?]")
    val editedLyrics = values[FieldKey.LYRICS].orEmpty()
    val invalidLyrics = snapshot != null && editedLyrics != snapshot?.values?.get(FieldKey.LYRICS) &&
        containsTimedLyrics.containsMatchIn(editedLyrics)
    val invalidNumbers = listOf(FieldKey.TRACK, FieldKey.DISC_NO).any { key ->
        val value = values[key].orEmpty()
        value != snapshot?.values?.get(key).orEmpty() && value.isNotEmpty() && (value.toIntOrNull() ?: 0) <= 0
    }
    fun perform(fallbackError: Int, operation: suspend () -> Unit) {
        busy = true
        notice = null
        scope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: TagStudioException) { notice = error.messageId }
            catch (_: Exception) { notice = fallbackError }
            finally { busy = false }
        }
    }
    fun finish() {
        if (!busy) {
            if (changed) discard = true else close()
        }
    }
    LaunchedEffect(track.uri) {
        try {
            canWrite = withContext(Dispatchers.IO) { store.canWrite(uri) }
            val loaded = withContext(Dispatchers.IO) { store.read(uri) }
            snapshot = loaded
            values = loaded.values
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: TagStudioException) { notice = error.messageId }
        catch (_: Exception) { notice = R.string.studio_tag_save_failed }
        finally { loading = false }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) artwork = TagArtworkEdit.Replace(it)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { selected ->
        if (selected != null) perform(R.string.studio_tag_access) {
            canWrite = withContext(Dispatchers.IO) { store.grantWrite(uri, selected) }
            if (!canWrite) notice = R.string.studio_tag_access
        }
    }
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { selected ->
        if (selected != null) perform(R.string.studio_tag_recovery_failed) {
            withContext(Dispatchers.IO) { store.exportRecovery(uri, selected) }
            notice = R.string.studio_tag_recovery_exported
        }
    }
    if (lyrics) {
        LyricsStudio(vm, track) { lyrics = false }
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
                Artwork(image, stringResource(R.string.studio_artwork), Modifier.size(126.dp)
                    .clickable(enabled = enabled) { coverMenu = true }, 20)
                AurioMenu(coverMenu, { coverMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.studio_artwork_change)) }, onClick = {
                        coverMenu = false
                        imagePicker.launch(arrayOf("image/jpeg", "image/png"))
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.studio_artwork_remove)) }, onClick = {
                        coverMenu = false
                        artwork = TagArtworkEdit.Remove
                    })
                }
            }
            notice?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (notice == R.string.studio_tag_recovery_failed || notice == R.string.studio_tag_recovery_exported) {
                TextButton({
                    val ext = store.extension(uri).orEmpty()
                    val title = track.title.replace(Regex("[/\\\\]"), "_")
                    backupPicker.launch("$title-backup.$ext")
                }) { Text(stringResource(R.string.studio_tag_recovery_export)) }
            }
            if (snapshot != null && !canWrite) {
                Text(stringResource(R.string.studio_tag_access), style = MaterialTheme.typography.bodySmall)
                TextButton({ folderPicker.launch(null) }, enabled = !busy) { Text(stringResource(R.string.studio_tag_grant)) }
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
                    vm.library.saveTrackTags(track, source, values, artwork) {
                        withContext(Dispatchers.Main.immediate) {
                            if (vm.playback.editorTrackIsQueued(track.uri)) throw TagStudioException(R.string.studio_tag_active)
                        }
                    }
                    vm.notifyStudio(savedText)
                    close()
                }
            }, enabled = enabled && canWrite && changed && !invalidLyrics && !invalidNumbers) {
                Text(stringResource(R.string.player_lyrics_save))
            }
        }
    }
    if (discard) CraftedDialog(stringResource(R.string.studio_discard), onDismiss = { discard = false },
        confirmLabel = stringResource(R.string.studio_discard_action), onConfirm = close,
        dismissLabel = stringResource(R.string.common_cancel)) {
        Text(stringResource(R.string.studio_discard_detail))
    }
}
