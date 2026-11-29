package jp.noppy.lumamusic.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.MusicPlaylist
import jp.noppy.lumamusic.data.PlayHistory
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.playback.PlaybackUi
import java.text.DateFormat
import java.util.Date

internal enum class RecordsTab(@StringRes val label: Int) {
    Summary(R.string.records_summary),
    History(R.string.records_history),
}

@Composable
internal fun ListeningRecordsScreen(
    vm: LumaViewModel,
    tab: RecordsTab,
    onTab: (RecordsTab) -> Unit,
    onBack: () -> Unit,
    hasHistory: Boolean,
    history: List<Pair<PlayHistory, Track>>,
    favorites: Set<String>,
    playlists: List<MusicPlaylist>,
    playback: PlaybackUi,
    bottomPadding: Dp,
    play: () -> Unit,
) {
    val overview by vm.listening.collectAsStateWithLifecycle()
    val summaryList = rememberLazyListState()
    val historyList = rememberLazyListState()
    var sortByTime by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    val colors = MaterialTheme.colorScheme
    val ranking = if (sortByTime) overview.longestListened else overview.mostPlayed
    val rankStyle = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
    val rankWidth = if (tab == RecordsTab.Summary && ranking.isNotEmpty()) {
        val measurer = rememberTextMeasurer()
        val lastRank = stringResource(R.string.records_rank, ranking.size)
        val pixels = measurer.measure(lastRank, style = rankStyle, softWrap = false, maxLines = 1).size.width
        with(LocalDensity.current) { maxOf(32.dp, pixels.toDp()) }
    } else 32.dp
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 14.dp)) {
            CraftedPageHeader(
                title = stringResource(R.string.records_title),
                onBack = onBack,
                backLabel = stringResource(R.string.records_back),
                trailing = {
                    if (hasHistory || overview.plays > 0) {
                        CraftedButton(
                            stringResource(R.string.records_clear),
                            onClick = { confirmClear = true },
                            destructive = true,
                        )
                    }
                },
            )
        }
        RecordsChoices(Modifier.padding(horizontal = LumaSpacing.Page)) {
            RecordsTab.entries.forEach { option ->
                CraftedChoiceChip(stringResource(option.label), tab == option) { onTab(option) }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = if (tab == RecordsTab.Summary) summaryList else historyList,
            contentPadding = libraryListPadding(bottomPadding + LumaSpacing.Medium, top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(LumaSpacing.Small),
        ) {
            if (tab == RecordsTab.History) {
                if (history.isEmpty()) item(key = "history-empty") {
                    val message = if (hasHistory) R.string.records_history_library_empty else R.string.records_history_empty
                    RecordsEmpty(stringResource(message))
                }
                items(history, key = { it.first.id }, contentType = { "history" }) { (entry, track) ->
                    Column {
                        Text(
                            date.format(Date(entry.playedAt)),
                            Modifier.padding(start = 4.dp, top = 6.dp).semantics { heading() },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                        TrackRow(track, track.uri in favorites, { vm.browseTrack(listOf(track), 0, play) },
                            { vm.favorite(track.uri) }, vm, playlists, playback.mediaId == track.uri, playback.playing)
                    }
                }
            } else {
                item(key = "totals") { ListeningTotals(overview) }
                if (overview.plays == 0L) item(key = "summary-empty") {
                    RecordsEmpty(stringResource(R.string.records_summary_empty))
                }
                if (ranking.isNotEmpty()) {
                    item(key = "ranking-header") {
                        Column(Modifier.padding(top = LumaSpacing.Small)) {
                            Text(
                                stringResource(R.string.records_leaderboard),
                                Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            RecordsChoices {
                                CraftedChoiceChip(stringResource(R.string.records_order_play_count), !sortByTime) { sortByTime = false }
                                CraftedChoiceChip(stringResource(R.string.records_order_play_time), sortByTime) { sortByTime = true }
                            }
                        }
                    }
                    itemsIndexed(ranking, key = { _, item -> item.stats.stableTrackId }, contentType = { _, _ -> "rank" }) { index, item ->
                        ListeningRankRow(index + 1, item, rankWidth, rankStyle) {
                            vm.browseTrack(listOf(item.track), 0, play)
                        }
                    }
                } else if (overview.plays > 0) item(key = "ranking-empty") {
                    RecordsEmpty(stringResource(R.string.records_summary_no_tracks))
                }
                item(key = "explanation") {
                    CraftedNote(
                        stringResource(R.string.records_explanation),
                        Modifier.padding(top = LumaSpacing.Small),
                    )
                }
            }
        }
    }
    if (confirmClear) CraftedDialog(
        title = stringResource(R.string.records_clear_title),
        onDismiss = { confirmClear = false },
        confirmLabel = stringResource(R.string.records_clear),
        onConfirm = {
            vm.clearHistory()
            confirmClear = false
        },
        dismissLabel = stringResource(R.string.records_cancel),
        destructive = true,
    ) { Text(stringResource(R.string.records_clear_warning)) }
}

@Composable
private fun RecordsChoices(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(LumaSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(LumaSpacing.Small),
    ) { content() }
}

@Composable
private fun RecordsEmpty(message: String) {
    CraftedGroup {
        Text(
            message,
            Modifier.padding(LumaSpacing.Medium),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ListeningTotals(overview: ListeningOverview) {
    val typography = MaterialTheme.typography
    CraftedGroup {
        ListeningMetric(
            stringResource(R.string.records_total_time),
            listeningTime(overview.audibleMs, overview.plays),
            typography.headlineLarge,
            Modifier.padding(LumaSpacing.Medium),
        )
        CraftedDivider()
        Row(
            Modifier.fillMaxWidth().padding(LumaSpacing.Medium),
            horizontalArrangement = Arrangement.spacedBy(LumaSpacing.Medium),
        ) {
            ListeningMetric(
                stringResource(R.string.records_plays),
                listeningPlayCount(overview.plays),
                typography.titleLarge,
                Modifier.weight(1f),
            )
            ListeningMetric(
                stringResource(R.string.records_tracks),
                pluralStringResource(R.plurals.records_track_count, overview.trackCount, overview.trackCount),
                typography.titleLarge,
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ListeningMetric(label: String, value: String, valueStyle: TextStyle, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = valueStyle.copy(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun ListeningRankRow(rank: Int, item: ListeningTrack, rankWidth: Dp, rankStyle: TextStyle, play: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val track = item.track
    Row(
        Modifier.fillMaxWidth().clip(LumaShapes.Artwork).clickable(role = Role.Button, onClick = play)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.records_rank, rank),
            Modifier.width(rankWidth),
            style = rankStyle,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.End,
            softWrap = false,
            maxLines = 1,
        )
        Artwork(track.artworkThumbnail ?: track.artwork, track.album, Modifier.size(48.dp), 10)
        Column(Modifier.weight(1f)) {
            TrackText(track.title)
            TrackText(track.artist, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text(
                stringResource(
                    R.string.records_rank_stats,
                    listeningPlayCount(item.stats.validPlayCount),
                    listeningTime(item.stats.totalAudibleMs, item.stats.validPlayCount),
                ),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun listeningPlayCount(plays: Long): String =
    pluralStringResource(R.plurals.records_play_count, plays.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), plays)

@Composable
private fun listeningTime(milliseconds: Long, plays: Long): String {
    val seconds = milliseconds / 1_000
    val hours = seconds / 3_600
    val minutes = (seconds % 3_600) / 60
    return when {
        hours > 0 -> stringResource(R.string.records_duration_hours_minutes, hours, minutes)
        minutes > 0 -> stringResource(R.string.records_duration_minutes_seconds, minutes, seconds % 60)
        seconds > 0 -> stringResource(R.string.records_duration_seconds, seconds)
        milliseconds > 0 -> stringResource(R.string.records_duration_subsecond)
        plays > 0 -> stringResource(R.string.records_duration_missing)
        else -> stringResource(R.string.records_duration_seconds, 0)
    }
}
