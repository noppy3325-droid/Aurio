package jp.noppy.lumamusic.ui

import androidx.compose.ui.res.pluralStringResource

import androidx.annotation.StringRes

import jp.noppy.lumamusic.R

import androidx.compose.ui.res.stringResource

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.core.albumKey
import jp.noppy.lumamusic.core.normalizedSearch
import jp.noppy.lumamusic.data.MusicFolder
import jp.noppy.lumamusic.data.MusicPlaylist
import jp.noppy.lumamusic.data.PlaylistEntry
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.data.UserTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class LibraryCategory(@param:StringRes val label: Int, val icon: ImageVector) {
    Songs(R.string.common_tracks, Icons.Rounded.MusicNote),
    Albums(R.string.common_albums, Icons.Rounded.Album),
    Artists(R.string.common_artists, Icons.Rounded.Person),
    Folders(R.string.common_folders, Icons.Rounded.Folder),
    Favorites(R.string.common_favorites, Icons.Rounded.FavoriteBorder),
    Genres(R.string.common_genres, Icons.Rounded.LibraryMusic),
    Playlists(R.string.common_playlists, Icons.Rounded.PlaylistPlay),
}

internal data class LibraryDetail(val category: LibraryCategory, val key: String, val name: String)

private enum class TrackSort(@param:StringRes val label: Int) {
    Newest(R.string.library_sort_newest),
    Title(R.string.library_sort_title),
    Artist(R.string.library_sort_artist),
}

private val albumOrder = compareBy(Track::discNumber, Track::trackNumber, Track::title)

/** The chip scroller owns horizontal drags even when it is already at an edge. */
private object ChipScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(available.x, 0f)
}

@Composable
internal fun <T> ChoiceChips(
    choices: List<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .nestedScroll(ChipScrollBoundary)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = LumaSpacing.Page, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        choices.forEach { choice ->
            AurioChip(stringResource(label(choice)), choice == selected) { onSelect(choice) }
        }
    }
}

