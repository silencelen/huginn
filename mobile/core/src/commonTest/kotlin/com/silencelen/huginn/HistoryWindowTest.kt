package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.MAX_WINDOW_EVENTS
import com.silencelen.huginn.ui.RulerMarks
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The window a conversation keeps (D3b), against a fake transcript that pages the
 * way the daemon does: the 2400-event ceiling never trims the rows being read,
 * a trim never leaves a gap, a jump far back loads a window around the entry
 * instead of every page between, and the ruler's geometry.
 */
class HistoryWindowTest {

    /**
     * [size] records of one event each, record i at byte 100 * i. [users] are the
     * person's (they carry `at`, as the daemon stamps them).
     */
    private class Fake(var size: Int, val users: Set<Int> = emptySet()) {
        var reads = 0
        fun byte(i: Int) = 100L * i
        private fun ev(i: Int, seq: Int) = TranscriptEvent(
            seq = seq,
            kind = if (i in users) "user" else "assistant",
            text = "e$i",
            at = if (i in users) byte(i) else null,
        )
        private fun pageOf(from: Int, to: Int, windowStart: Long, nextOffset: Long, title: String? = null) = TranscriptPage(
            events = (from until to).mapIndexed { k, i -> ev(i, k + 1) },
            windowStart = windowStart,
            nextOffset = nextOffset,
            truncated = from > 0,
            claudeSessionId = "cs-1",
            title = title,
        )

        /**
         * `?offset=&until=`: the newest [limit] whole records from [offset] to [until];
         * appd ends the page at the last whole record, and says so in nextOffset.
         */
        fun between(offset: Long, until: Long, limit: Int = 400): TranscriptPage {
            reads++
            val first = ((offset + 99) / 100).toInt()
            val end = maxOf(first, (until / 100).toInt().coerceAtMost(size))
            val from = maxOf(first, end - limit)
            return pageOf(from, end, byte(from), byte(end))
        }

        /** `?until=`: the last [limit] events before [until]. */
        fun until(until: Long, limit: Int = 400): TranscriptPage {
            reads++
            val end = (until / 100).toInt().coerceAtMost(size)
            val from = maxOf(0, end - limit)
            return pageOf(from, end, byte(from), until)
        }

        /** A tail read: cold (the last [limit]) or resuming from [offset]. */
        fun tail(offset: Long?, limit: Int = 400, title: String? = null): TranscriptPage {
            if (offset == null) {
                val from = maxOf(0, size - limit)
                return pageOf(from, size, byte(from), byte(size), title)
            }
            return pageOf((offset / 100).toInt(), size, offset, byte(size), title)
        }
    }

    private fun TranscriptWindow.nums() = page!!.events.map { it.text!!.drop(1).toInt() }

    /** Every event once, in order, with nothing missing between the first and the last. */
    private fun assertContiguous(w: TranscriptWindow) {
        val n = w.nums()
        assertEquals((n.first()..n.last()).toList(), n, "the window has a hole or a repeat")
        assertEquals(n.map { it }.toSet().size, n.size)
    }

    private fun opened(f: Fake) = HistoryWindow.tail(TranscriptWindow(), f.tail(null), reading = false)

    private fun pagedBack(f: Fake, pages: Int): TranscriptWindow {
        var w = opened(f)
        repeat(pages) { w = HistoryWindow.prepend(w, f.until(w.start!!)) }
        return w
    }

    private fun poll(f: Fake, w: TranscriptWindow, grow: Int, reading: Boolean, title: String? = null): TranscriptWindow {
        val off = w.page!!.nextOffset
        f.size += grow
        return HistoryWindow.tail(w, f.tail(off, title = title), reading)
    }

