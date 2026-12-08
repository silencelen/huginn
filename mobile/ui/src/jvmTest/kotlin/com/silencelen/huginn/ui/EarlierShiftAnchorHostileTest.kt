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
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertTrue

private fun one(seq: Int, chars: Int = 0) =
    TranscriptEvent(seq = seq, kind = "user", text = if (chars > 0) "x".repeat(chars) else "row $seq")

private fun side(seq: Int) = TranscriptEvent(seq = seq, kind = "assistant", text = "run $seq", sidechain = true)

/**
 * Hostile checks on the shift anchor in [EarlierHistory]: on a window move the rows on screen are
 * read as rows of the rows the list was last given, one shift tells where the rows that stayed went,
 * and the reader's place is the first of their rows that stayed (same mark) at its old offset, else
 * the first row after theirs at the top. A failing test is a finding against that anchor; a passing
 * one is a guard. Frames are stepped by hand (autoAdvance off before every setContent).
 */
@OptIn(ExperimentalTestApi::class)
class EarlierShiftAnchorHostileTest {

    private class Win(val state: LazyListState, events: List<TranscriptEvent>) {
        /** What EarlierHistory is given. */
        var events by mutableStateOf(events)
        var lead by mutableStateOf(0)
        var start by mutableStateOf(1_000_000L)
        var key by mutableStateOf("s")

        /** What the list lays out: the same, except where a test holds the list one composition back. */
        var listEvents by mutableStateOf(events)
        var listLead by mutableStateOf(0)

        fun change(to: List<TranscriptEvent>, by: Long, lead: Int = this.lead) {
            events = to
            listEvents = to
            start += by
            this.lead = lead
            listLead = lead
        }

        fun placed(): List<Pair<Any, Int>> = state.layoutInfo.visibleItemsInfo.map { it.key to it.offset }
        fun first(): Pair<Any, Int> = state.layoutInfo.visibleItemsInfo.first().let { it.key to it.offset }
        fun at(key: String): Int? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset
        fun firstRow(): Pair<Any, Int> = placed().first { it.first != EarlierRows.RETRY_KEY }
    }

    /**
     * The real EarlierHistory on one LazyColumn. A run is drawn as tall as the events it holds (an
     * open run); a row whose key is in [tall] is 1000 px, more than the screen.
     */
    private fun ComposeUiTest.open(w: Win, viewport: Int = 240, tall: Set<String> = emptySet()) {
        mainClock.autoAdvance = false
        setContent {
            val rows = remember(w.events) { TranscriptGroups.group(w.events) }
            val shown = remember(w.listEvents) { TranscriptGroups.group(w.listEvents) }
            val keys = remember(shown) { TranscriptGroups.keys(shown) }
            val lead = w.lead
            val listLead = w.listLead
            EarlierHistory(
                listState = w.state, key = w.key, rows = rows, lead = lead, windowStart = w.start,
                hasEarlier = false, load = if (lead == 1) EarlierLoad.FAILED else EarlierLoad.IDLE, onLoad = {},
            )
            LazyColumn(Modifier.height(viewport.dp), state = w.state) {
                if (listLead == 1) item(key = EarlierRows.RETRY_KEY) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                items(shown.size, key = { keys[it] }) { i ->
                    val h = when (val r = shown[i]) {
                        is TranscriptGroups.Row.Subagents -> 60 * r.events.size
                        else -> if (keys[i] in tall) 1_000 else 60
                    }
                    Box(Modifier.fillMaxWidth().height(h.dp))
                }
            }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
    }

    // ---------------------------------------------------------------- attack 1: a wrong shift, a wrong row

    @Test
    fun `attack 1 - the reader's one row on screen grows as rows go from the top - they stay inside it`() = runComposeUiTest {
        // Row 30 fills the screen and the reader is 300 px into it. As rows 1-20 go and 20 come in at the
        // tail, row 30 (a reply still coming in) has grown by 40 characters: same seq, same key.
        val events = (1..300).map { if (it == 30) one(30, 2_000) else one(it) }
        val w = Win(LazyListState(29, 300), events)
        open(w, tall = setOf("s30"))
        check(w.placed() == listOf<Pair<Any, Int>>("s30" to -300)) { "premise: ${w.placed()}" }
        w.change(events.drop(20).map { if (it.seq == 30) one(30, 2_040) else it } + (301..320).map { one(it) }, by = 400_000L)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.first() }
        assertTrue(shown.all { it == ("s30" to -300) }, "first row and its offset per frame ${shown.distinct()}, want s30 at -300 (inside the row they were reading)")
    }

