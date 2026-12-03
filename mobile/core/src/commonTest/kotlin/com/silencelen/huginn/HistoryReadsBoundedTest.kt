package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * History reads follow appd's own offsets and stay bounded (D3 fix round 2). Each
 * test drives the real :core pieces the clients wire (EarlierPager with start =
 * window.start, put = HistoryWindow.prepend, far = isFar/farEnd, around, Below =
 * nextBelow/append) against a daemon stand-in that answers the way
 * lib/transcript.js readTranscript does.
 */
class HistoryReadsBoundedTest {


    /**
     * One record every ten bytes from 0 to [size], one event each; the person
     * speaks at [people]. Reads answer as readTranscript does: `until` alone reads
     * back a page of [limit] records; `offset` with `until` caps the window's END
     * at offset + [maxBytes] (forwardCapped, 64 MiB in appd: transcript-forward-parity.test.js
     * "premise"), and keeps the newest [limit].
     */
    private class Daemon(val size: Long, val people: Set<Long>, val maxBytes: Long = Long.MAX_VALUE, val limit: Int = 400) {
        val reads = mutableListOf<Pair<Long?, Long>>()

        private fun event(i: Int, b: Long) =
            if (b in people) TranscriptEvent(seq = i + 1, kind = "user", text = "m$b", at = b)
            else TranscriptEvent(seq = i + 1, kind = "assistant", text = "e$b")

        fun span(from: Long, until: Long): TranscriptPage {
            val all = (from until until step 10).toList()
            return TranscriptPage(events = all.mapIndexed { i, b -> event(i, b) }, windowStart = from, nextOffset = until, truncated = from > 0)
        }

        fun read(offset: Long?, until: Long): TranscriptPage {
            reads += offset to until
            var end = minOf(until, size)
            val from = if (offset != null) offset else maxOf(0L, end - limit * 10L)
            if (offset != null && end - from > maxBytes) end = from + maxBytes
            val kept = (from until end step 10).toList().takeLast(limit)
            val start = kept.firstOrNull() ?: from
            return TranscriptPage(events = kept.mapIndexed { i, b -> event(i, b) }, windowStart = start, nextOffset = end, truncated = start > 0)
        }
    }

    private fun bytesOf(w: TranscriptWindow): Set<Long> =
        w.page!!.events.mapNotNull { it.text?.drop(1)?.toLongOrNull() }.toSet()

    private fun pagerFor(
        scope: kotlinx.coroutines.CoroutineScope,
        d: Daemon,
        index: PersonIndex?,
        tail: () -> Long?,
        get: () -> TranscriptWindow,
        set: (TranscriptWindow) -> Unit,
    ) = EarlierPager(
        scope = scope,
        start = { get().start ?: get().page?.windowStart },
        read = { until -> d.read(null, until) },
        put = { older -> set(HistoryWindow.prepend(get(), older)) },
        index = { index },
        far = { at -> if (HistoryWindow.isFar(get(), at)) HistoryWindow.farEnd(index, at) else null },
        around = { pages, end -> set(HistoryWindow.around(get(), pages, end)) },
        below = EarlierPager.Below(
            end = { get().end },
            until = { HistoryWindow.nextBelow(get(), index, tail()) },
            read = { from, until -> d.read(from, until) },
            put = { pages, end -> set(HistoryWindow.append(get(), pages, end, tail())) },
        ),
    )

    /**
     * Item 5, DATA. A page below is read with offset = the window's end and
     * until = nextBelow (the next message, or the tail's offset). appd caps such a
     * read's END at offset + 64 MiB (a stretch of screenshots or large tool output),
     * so the page stops short of `until`. readBelow sees a page that starts at
     * `from`, never looks at its nextOffset, and HistoryWindow.append sets the
     * window's end to `until` (here the tail's offset: it even reattaches). The
     * records between are never read: a silent gap in the middle of the conversation.
     */
    @Test
    fun `a page below that appd cut short at its byte cap leaves no silent gap`() = runTest {
        val d = Daemon(size = 9000, people = setOf(1000L), maxBytes = 1000)
        val tail = 9000L
        var w = HistoryWindow.around(TranscriptWindow(), listOf(d.span(1000, 1500), d.span(1500, 2000)), end = 2000)
        assertTrue(w.detached, "premise: a far window, detached at 2000")
        val pager = pagerFor(this, d, null, { tail }, { w }, { w = it })
        var asks = 0
        while (w.detached && asks++ < 20 && pager.loadLater()) runCurrent()
        val claimed = w.end ?: tail
        val have = bytesOf(w)
        val holes = (1000L until claimed step 10).filter { it !in have }
        assertTrue(
            holes.isEmpty(),
            "the window claims [${w.start}, $claimed) (detached=${w.detached}) but ${holes.size} records are missing, " +
                "from ${holes.firstOrNull()} to ${holes.lastOrNull()}; reads ${d.reads}",
        )
    }