    @Test
    fun `following, a full window drops its oldest at a page seam and the next earlier page refills it exactly`() {
        val f = Fake(3000)
        var w = pagedBack(f, 4)
        assertEquals(2000, w.page!!.events.size)
        repeat(5) { w = poll(f, w, 100, reading = false) }
        val n = w.nums()
        assertTrue(n.size <= MAX_WINDOW_EVENTS, "bounded: ${n.size}")
        assertTrue(n.size >= 600, "the tail's own share is kept: ${n.size}")
        assertEquals(f.size - 1, n.last(), "the newest stays")
        assertContiguous(w)
        // THE GAP: the handle moved with the trim, so the page before it ends exactly
        // where the window now begins.
        assertEquals(f.byte(n.first()), w.start, "the handle moved with the trim")
        assertEquals(w.start, w.page!!.windowStart)
        val refill = f.until(w.start!!)
        assertEquals(n.first() - 1, refill.events.last().text!!.drop(1).toInt(), "no gap after a trim")
        assertNull(w.end, "following, the window still reaches the tail")
    }

    @Test
    fun `reading history, the rows in view are never trimmed and a full window stops taking the tail`() {
        val f = Fake(3000)
        var w = pagedBack(f, 4)
        val first = w.nums().first()
        repeat(4) { w = poll(f, w, 100, reading = true) }
        assertEquals(2400, w.page!!.events.size, "under the ceiling the tail still arrives")
        assertEquals(first, w.nums().first())
        assertNull(w.end)
        val before = w.nums()
        w = poll(f, w, 100, reading = true, title = "renamed")
        assertEquals(before, w.nums(), "the rows being read stay, and nothing is appended past the ceiling")
        assertEquals(f.byte(before.last() + 1), w.end, "the window now stops where the dropped part begins")
        assertEquals("renamed", w.page!!.title, "the header still follows the session")
        // Detached, even a following reader at the window's bottom gets no rows from the tail.
        w = poll(f, w, 50, reading = false)
        assertEquals(before, w.nums())
        assertContiguous(w)
    }

    @Test
    fun `paging back past the ceiling drops the newest part at a seam, never the page just asked for`() {
        val f = Fake(5000)
        var w = pagedBack(f, 5)
        assertEquals(2400, w.page!!.events.size)
        assertNull(w.end)
        w = HistoryWindow.prepend(w, f.until(w.start!!))
        val n = w.nums()
        assertTrue(n.size <= MAX_WINDOW_EVENTS, "bounded: ${n.size}")
        assertEquals(2200, n.first(), "the page asked for is all there")
        assertContiguous(w)
        assertEquals(f.byte(n.last() + 1), w.end, "detached exactly where the dropped part began")
        // And again: the window slides back.
        w = HistoryWindow.prepend(w, f.until(w.start!!))
        assertEquals(1800, w.nums().first())
        assertEquals(f.byte(w.nums().last() + 1), w.end)
        assertContiguous(w)
    }

    @Test
    fun `back to the latest replaces a detached window with the tail, every seq new`() {
        val f = Fake(5000)
        var w = pagedBack(f, 6)
        assertNotNull(w.end)
        val oldSeqs = w.page!!.events.map { it.seq }.toSet()
        w = HistoryWindow.reattach(w, f.tail(null))
        assertNull(w.end)
        assertEquals(f.size - 1, w.nums().last())
        assertEquals(f.byte(w.nums().first()), w.start)
        assertTrue(w.page!!.events.none { it.seq in oldSeqs } && w.page!!.events.all { it.seq > oldSeqs.max() })
        w = poll(f, w, 10, reading = false)
        assertContiguous(w)
    }

    @Test
    fun `a jump far back is judged by the window's own density, and ends at the next message`() {
        val f = Fake(20_000, users = setOf(100, 5000, 5005, 5010, 19_990))
        val w = opened(f)
        val index = PersonIndex(f.users.sorted().map { PersonMark(f.byte(it), text = "e$it") }, size = f.byte(f.size))
        assertFalse(HistoryWindow.isFar(w, f.byte(19_990)), "loaded: not a jump at all")
        assertFalse(HistoryWindow.isFar(w, f.byte(19_500)), "a page or two back is walked")
        assertTrue(HistoryWindow.isFar(w, f.byte(5005)))
        assertEquals(f.byte(5010), HistoryWindow.farEnd(index, f.byte(5005)))
        assertEquals(index.size, HistoryWindow.farEnd(index, f.byte(19_990)), "the newest message's window ends where the index does")
        assertNull(HistoryWindow.farEnd(null, f.byte(5005)), "no index, no window")
        assertFalse(HistoryWindow.isFar(TranscriptWindow(), 0L))
    }

