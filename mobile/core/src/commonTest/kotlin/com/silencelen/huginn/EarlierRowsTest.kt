package com.silencelen.huginn

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierRows
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.prependTranscriptPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Keeping the reader's place when a page lands above them (H1), and finding the
 * row an entry of the person's index names (the ruler's tick, D3b).
 */
class EarlierRowsTest {

    private fun ev(seq: Int, kind: String, text: String = "", side: Boolean = false, at: Long? = null) =
        TranscriptEvent(seq = seq, kind = kind, text = text, sidechain = side, at = at)

    @Test
    fun `a subagent run that merges across the seam is still the row the reader was on`() {
        // The reader is looking at a subagent card at the top of what is loaded.
        val current = TranscriptPage(
            events = listOf(ev(1, "user", "task", side = true), ev(2, "assistant", "step", side = true), ev(3, "assistant", "done")),
            windowStart = 500,
        )
        val rows = TranscriptGroups.group(current.events)
        val keys = TranscriptGroups.keys(rows)
        assertEquals("a1", keys[0])
        val seen = listOf(EarlierRows.Seen(EarlierRows.seqOfKey(keys[0])!!, -40), EarlierRows.Seen(3, 300))
        // The older page ENDS inside the same run: the card's key changes, which
        // is where a LazyColumn's own key anchoring gives up and the view jumps.
        val older = TranscriptPage(
            events = listOf(ev(1, "assistant", "earlier"), ev(2, "user", "the parent's task", side = true), ev(3, "assistant", "first step", side = true)),
            windowStart = 0,
        )
        val after = TranscriptGroups.group(prependTranscriptPage(current, older).events)
        val afterKeys = TranscriptGroups.keys(after)
        assertFalse("a1" in afterKeys, "the premise: the run's key moved")
        val target = EarlierRows.restore(seen, after)!!
        assertEquals(1, target.first, "the merged card, below the one new row")
        assertEquals(-40, target.second, "at the offset it had")
        assertTrue(after[target.first] is TranscriptGroups.Row.Subagents)
    }

    @Test
    fun `the anchor skips rows that are not transcript rows and rows that went away`() {
        assertEquals(12, EarlierRows.seqOfKey("s12"))
        assertEquals(12, EarlierRows.seqOfKey("s12#2"))
        assertEquals(-7, EarlierRows.seqOfKey("a-7"))
        assertNull(EarlierRows.seqOfKey("queued-notes"))
        assertNull(EarlierRows.seqOfKey(EarlierRows.RETRY_KEY))
        assertNull(EarlierRows.seqOfKey(7))
        val rows = TranscriptGroups.group(listOf(ev(5, "assistant", "x"), ev(6, "user", "y")))
        assertEquals(1 to 0, EarlierRows.restore(listOf(EarlierRows.Seen(99, -3), EarlierRows.Seen(6, 0)), rows))
        assertNull(EarlierRows.restore(listOf(EarlierRows.Seen(99, -3)), rows))
    }

    @Test
    fun `the row for a mark - exact at, else the preview, else the first one at or after`() {
        val rows = TranscriptGroups.group(
            listOf(
                ev(1, "user", "alpha", at = 100),
                ev(2, "assistant", "reply"),
                ev(3, "user", "a subagent prompt", side = true, at = 150),
                ev(4, "user", "queued\u0007 later   delivered text that is long", at = 260),
                ev(5, "user", "beta", at = 300),
            ),
        )
        assertEquals(0, EarlierRows.rowFor(rows, 100, "alpha"))
        // A queued message is indexed at its enqueue and a page that splits the
        // enqueue from its delivery draws it lower: found by its words.
        assertEquals(3, EarlierRows.rowFor(rows, 200, "queued later delivered…"))
        assertEquals(4, EarlierRows.rowFor(rows, 280, "something that is not here"))
        assertEquals(3, EarlierRows.rowFor(rows, 200, null))
        assertNull(EarlierRows.rowFor(rows, 400, "beta"), "nothing at or after it")
        // Never a side chain's prompt, which is not the person's.
        assertEquals(3, EarlierRows.rowFor(rows, 150, "a subagent prompt"))
    }

    @Test
    fun `a preview is cleaned the way the daemon cleans it`() {
        assertEquals("a b c", EarlierRows.previewLine("  a\u202Eb\n\tc  "))
        assertEquals("x y", EarlierRows.previewLine("x\u200By"))
        assertEquals("tag here", EarlierRows.previewLine("tag\uDB40\uDC41here"))
    }

    @Test
    fun `near the top is three screens of rows, and an empty screen counts as one row`() {
        assertTrue(EarlierRows.nearTop(firstRow = 0, rowsOnScreen = 10))
        assertTrue(EarlierRows.nearTop(firstRow = 29, rowsOnScreen = 10))
        assertFalse(EarlierRows.nearTop(firstRow = 30, rowsOnScreen = 10))
        assertTrue(EarlierRows.nearTop(firstRow = 2, rowsOnScreen = 0))
        assertFalse(EarlierRows.nearTop(firstRow = 3, rowsOnScreen = 0))
    }
}
