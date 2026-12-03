package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.AgentHistory
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.MAX_AGENT_PAGED_EVENTS
import com.silencelen.huginn.ui.MAX_WINDOW_EVENTS
import com.silencelen.huginn.ui.mergeTranscriptTail
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.MAX_TRANSCRIPT_EVENTS
import com.silencelen.huginn.ui.EarlierRows
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.CompletableDeferred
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
 * Where history pages land (D3 fix), from the hostile check of D3a/D3b and its fixes. Each test drives the real
 * :core pieces the clients wire (SessionLoads / SessionController use exactly
 * these lambdas: start = window.start, put = HistoryWindow.prepend, far =
 * isFar/farEnd, around = HistoryWindow.around).
 */
class HistoryLandingTest {

    private fun user(seq: Int, at: Long, text: String) = TranscriptEvent(seq = seq, kind = "user", text = text, at = at)
    private fun said(seq: Int, text: String) = TranscriptEvent(seq = seq, kind = "assistant", text = text)

    /**
     * R3/R5: after a far jump the window is detached and ends at the next message
     * of the person. Every tick BELOW that end is still drawn on the ruler; a tap
     * on one must bring its row in (or reattach). Today loadUntil sees
     * start <= at, reveals at once without loading anything, and the list's
     * rowFor never finds the row: the tap does nothing.
     */
    @Test
    fun `a ruler tap on a tick below a detached window brings that row in`() = runTest {
        // The far window: two abutting pages [1000, 1400) and [1400, 1800), detached at 1800.
        val p1 = TranscriptPage(events = listOf(user(1, 1000, "far target"), said(2, "answer")), windowStart = 1000, nextOffset = 1400)
        val p2 = TranscriptPage(events = listOf(said(1, "more"), said(2, "still more")), windowStart = 1400, nextOffset = 1800)
        val index = PersonIndex(
            messages = listOf(PersonMark(1000, text = "far target"), PersonMark(1800, text = "next one"), PersonMark(5000, text = "much later")),
            size = 6000,
        )
        // The live tail, which holds the message at 5000.
        val tail = TranscriptPage(events = listOf(user(1, 5000, "much later"), said(2, "reply")), windowStart = 4900, nextOffset = 6000)
        // The daemon's pages by `until`, should a fix read any.
        val book = mapOf(
            6000L to tail,
            4900L to TranscriptPage(events = listOf(said(1, "between")), windowStart = 1800, nextOffset = 4900),
            1800L to p2,
            1400L to p1,
        )
        var w = HistoryWindow.around(TranscriptWindow(tail, 4900, null), listOf(p1, p2), end = 1800)
        assertTrue(w.detached, "premise: the far window is detached")
        val pager = EarlierPager(
            scope = this,
            start = { w.start ?: w.page?.windowStart },
            read = { until -> book[until] ?: error("no page ends at $until") },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { index },
            far = { at -> if (HistoryWindow.isFar(w, at)) HistoryWindow.farEnd(index, at) else null },
            around = { pages, end -> w = HistoryWindow.around(w, pages, end) },
        )
        pager.loadUntil(5000)
        runCurrent()
        val rows = TranscriptGroups.group(w.page!!.events)
        assertNotNull(
            EarlierRows.rowFor(rows, 5000, "much later"),
            "the tick at 5000 (below the detached window's end 1800) was tapped: its row must be loaded " +
                "(reveal=${pager.reveal.value}, window ${w.start}..${w.end})",
        )
    }