@Composable
internal fun LibraryScreen(
    vm: LumaViewModel,
    tracks: List<Track>,
    folders: List<MusicFolder>,
    users: List<UserTrack>,
    playlists: List<MusicPlaylist>,
    entries: List<PlaylistEntry>,
    addFolder: () -> Unit,
    openPlayer: () -> Unit,
    bottomContentPadding: Dp,
    section: String = "library",
    settings: () -> Unit = {},
    active: Boolean = true,
    initialDetail: LibraryDetail? = null,
    onCloseDetail: () -> Unit = {},
    shuffle: LibraryShuffleState? = null,
) {
    val scan by vm.scan.collectAsStateWithLifecycle()
    val playback by vm.playbackSummary.collectAsStateWithLifecycle()
    val isPlaylists = section == "playlists"
    var category by rememberSaveable { mutableStateOf(initialDetail?.category ?: if (isPlaylists) LibraryCategory.Playlists else LibraryCategory.Songs) }
    var detailKey by rememberSaveable { mutableStateOf(initialDetail?.key) }
    var detailName by rememberSaveable { mutableStateOf(initialDetail?.name.orEmpty()) }
    var folderPath by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(TrackSort.Newest) }
    var showSort by remember { mutableStateOf(false) }
    var createPlaylist by remember { mutableStateOf(false) }
    var playlistName by rememberSaveable { mutableStateOf("") }
    val stateHolder = rememberSaveableStateHolder()
    val favorites = remember(users) { users.filter(UserTrack::favorite).map(UserTrack::uri).toSet() }
    val albums = remember(tracks) { tracks.groupBy { albumKey(it.album, it.albumArtist, it.artist) } }
    val byUri = remember(tracks) { tracks.associateBy(Track::uri) }
    val playlistId = detailKey?.toLongOrNull().takeIf { category == LibraryCategory.Playlists }
    val playlistEntries = remember(entries, playlistId) { entries.filter { it.playlistId == playlistId }.sortedBy(PlaylistEntry::position) }
    var folderTracks by remember(detailKey, category) { mutableStateOf<List<Track>>(emptyList()) }

    fun closeDetail() {
        if (folderPath.isNotEmpty()) folderPath = folderPath.substringBeforeLast('/', "")
        else if (initialDetail != null) onCloseDetail()
        else detailKey = null
    }
    fun openDetail(key: String, name: String) {
        detailKey = key
        detailName = name
        folderPath = ""
    }

    BackHandler(active && detailKey != null) { closeDetail() }
    LaunchedEffect(detailKey, category, tracks) {
        val key = detailKey
        if (category == LibraryCategory.Folders && key != null) folderTracks = vm.library.dao.tracksInFolder(key)
    }

    val tracksByParent = remember(folderTracks, detailKey) {
        val root = detailKey?.let { runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(it)) }.getOrNull() }
        folderTracks.groupBy { track ->
            runCatching {
                DocumentsContract.getDocumentId(Uri.parse(track.uri))
                    .removePrefix(root.orEmpty()).trimStart('/').substringBeforeLast('/', "")
            }.getOrDefault("")
        }
    }
    val childFolders = remember(tracksByParent, folderPath) {
        val prefix = if (folderPath.isEmpty()) "" else "$folderPath/"
        tracksByParent.keys.asSequence()
            .filter { it != folderPath && it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .filter(String::isNotEmpty).distinct().sorted().toList()
    }

    val missingTitle = stringResource(R.string.library_missing_track)
    val missingDetail = stringResource(R.string.library_missing_detail)
    val scopeTracks = remember(missingTitle, missingDetail, category, detailKey, tracks, favorites, albums, tracksByParent, folderPath, byUri, playlistEntries) {
        when {
            category == LibraryCategory.Favorites -> tracks.filter { it.uri in favorites }
            category == LibraryCategory.Albums && detailKey != null -> albums[detailKey].orEmpty().sortedWith(albumOrder)
            category == LibraryCategory.Artists && detailKey != null -> tracks.filter { it.artist == detailKey }
            category == LibraryCategory.Genres && detailKey != null -> tracks.filter { it.genre == detailKey }
            category == LibraryCategory.Folders && detailKey != null -> tracksByParent[folderPath].orEmpty()
            playlistId != null -> playlistEntries.map { entry ->
                byUri[entry.trackUri] ?: Track(entry.trackUri, missingTitle, missingDetail)
            }
            else -> tracks
        }
    }
    val visible = if (sort == TrackSort.Newest || category == LibraryCategory.Albums || playlistId != null) {
        // Room's library flow is already ordered by date added. Folder detail is
        // queried separately so apply the same stable sort at that entry point.
        if (category == LibraryCategory.Folders && detailKey != null) {
            remember(scopeTracks) { scopeTracks.sortedWith(compareByDescending(Track::added).thenBy(Track::uri)) }
        } else scopeTracks
    } else key(category, detailKey, folderPath) {
        val sorted by produceState(scopeTracks, scopeTracks, sort) {
            value = withContext(Dispatchers.Default) {
                val sortKeys = scopeTracks.associate { track ->
                    val title = normalizedSearch(track.title)
                    track.uri to if (sort == TrackSort.Title) title else "${normalizedSearch(track.artist)}\u0000$title"
                }
                scopeTracks.sortedWith(compareBy<Track> { sortKeys.getValue(it.uri) }.thenBy(Track::uri))
            }
        }
        sorted
    }
    val shuffleHeader = shuffle != null && detailKey == null && category == LibraryCategory.Songs && !isPlaylists

    Column(Modifier.fillMaxSize()) {
        PageHeading(
            when {
                category == LibraryCategory.Genres && detailKey == "" -> stringResource(R.string.common_unset_genre)
                detailKey != null -> detailName
                isPlaylists -> stringResource(R.string.common_playlists)
                else -> stringResource(R.string.common_library)
            },
            if (detailKey == null) null else ({ closeDetail() }),
        ) {
            if (detailKey == null && !isPlaylists) {
                IconButton(addFolder) { Icon(Icons.Rounded.FolderOpen, stringResource(R.string.library_add_music_folder), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(settings) { Icon(Icons.Rounded.Tune, stringResource(R.string.settings_title), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (detailKey == null && !isPlaylists) {
            val categories = LibraryCategory.entries.filter { it != LibraryCategory.Playlists }
            ChoiceChips(categories, category, LibraryCategory::label) { category = it }
        }
        if (scan.running && initialDetail == null) {
            Row(Modifier.padding(horizontal = LumaSpacing.Page, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(8.dp))
                TrackText(stringResource(R.string.library_scan_progress, scan.count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        stateHolder.SaveableStateProvider("${category.name}:${detailKey.orEmpty()}:$folderPath") {
            when {
                tracks.isEmpty() && detailKey == null && category !in setOf(LibraryCategory.Folders, LibraryCategory.Playlists) ->
                    LibraryEmpty(scan.running, folders, bottomContentPadding, addFolder)
                detailKey == null && category == LibraryCategory.Albums -> {
                    LazyVerticalGrid(
                        GridCells.Adaptive(146.dp),
                        Modifier.fillMaxSize(),
                        contentPadding = libraryListPadding(bottomContentPadding, top = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        items(albums.entries.toList(), key = { it.key }, contentType = { "album" }) { (key, songs) ->
                            val song = songs.first()
                            LaunchedEffect(song.uri, song.modified, song.size, song.detailState) { vm.ensureDetails(song.uri) }
                            Column(Modifier.clip(LumaShapes.Artwork).clickable { openDetail(key, song.album) }) {
                                Artwork(song.artworkThumbnail ?: song.artwork, song.album, Modifier.fillMaxWidth().aspectRatio(1f))
                                Spacer(Modifier.height(8.dp))
                                TrackText(song.album)
                                TrackText(song.albumArtist.ifBlank { song.artist }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                detailKey == null && category in setOf(LibraryCategory.Artists, LibraryCategory.Genres, LibraryCategory.Folders, LibraryCategory.Playlists) -> {
                    val unsetGenre = stringResource(R.string.common_unset_genre)
                    val groups = remember(category, tracks, folders, playlists, unsetGenre) {
                        when (category) {
                            LibraryCategory.Artists -> tracks.map(Track::artist).distinct().sorted().map { it to it }
                            LibraryCategory.Genres -> tracks.map(Track::genre).distinct().sorted().map { it to it.ifBlank { unsetGenre } }
                            LibraryCategory.Folders -> folders.map { it.uri to it.name }
                            else -> playlists.map { it.id.toString() to it.name }
                        }
                    }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = libraryListPadding(bottomContentPadding)) {
                        if (category == LibraryCategory.Playlists) {
                            item {
                                TextButton({ createPlaylist = true }) {
                                    Icon(Icons.Rounded.Add, null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.library_create_playlist))
                                }
                            }
                        }
                        if (groups.isEmpty()) item {
                            Text(stringResource(R.string.library_empty_category), Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(groups, key = { it.first }, contentType = { "category" }) { (key, name) ->
                            GroupRow(
                                name,
                                subtitle = folders.firstOrNull { it.uri == key }?.error.takeIf { category == LibraryCategory.Folders },
                                icon = category.icon,
                            ) { openDetail(key, name) }
                        }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = libraryListPadding(bottomContentPadding)) {
                    if (category == LibraryCategory.Folders && detailKey != null) {
                        items(childFolders) { name ->
                            GroupRow(name, icon = Icons.Rounded.Folder) {
                                folderPath = if (folderPath.isEmpty()) name else "$folderPath/$name"
                            }
                        }
                    }
                    if (detailKey != null && visible.isNotEmpty()) item("group_controls") {
                        if (category == LibraryCategory.Albums) AlbumHeader(visible, favorites, vm)
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton({ vm.playGroup(visible, shuffle = null, openPlayer) }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.PlayArrow, null)
                                Text(stringResource(R.string.common_play))
                            }
                            FilledTonalButton({ vm.playGroup(visible, shuffle = true, openPlayer) }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Shuffle, null)
                                Text(stringResource(R.string.library_shuffle), maxLines = 1)
                            }
                        }
                    }
                    if (playlistId != null) {
                        val playlist = playlists.firstOrNull { it.id == playlistId }
                        if (playlist != null) item("playlist_header") {
                            PlaylistHeader(vm, playlist) {
                                if (initialDetail != null) onCloseDetail() else detailKey = null
                            }
                        }
                    }
                    item("track_count") {
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pluralStringResource(R.plurals.library_track_count, visible.size, visible.size),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (playlistId == null && category != LibraryCategory.Albums) {
                                Box {
                                    IconButton({ showSort = true }) {
                                        Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.library_sort_tracks), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    AurioMenu(showSort, { showSort = false }) {
                                        TrackSort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(option.label)) },
                                                onClick = {
                                                    sort = option
                                                    showSort = false
                                                },
                                                trailingIcon = if (sort == option) ({ Icon(Icons.Rounded.Check, stringResource(R.string.library_selected), Modifier.size(20.dp)) }) else null,
                                            )
                                        }
                                    }
                                }
                            }
                            if (shuffleHeader) {
                                SideEffect { shuffle.tracks = visible }
                                DisposableEffect(shuffle) {
                                    onDispose {
                                        shuffle.anchor = null
                                        shuffle.tracks = emptyList()
                                    }
                                }
                                Spacer(Modifier.size(LibraryShuffleTouchSize).onGloballyPositioned { coordinates ->
                                    val bounds = coordinates.boundsInRoot()
                                    // Keep the overlay with the scrolling row and out of clipped areas.
                                    shuffle.anchor = bounds.center.takeIf { bounds.height >= coordinates.size.height - .5f }
                                })
                            }
                        }
                    }
                    itemsIndexed(
                        visible,
                        key = { index, track -> playlistEntries.getOrNull(index)?.entryId ?: track.uri },
                        contentType = { _, _ -> "track" },
                    ) { index, track ->
                        TrackRow(track, track.uri in favorites, { vm.browseTrack(visible, index, openPlayer) },
                            { vm.favorite(track.uri) }, vm, playlists, current = track.uri == playback.mediaId, playing = playback.playing)
                        if (playlistId != null) {
                            fun move(from: Int, to: Int) {
                                val revised = playlistEntries.toMutableList()
                                revised.add(to, revised.removeAt(from))
                                vm.action { vm.library.savePlaylistEntries(playlistId, revised) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                DragHandle(index, playlistEntries.size, ::move)
                                IconButton({ move(index, index - 1) }, enabled = index > 0) { Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.library_move_up)) }
                                IconButton({
                                    vm.action { vm.library.savePlaylistEntries(playlistId, playlistEntries.filterIndexed { i, _ -> i != index }) }
                                }) { Icon(Icons.Rounded.RemoveCircleOutline, stringResource(R.string.library_playlist_remove)) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (createPlaylist) CraftedDialog(
        title = stringResource(R.string.library_new_playlist),
        onDismiss = { createPlaylist = false },
        confirmLabel = stringResource(R.string.library_create),
        onConfirm = {
            val name = playlistName
            vm.action { vm.library.createPlaylist(name) }
            createPlaylist = false
            playlistName = ""
        },
        dismissLabel = stringResource(R.string.common_cancel),
        confirmEnabled = playlistName.isNotBlank(),
    ) { PlaylistNameField(playlistName) { playlistName = it } }
}

@Composable
internal fun PageHeading(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = if (onBack == null) LumaSpacing.Page else 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.library_back_to_list)) }
        TrackText(title, Modifier.weight(1f), if (onBack == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall)
        actions()
    }
}

internal fun libraryListPadding(bottom: Dp, top: Dp = 8.dp) =
    PaddingValues(start = LumaSpacing.Page, end = LumaSpacing.Page, top = top, bottom = bottom)

@Composable
internal fun GroupRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector,
    artwork: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(LumaShapes.Artwork)
            .clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (artwork != null) Artwork(artwork, title, Modifier.size(44.dp), 10)
        else Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.onSurface.copy(.065f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            TrackText(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let { TrackText(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LibraryEmpty(scanning: Boolean, folders: List<MusicFolder>, bottomContentPadding: Dp, addFolder: () -> Unit) {
    val errors = folders.mapNotNull(MusicFolder::error)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(libraryListPadding(bottomContentPadding, top = 32.dp)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Text(
            when {
                scanning -> stringResource(R.string.library_scanning)
                errors.isNotEmpty() -> stringResource(R.string.library_check_folder)
                folders.isEmpty() -> stringResource(R.string.library_pick_folder)
                else -> stringResource(R.string.library_music_missing)
            },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                scanning -> stringResource(R.string.library_scan_description)
                errors.isNotEmpty() -> errors.joinToString("\n")
                folders.isEmpty() -> stringResource(R.string.library_pick_description)
                else -> stringResource(R.string.library_music_missing_description)
            },
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!scanning) TextButton(addFolder) { Text(if (folders.isEmpty()) stringResource(R.string.common_add_folder) else stringResource(R.string.library_reselect)) }
    }
}

@Composable
private fun AlbumHeader(visible: List<Track>, favorites: Set<String>, vm: LumaViewModel) {
    val first = visible.first()
    LaunchedEffect(first.uri, first.modified, first.size, first.detailState) { vm.ensureDetails(first.uri) }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(first.artwork, first.album, Modifier.sizeIn(maxWidth = 264.dp).fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(12.dp))
        TrackText(first.albumArtist.ifBlank { first.artist }, style = MaterialTheme.typography.titleMedium)
        TrackText(
            listOf(first.year, first.genre, pluralStringResource(R.plurals.library_track_count, visible.size, visible.size), timeText(visible.sumOf(Track::duration))).filter(String::isNotBlank).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val allFavorite = visible.all { it.uri in favorites }
        TextButton({ visible.filter { (it.uri in favorites) == allFavorite }.forEach { vm.favorite(it.uri) } }) {
            Text(if (allFavorite) stringResource(R.string.library_album_unfavorite) else stringResource(R.string.library_album_favorite))
        }
    }
}
@Composable
internal fun TrackRow(
    track: Track,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    vm: LumaViewModel,
    playlists: List<MusicPlaylist>,
    current: Boolean = false,
    playing: Boolean = false,
    historyTime: String? = null,
) {
    LaunchedEffect(track.uri, track.modified, track.size, track.detailState) { vm.ensureDetails(track.uri) }
    val trackStatus = stringResource(if (playing) R.string.library_playing else R.string.library_current_track)
    var menu by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf(false) }
    var creatingPlaylist by rememberSaveable { mutableStateOf(false) }
    var newPlaylist by rememberSaveable { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().clip(LumaShapes.Artwork).clickable(onClick = onClick)
            .semantics { if (current) stateDescription = trackStatus }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.artworkThumbnail ?: track.artwork, track.album, Modifier.size(54.dp), 12)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current) {
                    Icon(if (playing) Icons.Rounded.Equalizer else Icons.Rounded.Pause, null,
                        modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                }
                TrackText(
                    track.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    color = if (current) MaterialTheme.colorScheme.primary else Color.Unspecified,
                )
            }
            if (historyTime == null) {
                TrackText(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                HistoryTrackByline(track.artist, historyTime)
            }
        }
        if (favorite) Icon(Icons.Rounded.Favorite, stringResource(R.string.common_favorites),
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreHoriz, stringResource(R.string.library_track_actions), Modifier.size(22.dp)) }
            AurioMenu(menu, { menu = false }) {
                EditTrackMenuItem { menu = false; vm.openStudio(track) }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.library_play_next)) },
                    leadingIcon = { Icon(Icons.Rounded.SkipNext, null, Modifier.size(20.dp)) },
                    onClick = { menu = false; vm.enqueue(track, next = true) },
                )
                DropdownMenuItem(
                    text = { Text(if (favorite) stringResource(R.string.library_unfavorite) else stringResource(R.string.library_favorite)) },
                    leadingIcon = { Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, Modifier.size(20.dp)) },
                    onClick = { menu = false; onFavorite() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.library_enqueue)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, Modifier.size(20.dp)) },
                    onClick = { menu = false; vm.enqueue(track, false) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.library_add_to_playlist)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, Modifier.size(20.dp)) },
                    onClick = { menu = false; addTo = true },
                )
            }
        }
    }
    if (addTo) CraftedSheet(stringResource(R.string.library_add_to_playlist), onDismiss = { addTo = false }) {
        CraftedGroup {
            CraftedRow(stringResource(R.string.library_new_playlist), icon = Icons.Rounded.Add, onClick = {
                addTo = false
                creatingPlaylist = true
            })
            playlists.forEach { list ->
                CraftedDivider()
                CraftedRow(list.name, onClick = { vm.addToPlaylist(track, list); addTo = false })
            }
        }
        CraftedButton(stringResource(R.string.common_close), onClick = { addTo = false })
    }
    if (creatingPlaylist) CraftedDialog(
        title = stringResource(R.string.library_new_playlist),
        onDismiss = { creatingPlaylist = false; newPlaylist = "" },
        confirmLabel = stringResource(R.string.library_create_and_add),
        onConfirm = {
            vm.createPlaylistWithTrack(newPlaylist, track)
            creatingPlaylist = false
            newPlaylist = ""
        },
        dismissLabel = stringResource(R.string.common_cancel),
        confirmEnabled = newPlaylist.isNotBlank(),
    ) { PlaylistNameField(newPlaylist) { newPlaylist = it } }
}

@Composable
private fun HistoryTrackByline(artist: String, time: String) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 184.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TrackText(artist, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = color)
                Text(time, style = style, color = color, maxLines = 1, softWrap = false)
            }
        } else {
            Column {
                TrackText(artist, style = MaterialTheme.typography.bodySmall, color = color)
                Text(time, style = style, color = color)
            }
        }
    }
}

