package jp.noppy.lumamusic.ui

import jp.noppy.lumamusic.data.PlayHistory
import jp.noppy.lumamusic.data.Track
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class HistoryDay(val date: LocalDate?, val entries: List<Pair<PlayHistory, Track>>)

internal fun groupHistoryByDay(history: List<Pair<PlayHistory, Track>>, zone: ZoneId): List<HistoryDay> =
    history.sortedWith(compareByDescending<Pair<PlayHistory, Track>> { it.first.playedAt }.thenByDescending { it.first.id })
        .groupBy { (entry, _) ->
            entry.playedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        }.map { (day, entries) -> HistoryDay(day, entries) }

internal enum class HistoryDateLabel { TODAY, YESTERDAY, THIS_YEAR, OTHER_YEAR }

internal fun historyDateLabel(date: LocalDate, today: LocalDate): HistoryDateLabel = when {
    date == today -> HistoryDateLabel.TODAY
    date == today.minusDays(1) -> HistoryDateLabel.YESTERDAY
    date.year == today.year -> HistoryDateLabel.THIS_YEAR
    else -> HistoryDateLabel.OTHER_YEAR
}
