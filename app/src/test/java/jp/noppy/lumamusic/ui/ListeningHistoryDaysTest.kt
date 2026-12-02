package jp.noppy.lumamusic.ui

import jp.noppy.lumamusic.data.PlayHistory
import jp.noppy.lumamusic.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ListeningHistoryDaysTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val track = Track("track", "Same track")

    private fun record(id: Long, timestamp: String) =
        PlayHistory(id, track.uri, Instant.parse(timestamp).toEpochMilli()) to track

    @Test fun keepsEveryPlayAndUsesRecordIdAsTheTieBreak() {
        val history = listOf(
            record(1, "2026-12-01T14:59:00Z"),
            record(2, "2026-12-01T15:00:00Z"),
            record(3, "2026-12-01T15:00:00Z"),
            record(4, "2026-12-02T10:15:00Z"),
        )
        val groups = groupHistoryByDay(history, tokyo)
        assertEquals(listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1)), groups.map { it.date })
        assertEquals(listOf(listOf(4L, 3L, 2L), listOf(1L)), groups.map { day -> day.entries.map { it.first.id } })
        assertEquals(1, groupHistoryByDay(history.take(3), ZoneId.of("UTC")).size)
    }

    @Test fun repeatedLocalHourDuringDstKeepsBothRecordsInAbsoluteOrder() {
        val history = listOf(record(1, "2026-11-01T05:30:00Z"), record(2, "2026-11-01T06:30:00Z"))
        val day = groupHistoryByDay(history, ZoneId.of("America/New_York")).single()
        assertEquals(LocalDate.of(2026, 11, 1), day.date)
        assertEquals(listOf(2L, 1L), day.entries.map { it.first.id })
    }

    @Test fun separatesUnknownTimesAndRelabelsYesterdayAcrossNewYear() {
        val date = LocalDate.of(2026, 12, 31)
        assertEquals(HistoryDateLabel.TODAY, historyDateLabel(date, date))
        assertEquals(HistoryDateLabel.YESTERDAY, historyDateLabel(date, date.plusDays(1)))
        assertEquals(HistoryDateLabel.OTHER_YEAR, historyDateLabel(date, date.plusDays(2)))
        assertEquals(HistoryDateLabel.THIS_YEAR, historyDateLabel(date.minusDays(2), date))
        val valid = record(2, "2026-12-31T15:00:00Z")
        val unknown = PlayHistory(1, track.uri, 0) to track
        assertEquals(listOf(date.plusDays(1), null), groupHistoryByDay(listOf(unknown, valid), tokyo).map { it.date })
        assertEquals(emptyList<HistoryDay>(), groupHistoryByDay(emptyList(), tokyo))
    }
}
