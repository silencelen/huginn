package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertTrue

private const val C2LIST = "held-rule-list"

private fun c2Row(seq: Int) = TranscriptEvent(seq = seq, kind = "user", text = "row $seq")

/**
 * Hostile checks on the rule the post-layout net in [EarlierHistory] judges by since the
 * restore stopped pulling back a scroll under way: on the emission of the measure that laid a
 * page out, the reader's place counts as held when ANY row they could see (by seq) is still on
 * screen. A failing test is a finding against that rule; a passing one is a guard. Frames are
 * stepped by hand (autoAdvance off before every setContent).
 */
@OptIn(ExperimentalTestApi::class)
class EarlierHeldRuleHostileTest {

    private class Conv(val state: LazyListState, events: List<TranscriptEvent> = (1..300).map { c2Row(it) }) {
        var events by mutableStateOf(events)
        var start by mutableStateOf(1_000_000L)
        var viewport by mutableStateOf(240)
        var scope: CoroutineScope? = null

        /** The page above lands: [rows] older rows, the window's start moved back. */
        fun land(rows: Int) {
            val base = events.first().seq
            events = (1..rows).map { c2Row(base - rows - 1 + it) } + events
            start -= 500_000L
        }

        /** Rows go from the top (as a page below a detached window past the ceiling drops them): [drop] go, [add] come below. */
        fun trim(drop: Int, add: Int) {
            val last = events.last().seq
            events = events.drop(drop) + (last + 1..last + add).map { c2Row(it) }
            start += 400_000L
        }

        fun firstKey(): Any? = state.layoutInfo.visibleItemsInfo.first().key
        fun first(): Int = EarlierRows.seqOfKey(firstKey())!!
        fun shown(): List<Int> = state.layoutInfo.visibleItemsInfo.mapNotNull { EarlierRows.seqOfKey(it.key) }
        fun offsetOf(seq: Int): Int? =
            state.layoutInfo.visibleItemsInfo.firstOrNull { EarlierRows.seqOfKey(it.key) == seq }?.offset
        fun placed(): List<Pair<Any, Int>> = state.layoutInfo.visibleItemsInfo.map { it.key to it.offset }
    }

