package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WLIST = "walk-list"

private fun wRow(seq: Int) = TranscriptEvent(seq = seq, kind = "user", text = "row $seq")

/**
 * Hostile checks on the in-frame anchor's walk in [EarlierHistory]: the reader's place is the
 * first visible item still in the new rows, by its exact key, else by the seq it holds; non-rows
 * are passed over; nothing is asked where the list keeps its first visible item by itself. A
 * failing test is a finding against that walk; a passing one is a guard. Frames are stepped by
 * hand (autoAdvance off before every setContent).
 */
@OptIn(ExperimentalTestApi::class)
class EarlierAnchorWalkHostileTest {

    private class Conv(val state: LazyListState, events: List<TranscriptEvent>) {
        var events by mutableStateOf(events)
        var start by mutableStateOf(1_000_000L)
        var lead by mutableStateOf(0)

        /**
         * Rows go from the top as the window moves on (a page below past the ceiling, or the tail):
         * [drop] events go, [add] new ones come in above any queued bubble (a seq below zero).
         */
        fun trim(drop: Int, add: Int = 0) {
            val last = events.maxOf { it.seq }
            val (queued, rest) = events.drop(drop).partition { it.seq < 0 }
            events = rest + (last + 1..last + add).map { wRow(it) } + queued
            start += 400_000L
        }

        /** The page above lands: [rows] older rows, the window's start moved back. */
        fun land(rows: Int) {
            val base = events.first().seq
            events = (1..rows).map { wRow(base - rows - 1 + it) } + events
            start -= 500_000L
        }

        fun firstKey(): Any? = state.layoutInfo.visibleItemsInfo.first().key
        fun first(): Int = EarlierRows.seqOfKey(firstKey())!!
        fun placed(): List<Pair<Any, Int>> = state.layoutInfo.visibleItemsInfo.map { it.key to it.offset }
        fun at(key: String): Int? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset
    }