    @Test
    fun `attack 1 - the bubble under the reader is delivered as the one above it goes and rows go - the reader stays on it`() = runComposeUiTest {
        fun bubble(seq: Int, queued: Boolean) = TranscriptEvent(seq = seq, kind = "user", text = "queued words $seq", queued = queued)
        val q1 = -1_000_000_000
        val q2 = -1_000_000_001
        val events = (1..300).map { one(it) } + bubble(q1, true) + bubble(q2, true)
        val w = Win(LazyListState(301, 300), events)
        open(w, tall = setOf("s$q2"))
        check(w.placed() == listOf<Pair<Any, Int>>("s$q2" to -300)) { "premise: ${w.placed()}" }
        // The first bubble is delivered (it goes, its message comes in as row 301), the reader's bubble has its
        // queued flag cleared in place, and rows 1-20 go: all in one change.
        w.change(events.drop(20).dropLast(2) + one(301) + bubble(q2, false), by = 400_000L)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.first() }
        assertTrue(shown.all { it == ("s$q2" to -300) }, "first row and its offset per frame ${shown.distinct()}, want the bubble at -300")
    }

    @Test
    fun `attack 1 - every row on screen comes again at the tail as the row above goes - the reader stays on their own rows`() = runComposeUiTest {
        // Rows 1-29 go and the tail brings rows 29-60 again (copies). Each row on screen is then twice in the
        // rows; the nearest row that is once before and once after is row 29, and after it is the copy at the tail.
        val w = Win(LazyListState(29, 0), (1..60).map { one(it) })
        open(w)
        check(w.placed().map { it.first } == listOf<Any>("s30", "s31", "s32", "s33")) { "premise: ${w.placed()}" }
        w.change((30..60).map { one(it) } + (29..60).map { one(it) }, by = 400_000L)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.state.firstVisibleItemIndex to w.first() }
        assertTrue(shown.all { it == (0 to ("s30" to 0)) }, "first item, row and offset per frame ${shown.distinct()}, want item 0 = s30 (their row, not its copy 32 rows on)")
    }

    @Test
    fun `attack 1 - the run under the reader merges with the page that lands above - their events stay where they were`() = runComposeUiTest {
        // The window begins with a run (events 16-19, 240 px); the reader is 100 px into it, row 20 at 140. The
        // page above ends with events 11-15 of the same fan-out, so the run becomes 11-19 (540 px).
        val w = Win(LazyListState(0, 100), (16..19).map { side(it) } + (20..300).map { one(it) })
        open(w)
        check(w.placed() == listOf<Pair<Any, Int>>("a16" to -100, "s20" to 140, "s21" to 200)) { "premise: ${w.placed()}" }
        w.change((1..10).map { one(it) } + (11..19).map { side(it) } + (20..300).map { one(it) }, by = -500_000L)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.at("s20") to w.at("a11") }
        assertTrue(
            shown.all { it == (140 to -400) },
            "s20's and the run's offsets per frame ${shown.distinct()}, want s20 at 140 and the run at -400 " +
                "(events 16-19 where the reader had them); on screen ${w.placed()}",
        )
    }

    // ---------------------------------------------------------------- attack 2: the old rows out of step

    @Test
    fun `attack 2 - the retry row comes or goes in the frame rows change - the reader's rows stay where they were`() {
        val misses = mutableListOf<String>()
        // Comes: the load failed as rows 1-20 go; the first of two s20 goes with them (its copy takes the key s20).
        runComposeUiTest {
            val w = Win(LazyListState(19, 0), (1..25).map { one(it) } + one(20) + (26..300).map { one(it) })
            open(w)
            check(w.placed().map { it.first } == listOf<Any>("s20", "s21", "s22", "s23")) { "premise: ${w.placed()}" }
            w.change(w.events.drop(20) + (301..320).map { one(it) }, by = 400_000L, lead = 1)
            val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.firstRow() }
            if (shown.any { it.first != "s21" || it.second !in 0..60 }) misses += "retry comes: first row per frame ${shown.distinct()}, want s21 at 0-60; on screen ${w.placed()}"
        }
        // Goes: the retry worked and a page of 150 rows (past where the list looks for a key) lands above.
        runComposeUiTest {
            val w = Win(LazyListState(1, 30), (1..300).map { one(it) })
            w.lead = 1
            w.listLead = 1
            open(w)
            check(w.first() == ("s1" to -30)) { "premise: ${w.placed()}" }
            w.change((-149..0).map { one(it) } + w.events, by = -500_000L, lead = 0)
            val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.first() }
            if (shown.any { it != ("s1" to -30) }) misses += "retry goes: first row per frame ${shown.distinct()}, want s1 at -30"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 2 - the retry row came in a composition the list had not laid out when rows go - the reader stays on their rows`() = runComposeUiTest {
        // Two compositions before one measure, held by hand: EarlierHistory is given the retry row (lead 1) while
        // the list still lays out the rows without it; in the next composition rows 1-20 go and the list lays out
        // both. The first of two s20 goes with them, and its copy (6 rows on) takes the key s20.
        val w = Win(LazyListState(19, 0), (1..25).map { one(it) } + one(20) + (26..300).map { one(it) })
        open(w)
        check(w.placed().map { it.first } == listOf<Any>("s20", "s21", "s22", "s23")) { "premise: ${w.placed()}" }
        w.lead = 1
        mainClock.advanceTimeByFrame()
        check(w.placed().map { it.first } == listOf<Any>("s20", "s21", "s22", "s23")) { "premise: the list laid out nothing new: ${w.placed()}" }
        w.change(w.events.drop(20) + (301..320).map { one(it) }, by = 400_000L, lead = 1)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.firstRow().first }
        assertTrue(shown.all { it == "s21" }, "first row per frame ${shown.distinct()}, want s21 (the first of the reader's rows still there); on screen ${w.placed()}")
    }

    @Test
    fun `attack 2 - a session switch in the frame the start moves - nothing carries the old session's place over`() = runComposeUiTest {
        // The other session holds rows with the same marks and 600 more above: read as the old session's rows,
        // s30 would be asked for at item 629. The list itself finds no key that far and stays at item 29.
        val w = Win(LazyListState(29, 0), (1..300).map { one(it) })
        open(w)
        w.key = "t"
        w.change((-599..300).map { one(it) }, by = -500_000L)
        val shown = (1..6).map { mainClock.advanceTimeByFrame(); w.state.firstVisibleItemIndex }
        assertTrue(shown.all { it == 29 }, "first item per frame ${shown.distinct()}, want 29 (the list as the switch left it)")
    }

    // ---------------------------------------------------------------- attack 3: cost in the landing frame

    @Test
    fun `attack 3 - the anchor's time for one landing on a full window of long events is under a frame`() = runComposeUiTest {
        val long = "x".repeat(4_000)
        fun ev(seq: Int) = TranscriptEvent(
            seq = seq, kind = if (seq % 3 == 0) "tool" else "assistant", ts = 1_700_000_000_000L + seq, text = long,
            input = if (seq % 3 == 0) long else null, result = if (seq % 3 == 0) long else null,
            sidechain = seq % 40 in 20..29,
        )
        val events = (1..MAX_WINDOW_EVENTS).map { ev(it) }
        val w = Win(LazyListState(300, 0), events)
        open(w)
        val anchor = Class.forName("com.silencelen.huginn.ui.EarlierHistoryKt").declaredMethods
            .single { it.name == "anchorBeforeMeasure" }.apply { isAccessible = true }

        fun cost(old: List<TranscriptGroups.Row>, now: List<TranscriptGroups.Row>): Pair<Double, Double> {
            val ms = (1..60).map {
                runOnUiThread {
                    val t = System.nanoTime()
                    // (listState, old, rows, lead, back): rows went from the top, as both landings below.
                    anchor.invoke(null, w.state, old, now, 0, false)
                    (System.nanoTime() - t) / 1e6
                }
            }.drop(20).sorted()
            return ms[ms.size / 2] to ms.last()
        }

        // A page below past the ceiling: 600 events go from the top as 600 come in.
        val typical = cost(
            TranscriptGroups.group(events),
            TranscriptGroups.group(events.drop(600) + (MAX_WINDOW_EVENTS + 1..MAX_WINDOW_EVENTS + 600).map { ev(it) }),
        )
        // Every event twice: no row is once before and once after, so the search walks the whole window.
        val doubled = events.take(MAX_WINDOW_EVENTS / 2).map { it.copy(sidechain = false) }.flatMap { listOf(it, it) }
        w.change(doubled, by = 0L)
        repeat(3) { mainClock.advanceTimeByFrame() }
        val worst = cost(TranscriptGroups.group(doubled), TranscriptGroups.group(doubled.drop(600)))
        val line = "anchor time for one landing on $MAX_WINDOW_EVENTS events: page below median %.3f ms (max %.3f), every event twice median %.3f ms (max %.3f)"
            .format(typical.first, typical.second, worst.first, worst.second)
        println(line)
        assertTrue(typical.first < 16.0 && worst.first < 16.0, line)
    }
}
