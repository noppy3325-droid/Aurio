package jp.noppy.lumamusic.ui

import jp.noppy.lumamusic.data.PlayHistory
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.data.TrackPlaybackStats
import org.junit.Assert.*
import org.junit.Test

class HomeRecommendationsTest {
    private val now = 200 * 86_400_000L
    private fun track(id: String, artist: String = id) = Track(id, id, artist)
    private fun stats(id: String, plays: Long, daysAgo: Long) =
        TrackPlaybackStats(id, plays, plays / 2, now - daysAgo * 86_400_000L, now / 2, plays * 90_000)

    @Test fun ranksLifetimeFavoritesAndRediscoveriesSeparately() {
        val tracks = listOf(track("A"), track("B"), track("C"), track("D"), track("E"))
        val stats = listOf(stats("A", 60, 20), stats("B", 45, 1), stats("C", 2, 0), stats("D", 28, 90))
        val feed = recommendHome(tracks, stats, emptyMap(), emptySet(), emptySet(), now) { it }

        assertEquals("A", feed.frequent.first())
        assertEquals(setOf("A", "D"), feed.rediscover.toSet())
        assertEquals(listOf("A", "B", "D"), feed.frequent)
        assertEquals(setOf("C", "E"), feed.featured.toSet())
        assertTrue(feed.featured.intersect(feed.frequent.toSet()).isEmpty())
    }

    @Test fun avoidsArtistRunsWhenAlternativesExist() {
        val tracks = (1..5).map { track("a$it", "Same") } + listOf(track("b"), track("c"), track("d"))
        val stats = tracks.mapIndexed { i, track -> stats(track.uri, 100L - i * 5, 30) }
        val feed = recommendHome(tracks, stats, emptyMap(), emptySet(), emptySet(), now) { it }

        assertTrue(feed.featured.take(4).count { it.startsWith('a') } <= 2)
        assertTrue(feed.rediscover.take(4).count { it.startsWith('a') } <= 2)
    }

    @Test fun legacyHistoryAndFutureTimesKeepTracksOutOfRediscovery() {
        val feed = recommendHome(
            listOf(track("old"), track("future")),
            listOf(stats("old", 50, 90), stats("future", 500, -10)),
            mapOf("old" to now - 1000), emptySet(), emptySet(), now
        ) { it }

        assertTrue(feed.rediscover.isEmpty())
        assertEquals(setOf("old", "future"), feed.frequent.toSet())
    }

    @Test fun dormantTrackBecomesEligibleAtFourteenDays() {
        val track = track("A")
        val stat = stats("A", 5, 13)
        assertTrue(recommendHome(listOf(track), listOf(stat), emptyMap(), emptySet(), emptySet(), now) { it }.rediscover.isEmpty())
        assertEquals(
            listOf("A"),
            recommendHome(listOf(track), listOf(stat), emptyMap(), emptySet(), emptySet(), now + 86_400_000) { it }.rediscover
        )
    }

    @Test fun usesSavedMusicWhenNoStatsAndExcludesUnavailableTracks() {
        val tracks = listOf(track("library"), track("playlist"), track("favorite"))
        val feed = recommendHome(
            tracks, listOf(stats("removed", 500, 90)), emptyMap(),
            setOf("favorite", "removed"), setOf("playlist"), now
        ) { it }
        assertTrue(feed.frequent.isEmpty())
        assertTrue(feed.rediscover.isEmpty())
        assertEquals(listOf("favorite", "playlist", "library"), feed.featured)
        assertFalse(feed.personalized)
    }

    @Test fun excludesAllFrequentIdsIncludingAlternateGrantsButKeepsDifferentRecordingsWithSameTitle() {
        val tracks = (1..7).map { index -> track("id$index") } + listOf(
            Track("id1-alias", "id1", "id1"),
            Track("cover", "id1", "Another artist"),
        )
        val stats = (1..7).map { stats("id$it", 40L - it, 30) }
        val feed = recommendHome(tracks, stats, emptyMap(), emptySet(), emptySet(), now) { it.removeSuffix("-alias") }
        assertEquals(6, feed.frequent.size)
        assertEquals(setOf("id7", "cover"), feed.featured.toSet())
        assertTrue(feed.featured.intersect(feed.frequent.toSet()).isEmpty())
    }

    @Test fun rediscoversAnOlderLightlyPlayedTrackAndIncludesUnplayedMusic() {
        val tracks = listOf(track("anchor", "Preferred"), track("old", "Preferred"), track("recent", "Preferred"), track("new"))
        val stats = listOf(stats("anchor", 40, 1), stats("old", 2, 59), stats("recent", 2, 0))
        val feed = recommendHome(tracks, stats, emptyMap(), emptySet(), emptySet(), now) { it }
        assertEquals(listOf("anchor"), feed.frequent)
        assertEquals(listOf("old", "new", "recent"), feed.featured)
        assertEquals(feed, recommendHome(tracks.reversed(), stats, emptyMap(), emptySet(), emptySet(), now) { it })
    }

    @Test fun dropsUnavailableTracksAndDoesNotRefillWithFrequentMusic() {
        val tracks = listOf(track("history"), track("deleted"))
        val stats = listOf(stats("history", 4, 1), stats("deleted", 5, 2))
        var checks = 0
        val feed = recommendHome(tracks, stats, emptyMap(), emptySet(), emptySet(), now,
            isAvailable = { checks++; it.uri != "deleted" }) { it }
        assertEquals(listOf("history"), feed.frequent)
        assertTrue(feed.featured.isEmpty())
        assertEquals(2, checks)
        assertTrue(recommendHome(emptyList(), stats, emptyMap(), emptySet(), emptySet(), now) { it }.featured.isEmpty())
    }

    @Test fun recentOrderStaysIntactWhileFrequentExcludesEveryRecentIdentity() {
        val tracks = listOf(track("often"), track("often-alias"), track("last"), track("older"),
            Track("cover", "last", "Different artist"))
        val rows = listOf("last", "missing", "often-alias", "often").mapIndexed { index, uri ->
            PlayHistory((4 - index).toLong(), uri, now - index)
        }
        val identity: (String) -> String = { it.removeSuffix("-alias") }
        val recent = recentHomeTracks(tracks, rows, identity)
        val stats = listOf(stats("often", 20, 0), stats("last", 12, 0), stats("older", 5, 2), stats("cover", 4, 2))
        val feed = recommendHome(tracks, stats, emptyMap(), emptySet(), emptySet(), now, recent = recent, trackId = identity)

        assertEquals(listOf("last", "often-alias"), feed.recent)
        assertEquals(listOf("older", "cover"), feed.frequent)
        assertTrue(feed.frequent.map(identity).intersect(feed.recent.map(identity).toSet()).isEmpty())
    }

    @Test fun leavesFrequentEmptyWhenRecentIncludesEveryCandidate() {
        val feed = recommendHome(
            listOf(track("often"), track("last")), listOf(stats("often", 12, 0), stats("last", 4, 0)),
            mapOf("often" to now - 1, "last" to now), emptySet(), emptySet(), now, recent = listOf("last", "often"),
        ) { it }
        assertTrue(feed.frequent.isEmpty())
        assertEquals(listOf("last", "often"), feed.recent)
        assertTrue(feed.featured.isEmpty())
        assertTrue(feed.personalized)
    }
}