    /**
     * Item 5, the builder's own open gap. A ruler tap on the NEWEST message from a
     * detached window reads a window around it that ends at the index's size
     * (farEnd), which is the tail's offset when nothing was written since. The
     * window is then detached exactly at the tail: loadLater finds until == from
     * and asks nothing, so the window never follows the tail again; the tail poll
     * only keeps the header (HistoryWindow.tail, w.end != null), and the answer to
     * the message just jumped to does not flow in until "Jump to latest".
     */
    @Test
    fun `a jump to the newest message whose window ends at the tail's offset follows the tail again`() = runTest {
        val d = Daemon(size = 6000, people = setOf(1000L, 5000L))
        val index = PersonIndex(listOf(PersonMark(1000, text = "m1000"), PersonMark(5000, text = "m5000")), size = 6000)
        val tail = 6000L
        var w = HistoryWindow.around(TranscriptWindow(), listOf(d.span(1000, 1400)), end = 1400)
        val pager = pagerFor(this, d, index, { tail }, { w }, { w = it })
        assertTrue(pager.loadUntil(5000), "premise: the jump lands")
        runCurrent()
        assertEquals(6000L, w.end, "premise: the window around the newest message ends at the index's size, the tail's offset")
        pager.loadLater()
        runCurrent()
        assertFalse(w.detached, "the window reaches the tail's offset; it must follow the tail again, not wait for Jump to latest")
    }

    /**
     * Item 4/7, STORM. A tap on a message far back reads a window around it from
     * the NEXT message (or, for the newest, from the index's size) BACK to it, one
     * page per read, and keeps only the oldest MAX_WINDOW_EVENTS (six pages). A
     * long autonomous turn after the message (sixty pages here) is read whole for
     * one tap: sixty reads, each up to about a second of the daemon. The walk's own
     * MAX_STEPS bound does not apply: it is one step.
     */
    @Test
    fun `a jump to a message with a long turn after it reads a bounded number of pages`() = runTest {
        val size = 1000L + 60 * 4000L
        val d = Daemon(size = size, people = setOf(1000L))
        val index = PersonIndex(listOf(PersonMark(1000, text = "m1000")), size = size)
        var w = HistoryWindow.tail(TranscriptWindow(), d.read(null, size), reading = true)
        val pager = pagerFor(this, d, index, { size }, { w }, { w = it })
        d.reads.clear()
        assertTrue(pager.loadUntil(1000), "premise: the jump lands")
        assertTrue(1000L in bytesOf(w), "premise: the message is loaded")
        assertTrue(d.reads.size <= 10, "one tap read ${d.reads.size} pages of the daemon to keep the turn's first ${w.page!!.events.size} events")
    }

    /**
     * Item 5, STORM. Below a detached window the next page ends at the next
     * message of the person when none lies within a page's worth (nextBelow
     * `first`), however far that is; readBelow reads back from it one page at a
     * time to the window's end and keeps 600 events. Sixty reads for one page below.
     */
    @Test
    fun `a page below reads a bounded number of pages`() = runTest {
        val next = 1400L + 60 * 4000L
        val d = Daemon(size = next + 4000, people = setOf(1000L, next))
        val index = PersonIndex(listOf(PersonMark(1000, text = "m1000"), PersonMark(next, text = "m$next")), size = next + 4000)
        var w = HistoryWindow.around(TranscriptWindow(), listOf(d.span(1000, 1400)), end = 1400)
        val pager = pagerFor(this, d, index, { next + 4000 }, { w }, { w = it })
        assertTrue(pager.loadLater(), "premise: the reader nears the bottom of a detached window")
        runCurrent()
        assertEquals(EarlierLoad.IDLE, pager.later.value, "premise: the page landed")
        assertTrue(d.reads.size <= 3, "one page below read ${d.reads.size} pages of the daemon to append ${w.page!!.events.size - 40} events")
    }
}
