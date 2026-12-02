package jp.noppy.lumamusic.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.*
import kotlinx.coroutines.flow.first

@Composable
internal fun HomeScreen(
    vm: LumaViewModel,
    tracks: List<Track>,
    users: List<UserTrack>,
    playlists: List<MusicPlaylist>,
    addFolder: () -> Unit,
    openPlayer: () -> Unit,
    bottomContentPadding: Dp,
    active: Boolean,
    updateVersion: String?,
    openUpdate: () -> Unit,
    openSettings: () -> Unit,
) {
    val history by vm.history.collectAsStateWithLifecycle()
    val playback by vm.playbackSummary.collectAsStateWithLifecycle()
    val recommendations by vm.homeFeed.collectAsStateWithLifecycle()
    var showRecords by rememberSaveable { mutableStateOf(false) }
    var recordsTab by rememberSaveable { mutableStateOf(RecordsTab.Summary) }
    val recordsState = rememberSaveableStateHolder()
    val homeList = rememberLazyListState()
    val featuredList = rememberLazyListState()
    val frequentList = rememberLazyListState()
    val rediscoverList = rememberLazyListState()
    var touchInProgress by remember { mutableStateOf(false) }
    var displayedFeed by remember { mutableStateOf(recommendations) }
    LaunchedEffect(recommendations, active, showRecords) {
        if (active && !showRecords) {
            snapshotFlow {
                !touchInProgress && !homeList.isScrollInProgress && !featuredList.isScrollInProgress &&
                    !frequentList.isScrollInProgress && !rediscoverList.isScrollInProgress
            }.first { it }
            displayedFeed = recommendations
        }
    }
    BackHandler(active && showRecords) { showRecords = false }
    val byUri = remember(tracks) { tracks.associateBy { it.uri } }
    val availableHistory = remember(history, byUri) {
        val byStableId by lazy(LazyThreadSafetyMode.NONE) { tracks.associateBy { stableTrackId(it.uri) } }
        history.mapNotNull { entry ->
            val track = byUri[entry.trackUri] ?: byStableId[stableTrackId(entry.trackUri)]
            track?.let { entry to it }
        }
    }
    val recent = remember(availableHistory) { availableHistory.distinctBy { stableTrackId(it.second.uri) }.take(6) }
    val featured = remember(displayedFeed.featured, byUri) { displayedFeed.featured.mapNotNull(byUri::get) }
    val frequent = remember(displayedFeed.frequent, byUri) { displayedFeed.frequent.mapNotNull(byUri::get) }
    val rediscover = remember(displayedFeed.rediscover, byUri) { displayedFeed.rediscover.mapNotNull(byUri::get) }
    val favorites = remember(users) { users.filter { it.favorite }.map { it.uri }.toSet() }
    if (showRecords) {
        recordsState.SaveableStateProvider("listening-records") {
            ListeningRecordsScreen(
                vm, recordsTab, { recordsTab = it }, { showRecords = false }, history.isNotEmpty(),
                availableHistory, favorites, playlists, playback, bottomContentPadding, openPlayer,
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            // Observe the gesture without consuming it or competing with horizontal tab navigation.
            try {
                awaitPointerEventScope {
                    while (true) {
                        touchInProgress = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                    }
                }
            } finally {
                touchInProgress = false
            }
        },
        state = homeList,
        contentPadding = PaddingValues(bottom = bottomContentPadding + 20.dp),
    ) {
        item {
            HomeHeader(openRecords = { showRecords = true }, openSettings = openSettings)
        }
        if (updateVersion != null) item(key = "software_update") {
            TextButton(openUpdate, Modifier.padding(horizontal = LumaSpacing.Page)) {
                Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.update_available_short, updateVersion))
            }
        }
        if (tracks.isEmpty() || displayedFeed.ready && featured.isEmpty() && frequent.isEmpty() && rediscover.isEmpty()) {
            item(key = "empty-home") {
                EmptyHome(stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_detail))
                TextButton(addFolder, Modifier.padding(horizontal = 24.dp)) { Icon(Icons.Rounded.CreateNewFolder, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.common_add_folder)) }
            }
        }
        if (featured.isNotEmpty()) {
            item(key = "featured") {
                HomeShelf(if (displayedFeed.personalized) stringResource(R.string.home_personalized) else stringResource(R.string.home_library_picks), featured, featuredList, 190.dp, vm, openPlayer)
            }
        }
        if (frequent.isNotEmpty()) {
            item(key = "frequent") {
                HomeShelf(stringResource(R.string.home_frequent), frequent, frequentList, 134.dp, vm, openPlayer)
            }
        }
        if (rediscover.isNotEmpty()) {
            item(key = "rediscover") {
                HomeShelf(stringResource(R.string.home_rediscover), rediscover, rediscoverList, 134.dp, vm, openPlayer)
            }
        }
        if (tracks.isNotEmpty() || history.isNotEmpty()) {
            item(key = "recent") {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.home_recent), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    TextButton({
                        recordsTab = RecordsTab.History
                        showRecords = true
                    }) { Text(stringResource(R.string.common_view_all)) }
                }
            }
            if (history.isEmpty()) item {
                Text(stringResource(R.string.home_history_empty), Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(recent, key = { it.first.id }) { (_, track) ->
                Box(Modifier.padding(horizontal = 24.dp)) { TrackRow(track, track.uri in favorites, { vm.browseTrack(listOf(track), 0, openPlayer) }, { vm.favorite(track.uri) }, vm, playlists, playback.mediaId == track.uri, playback.playing) }
            }
        }
    }
}

@Composable
private fun HomeHeader(openRecords: () -> Unit, openSettings: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 14.dp)) {
        val recordsLabel = stringResource(R.string.common_listening_records)
        val showRecordsText = maxWidth >= 270.dp * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.common_home), Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
            if (showRecordsText) {
                TextButton(openRecords) {
                    Icon(Icons.Rounded.BarChart, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(recordsLabel, maxLines = 1)
                }
            } else {
                IconButton(openRecords) { Icon(Icons.Rounded.BarChart, recordsLabel, tint = MaterialTheme.colorScheme.primary) }
            }
            IconButton(openSettings) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.settings_title), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// A shelf scroll can request a full viewport even when only part of the last card remains.
private object HomeShelfScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(available.x, 0f)
}

@Composable
internal fun HomeShelf(
    title: String,
    tracks: List<Track>,
    state: LazyListState,
    cardWidth: Dp,
    vm: LumaViewModel,
    openPlayer: () -> Unit,
) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(title, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        LazyRow(
            modifier = Modifier.nestedScroll(HomeShelfScrollBoundary),
            state = state,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(tracks, key = { _, track -> track.uri }) { index, track ->
                LaunchedEffect(track.uri, track.detailState) { vm.ensureDetails(track.uri) }
                Column(
                    Modifier.width(cardWidth).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        .clickable { vm.browseRecommendation(tracks, index, openPlayer) }
                ) {
                    Artwork(track.artworkThumbnail ?: track.artwork, track.album, Modifier.fillMaxWidth().aspectRatio(1f), 16)
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            TrackText(track.title, Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                            TrackText(track.artist, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreHoriz, stringResource(R.string.library_track_actions)) }
                            AurioMenu(menu, { menu = false }) {
                                EditTrackMenuItem { menu = false; vm.openStudio(track) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun EmptyHome(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