    /**
     * R1: a page asked for with until = S lands AFTER a tail merge (the reader
     * following, reading = false, the window past the ceiling) moved the start
     * forward to S' > S at a seam. The pager puts it without checking that the
     * window still starts at S: the events between S and S' are gone and the
     * start now points below the page, so no later page refills them. A silent gap.
     */
    @Test
    fun `a page that lands after a following trim moved the start leaves no silent gap`() = runTest {
        val cap = 2
        val ceiling = 8
        var n = 0
        fun tailPage(start: Long, vararg texts: String) = TranscriptPage(
            events = texts.map { said(++n, it) }, windowStart = start, nextOffset = start + 100,
        )
        var w = HistoryWindow.tail(TranscriptWindow(), tailPage(1000, "p0a", "p0b"), reading = false, cap = cap, ceiling = ceiling)
        val gate = CompletableDeferred<Unit>()
        val pager = EarlierPager(
            scope = this,
            start = { w.start ?: w.page?.windowStart },
            read = { until ->
                gate.await()
                check(until == 1000L) { "the page asked for ends at the start the window had: $until" }
                TranscriptPage(events = listOf(said(1, "old1"), said(2, "old2")), windowStart = 600, nextOffset = 1000)
            },
            put = { older -> w = HistoryWindow.prepend(w, older, ceiling) },
            ceiling = ceiling,
        )
        assertTrue(pager.loadEarlier(), "premise: the page goes out")
        runCurrent()
        // The tail arrives while it is on its way; the reader follows the tail.
        for ((k, texts) in listOf(listOf("t1a", "t1b", "t1c"), listOf("t2a", "t2b", "t2c"), listOf("t3a", "t3b", "t3c")).withIndex()) {
            w = HistoryWindow.tail(w, tailPage(1100L + 100L * k, *texts.toTypedArray()), reading = false, cap = cap, ceiling = ceiling)
        }
        assertTrue((w.start ?: 0L) > 1000L, "premise: the following trim moved the start forward (${w.start})")
        gate.complete(Unit)
        runCurrent()
        val texts = w.page!!.events.map { it.text }
        if ("old1" in texts) {
            for (gone in listOf("p0a", "t1a", "t2a")) {
                assertTrue(gone in texts, "the page ending at 1000 sits on top, so what lay between 1000 and ${1300} must be there: $gone is missing from $texts (start ${w.start})")
            }
        }
    }

    // ------------------------------------------------- the fixes' own checks

    private fun page(start: Long, end: Long, vararg texts: String) = TranscriptPage(
        events = texts.mapIndexed { i, t -> said(i + 1, t) }, windowStart = start, nextOffset = end,
    )

    /** Desktop: a restart between the page's read and its put (another thread) must not weld it on. */
    @Test
    fun `a restart while a page waits for the owner's lock drops the page`() = runTest {
        var w = HistoryWindow.tail(TranscriptWindow(), page(1000, 1100, "tail"), reading = true)
        var pager: EarlierPager? = null
        var restartInGap = true
        pager = EarlierPager(
            scope = this,
            start = { w.start ?: w.page?.windowStart },
            read = { until -> page(600, until, "old transcript's page") },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            guard = { block ->
                if (restartInGap) {
                    // The tail poll on another thread: the reset, and the new session's window.
                    pager!!.reset()
                    w = TranscriptWindow(TranscriptPage(events = emptyList(), windowStart = 1000, nextOffset = 1000))
                    restartInGap = false
                }
                block()
            },
        )
        assertTrue(pager.loadEarlier())
        runCurrent()
        assertTrue(w.page!!.events.isEmpty(), "the old transcript's page was put on the new session: ${w.page!!.events.map { it.text }}")
        assertEquals(EarlierLoad.IDLE, pager.load.value)
    }

    @Test
    fun `the latest ruler tap wins and the walk before it ends`() = runTest {
        var w = HistoryWindow.tail(TranscriptWindow(), page(1000, 1100, "tail"), reading = true)
        val gate = CompletableDeferred<Unit>()
        val asked = mutableListOf<Long>()
        val book = mapOf(1000L to page(600, 1000, "p600"), 600L to page(200, 600, "p200"), 200L to page(0, 200, "p0"))
        val index = PersonIndex(listOf(PersonMark(100, text = "first"), PersonMark(700, text = "second")), size = 1100)
        val pager = EarlierPager(
            scope = this,
            start = { w.start },
            read = { until -> asked += until; gate.await(); book.getValue(until) },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { index },
        )
        val first = async { pager.loadUntil(100) }
        runCurrent()
        val second = async { pager.loadUntil(700) }
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertTrue(second.await(), "the second tap is not dropped")
        assertTrue(first.isCancelled || !first.await(), "the first walk ended")
        assertEquals(700L, pager.reveal.value?.at)
        assertEquals(listOf(1000L), asked, "the second walk waited for the page in flight and read nothing more")
    }

