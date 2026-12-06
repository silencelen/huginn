package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The daemon stand-in is HistoryUnevenReadsTest's
 * (it reads as lib/transcript.js does; the appd test pins the skip against the
 * real file), with binary searches, a log of reads and a gate on forward reads.
 */
class HistoryJumpChecksTest {

    /** [pageBytes]: an earlier page (`until` alone) also stops at that many bytes of records, as appd's 256 KB pages do. */
    private class Appd(sizes: List<Long>, val users: Set<Int>, val window: Long? = null, val pageBytes: Long? = null) {
        val count = sizes.size
        val starts = LongArray(count + 1).also { s -> sizes.forEachIndexed { i, b -> s[i + 1] = s[i] + b } }
        val size: Long get() = starts[count]
        var reads = 0
        val log = ArrayList<Pair<Long, Long>>()
        var gate: CompletableDeferred<Unit>? = null
        var pageGate: CompletableDeferred<Unit>? = null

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

        private fun firstAtOrAfter(b: Long): Int {
            var lo = 0
            var hi = count
            while (lo < hi) {
                val m = (lo + hi) ushr 1
                if (starts[m] >= b) hi = m else lo = m + 1
            }
            return lo
        }

        private fun wholeBefore(b: Long): Int {
            var lo = 0
            var hi = count
            while (lo < hi) {
                val m = (lo + hi + 1) ushr 1
                if (starts[m] <= b) lo = m else hi = m - 1
            }
            return lo
        }

        fun until(u: Long): TranscriptPage {
            reads++
            log += -1L to u
            val end = wholeBefore(minOf(u, size))
            var from = maxOf(0, end - LIMIT)
            val cap = pageBytes
            if (cap != null) while (from < end - 1 && starts[end] - starts[from] > cap) from++
            return page(from, end, starts[from], minOf(u, size))
        }

        fun between(offset: Long, u: Long): TranscriptPage {
            reads++
            log += offset to u
            return forward(offset, u)
        }

