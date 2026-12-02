package jp.noppy.lumamusic.core

import org.junit.Assert.*
import org.junit.Test

class LyricsDraftTest {
    @Test fun externalLrcExpandsAndStablySortsTimestamps() {
        val draft = LyricsDraft.fromText("[00:01][00:10]A\n[00:05]B\n[00:05]C", lrc = true)
        assertEquals(listOf(1000L, 5000L, 5000L, 10000L), draft.lines.map { it.timeMs })
        assertEquals(listOf("A", "B", "C", "A"), draft.lines.map { it.text })
        assertTrue(draft.issues(20000).isEmpty())
    }

    @Test fun correctingTextPreservesTimestampsAndHeadersOnReload() {
        val draft = LyricsDraft.fromText("[ti:Original]\n[00:01]one\n[00:02]二行目", lrc = true)
        val edited = draft.editPlainText("One\n二行め").draft
        assertEquals(draft.headers, edited.headers)
        assertEquals(listOf(1000L, 2000L), edited.lines.map { it.timeMs })
        val reloaded = LyricsDraft.fromText(edited.toLrc("Fallback", ""), lrc = true)
        assertEquals(edited.lines, reloaded.lines)
        assertTrue("[ti:Original]" in reloaded.headers)
    }

    @Test fun insertingAndRemovingLinesPreservesUniqueAnchors() {
        val draft = LyricsDraft.fromText("[00:01]A\n[00:02]B\n[00:03]C", lrc = true)
        val inserted = draft.editPlainText("intro\nA\nnew\nB\nC\nend")
        assertEquals(listOf(null, 1000L, null, 2000L, 3000L, null), inserted.draft.lines.map { it.timeMs })
        assertEquals(3, inserted.unset)
        val removed = draft.editPlainText("A\nC")
        assertEquals(listOf(1000L, 3000L), removed.draft.lines.map { it.timeMs })
        assertEquals(1, removed.lost)
    }

    @Test fun ambiguousRepeatedLineDeletionAndReorderDoNotGuess() {
        val draft = LyricsDraft.fromText("[00:01]A\n[00:02]same\n[00:03]same\n[00:04]B", lrc = true)
        val deletion = draft.editPlainText("A\nsame\nB")
        assertEquals(listOf(1000L, null, 4000L), deletion.draft.lines.map { it.timeMs })
        assertEquals(2, deletion.lost)
        val moved = draft.editPlainText("B\nsame\nsame\nA")
        assertEquals(4, moved.lost)
        assertTrue(LyricsIssue.UNTIMED in moved.draft.issues(10000))
        assertTrue(moved.draft.withoutTiming().issues(10000).isEmpty())
        assertEquals(4, draft.timedCount)
    }

    @Test fun externalImportPreservesUnknownHeadersAndInvalidText() {
        val draft = LyricsDraft.fromText("\uFEFF[custom:keep]\r\n[offset:5]\r\n[00:01.123][00:03][00:02]A\r\n[00:67]invalid", lrc = true)
        assertEquals(listOf("[custom:keep]"), draft.headers)
        assertEquals(listOf(1128L, 2005L, 3005L, null), draft.lines.map { it.timeMs })
        assertEquals("[00:67]invalid", draft.lines.last().text)
        assertTrue(LyricsIssue.UNTIMED in draft.issues(10000))
        assertTrue(LyricsIssue.UNTIMED in LyricsDraft.fromText("[00:67]invalid", true).issues(10000))
    }
    @Test fun exportedLrcKeepsMillisecondsTextAndLineOrder() {
        val draft = LyricsDraft.fromText("[offset:5]\n[00:01.230]  日本語 ♪  \n[00:12.999] English!", lrc = true)
        val export = draft.toLrc("朝", "Aurio")
        assertEquals("[ti:朝]\n[ar:Aurio]\n[00:01.235]  日本語 ♪  \n[00:13.004] English!", export)
        assertEquals(draft.lines, LyricsDraft.fromText(export, lrc = true).lines)
    }

    @Test fun recordingAdvancesAndNeverSortsUserLines() {
        val source = LyricsDraft.fromText("first\n\nthird", lrc = false)
        val timed = source.setTime(0, 400, advance = true).setTime(1, 250, advance = true)
        assertEquals(2, timed.selected)
        assertEquals("first\n\nthird", timed.plainText())
        assertEquals(setOf(LyricsIssue.OUT_OF_ORDER, LyricsIssue.UNTIMED), timed.issues(1000))
        assertTrue(LyricsIssue.OUT_OF_RANGE in timed.shift(-500).issues(1000))
        assertTrue(LyricsIssue.OUT_OF_RANGE in timed.shift(800).issues(1000))
    }

    @Test fun blankLinesDoNotRequireTimestamps() {
        val draft = LyricsDraft.fromText("[00:01.234]Line one\n\n[00:02.345]Line two\n", lrc = true)
        assertTrue(draft.issues(3000).isEmpty())
        assertEquals(draft.lines, LyricsDraft.fromText(draft.toLrc("Track", "Artist"), lrc = true).lines)
    }

    @Test fun timeEntrySupportsMillisecondsAndRejectsOverflow() {
        assertEquals(62_345L, parseLyricTime("01:02.345"))
        assertEquals(-100L, parseLyricTime("-00:00.1"))
        assertNull(parseLyricTime("12:65"))
        assertNull(parseLyricTime("9999999999999999999999999:00"))
    }
}
