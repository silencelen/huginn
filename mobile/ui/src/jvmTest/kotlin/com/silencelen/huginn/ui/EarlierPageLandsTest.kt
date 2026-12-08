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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LIST = "list"

private fun ev(seq: Int) = TranscriptEvent(seq = seq, kind = "user", text = "row $seq")

/**
 * A page of earlier messages landing while the reader scrolls up (desktop 2.20.0: "I
 * start scrolling up, then it jumps me really far back"). A LazyColumn finds its first
 * visible row again by key only within about a hundred items ([KEY_REACH]); past that
 * it keeps the INDEX, which after a long page names a row a page older. The safety net
 * put the row back with `scrollToItem`, which the reader's own wheel or finger (a
 * scroll at UserInput priority) refused, and it gave up: the reader was left there.
 * Also: every landed page asked for the next one at once (the near-the-top check read
 * the layout's index before the measure that laid the page out).
 *
 * A 240 dp list of 60 dp rows: four rows on screen, so the next page is asked for from
 * row 11 up. Rows are numbered by their first event (seq); a page is numbered below the
 * window, as `prependTranscriptPage` does, so a row of the page has a seq of 0 or less.
 */
@OptIn(ExperimentalTestApi::class)
class EarlierPageLandsTest {

    private class Conv(val state: LazyListState) {
        var events by mutableStateOf((1..300).map { ev(it) })
        var start by mutableStateOf(1_000_000L)
        var load by mutableStateOf(EarlierLoad.IDLE)
        var asks = 0

        /** The page above lands: [rows] older rows, the window's start moved back. */
        fun land(rows: Int) {
            val base = events.first().seq
            events = (1..rows).map { ev(base - rows - 1 + it) } + events
            start -= 500_000L
            load = EarlierLoad.IDLE
        }

        /** The seq of the first visible row and its offset. */
        fun first(): Pair<Int, Int> = state.layoutInfo.visibleItemsInfo.first().let { EarlierRows.seqOfKey(it.key)!! to it.offset }
    }