    @Test
    fun `a ruler jump to an old tick reads a window around it, not every page between`() = runTest {
        val f = Fake(20_000, users = setOf(100, 5000, 5005, 5010, 19_990))
        val index = PersonIndex(f.users.sorted().map { PersonMark(f.byte(it), text = "e$it") }, size = f.byte(f.size))
        var w = opened(f)
        val pager = EarlierPager(
            scope = backgroundScope,
            start = { w.start },
            read = { until -> f.until(until) },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { index },
            far = { at -> if (HistoryWindow.isFar(w, at)) HistoryWindow.farEnd(index, at) else null },
            around = { pages, end -> w = HistoryWindow.around(w, pages, end) },
        )
        val reads = f.reads
        val got = async { pager.loadUntil(f.byte(5005)) }
        runCurrent()
        assertTrue(got.await())
        assertEquals(1, f.reads - reads, "one page, not the 37 between")
        assertTrue(5005 in w.nums())
        assertEquals(f.byte(5010), w.end, "detached: the newest part is not loaded")
        assertEquals(f.byte(5005), pager.reveal.value!!.at)
        assertEquals("e5005", pager.reveal.value!!.preview)
        assertContiguous(w)
        // Scrolling up from there pages back as usual.
        pager.loadEarlier()
        runCurrent()
        assertContiguous(w)
        assertEquals(f.byte(5010), w.end)
    }

    @Test
    fun `a far entry in a turn longer than the ceiling reads the page that starts at it, in a bounded number of reads`() = runTest {
        val f = Fake(20_000, users = setOf(100, 9000, 19_990))
        val index = PersonIndex(f.users.sorted().map { PersonMark(f.byte(it), text = "e$it") }, size = f.byte(f.size))
        var w = opened(f)
        val pager = EarlierPager(
            scope = backgroundScope,
            start = { w.start },
            read = { until -> f.until(until) },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { index },
            far = { at -> if (HistoryWindow.isFar(w, at)) HistoryWindow.farEnd(index, at) else null },
            around = { pages, end -> w = HistoryWindow.around(w, pages, end) },
            below = EarlierPager.Below(
                end = { w.end },
                until = { HistoryWindow.nextBelow(w, index, f.byte(f.size)) },
                read = { from, until -> f.between(from, until) },
                put = { pages, end -> w = HistoryWindow.append(w, pages, end, f.byte(f.size)) },
            ),
        )
        val reads = f.reads
        val got = async { pager.loadUntil(f.byte(100)) }
        runCurrent()
        assertTrue(got.await())
        assertTrue(f.reads - reads <= EarlierPager.MAX_READS, "${f.reads - reads} reads for one tap, not the 22 pages of the turn")
        val n = w.nums()
        assertEquals(100, n.first(), "the entry is the window's first row")
        assertTrue(n.size <= MAX_WINDOW_EVENTS, "bounded: ${n.size}")
        assertEquals(f.byte(n.last() + 1), w.end, "the window ends where appd ended the page")
        assertContiguous(w)
        // The rest of the turn loads below as the reader scrolls down, with nothing missing.
        pager.loadLater()
        runCurrent()
        assertEquals(f.byte(w.nums().last() + 1), w.end)
        assertContiguous(w)
    }

    @Test
    fun `a restart empties the window and the next page opens it again`() {
        val f = Fake(3000)
        var w = pagedBack(f, 2)
        w = HistoryWindow.tail(w, f.tail(w.page!!.nextOffset).copy(claudeSessionId = "cs-2"), reading = true)
        assertTrue(w.page!!.events.isEmpty())
        assertNull(w.start)
        val next = f.tail(null).copy(claudeSessionId = "cs-2")
        w = HistoryWindow.tail(w, next, reading = true)
        assertEquals(next.windowStart, w.start)
        assertEquals(next.windowStart, w.page!!.windowStart)
        assertEquals(400, w.page!!.events.size)
    }