    @Test
    fun `leaving the session ends a walk`() = runTest {
        var w = HistoryWindow.tail(TranscriptWindow(), page(1000, 1100, "tail"), reading = true)
        val gate = CompletableDeferred<Unit>()
        val pager = EarlierPager(
            scope = this,
            start = { w.start },
            read = { until -> gate.await(); page(until - 100, until, "p") },
            put = { older -> w = HistoryWindow.prepend(w, older) },
        )
        val walk = async { pager.loadUntil(10) }
        runCurrent()
        pager.reset()
        gate.complete(Unit)
        runCurrent()
        assertTrue(walk.isCancelled || !walk.await())
        assertNull(pager.reveal.value)
    }

    @Test
    fun `a walk that has not arrived after a few pages reads a window around the entry`() = runTest {
        var w = HistoryWindow.tail(TranscriptWindow(), page(10_000, 10_100, "tail"), reading = true)
        val asked = mutableListOf<Long>()
        val index = PersonIndex(listOf(PersonMark(150, text = "old"), PersonMark(400, text = "next")), size = 10_100)
        var arounds = 0
        val pager = EarlierPager(
            scope = this,
            start = { w.start },
            // A dense stretch the window's density did not foresee: 100 bytes a page.
            read = { until ->
                asked += until
                val start = until - 100
                TranscriptPage(
                    events = listOf(if (150L in start until until) user(1, 150, "old") else said(1, "x$start")),
                    windowStart = start, nextOffset = until,
                )
            },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { index },
            around = { pages, end -> arounds++; w = HistoryWindow.around(w, pages, end) },
        )
        assertTrue(pager.loadUntil(150))
        assertEquals(1, arounds, "after ${EarlierPager.WALK_PAGES} pages the walk reads a window around the entry")
        assertEquals(listOf(10_000L, 9_900L, 9_800L, 400L, 300L, 200L), asked)
        assertNotNull(EarlierRows.rowFor(TranscriptGroups.group(w.page!!.events), 150, "old"))
    }

    // --------------------------------------------------- pages below (item 5)

    private class Below(scope: kotlinx.coroutines.CoroutineScope, var w: TranscriptWindow, var tail: Long?, val pages: (Long, Long) -> TranscriptPage) {
        val asked = mutableListOf<Pair<Long, Long>>()
        var inFlight = 0
        var most = 0
        var fail = false
        var gate: CompletableDeferred<Unit>? = null
        val pager = EarlierPager(
            scope = scope,
            start = { w.start },
            read = { error("nothing above is read here") },
            put = { older -> w = HistoryWindow.prepend(w, older) },
            below = EarlierPager.Below(
                end = { w.end },
                until = { HistoryWindow.nextBelow(w, null, tail) },
                read = { from, until ->
                    asked += from to until
                    inFlight++; most = maxOf(most, inFlight)
                    try {
                        gate?.await()
                        if (fail) throw IllegalStateException("busy")
                        pages(from, until)
                    } finally { inFlight-- }
                },
                put = { got, end -> w = HistoryWindow.append(w, got, end, tail) },
            ),
        )
    }

    /** A detached window [1000, 2000) of ten pages of a hundred bytes and ten events each, the tail at [tail]. */
    private fun detached(): TranscriptWindow {
        val pages = (0 until 10).map { k ->
            val s = 1000L + 100L * k
            TranscriptPage(events = (0 until 10).map { said(it + 1, "e${s + 10L * it}") }, windowStart = s, nextOffset = s + 100)
        }
        return HistoryWindow.around(TranscriptWindow(), pages, end = 2000)
    }