    private fun ComposeUiTest.open(firstIndex: Int, firstOffset: Int = 0): Conv {
        // Frames by hand (COMMON: a UI test under autoAdvance can hang the shared Gradle lock).
        mainClock.autoAdvance = false
        val c = Conv(LazyListState(firstIndex, firstOffset))
        setContent {
            val rows = remember(c.events) { TranscriptGroups.group(c.events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            EarlierHistory(
                listState = c.state, key = "s", rows = rows, lead = 0, windowStart = c.start,
                hasEarlier = c.start > 0L, load = c.load,
                onLoad = { if (c.load == EarlierLoad.IDLE) { c.asks++; c.load = EarlierLoad.LOADING } },
            )
            LazyColumn(Modifier.height(240.dp).testTag(LIST), state = c.state) {
                items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
        return c
    }

    /** Wheels up from row 41, a notch a frame, until the page above is asked for. */
    private fun ComposeUiTest.wheelToTheTop(c: Conv) {
        var guard = 0
        while (c.asks == 0 && guard++ < 400) {
            onNodeWithTag(LIST).performMouseInput { scroll(-1f) }
            mainClock.advanceTimeByFrame()
        }
        check(c.asks == 1) { "the pager never asked (first ${c.state.firstVisibleItemIndex})" }
    }

    /** The seq of the first visible row in each of [frames] frames from now. */
    private fun ComposeUiTest.firstRowPerFrame(c: Conv, frames: Int): List<Int> = (1..frames).map {
        mainClock.advanceTimeByFrame()
        c.first().first
    }

    @Test
    fun `a long page landing while the wheel still scrolls keeps the reader's row`() = runComposeUiTest {
        val c = open(firstIndex = 40)
        wheelToTheTop(c)
        // One more notch: the wheel's own scroll is under way as the page lands.
        onNodeWithTag(LIST).performMouseInput { scroll(-1f) }
        mainClock.advanceTimeByFrame()
        assertTrue(c.state.isScrollInProgress, "premise: the wheel is still scrolling")
        val (before, _) = c.first()
        c.land(200)
        val frames = firstRowPerFrame(c, 120)
        // The wheel goes on for a row or two at most; a page further back is the jump.
        assertTrue(frames.all { it >= before - 3 }, "from row $before the list showed rows ${frames.distinct()}")
    }

    @Test
    fun `a long page landing after the wheel stopped keeps the reader's row in every frame`() = runComposeUiTest {
        val c = open(firstIndex = 40)
        wheelToTheTop(c)
        repeat(90) { mainClock.advanceTimeByFrame() }
        val (before, offset) = c.first()
        c.land(200)
        val frames = firstRowPerFrame(c, 30)
        // Not even one frame of the rows a page older (the safety net used to come a frame late).
        assertEquals(listOf(before), frames.distinct(), "from row $before")
        assertEquals(offset, c.first().second, "at the offset it had")
    }

    @Test
    fun `pages of every length keep the row and its offset in every frame`() {
        // Around KEY_REACH, from both ends of the list's 30-item window (from item 29 a
        // page of 101 is the shortest the list loses by itself), and partly scrolled rows;
        // 600 is a whole window's ceiling of short rows.
        for (rows in listOf(1, 99, 100, 101, 129, 130, 131, 300, 600)) {
            for ((firstIndex, firstOffset) in listOf(3 to 0, 9 to 25, 0 to 40, 29 to 0, 29 to 17)) {
                runComposeUiTest {
                    val c = open(firstIndex, firstOffset)
                    val (before, offset) = c.first()
                    c.land(rows)
                    val frames = firstRowPerFrame(c, 20)
                    val tag = "page of $rows rows, reader at item $firstIndex +$firstOffset px"
                    assertEquals(listOf(before), frames.distinct(), tag)
                    assertEquals(offset, c.first().second, "$tag: offset")
                }
            }
        }
    }

    @Test
    fun `a page landing under a finger still on the glass keeps the reader's row`() = runComposeUiTest {
        // The phone: the reader drags the conversation down to read further back and has
        // not lifted the finger when the page lands (a drag holds the list at UserInput).
        val c = open(firstIndex = 9)
        assertEquals(1, c.asks)
        onNodeWithTag(LIST).performTouchInput { down(center) }
        onNodeWithTag(LIST).performTouchInput { moveBy(Offset(0f, 40f)) }
        mainClock.advanceTimeByFrame()
        onNodeWithTag(LIST).performTouchInput { moveBy(Offset(0f, 10f)) }
        mainClock.advanceTimeByFrame()
        assertTrue(c.state.isScrollInProgress, "premise: the finger's drag holds the list")
        val (before, _) = c.first()
        c.land(200)
        val frames = firstRowPerFrame(c, 10)
        onNodeWithTag(LIST).performTouchInput { up() }
        frames.forEach { assertTrue(it >= before - 2, "from row $before the list showed rows ${frames.distinct()}") }
    }

    @Test
    fun `one page per approach to the top, and none for a reader the page put further down`() = runComposeUiTest {
        val c = open(firstIndex = 40)
        wheelToTheTop(c)
        repeat(90) { mainClock.advanceTimeByFrame() }
        c.land(100)
        repeat(60) { mainClock.advanceTimeByFrame() }
        // The reader's row is 100 rows down now: nowhere near the top of what is loaded.
        assertEquals(1, c.asks, "a page asked for the next one at once")
        assertEquals(EarlierLoad.IDLE, c.load)
    }

    @Test
    fun `a short page that leaves the reader near the top asks for the next one`() = runComposeUiTest {
        // The other side of the check above: the reader is still within the three screens.
        val c = open(firstIndex = 3)
        assertEquals(1, c.asks)
        c.land(2)
        repeat(30) { mainClock.advanceTimeByFrame() }
        assertEquals(2, c.asks, "row 6 of what is loaded is still near the top")
    }

    @Test
    fun `a page below that drops rows above keeps the reader's row and asks once`() = runComposeUiTest {
        // A detached window (a ruler jump far back), read downwards: the page below lands
        // and, past the ceiling, the oldest rows go (HistoryWindow.append drops at a seam).
        mainClock.autoAdvance = false
        var events by mutableStateOf((1..300).map { ev(it) })
        var start by mutableStateOf(1_000_000L)
        var later by mutableStateOf(EarlierLoad.IDLE)
        var asksBelow = 0
        val state = LazyListState(firstVisibleItemIndex = 290)
        setContent {
            val rows = remember(events) { TranscriptGroups.group(events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            EarlierHistory(
                listState = state, key = "s", rows = rows, lead = 0, windowStart = start,
                hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                hasLater = true, later = later,
                onLoadLater = { if (later == EarlierLoad.IDLE) { asksBelow++; later = EarlierLoad.LOADING } },
            )
            LazyColumn(Modifier.height(240.dp).testTag(LIST), state = state) {
                items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
        assertEquals(1, asksBelow, "premise: near the bottom of what is loaded, the page below is asked for")
        val before = EarlierRows.seqOfKey(state.layoutInfo.visibleItemsInfo.first().key)!!
        events = events.drop(200) + (301..500).map { ev(it) }
        start += 400_000L
        later = EarlierLoad.IDLE
        repeat(60) { mainClock.advanceTimeByFrame() }
        assertEquals(before, EarlierRows.seqOfKey(state.layoutInfo.visibleItemsInfo.first().key), "the reader's row")
        assertEquals(1, asksBelow, "the landed page asked for the next one at once")
    }
}