    // ------------------------------------------------------------- the ruler

    private fun user(seq: Int, at: Long, queued: Boolean = false) =
        TranscriptEvent(seq = seq, kind = "user", text = "u$seq", at = at, queued = queued)

    private fun say(seq: Int) = TranscriptEvent(seq = seq, kind = "assistant", text = "a$seq")

    @Test
    fun `ticks stand at their place in the whole conversation, loaded or not`() {
        val index = PersonIndex(listOf(PersonMark(0), PersonMark(2_500), PersonMark(7_500)), size = 10_000)
        val total = RulerMarks.total(index, end = 10_000)
        assertEquals(10_000, total)
        assertEquals(listOf(0f, 0.25f, 0.75f), index.messages.map { RulerMarks.fraction(it.at, total) })
        // The tail has grown past what the index has read: the ruler stands for that too.
        assertEquals(20_000, RulerMarks.total(index, end = 20_000))
        assertEquals(0.375f, RulerMarks.fraction(7_500, 20_000))
        // An index with no size still places its marks inside the ruler.
        assertEquals(7_501, RulerMarks.total(PersonIndex(index.messages), end = 0))
    }

    @Test
    fun `the band is the visible rows in bytes, measured against the person's own bubbles`() {
        // Window [4000, 8000): a bubble at 5000 (row 1), a queued one floated low with
        // its enqueue byte (row 4, never an anchor), a bubble at 7000 (row 5).
        val rows = TranscriptGroups.group(
            listOf(say(1), user(2, 5_000), say(3), say(4), user(5, 4_200, queued = true), user(6, 7_000), say(7)),
        )
        val anchors = RulerMarks.anchors(rows, start = 4_000, end = 8_000)
        assertEquals(listOf(0.0 to 4_000L, 1.0 to 5_000L, 5.0 to 7_000L, 7.0 to 8_000L), anchors.map { it.row to it.at })
        assertEquals(5_000.0, RulerMarks.byteAt(anchors, 1.0))
        assertEquals(6_000.0, RulerMarks.byteAt(anchors, 3.0))
        assertEquals(8_000.0, RulerMarks.byteAt(anchors, 99.0), "clamped to the window")
        val band = RulerMarks.band(anchors, topRow = 1.0, bottomRow = 3.0, total = 10_000)
        assertEquals(0.5f, band.top)
        assertEquals(0.6f, band.bottom)
    }

    @Test
    fun `the tick nearest above the band is the current one, a bubble at the very top included`() {
        val marks = listOf(PersonMark(1_000), PersonMark(5_000), PersonMark(7_000))
        assertEquals(1, RulerMarks.current(marks, 5_000.0), "the bubble at the top of the view")
        assertEquals(1, RulerMarks.current(marks, 6_999.0))
        assertEquals(2, RulerMarks.current(marks, 9_000.0))
        assertEquals(-1, RulerMarks.current(marks, 500.0), "above every message of the person")
        assertEquals(1, RulerMarks.nearest(listOf(0.1f, 0.5f, 0.7f), 0.55f))
        assertEquals(0, RulerMarks.nearest(listOf(0.1f, 0.5f, 0.7f), -3f))
        assertEquals(2, RulerMarks.nearest(listOf(0.1f, 0.5f, 0.7f), 3f))
        assertEquals(-1, RulerMarks.nearest(emptyList(), 0.5f))
    }

    @Test
    fun `no index from an older daemon, no messages, or an agent's stream mean no ruler`() {
        val index = PersonIndex(listOf(PersonMark(10)), size = 100)
        assertTrue(RulerMarks.shows(index, onAgent = false))
        assertFalse(RulerMarks.shows(null, onAgent = false), "an older daemon has no index")
        assertFalse(RulerMarks.shows(PersonIndex(), onAgent = false))
        assertFalse(RulerMarks.shows(index, onAgent = true))
    }
}