    /** The real EarlierHistory on one LazyColumn (with the retry row above the rows when [Conv.lead] is 1). */
    private fun ComposeUiTest.open(c: Conv, viewport: Int = 240) {
        mainClock.autoAdvance = false
        setContent {
            val rows = remember(c.events) { TranscriptGroups.group(c.events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            val lead = c.lead
            EarlierHistory(
                listState = c.state, key = "s", rows = rows, lead = lead, windowStart = c.start,
                hasEarlier = false, load = if (lead == 1) EarlierLoad.FAILED else EarlierLoad.IDLE, onLoad = {},
            )
            LazyColumn(Modifier.height(viewport.dp).testTag(WLIST), state = c.state) {
                if (lead == 1) item(key = EarlierRows.RETRY_KEY) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
    }

    // ---------------------------------------------------------------- attack 1: the walk picks the wrong row

    @Test
    fun `attack 1 - the first of two rows of one seq goes from the top - the reader stays on the rows still on screen`() {
        // Seq 20 twice: s20 (item 19) and s20#2 (item 25, below the screen). Rows 1-20 go, the first s20
        // with them, and the second then takes the key s20. The reader's rows still there begin at s21.
        val misses = mutableListOf<String>()
        for (at in listOf(18, 19)) runComposeUiTest {
            val c = Conv(LazyListState(at, 0), (1..25).map { wRow(it) } + wRow(20) + (26..300).map { wRow(it) })
            open(c)
            check(c.placed().map { it.first } == (at..at + 3).map { "s${it + 1}" }) { "premise: on screen ${c.placed()}" }
            c.trim(20, 20)
            val firsts = (1..6).map { mainClock.advanceTimeByFrame(); c.firstKey() }
            if (firsts.any { it != "s21" }) misses += "reader at item $at: first row per frame ${firsts.distinct()}, want s21; on screen ${c.placed()}"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 1 - three rows of one seq and the first goes - a reader on the third stays on it`() = runComposeUiTest {
        // s20 (item 19), s20#2 (item 25) and s20#3 (item 31), the reader's first row. Rows 1-20 go: the
        // second becomes s20 (item 5) and the reader's becomes s20#2 (item 11).
        val events = (1..25).map { wRow(it) } + wRow(20) + (26..30).map { wRow(it) } + wRow(20) + (31..300).map { wRow(it) }
        val c = Conv(LazyListState(31, 0), events)
        open(c)
        check(c.firstKey() == "s20#3") { "premise: the first row is s20#3, not ${c.placed()}" }
        c.trim(20, 20)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.state.layoutInfo.visibleItemsInfo.first().let { it.index to it.offset } }
        assertTrue(shown.all { it == (11 to 0) }, "first item and offset per frame ${shown.distinct()}, want ${11 to 0}; on screen ${c.placed()}")
    }

    @Test
    fun `attack 1 - every row on screen goes - the reader lands on the first row after theirs, not a whole drop further on`() = runComposeUiTest {
        val c = Conv(LazyListState(10, 0), (1..300).map { wRow(it) })
        open(c)
        check(c.first() == 11) { "premise: ${c.placed()}" }
        c.trim(20, 20)
        val firsts = (1..6).map { mainClock.advanceTimeByFrame(); c.first() }
        assertTrue(firsts.all { it == 21 }, "rows 11-14 on screen, rows 1-20 went: first row per frame ${firsts.distinct()}, want 21 (the first row after theirs)")
    }

    @Test
    fun `attack 1 - only the last row on screen is left - it is the reader's place and nothing is skipped`() = runComposeUiTest {
        val c = Conv(LazyListState(10, 0), (1..300).map { wRow(it) })
        open(c, viewport = 600)
        check(c.placed().last() == ("s20" to 540)) { "premise: ${c.placed()}" }
        c.trim(19, 20)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.firstKey() to c.at("s20") }
        assertTrue(shown.all { it == ("s20" to 0) }, "only s20 (at 540) left: first row and s20's offset per frame ${shown.distinct()}")
    }

    @Test
    fun `attack 1 - a run whose first event went, not first on screen - it and the row under it stay in order at the top`() = runComposeUiTest {
        fun side(seq: Int, kind: String) = TranscriptEvent(seq = seq, kind = kind, text = "row $seq", sidechain = true)
        // Items 10-14 = s11-s15, item 15 = the run a16 (16-19), item 16 = s20. Rows 1-16 go, the run's first event with them.
        val events = (1..15).map { wRow(it) } + side(16, "user") + (17..19).map { side(it, "assistant") } + (20..300).map { wRow(it) }
        val c = Conv(LazyListState(10, 0), events)
        open(c, viewport = 600)
        check(c.at("a16") == 300 && c.at("s20") == 360) { "premise: ${c.placed()}" }
        c.trim(16, 20)
        check("a17" in TranscriptGroups.keys(TranscriptGroups.group(c.events))) { "premise: the run is now a17" }
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); listOf(c.firstKey(), c.at("a17"), c.at("s20")) }
        assertTrue(shown.all { it == listOf("a17", 0, 60) }, "first row, a17's and s20's offsets per frame ${shown.distinct()}")
    }

    @Test
    fun `attack 1 - a queued bubble first on screen as rows go - the reader stays on it`() {
        // Queued bubbles carry seqs far below any page's (QueuedEdits) and sit after the transcript rows.
        val misses = mutableListOf<String>()
        for (drop in listOf(30, 150)) runComposeUiTest {
            val queued = (0 until 5).map { wRow(-1_000_000_000 - it) }
            val c = Conv(LazyListState(300, 0), (1..300).map { wRow(it) } + queued)
            open(c)
            check(c.firstKey() == "s-1000000000") { "premise: ${c.placed()}" }
            c.trim(drop, 10)
            val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.firstKey() to c.at("s-1000000000") }
            if (shown.any { it != ("s-1000000000" to 0) }) misses += "drop $drop: first row and the bubble's offset per frame ${shown.distinct()}"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 1 - the retry row first as the row under it goes - the first row still there sits right under it`() = runComposeUiTest {
        val c = Conv(LazyListState(0, 20), (1..300).map { wRow(it) })
        c.lead = 1
        open(c)
        check(c.firstKey() == EarlierRows.RETRY_KEY && c.at("s1") == 28) { "premise: ${c.placed()}" }
        c.trim(1, 20)
        val shown = (1..6).map {
            mainClock.advanceTimeByFrame()
            val v = c.state.layoutInfo.visibleItemsInfo
            v.first().key to v.firstOrNull { it.key == "s2" }?.let { it.offset - v.first().offset }
        }
        assertTrue(shown.all { it == (EarlierRows.RETRY_KEY to 48) }, "first item and s2 below it per frame ${shown.distinct()}; on screen ${c.placed()}")
    }

    // ---------------------------------------------------------------- attack 2: a request where the list keeps the place

    /** A real fast fling (1200 px in 40 ms) toward newer or older rows; with [at], a trim of 20 (newer) or a page of 20 (older) then. */
    private fun fling(newer: Boolean, at: Int?): List<Pair<Int, Boolean>> {
        var out = emptyList<Pair<Int, Boolean>>()
        runComposeUiTest {
            val c = Conv(LazyListState(if (newer) 100 else 700, 0), (1..1500).map { wRow(it) })
            open(c)
            onNodeWithTag(WLIST).performTouchInput {
                if (newer) swipeUp(startY = bottom - 5f, endY = bottom - 1205f, durationMillis = 40)
                else swipeDown(startY = top + 5f, endY = top + 1205f, durationMillis = 40)
            }
            out = (1..30).map { f ->
                if (f == at) { if (newer) c.trim(20, 20) else c.land(20) }
                mainClock.advanceTimeByFrame()
                c.first() to c.state.isScrollInProgress
            }
        }
        return out
    }

    private fun flingGoesOn(newer: Boolean) {
        val control = fling(newer, null)
        val changed = fling(newer, at = 3)
        val sign = if (newer) 1 else -1
        val steps = control.map { it.first }.zipWithNext { a, b -> (b - a) * sign }
        check(steps.take(4).any { it >= 5 }) { "premise: the fling moves 5 rows or more in a frame early on: $steps" }
        val back = changed.zipWithNext().withIndex().filter { (_, p) -> (p.second.first - p.first.first) * sign < 0 }.map { it.index + 2 }
        val moving = changed.count { it.second } to control.count { it.second }
        assertTrue(
            back.isEmpty() && moving.first >= moving.second - 1 && (changed.last().first - control.last().first) * sign >= -1,
            "change at frame 3: first row per frame ${changed.map { it.first }} (scrolling ${moving.first} frames); " +
                "without it ${control.map { it.first }} (scrolling ${moving.second} frames); went back at frames $back",
        )
    }

    @Test
    fun `attack 2 - a short trim during a real fling toward newer rows does not stop it`() = flingGoesOn(newer = true)

    @Test
    fun `attack 2 - a short page above during a real fling toward older rows does not stop it`() = flingGoesOn(newer = false)
}