@Composable private fun PlaylistHeader(vm: LumaViewModel, playlist: MusicPlaylist, onDeleted: () -> Unit) {
    val context = LocalContext.current
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.action { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); vm.library.dao.playlist(playlist.copy(cover = uri.toString())) }
    }
    var rename by remember { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    var name by remember(playlist.name) { mutableStateOf(playlist.name) }
    playlist.cover?.let { Artwork(it, playlist.name, Modifier.padding(top = 12.dp).size(100.dp)) }
    FlowRow {
        TextButton({ rename = true }) { Text(stringResource(R.string.library_rename)) }
        TextButton({ coverPicker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.library_cover)) }
        TextButton({ delete = true }) { Text(stringResource(R.string.library_delete), color = MaterialTheme.colorScheme.error) }
    }
    if (delete) CraftedDialog(
        title = stringResource(R.string.library_delete_playlist_title),
        onDismiss = { delete = false },
        confirmLabel = stringResource(R.string.library_delete),
        onConfirm = {
            delete = false
            vm.action {
                vm.library.dao.clearPlaylist(playlist.id)
                vm.library.dao.deletePlaylist(playlist.id)
                onDeleted()
            }
        },
        dismissLabel = stringResource(R.string.common_cancel),
        destructive = true,
    ) { Text(stringResource(R.string.library_delete_playlist_detail, playlist.name)) }
    if (rename) CraftedDialog(
        title = stringResource(R.string.library_playlist_name),
        onDismiss = { rename = false },
        confirmLabel = stringResource(R.string.library_save),
        onConfirm = {
            val renamed = playlist.copy(name = name.trim())
            vm.action { vm.library.dao.playlist(renamed) }
            rename = false
        },
        dismissLabel = stringResource(R.string.common_cancel),
        confirmEnabled = name.isNotBlank(),
    ) { PlaylistNameField(name) { name = it } }
}

@Composable
private fun PlaylistNameField(name: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        name, onChange, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.library_name)) },
        singleLine = true, shape = LumaShapes.Search,
    )
}

