package jp.noppy.lumamusic.core

import org.junit.Assert.*
import org.junit.Test

class LyricsDraftTest {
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