    /** The real EarlierHistory on one LazyColumn; no page is asked for (each test lands its own). */
    private fun ComposeUiTest.open(c: Conv, heightOf: (Int) -> Int = { 60 }) {
        mainClock.autoAdvance = false
        setContent {
            c.scope = rememberCoroutineScope()
            val rows = remember(c.events) { TranscriptGroups.group(c.events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            EarlierHistory(
                listState = c.state, key = "s", rows = rows, lead = 0, windowStart = c.start,
                hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
            )
            LazyColumn(Modifier.height(c.viewport.dp).testTag(C2LIST), state = c.state) {
                items(rows.size, key = { keys[it] }) { i ->
                    Box(Modifier.fillMaxWidth().height(heightOf(EarlierRows.seqOfRow(rows[i]) ?: 0).dp))
                }
            }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
    }

    // ---------------------------------------------------------------- attack 1: a false "held"

    @Test
    fun `attack 1 - a drop of fewer rows than are on screen that takes the first row keeps the rows still there on screen`() = runComposeUiTest {
        // Ten rows on screen, 5 to 14. Rows 1 to 8 go: 9 to 14 are still there, and 9 at the top
        // is the nearest the reader's place can be (nothing is left above it). The in-frame anchor
        // returns for a first row that is gone; the list keeps the INDEX, so it shows 13 to 22.
        val c = Conv(LazyListState(4, 0))
        c.viewport = 600
        open(c)
        check(c.shown() == (5..14).toList()) { "premise: rows 5 to 14 on screen, not ${c.shown()}" }
        c.trim(drop = 8, add = 8)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.shown() }
        assertTrue(shown.last().first() == 9, "rows on screen per frame after rows 1 to 8 went (the reader saw 5 to 14): ${shown.distinct()}")
    }

    @Test
    fun `attack 1 - rows taller than the viewport - a drop of the row the reader is part way through keeps the next row in place`() = runComposeUiTest {
        // Rows of 400 in a viewport of 240: the last 100 of row 1 and the first 140 of row 2 show.
        val c = Conv(LazyListState(0, 300))
        open(c, heightOf = { 400 })
        check(c.offsetOf(1) == -300 && c.offsetOf(2) == 100) { "premise: ${c.placed()}" }
        c.trim(drop = 1, add = 1)
        val at = (1..6).map { mainClock.advanceTimeByFrame(); c.placed() }
        // Row 2 began 100 below the top; with row 1 gone the nearest is the top (0), never 300 into it.
        assertTrue(c.offsetOf(2) == 0, "row 2 was at 100; keys and offsets per frame after row 1 went: ${at.distinct()}")
    }

    @Test
    fun `attack 1 - duplicate keys - a reader on the second row of one seq stays on that row when a page lands`() {
        val misses = mutableListOf<String>()
        for (page in listOf(50, 150)) runComposeUiTest {
            // Seq 20 twice: rows s20 (item 19) and s20#2 (item 25); the reader's first row is the second.
            val c = Conv(LazyListState(25, 0), (1..25).map { c2Row(it) } + c2Row(20) + (26..300).map { c2Row(it) })
            open(c)
            check(c.firstKey() == "s20#2") { "premise: the first row is s20#2, not ${c.placed()}" }
            c.land(page)
            val keys = (1..6).map { mainClock.advanceTimeByFrame(); c.firstKey() }
            if (keys.last() != "s20#2") misses += "page of $page: first row per frame ${keys.distinct()}, on screen ${c.placed()}"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 1 - a page whose last rows merge with a run above the screen keeps the reader on their row`() {
        val misses = mutableListOf<String>()
        for (pageRows in listOf(20, 150)) runComposeUiTest {
            mainClock.autoAdvance = false
            fun e(seq: Int, kind: String, side: Boolean = false) = TranscriptEvent(seq = seq, kind = kind, text = "row $seq", sidechain = side)
            var page by mutableStateOf(
                TranscriptPage(events = listOf(e(1, "user", true), e(2, "assistant", true)) + (3..80).map { e(it, "assistant") }, windowStart = 500),
            )
            val older = TranscriptPage(
                events = (1..pageRows).map { e(it, "assistant") } + listOf(e(pageRows + 1, "user", true), e(pageRows + 2, "assistant", true)),
                windowStart = 0,
            )
            // The run (item 0) is above the screen; the reader's first row is item 3, 17 into it.
            val state = LazyListState(3, 17)
            setContent {
                val rows = remember(page) { TranscriptGroups.group(page.events) }
                val keys = remember(rows) { TranscriptGroups.keys(rows) }
                EarlierHistory(
                    listState = state, key = "s", rows = rows, lead = 0, windowStart = page.windowStart,
                    hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                )
                LazyColumn(Modifier.height(240.dp).testTag(C2LIST), state = state) {
                    items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
                }
            }
            repeat(5) { mainClock.advanceTimeByFrame() }
            check(state.layoutInfo.visibleItemsInfo.none { it.key == "a1" }) { "premise: the run is above the screen" }
            page = prependTranscriptPage(page, older)
            // The page's own rows come above; its last two events join the run, so the reader's row is item 3 + pageRows.
            val shown = (1..6).map { mainClock.advanceTimeByFrame(); state.layoutInfo.visibleItemsInfo.first().let { it.index to it.offset } }
            if (shown.any { it != (3 + pageRows to -17) }) misses += "page of $pageRows: first item and offset per frame ${shown.distinct()}, want ${3 + pageRows to -17}"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    // ---------------------------------------------------------------- attack 2: the landing layout not seen

    /**
     * A scroll driven from the frame, as a fling's or a smooth wheel's animation is (and ended by
     * a position request, as a fling is), moves [perFrame] px every frame; with [landAt], a page
     * of 20 lands above in that frame, so the scroll's measure and the page's both come before
     * the net's collector runs. The first row per frame.
     */
    private fun animatedScroll(perFrame: Float, landAt: Int?): List<Int> {
        var out = emptyList<Int>()
        runComposeUiTest {
            val c = Conv(LazyListState(150, 0))
            open(c)
            c.scope!!.launch { c.state.scroll { while (true) withFrameNanos { scrollBy(perFrame) } } }
            out = (1..14).map { f ->
                if (f == landAt) c.land(20)
                mainClock.advanceTimeByFrame()
                c.first()
            }
        }
        return out
    }

    @Test
    fun `attack 2 - a scroll frame and a page in one frame - the reader is never pulled back at any speed`() {
        val misses = mutableListOf<String>()
        for (px in listOf(120f, -120f, 300f, -300f, 600f, -600f)) {
            val control = animatedScroll(px, null)
            val landed = animatedScroll(px, landAt = 5)
            if (landed != control) {
                misses += "${px.toInt()} px a frame, viewport 240, page at frame 5: first row per frame $landed; without the page $control"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    /** A real fast fling toward newer rows (1200 px in 40 ms); with [landAt], a page of 20 lands above then. */
    private fun realFling(landAt: Int?): List<Pair<Int, Boolean>> {
        var out = emptyList<Pair<Int, Boolean>>()
        runComposeUiTest {
            val c = Conv(LazyListState(20, 0), (1..1500).map { c2Row(it) })
            open(c)
            onNodeWithTag(C2LIST).performTouchInput { swipeUp(startY = bottom - 5f, endY = bottom - 1205f, durationMillis = 40) }
            out = (1..30).map { f ->
                if (f == landAt) c.land(20)
                mainClock.advanceTimeByFrame()
                c.first() to c.state.isScrollInProgress
            }
        }
        return out
    }

    @Test
    fun `attack 2 - a real fast fling - a page landing in a frame that moved more than the viewport does not stop it`() {
        val control = realFling(null)
        val landed = realFling(landAt = 3)
        val steps = control.map { it.first }.zipWithNext { a, b -> b - a }
        check(steps.take(4).any { it >= 5 }) { "premise: the fling moves 5 rows (300 px) or more in a frame early on: rows per frame $steps" }
        val back = landed.zipWithNext().withIndex().filter { (_, p) -> p.second.first < p.first.first }.map { it.index + 2 }
        assertTrue(
            back.isEmpty() && landed.last().first >= control.last().first - 1,
            "page at frame 3: first row per frame ${landed.map { it.first }} (scrolling ${landed.map { it.second }}); " +
                "without it ${control.map { it.first }}; went back at frames $back",
        )
    }

    @Test
    fun `attack 2 - a page and a resize in one frame keep the row and offset`() {
        val misses = mutableListOf<String>()
        for ((from, to) in listOf(600 to 240, 240 to 600)) for (page in listOf(20, 150)) runComposeUiTest {
            val c = Conv(LazyListState(40, 23))
            c.viewport = from
            open(c)
            val before = c.first() to c.offsetOf(c.first())
            c.land(page)
            c.viewport = to
            val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.first() to c.offsetOf(c.first()) }
            if (shown.any { it != before }) misses += "viewport $from to $to, page of $page: $before then ${shown.distinct()}"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }
}