        private fun forward(offset: Long, u: Long): TranscriptPage {
            val first = firstAtOrAfter(offset)
            var cap = minOf(u, size)
            if (window != null && cap - offset > window) {
                cap = offset + window
                if (first < count && starts[first + 1] > cap) return forward(starts[first + 1], u)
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

    /** [forward] false: a stream with no forward read, whose window around an entry pages back ([EarlierPager]'s readBack). */
    private class Screen(scope: CoroutineScope, val a: Appd, withIndex: Boolean, var w: TranscriptWindow, forward: Boolean = true) {
        val idx: PersonIndex? = if (withIndex) a.index else null
        val pager = EarlierPager(
            scope = scope,
            start = { w.start ?: w.page?.windowStart },
            read = { until ->
                a.pageGate?.await()
                a.until(until)
            },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { idx },
            far = { at -> if (HistoryWindow.isFar(w, at)) HistoryWindow.farEnd(idx, at) else null },
            around = { pages, end -> w = HistoryWindow.around(w, pages, end) },
            below = if (!forward) null else EarlierPager.Below(
                end = { w.end },
                until = { HistoryWindow.nextBelow(w, idx, a.size) },
                read = { from, until ->
                    a.gate?.await()
                    a.between(from, until)
                },
                put = { pages, end -> w = HistoryWindow.append(w, pages, end, a.size) },
            ),
        )

        fun nums(): List<Int> = w.page!!.events.map { it.text!!.removePrefix("r").toInt() }
    }

    private fun sizes(vararg runs: Pair<Int, Long>): List<Long> = runs.flatMap { (n, b) -> List(n) { b } }

    @Test
    fun `a ruler jump that walks its three pages first still lands in a turn whose opening is denser than its end`() = runTest {
        // HistoryUnevenReadsTest's dense-opening turn, with a tail of big records: the
        // tail's own density says the entry is near, so the tap walks WALK_PAGES pages
        // and its window then has MAX_ACTION_READS - 3 = 8 reads, not 11.
        val a = Appd(
            sizes(100 to 1000L, 1 to 600L, 1200 to 600L, 1000 to 3000L, 300 to 50_000L, 1 to 600L, 400 to 50_000L),
            users = setOf(100, 2601),
        )
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val at = a.starts[100]
        assertFalse(HistoryWindow.isFar(s.w, at), "the estimate sends this tap through the walk")
        val taps = ArrayList<String>()
        var first = false
        for (t in 1..4) {
            val before = a.reads
            val got = async { s.pager.loadUntil(at) }
            runCurrent()
            val ok = got.await()
            if (t == 1) first = ok
            taps += "tap $t ${if (ok) "landed" else "missed"} in ${a.reads - before} reads (top ${s.pager.load.value})"
            if (ok) break
        }
        assertTrue(first, "the first tap did not land: ${taps.joinToString("; ")}")
    }

    @Test
    fun `ruler taps over random uneven transcripts stay within their reads, repeat no read, and land on the row or say so`() = runTest {
        val rnd = Random(20261203)
        val kinds = longArrayOf(300, 600, 1000, 3000, 8000, 20_000, 50_000, 200_000)
        var taps = 0
        var missed = 0
        val misses = ArrayList<String>()
        repeat(60) { round ->
            val sizes = ArrayList<Long>()
            val users = HashSet<Int>()
            while (sizes.size < 6000) {
                users += sizes.size
                sizes += 600L
                var left = rnd.nextInt(1, 1500)
                while (left > 0) {
                    val run = minOf(left, rnd.nextInt(1, 400))
                    val b = kinds[rnd.nextInt(kinds.size)]
                    repeat(run) { sizes += b }
                    left -= run
                }
            }
            val a = Appd(sizes, users)
            val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
            repeat(6) {
                val u = users.random(rnd)
                val at = a.starts[u]
                val before = a.reads
                val logFrom = a.log.size
                val got = async { s.pager.loadUntil(at) }
                runCurrent()
                val ok = got.await()
                val reads = a.reads - before
                val these = a.log.subList(logFrom, a.log.size).toList()
                taps++
                assertTrue(reads <= EarlierPager.MAX_ACTION_READS, "round $round r$u: $reads reads for one tap: $these")
                assertEquals(these.size, these.toSet().size, "round $round r$u: a read repeated in one tap: $these")
                assertTrue(s.pager.load.value != EarlierLoad.FAILED, "round $round r$u: a tap left the top FAILED")
                if (ok) {
                    val r = s.pager.reveal.value
                    assertEquals(at, r?.at, "round $round r$u: landed without asking for its row")
                    assertTrue(s.w.page!!.events.any { it.at == at }, "round $round r$u: the tapped row is not in the window")
                    s.pager.revealed(r!!)
                } else {
                    missed++
                    assertEquals(at, s.pager.missed.value?.at, "round $round r$u: a miss not told")
                    if (misses.size < 6) misses += "round $round r$u ($reads reads)"
                }
                val after = a.reads
                runCurrent()
                assertEquals(after, a.reads, "round $round r$u: reads went on after the tap ended")
            }
        }
        assertEquals(0, missed, "bounds held; $missed of $taps taps missed: ${misses.joinToString()}")
    }

    @Test
    fun `pages below a detached window over random transcripts stay bounded per action, lose no record, and reach the tail`() = runTest {
        val rnd = Random(77)
        val big = 64L * 1024 * 1024
        val kinds = longArrayOf(300, 600, 1000, 3000, 20_000, 50_000)
        repeat(40) { round ->
            val sizes = ArrayList<Long>()
            while (sizes.size < 4000) {
                when (rnd.nextInt(25)) {
                    0 -> sizes += 70L * 1024 * 1024
                    1 -> sizes += 5_000_000L
                    else -> {
                        val b = kinds[rnd.nextInt(kinds.size)]
                        repeat(rnd.nextInt(1, 300)) { sizes += b }
                    }
                }
            }
            val users = (0 until sizes.size step 150).toSet()
            val withIndex = round % 2 == 0
            val a = Appd(sizes, users, window = big)
            val lo = rnd.nextInt(0, sizes.size / 2)
            val hi = lo + 400
            val w = HistoryWindow.around(TranscriptWindow(), listOf(a.page(lo, hi, a.starts[lo], a.starts[hi])), end = a.starts[hi])
            val s = Screen(backgroundScope, a, withIndex, w)
            var actions = 0
            val perAction = ArrayList<Int>()
            while (s.w.detached && actions < 80) {
                actions++
                val before = a.reads
                s.pager.loadLater(retry = true)
                runCurrent()
                perAction += a.reads - before
                assertTrue(a.reads - before <= EarlierPager.MAX_ACTION_READS, "round $round: ${a.reads - before} reads for one action")
            }
            assertFalse(
                s.w.detached,
                "round $round (index $withIndex): still detached at ${s.w.end} of ${a.size} after $actions actions $perAction (${s.pager.later.value})",
            )
            val nums = s.nums().filter { sizes[it] <= big }
            val expect = (nums.first()..nums.last()).filter { sizes[it] <= big }
            assertEquals(expect, nums, "round $round (index $withIndex): the window's records are not contiguous")
        }
    }

    @Test
    fun `a jump dropped by a stream switch while its window is on the way does not land that window unasked`() = runTest {
        val a = Appd(sizes(3000 to 1000L), users = setOf(100, 400))
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val at = a.starts[100]
        assertTrue(HistoryWindow.isFar(s.w, at), "a far tap reads a window at once")
        val shown = s.w
        a.gate = CompletableDeferred()
        val walk = async { s.pager.loadUntil(at) }
        runCurrent()
        assertEquals(EarlierLoad.LOADING, s.pager.load.value, "the window is on its way")
        // An agent's stream goes on screen (selectStream -> dropJump); the person may come back at once.
        s.pager.dropJump()
        runCurrent()
        a.gate!!.complete(Unit)
        a.gate = null
        runCurrent()
        val pending = s.pager.reveal.value
        assertTrue(
            s.w === shown || pending?.at == at,
            "the conversation's window was replaced by the tapped turn (first row r${s.nums().first()}) with no row " +
                "asked for (reveal $pending) and no miss told (${s.pager.missed.value})",
        )
        walk.cancel()
    }

    @Test
    fun `a drop while the walk is on its first page lands nothing`() = runTest {
        val a = Appd(sizes(3000 to 1000L), users = setOf(100, 400))
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val shown = s.w
        val at = a.starts[2500]
        assertFalse(HistoryWindow.isFar(s.w, at), "a near tap walks a page")
        a.pageGate = CompletableDeferred()
        val walk = async { s.pager.loadUntil(at) }
        runCurrent()
        assertEquals(EarlierLoad.LOADING, s.pager.load.value, "the first page is on its way")
        s.pager.dropJump()
        runCurrent()
        a.pageGate!!.complete(Unit)
        a.pageGate = null
        runCurrent()
        assertTrue(s.w.page!!.events.last().text == shown.page!!.events.last().text, "the tail end is where it was")
        assertEquals(null, s.pager.reveal.value, "no row is asked for")
        assertEquals(null, s.pager.missed.value, "no miss is told")
        assertTrue(s.pager.load.value != EarlierLoad.FAILED)
        walk.cancel()
    }

    @Test
    fun `a drop then a new jump lands the new one and never the old window in either reply order`() = runTest {
        for (oldFirst in listOf(true, false)) {
            val a = Appd(sizes(8000 to 1000L), users = setOf(100, 400, 1000))
            val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
            val old = a.starts[100]
            val new = a.starts[1000]
            assertTrue(HistoryWindow.isFar(s.w, old) && HistoryWindow.isFar(s.w, new))
            val g1 = CompletableDeferred<Unit>()
            a.gate = g1
            val first = async { s.pager.loadUntil(old) }
            runCurrent()
            s.pager.dropJump()
            runCurrent()
            val g2 = CompletableDeferred<Unit>()
            a.gate = g2
            val second = async { s.pager.loadUntil(new) }
            runCurrent()
            if (oldFirst) { g1.complete(Unit); runCurrent(); g2.complete(Unit) } else { g2.complete(Unit); runCurrent(); g1.complete(Unit) }
            runCurrent()
            assertTrue(second.await(), "the new jump lands (oldFirst=$oldFirst)")
            assertEquals(new, s.pager.reveal.value?.at)
            assertTrue(s.w.page!!.events.any { it.at == new }, "the new window is on screen")
            assertFalse(s.w.page!!.events.any { it.at == old }, "the old window never landed")
            first.cancel()
        }
    }

    @Test
    fun `after a drop loadEarlier and retry page from where the person is`() = runTest {
        val a = Appd(sizes(3000 to 1000L), users = setOf(100, 400))
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val at = a.starts[100]
        val top = s.nums().first()
        a.gate = CompletableDeferred()
        val walk = async { s.pager.loadUntil(at) }
        runCurrent()
        s.pager.dropJump()
        runCurrent()
        a.gate!!.complete(Unit)
        a.gate = null
        runCurrent()
        assertTrue(s.pager.loadEarlier(retry = true), "paging is not stuck")
        runCurrent()
        assertEquals(EarlierLoad.IDLE, s.pager.load.value)
        assertTrue(s.nums().first() < top, "an earlier page landed above the screen's top")
        assertTrue(s.nums().last() == 2999, "still the tail window")
        walk.cancel()
    }

    @Test
    fun `a jump that is not dropped still lands`() = runTest {
        val a = Appd(sizes(3000 to 1000L), users = setOf(100, 400))
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false))
        val at = a.starts[100]
        a.gate = CompletableDeferred()
        val walk = async { s.pager.loadUntil(at) }
        runCurrent()
        a.gate!!.complete(Unit)
        a.gate = null
        runCurrent()
        assertTrue(walk.await())
        assertEquals(at, s.pager.reveal.value?.at)
        assertTrue(s.w.page!!.events.any { it.at == at })
    }

    @Test
    fun `a far jump that pages back over 256 KB pages still lands`() = runTest {
        // appd's earlier pages stop at 256 KB. The turn between the entry and the next
        // person's message (1,500 records of 830 bytes, about 1.2 MB) now takes five of
        // them, where four of the old 300-600 KB pages held it. A stream with no forward
        // read pages back from that message, and must not give up before the entry.
        val a = Appd(
            sizes(100 to 1000L, 1 to 600L, 1500 to 830L, 1 to 600L, 2000 to 50_000L),
            users = setOf(100, 1601),
            pageBytes = 256L * 1024,
        )
        val s = Screen(backgroundScope, a, withIndex = true, w = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false), forward = false)
        val at = a.starts[100]
        val before = a.reads
        val got = async { s.pager.loadUntil(at) }
        runCurrent()
        val reads = a.reads - before
        assertTrue(got.await(), "the jump did not land: $reads reads (${a.log.takeLast(reads)})")
        assertTrue(s.w.page!!.events.any { it.at == at }, "the entry is in the window")
        assertTrue(reads <= EarlierPager.MAX_ACTION_READS, "$reads reads for one tap")
    }

    private companion object {
        const val LIMIT = 400
    }
}
