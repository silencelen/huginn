package com.silencelen.huginn

import com.silencelen.huginn.data.GraphCursor
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.OverviewAsks
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMap
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.ui.OverviewCadence
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** What the Overview of both clients asks for, and when, of a server that only says what it is told to. */
class OverviewAsksTest {
    private val asked = ArrayList<String>()
    private var header: () -> SessionOverview = { SessionOverview(name = "s1", sessionId = "c1", generatedAt = 100, totals = GraphTotals(turns = 1), meta = SessionMeta("finish it", "")) }
    private var unchanged = SessionGraph(unchanged = true, meta = SessionMeta("finish it", ""))
    private var saves = false
    private val shelf = MapShelf()

    private inner class Client(scope: TestScope) {
        val map = SessionMap(shelf, { 1_800_000_000_000 + scope.currentTime }, EmptyCoroutineContext)
        // By the test's clock, too: on its own thread what came is there a moment after it was looked for.
        val meta = SessionMetaSaver(scope.backgroundScope, { _, g, n -> SessionMeta(g.orEmpty(), n.orEmpty()) }, lane = EmptyCoroutineContext)
        val asks = OverviewAsks(map, meta) { saves }

        /** As both clients have it. */
        suspend fun loop(onTab: Boolean) {
            var first = true
            while (true) {
                asks.pass("s1", onTab, first, { asked += "header"; header() }, { c: GraphCursor? ->
                    asked += if (c == null) "whole" else "news"
                    if (c != null) unchanged else SessionGraph(name = "s1", sessionId = "c1", generatedAt = 100, rev = "r1", cursor = GraphCursor(9, 0), meta = SessionMeta("finish it", ""))
                })
                first = false
                delay(OverviewCadence.intervalMs(onTab))
            }
        }
    }

    private fun TestScope.passes(c: Client, onTab: Boolean, forMs: Long): List<String> {
        asked.clear()
        val job = backgroundScope.launch { c.loop(onTab) }
        runCurrent(); advanceTimeBy(forMs); runCurrent()
        job.cancel()
        return asked.toList()
    }

    @Test
    fun `the whole once, then the news at the pace of the tab, and the header at each arrival`() = runTest {
        val c = Client(this); c.map.open("s1", "c1"); c.asks.openMeta("s1")
        assertEquals(listOf("header", "whole", "news"), passes(c, onTab = false, forMs = 31_000))
        assertEquals(listOf("header", "news", "news", "news"), passes(c, onTab = true, forMs = 10_500))
        assertEquals(listOf("news"), passes(c, onTab = false, forMs = 29_000))
    }

    /** Back at a session: its header and its map are kept, and its goals are still to come. They are a few hundred bytes in the header. */
    @Test
    fun `owed goals come with the header, and the whole map is not sent for them`() = runTest {
        Client(this).let { c -> c.map.open("s1", "c1"); passes(c, onTab = true, forMs = 100) }
        val c = Client(this); c.map.open("s1", "c1")
        assertNotNull(c.map.graph.value); assertNotNull(c.map.overview.value)
        c.asks.openMeta("s1")
        assertEquals("", c.meta.goals.value)
        assertEquals(listOf("header", "news"), passes(c, onTab = false, forMs = 100))
        assertEquals("finish it", c.meta.goals.value)
    }

    /** An older server's "unchanged" has none. Left at that the editors stayed empty, and the first key saved over the real goals. */
    @Test
    fun `goals that did not come with the header are asked for with the whole map, until they are there`() = runTest {
        Client(this).let { c -> c.map.open("s1", "c1"); passes(c, onTab = true, forMs = 100) }
        val c = Client(this); c.map.open("s1", "c1"); c.asks.openMeta("s1")
        header = { throw IllegalStateException("no route") }
        unchanged = SessionGraph(unchanged = true)
        assertEquals(listOf("header", "whole", "news", "news"), passes(c, onTab = true, forMs = 10_500))
        assertEquals("finish it", c.meta.goals.value)
        // Opened again by the next visit they are not emptied, and nothing is owed.
        c.asks.openMeta("s1")
        assertEquals("finish it", c.meta.goals.value)
        assertEquals(listOf("header", "news"), passes(c, onTab = true, forMs = 100))
    }

    @Test
    fun `a phone that saves data asks for nothing behind another tab, and at once on this one`() = runTest {
        val c = Client(this); c.map.open("s1", "c1")
        saves = true
        assertEquals(emptyList(), passes(c, onTab = false, forMs = 600_000))
        assertEquals(listOf("header", "whole"), passes(c, onTab = true, forMs = 100))
        // It is asked each time: the way out of the train's network is no other visit.
        val job = backgroundScope.launch { c.loop(false) }
        asked.clear(); runCurrent(); advanceTimeBy(100_000)
        assertEquals(emptyList(), asked)
        saves = false
        advanceTimeBy(31_000); runCurrent()
        assertEquals("news", asked.first())
        job.cancel()
    }
}
