package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Reads that stay bounded must still arrive, over records of DIFFERENT sizes (the
 * D3 re-check of the bounded reads; every other D3 fake uses one size, where three
 * quarters of a page always holds fewer than a page of records). A daemon
 * stand-in that reads as lib/transcript.js does:
 *  - `until` alone: the newest [LIMIT] records ending there, `nextOffset` = until;
 *  - `offset` + `until`: the newest [LIMIT] WHOLE records between them, ending at
 *    the last whole record when `until` falls inside one (3.27.0), an empty page at
 *    `offset` when no record between them is whole; with a [Appd.window], a read
 *    reaching further ends there, and a record longer than it is skipped.
 */
class HistoryUnevenReadsTest {

    private class Appd(sizes: List<Long>, val users: Set<Int>, val window: Long? = null) {
        val count = sizes.size
        val starts = LongArray(count + 1).also { s -> sizes.forEachIndexed { i, b -> s[i + 1] = s[i] + b } }
        val size: Long get() = starts[count]
        var reads = 0

        private fun ev(i: Int, seq: Int) = TranscriptEvent(
            seq = seq,
            kind = if (i in users) "user" else "assistant",
            text = "r$i",
            at = if (i in users) starts[i] else null,
        )

        fun page(from: Int, to: Int, windowStart: Long, next: Long) = TranscriptPage(
            events = (from until to).mapIndexed { k, i -> ev(i, k + 1) },
            windowStart = windowStart, nextOffset = next, claudeSessionId = "cs",
        )

        private fun firstAtOrAfter(b: Long): Int = (0..count).first { it == count || starts[it] >= b }

        /** How many records end at or before [b]. */
        private fun wholeBefore(b: Long): Int = (0..count).last { it == 0 || starts[it] <= b }

        fun until(u: Long): TranscriptPage {
            reads++
            val end = wholeBefore(minOf(u, size))
            val from = maxOf(0, end - LIMIT)
            return page(from, end, starts[from], minOf(u, size))
        }

        fun between(offset: Long, u: Long): TranscriptPage {
            reads++
            val first = firstAtOrAfter(offset)
            var cap = minOf(u, size)
            // appd's read window: a read reaching further ends there, and a record longer
            // than the whole window is skipped, the read going on after it (forwardCapped).
            if (window != null && cap - offset > window) {
                cap = offset + window
                if (first < count && starts[first + 1] > cap) return between(starts[first + 1], u).also { reads-- }
            }
            val end = maxOf(first, wholeBefore(cap))
            if (end == first) return TranscriptPage(windowStart = offset, nextOffset = offset, claudeSessionId = "cs")
            val from = maxOf(first, end - LIMIT)
            return page(from, end, starts[from], starts[end]).copy(truncated = from > first)
        }

        fun tail(): TranscriptPage {
            reads++
            val from = maxOf(0, count - LIMIT)
            return page(from, count, starts[from], size)
        }

        val index: PersonIndex get() = PersonIndex(users.sorted().map { PersonMark(starts[it], text = "r$it") }, size = size)
    }

    /** A session's list as SessionLoads (phone) and SessionController (desktop) wire it. */
    private class Screen(scope: CoroutineScope, val a: Appd, withIndex: Boolean, var w: TranscriptWindow) {
        val idx: PersonIndex? = if (withIndex) a.index else null
        val pager = EarlierPager(
            scope = scope,
            start = { w.start ?: w.page?.windowStart },
            read = { until -> a.until(until) },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { idx },
            far = { at -> if (HistoryWindow.isFar(w, at)) HistoryWindow.farEnd(idx, at) else null },
            around = { pages, end -> w = HistoryWindow.around(w, pages, end) },
            below = EarlierPager.Below(
                end = { w.end },
                until = { HistoryWindow.nextBelow(w, idx, a.size) },
                read = { from, until -> a.between(from, until) },
                put = { pages, end -> w = HistoryWindow.append(w, pages, end, a.size) },
            ),
        )

        fun nums(): List<Int> = w.page!!.events.map { it.text!!.removePrefix("r").toInt() }
    }

    private fun sizes(vararg runs: Pair<Int, Long>): List<Long> = runs.flatMap { (n, b) -> List(n) { b } }

    @Test
    fun `a ruler jump to a message whose turn opens denser than it ends lands its row`() = runTest {
        // The person's message (r100), then a long turn: 1200 short records (quick tool
        // calls, 600 B each), 1000 middling ones (3 KB), 300 big tool results (50 KB),
        // then their next message (r2601) and 3000 more records to the tail.
        val a = Appd(
            sizes(100 to 1000L, 1 to 600L, 1200 to 600L, 1000 to 3000L, 300 to 50_000L, 1 to 600L, 3000 to 1000L),
            users = setOf(100, 2601),
        )
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val before = a.reads
        val got = async { s.pager.loadUntil(a.starts[100]) }
        runCurrent()
        val ok = got.await()
        val reads = a.reads - before
        assertTrue(
            ok,
            "the jump gave up after $reads reads (load ${s.pager.load.value}, missed ${s.pager.missed.value != null}): " +
                "each read aims at 3/4 of the bytes of a page appd kept near the END of the range, " +
                "which holds more than a page of the turn's denser opening",
        )
        assertEquals(100, s.nums().first(), "the entry is the window's first row")
        assertTrue(reads <= EarlierPager.WALK_PAGES + 2 * EarlierPager.MAX_READS, "$reads reads for one tap")
    }