    /** The transcript past 2000: an event every ten bytes; a read keeps the newest [limit]. */
    private fun records(from: Long, until: Long, limit: Int = 40): TranscriptPage {
        val all = (from until until step 10).map { it }
        val kept = all.takeLast(limit)
        return TranscriptPage(
            events = kept.mapIndexed { i, b -> said(i + 1, "e$b") },
            windowStart = kept.firstOrNull() ?: from, nextOffset = until,
        )
    }

    @Test
    fun `scrolling to the bottom of a detached window loads the next newer page, one at a time, with nothing missing`() = runTest {
        val b = Below(this, detached(), tail = 9000L) { from, until -> records(from, until) }
        b.gate = CompletableDeferred()
        assertTrue(b.pager.loadLater())
        assertFalse(b.pager.loadLater(), "one at a time")
        assertFalse(b.pager.loadEarlier(), "one at a time, in either direction")
        assertEquals(EarlierLoad.LOADING, b.pager.later.value)
        b.gate!!.complete(Unit)
        runCurrent()
        assertEquals(EarlierLoad.IDLE, b.pager.later.value)
        val texts = b.w.page!!.events.map { it.text }
        assertEquals("e1990", texts[99], "the window's own rows stay")
        val next = texts.drop(100)
        assertTrue(next.isNotEmpty(), "a page landed below")
        assertEquals((0 until next.size).map { "e${2000 + 10 * it}" }, next, "it starts exactly at the window's end")
        assertEquals(2000L + 10L * next.size, b.w.end, "the window now ends where the page did")
        assertEquals(1, b.most)
    }

    @Test
    fun `a page below that reaches the tail's offset attaches the window to the tail again`() = runTest {
        val b = Below(this, detached(), tail = 2200L) { from, until -> records(from, until) }
        while (b.w.detached && b.pager.loadLater()) runCurrent()
        assertFalse(b.w.detached, "the window reaches the tail again")
        assertEquals((0 until 120).map { "e${1000 + 10 * it}" }, b.w.page!!.events.map { it.text })
    }

    @Test
    fun `past the ceiling a page below drops the oldest part at a seam, and paging up refills it exactly`() = runTest {
        val b = Below(this, detached(), tail = 9000L) { from, until -> records(from, until) }
        val ceiling = 150
        val pager = EarlierPager(
            scope = this,
            start = { b.w.start },
            read = { until -> records(maxOf(0L, until - 400), until) },
            put = { older -> b.w = HistoryWindow.prepend(b.w, older, ceiling) },
            below = EarlierPager.Below(
                end = { b.w.end },
                until = { HistoryWindow.nextBelow(b.w, null, b.tail) },
                read = { from, until -> records(from, until) },
                put = { got, end -> b.w = HistoryWindow.append(b.w, got, end, b.tail, ceiling) },
            ),
        )
        while (b.w.detached && pager.loadLater()) runCurrent()
        assertFalse(b.w.detached, "the pages below reached the tail")
        val w = b.w
        assertTrue(w.page!!.events.size <= ceiling + MAX_TRANSCRIPT_EVENTS, "bounded: ${w.page!!.events.size}")
        val first = w.page!!.events.first().text!!.removePrefix("e").toLong()
        assertEquals(first, w.start, "the start moved to the seam it was cut at")
        val texts = w.page!!.events.map { it.text!!.removePrefix("e").toLong() }
        assertEquals((texts.first()..texts.last() step 10).toList(), texts, "no hole inside the window")
    }