    @Test
    fun `the page below a detached window passes a record bigger than the bounded reach`() = runTest {
        // A 20 MB record right below the window (one Read of a big PDF or image set):
        // under appd's 64 MiB window, which reads it whole; the client's four reads
        // grow their reach x4 from about a page (300 events of 1 KB) and stop at 19.2 MB.
        val a = Appd(sizes(1000 to 1000L, 1 to 20_000_000L, 400 to 1000L), users = setOf(500))
        val w = HistoryWindow.around(TranscriptWindow(), listOf(a.page(600, 1000, a.starts[600], a.starts[1000])), end = a.starts[1000])
        val s = Screen(backgroundScope, a, withIndex = true, w = w)
        assertTrue(s.pager.loadLater()); runCurrent()
        s.pager.loadLater(retry = true); runCurrent()
        assertEquals(
            EarlierLoad.IDLE, s.pager.later.value,
            "the bottom is a Retry row that fails every time: ${a.reads} reads, the window still ends at ${s.w.end}",
        )
        assertTrue(1000 in s.nums(), "the big record landed below the window")
    }

    @Test
    fun `an older appd (no index) loads below a detached window the tail ran far ahead of`() = runTest {
        // appd 3.26.0: no index, so only exact record starts go out as `until`. The reader
        // read history while the session ran on: 3600 records between the window and the tail.
        val a = Appd(sizes(5000 to 1000L), users = emptySet())
        val w = HistoryWindow.around(TranscriptWindow(), listOf(a.page(1000, 1400, a.starts[1000], a.starts[1400])), end = a.starts[1400])
        val s = Screen(backgroundScope, a, withIndex = false, w = w)
        assertTrue(s.pager.loadLater()); runCurrent()
        s.pager.loadLater(retry = true); runCurrent()
        assertEquals(
            EarlierLoad.IDLE, s.pager.later.value,
            "the bottom is a Retry row that fails every time: ${a.reads} reads, the window still ends at ${s.w.end}",
        )
        assertTrue(s.nums().last() > 1399, "a page landed below the window")
    }

    @Test
    fun `a ruler jump to a message whose turn opens sparser than it ends lands its row`() = runTest {
        // The person's message carries a pasted screenshot (3 MB), then 300 big tool
        // results (50 KB) and 1200 quick calls (600 B) up to their next message: the
        // page the first read keeps measures the dense end, three quarters of it holds
        // not even the message, and reads that only grow x4 four times stop short of it.
        val a = Appd(
            sizes(100 to 1000L, 1 to 3_000_000L, 300 to 50_000L, 1200 to 600L, 1 to 600L, 3000 to 1000L),
            users = setOf(100, 1601),
        )
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val before = a.reads
        val got = async { s.pager.loadUntil(a.starts[100]) }
        runCurrent()
        assertTrue(got.await(), "the jump gave up after ${a.reads - before} reads (load ${s.pager.load.value})")
        assertEquals(100, s.nums().first(), "the entry is the window's first row")
        assertTrue(a.reads - before <= EarlierPager.WALK_PAGES + EarlierPager.MAX_READS, "${a.reads - before} reads for one tap")
    }

    @Test
    fun `a record longer than appd's read window below a detached window is passed at appd's own offset`() = runTest {
        // A 100 MiB record right below the window: appd never shows it (a read reaching
        // past its 64 MiB window skips it, as a cold open does), so the window's end
        // crosses it where appd says the next record starts, and paging goes on.
        val a = Appd(sizes(1000 to 1000L, 1 to 100L * 1024 * 1024, 300 to 1000L), users = setOf(500), window = 64L * 1024 * 1024)
        val w = HistoryWindow.around(TranscriptWindow(), listOf(a.page(600, 1000, a.starts[600], a.starts[1000])), end = a.starts[1000])
        val s = Screen(backgroundScope, a, withIndex = true, w = w)
        var asks = 0
        while (s.w.detached && asks++ < 4) {
            val before = a.reads
            s.pager.loadLater(retry = true); runCurrent()
            assertTrue(a.reads - before <= EarlierPager.WALK_PAGES + EarlierPager.MAX_READS, "${a.reads - before} reads for one page below")
        }
        assertFalse(s.w.detached, "paging below stopped at ${s.w.end} (${s.pager.later.value}) after ${a.reads} reads")
        assertEquals((600..999).toList() + (1001..1300).toList(), s.nums(), "everything but the skipped record, in order")
    }

    private companion object {
        const val LIMIT = 400
    }
}