    @Test
    fun `a failed page below is the quiet retry row, never a loop, and a reattach in between drops it`() = runTest {
        val b = Below(this, detached(), tail = 5000L) { from, until -> records(from, until) }
        b.fail = true
        assertTrue(b.pager.loadLater()); runCurrent()
        assertEquals(EarlierLoad.FAILED, b.pager.later.value)
        assertFalse(b.pager.loadLater(), "no auto-load after a failure")
        b.fail = false
        b.gate = CompletableDeferred()
        assertTrue(b.pager.loadLater(retry = true))
        // "Jump to latest" lands first: the page below is for a window that is gone.
        b.w = HistoryWindow.reattach(b.w, records(4600, 5000))
        b.gate!!.complete(Unit)
        runCurrent()
        assertFalse(b.w.detached)
        assertEquals((0 until 40).map { "e${4600 + 10 * it}" }, b.w.page!!.events.map { it.text })
        assertEquals(EarlierLoad.IDLE, b.pager.later.value)
    }

    @Test
    fun `the next page below ends at a page the window gave up, else a message about a page on, else the tail`() {
        // Paging back past the ceiling gave up the newest pages: they are exact pages again.
        var w = HistoryWindow.tail(TranscriptWindow(), page(3000, 3100, "t1", "t2"), reading = true, cap = 2, ceiling = 3)
        w = HistoryWindow.prepend(w, page(2000, 3000, "a", "b"), ceiling = 3)
        w = HistoryWindow.prepend(w, page(1000, 2000, "c", "d"), ceiling = 3)
        assertEquals(2000L, w.end)
        assertEquals(listOf(3000L), w.below)
        assertEquals(3000L, HistoryWindow.nextBelow(w, null, tail = 3100))
        assertEquals(2500L, HistoryWindow.nextBelow(w, null, tail = 2500), "never past the tail")
        val far = detached()
        val index = PersonIndex(listOf(PersonMark(1500), PersonMark(2100), PersonMark(3000), PersonMark(9000)), size = 9500)
        // Ten events a hundred bytes: a page of 400 events is about 4000 bytes on.
        assertEquals(3000L, HistoryWindow.nextBelow(far, index, tail = 9500))
        assertEquals(2100L, HistoryWindow.nextBelow(far, PersonIndex(listOf(PersonMark(2100), PersonMark(90_000)), size = 99_000), tail = 99_000))
        assertEquals(9500L, HistoryWindow.nextBelow(far, PersonIndex(listOf(PersonMark(1500)), size = 9500), tail = 9500))
        assertNull(HistoryWindow.nextBelow(HistoryWindow.tail(TranscriptWindow(), page(0, 10, "x"), reading = false), index, 10), "attached: nothing below")
    }

    /** Item 6: an agent's stream keeps the tail's trim, so its walk back stops short of it, and after it. */
    @Test
    fun `an agent's walk back stops before the tail merge's trim, and ends once the merge trimmed`() {
        fun agentPage(n: Int) = TranscriptPage(events = (1..n).map { said(it, "a$it") }, windowStart = 5000, nextOffset = 9000)
        assertEquals(5000L, AgentHistory.start(agentPage(MAX_AGENT_PAGED_EVENTS - 1), null, trimmed = false))
        assertEquals(4000L, AgentHistory.start(agentPage(10), 4000L, trimmed = false))
        assertNull(AgentHistory.start(agentPage(MAX_AGENT_PAGED_EVENTS), 4000L, trimmed = false), "at the cap: no more pages")
        assertNull(AgentHistory.start(agentPage(10), 4000L, trimmed = true), "after a trim the handle points above a hole")
        assertNull(AgentHistory.start(null, null, trimmed = false))
        // The most a walk can leave is the cap plus one page: under the merge's ceiling.
        assertTrue(MAX_AGENT_PAGED_EVENTS + 400 < MAX_WINDOW_EVENTS)
        val merged = mergeTranscriptTail(agentPage(MAX_WINDOW_EVENTS), agentPage(5))
        assertTrue(merged.droppedEarlier > 0, "past the ceiling the agent's merge trims, which the clients turn into trimmed")
    }
}
