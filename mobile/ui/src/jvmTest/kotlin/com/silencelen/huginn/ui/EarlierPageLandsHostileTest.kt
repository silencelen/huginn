package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HLIST = "hostile-list"

/**
 * Hostile checks on keeping the reader's place while pages land: [EarlierHistory]'s
 * in-frame anchor ([KEY_REACH]), its post-layout restore by a position request, and the
 * near-edge checks read by the rows' keys. A failing test here is a finding against that
 * fix; a passing one is a guard. Frames are stepped by hand throughout (autoAdvance off
 * before every setContent).
 *
 * Compose 1.7.3, read in the jar: `LazyListScrollPosition` builds its
 * `LazyLayoutNearestRangeState` with a 30-item sliding window and 100 extra items, the
 * range being `max(30 * (first / 30) - 100, 0) until 30 * (first / 30) + 130`; a key is
 * found again only inside it, so a move of up to 100 either way is always found. And
 * `requestScrollToItem` checks only that the index is not negative (an offset below zero
 * passes), and cancels a scroll in progress with a `scroll { }` at Default priority: a
 * fling or an animated scroll ends, a wheel or a finger (UserInput) goes on.
 */
@OptIn(ExperimentalTestApi::class)
class EarlierPageLandsHostileTest {

    private class Conv(val state: LazyListState, first: Int = 1, last: Int = 300) {
        var events by mutableStateOf((first..last).map { ev(it) })
        var start by mutableStateOf(1_000_000L)
        var load by mutableStateOf(EarlierLoad.IDLE)
        var hasEarlier by mutableStateOf(true)
        val scrolls = mutableStateOf(0)
        var asks = 0
        var follow: Follow.State? = null
        var hasLater by mutableStateOf(false)
        var later by mutableStateOf(EarlierLoad.IDLE)
        var asksBelow = 0

        /** The page below a detached window lands: [rows] newer rows, nothing dropped. */
        fun below(rows: Int) {
            val last = events.last().seq
            events = events + (last + 1..last + rows).map { ev(it) }
            later = EarlierLoad.IDLE
        }

        /** The page above lands: [rows] older rows, the window's start moved back. */
        fun land(rows: Int) {
            val base = events.first().seq
            events = (1..rows).map { ev(base - rows - 1 + it) } + events
            start -= 500_000L
            load = EarlierLoad.IDLE
        }

        /** The tail moves on: [add] new rows, and [drop] of the oldest go (the start moves forward). */
        fun tail(drop: Int, add: Int) {
            val last = events.last().seq
            events = events.drop(drop) + (last + 1..last + add).map { ev(it) }
            if (drop > 0) start += 400_000L
        }

        /** The seq of the first visible row and its offset. */
        fun first(): Pair<Int, Int> = state.layoutInfo.visibleItemsInfo.first().let { EarlierRows.seqOfKey(it.key)!! to it.offset }

        fun lastSeq(): Int? = EarlierRows.seqOfKey(state.layoutInfo.visibleItemsInfo.last().key)

        /** At the very end: the newest row on screen and nothing further to scroll to. */
        fun atEnd(): Boolean = !state.canScrollForward && lastSeq() == events.last().seq

        companion object {
            fun ev(seq: Int) = TranscriptEvent(seq = seq, kind = "user", text = "row $seq")
        }
    }

    /** The real EarlierHistory (and, with [follow], the real FollowNewest as both shells wire it) on one LazyColumn. */
    private fun ComposeUiTest.open(
        c: Conv,
        follow: Boolean = false,
        viewport: Int = 240,
        heightOf: (Int) -> Int = { 60 },
        padTop: Int = 0,
        spacing: Int = 0,
        withEarlier: Boolean = true,
    ) {
        mainClock.autoAdvance = false
        setContent {
            val rows = remember(c.events) { TranscriptGroups.group(c.events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            if (follow) {
                c.follow = FollowNewest(
                    c.state, itemCount = rows.size, revision = c.events.last().seq, key = "s",
                    scrolls = c.scrolls, prepends = c.start,
                )
            }
            if (withEarlier) EarlierHistory(
                listState = c.state, key = "s", rows = rows, lead = 0, windowStart = c.start,
                hasEarlier = c.hasEarlier, load = c.load,
                onLoad = { if (c.load == EarlierLoad.IDLE) { c.asks++; c.load = EarlierLoad.LOADING } },
                scrolls = c.scrolls,
                hasLater = c.hasLater, later = c.later,
                onLoadLater = { if (c.later == EarlierLoad.IDLE) { c.asksBelow++; c.later = EarlierLoad.LOADING } },
            )
            val input = if (follow) Modifier.onScrollInput { c.scrolls.value++ } else Modifier
            LazyColumn(
                Modifier.height(viewport.dp).testTag(HLIST).then(input),
                state = c.state,
                contentPadding = PaddingValues(top = padTop.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.dp),
            ) {
                items(rows.size, key = { keys[it] }) { i ->
                    Box(Modifier.fillMaxWidth().height(heightOf(EarlierRows.seqOfRow(rows[i]) ?: 0).dp))
                }
            }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }

    // ---------------------------------------------------------------- attack 1: KEY_REACH

    @Test
    fun `attack 1 - pages of 101 to 1000 rows from every item of the 30-item window keep the row and offset`() {
        val misses = mutableListOf<String>()
        val at = (0..29).map { it to if (it % 3 == 1) 23 else 0 } + listOf(30 to 0, 59 to 11, 60 to 0, 89 to 0, 119 to 5)
        for (rows in listOf(101, 102, 115, 129, 130, 131, 160, 250, 1000)) {
            for ((firstIndex, firstOffset) in at) {
                runComposeUiTest {
                    val c = Conv(LazyListState(firstIndex, firstOffset))
                    open(c)
                    val before = c.first()
                    c.land(rows)
                    val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.first() }
                    if (shown.any { it != before }) misses += "page of $rows at item $firstIndex +$firstOffset: $before -> ${shown.distinct()}"
                }
            }
        }
        assertTrue(misses.isEmpty(), "${misses.size} landings lost the row:\n" + misses.take(15).joinToString("\n"))
    }

    @Test
    fun `attack 1 - rows dropped from the top around KEY_REACH keep the row from every item of the window`() {
        // The other direction: a page below a detached window, past the ceiling, drops rows above
        // (the window's start moves forward). Found by the list up to 100 + (first mod 30).
        val misses = mutableListOf<String>()
        for (drop in listOf(99, 100, 101, 110, 119, 120, 129, 130, 131, 149)) {
            for (firstIndex in listOf(150, 151, 160, 165, 170, 179)) {
                runComposeUiTest {
                    val c = Conv(LazyListState(firstIndex, 13))
                    c.hasEarlier = false
                    open(c)
                    val before = c.first()
                    c.tail(drop = drop, add = drop)
                    val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.first() }
                    if (shown.any { it != before }) misses += "drop of $drop at item $firstIndex: $before -> ${shown.distinct()}"
                }
            }
        }
        assertTrue(misses.isEmpty(), "${misses.size} drops lost the row:\n" + misses.take(15).joinToString("\n"))
    }

    @Test
    fun `attack 1 - a subagent run merging across the seam under a running wheel stays on screen`() {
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
            val state = LazyListState(1, 0)
            setContent {
                val rows = remember(page) { TranscriptGroups.group(page.events) }
                val keys = remember(rows) { TranscriptGroups.keys(rows) }
                EarlierHistory(
                    listState = state, key = "s", rows = rows, lead = 0, windowStart = page.windowStart,
                    hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                )
                LazyColumn(Modifier.height(240.dp).testTag(HLIST), state = state) {
                    items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
                }
            }
            frames(5)
            onNodeWithTag(HLIST).performMouseInput { scroll(-1f) }
            var guard = 0
            do { mainClock.advanceTimeByFrame() } while (state.layoutInfo.visibleItemsInfo.none { it.key == "a1" } && guard++ < 8)
            assertTrue(state.isScrollInProgress, "premise: the wheel is still scrolling")
            assertTrue(state.layoutInfo.visibleItemsInfo.any { it.key == "a1" }, "premise: the run is on screen")
            page = prependTranscriptPage(page, older)
            val shown = (1..60).map { mainClock.advanceTimeByFrame(); state.layoutInfo.visibleItemsInfo.map { it.index } }
            // The merged run is item pageRows now, below the page's own rows; the wheel goes on a row or two at most.
            shown.forEachIndexed { f, items ->
                assertTrue(items.first() >= pageRows - 3 && pageRows in items, "page of $pageRows: frame ${f + 1} showed items $items")
            }
        }
    }

    private val heights = listOf(18, 260, 40, 600, 90, 33, 150)
    private val heightOf = { seq: Int -> heights[Math.floorMod(seq, heights.size)] }

    @Test
    fun `attack 1 - rows of very different heights, a top padding and spacing keep the row and offset`() {
        val misses = mutableListOf<String>()
        for (rows in listOf(101, 150, 400)) {
            for ((firstIndex, firstOffset) in listOf(3 to 0, 3 to 70, 10 to 7, 29 to 250, 29 to 0, 45 to 590, 59 to 31)) {
                runComposeUiTest {
                    val c = Conv(LazyListState(firstIndex, firstOffset))
                    open(c, heightOf = heightOf, padTop = 44, spacing = 6)
                    val before = c.first()
                    c.land(rows)
                    val shown = (1..6).map { mainClock.advanceTimeByFrame(); c.first() }
                    if (shown.any { it != before }) misses += "page of $rows at item $firstIndex +$firstOffset: $before -> ${shown.distinct()}"
                }
            }
        }
        assertTrue(misses.isEmpty(), "${misses.size} landings lost the row:\n" + misses.take(15).joinToString("\n"))
    }

    @Test
    fun `attack 1 - very different heights - a long page landing under a running wheel keeps the reader near their row`() = runComposeUiTest {
        val c = Conv(LazyListState(40, 0))
        open(c, heightOf = heightOf, padTop = 44, spacing = 6)
        var guard = 0
        while (c.asks == 0 && guard++ < 600) {
            onNodeWithTag(HLIST).performMouseInput { scroll(-1f) }
            mainClock.advanceTimeByFrame()
        }
        check(c.asks == 1) { "the pager never asked (first ${c.state.firstVisibleItemIndex})" }
        onNodeWithTag(HLIST).performMouseInput { scroll(-1f) }
        mainClock.advanceTimeByFrame()
        assertTrue(c.state.isScrollInProgress, "premise: the wheel is still scrolling")
        val (before, _) = c.first()
        c.land(200)
        val shown = (1..120).map { mainClock.advanceTimeByFrame(); c.first().first }
        assertTrue(shown.all { it in (before - 6)..before }, "from row $before the list showed rows ${shown.distinct()}")
    }

    // ---------------------------------------------------------------- attack 2: the tail and the follow latch

    /**
     * Following at the end, the tail poll trims [drop] of the oldest rows and brings three new
     * ones (the window's start moves forward); with [animated], while an arrival's animated
     * scroll to the newest is running. Null when the reader ends at the newest row, still
     * following, and the next arrival is followed too; else what happened. [withEarlier]
     * false is the control: FollowNewest alone on the list.
     */
    private fun trimWhileFollowing(drop: Int, animated: Boolean, withEarlier: Boolean = true): String? {
        var miss: String? = null
        runComposeUiTest {
            val c = Conv(LazyListState())
            open(c, follow = true, withEarlier = withEarlier)
            frames(120)
            check(c.atEnd()) { "premise: the open lands on the newest row" }
            if (animated) {
                c.tail(drop = 0, add = 1)
                var guard = 0
                while (!c.state.isScrollInProgress && guard++ < 6) mainClock.advanceTimeByFrame()
                check(c.state.isScrollInProgress) { "premise: the arrival's animated scroll is running" }
            }
            c.tail(drop = drop, add = 3)
            val last = (1..120).map { mainClock.advanceTimeByFrame(); c.lastSeq() }
            val newest = c.events.last().seq
            val end = c.atEnd()
            val following = c.follow!!.following
            c.tail(drop = 0, add = 1)
            frames(60)
            if (!end || !following || !c.atEnd()) {
                miss = "trim of $drop${if (animated) " during an animated arrival" else ""}" +
                    "${if (withEarlier) "" else " (FollowNewest alone)"}: newest $newest, last row shown per frame ${last.distinct()}, " +
                    "following $following; after the next arrival at the end: ${c.atEnd()} (last ${c.lastSeq()} of ${c.events.last().seq})"
            }
        }
        return miss
    }

    @Test
    fun `attack 2 - control - FollowNewest alone keeps a following reader at the end through the same trims`() {
        val misses = listOf(50, 250).flatMap { drop -> listOf(false, true).mapNotNull { trimWhileFollowing(drop, it, withEarlier = false) } }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 2 - a trim of the window's oldest rows while following keeps the reader at the end and following`() {
        val misses = listOf(50, 250).mapNotNull { trimWhileFollowing(it, animated = false) }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 2 - a trim while an arrival's animated scroll to the newest runs keeps the reader at the end`() {
        val misses = listOf(50, 250).mapNotNull { trimWhileFollowing(it, animated = true) }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    // ---------------------------------------------------------------- attack 3: flings and reveals

    /** Opens at row 10 (near the top: the page is asked), flings toward newer rows, lands 50 rows above at frame [landAt]. */
    private fun flingTowardNewer(viewport: Int, landAt: Int?): List<Pair<Int, Boolean>> {
        var out: List<Pair<Int, Boolean>> = emptyList()
        runComposeUiTest {
            val c = Conv(LazyListState(9, 0))
            open(c, viewport = viewport)
            check(c.asks == 1) { "premise: near the top the page is asked (asks ${c.asks})" }
            onNodeWithTag(HLIST).performTouchInput { swipeUp(startY = bottom - 5f, endY = bottom - 205f, durationMillis = 40) }
            out = (1..40).map { f ->
                if (f == landAt) c.land(50)
                mainClock.advanceTimeByFrame()
                c.first().first to c.state.isScrollInProgress
            }
        }
        return out
    }

    @Test
    fun `attack 3 - a fling toward newer rows goes on when a short page lands above`() {
        val misses = listOf(240, 600).mapNotNull { viewport ->
            val control = flingTowardNewer(viewport, landAt = null)
            val landed = flingTowardNewer(viewport, landAt = 3)
            check(control[6].second) { "premise ($viewport dp): the fling still runs 6 frames after the lift: $control" }
            val back = landed.zipWithNext().withIndex().filter { (_, p) -> p.second.first < p.first.first }.map { it.index + 2 }
            if (back.isEmpty() && landed.last().first >= control.last().first - 1) {
                null
            } else {
                "$viewport dp: a page of 50 landed at frame 3. With it the first row per frame was ${landed.map { it.first }} " +
                    "(scrolling ${landed.map { it.second }}); without it ${control.map { it.first }}. Went back at frames $back"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 3 - a ruler reveal lands on its row when a long page lands during its scroll`() = runComposeUiTest {
        mainClock.autoAdvance = false
        var events by mutableStateOf((1..120).map { TranscriptEvent(seq = it, kind = "user", text = "row $it", at = 10_000L + it * 10) })
        var start by mutableStateOf(10_000L)
        var load by mutableStateOf(EarlierLoad.IDLE)
        var reveal by mutableStateOf<Reveal?>(null)
        var revealed = false
        var pages = 0
        // Near the top: the page is asked at once and is still on its way when the ruler is tapped.
        val state = LazyListState(firstVisibleItemIndex = 4)
        setContent {
            val scope = rememberCoroutineScope()
            val rows = remember(events) { TranscriptGroups.group(events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            EarlierHistory(
                listState = state, key = "s", rows = rows, lead = 0, windowStart = start,
                hasEarlier = start > 0L, load = load,
                onLoad = {
                    if (load == EarlierLoad.IDLE && pages < 1) {
                        pages++
                        load = EarlierLoad.LOADING
                        scope.launch {
                            delay(80)
                            val base = events.first().seq
                            events = (1..150).map { TranscriptEvent(seq = base - 151 + it, kind = "assistant", text = "older $it") } + events
                            start -= 1_000L
                            load = EarlierLoad.IDLE
                        }
                    }
                },
                reveal = reveal,
                onRevealed = { r -> if (reveal?.id == r.id) { reveal = null; revealed = true } },
            )
            LazyColumn(Modifier.height(200.dp), state = state) {
                items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        frames(5)
        assertEquals(1, pages, "premise: the page is asked")
        reveal = Reveal(at = 11_000L, preview = "row 100", id = 1)
        var guard = 0
        while (!revealed && guard++ < 600) mainClock.advanceTimeByFrame()
        frames(30)
        assertTrue(revealed, "the reveal never came back")
        assertEquals(EarlierLoad.IDLE, load, "premise: the page landed")
        assertEquals(100, EarlierRows.seqOfKey(state.layoutInfo.visibleItemsInfo.first().key), "the ruler asked for row 100")
    }

    // ---------------------------------------------------------------- attack 4: paging

    @Test
    fun `attack 4 - parked at the top - exactly the pages needed, and no loop once the top is reached`() {
        for (topAfter in listOf(0, 2)) runComposeUiTest {
            val c = Conv(LazyListState(0, 0))
            open(c)
            var landed = 0
            var wait = 0
            repeat(300) {
                if (c.load == EarlierLoad.LOADING && ++wait >= 3) {
                    wait = 0
                    landed++
                    c.land(5)
                    if (landed == topAfter) c.hasEarlier = false
                }
                mainClock.advanceTimeByFrame()
            }
            val tag = if (topAfter == 0) "an endless history" else "the top after $topAfter pages"
            // Four rows on screen: near the top below row 12. Rows 0, 5, 10 ask; row 15 does not.
            assertEquals(if (topAfter == 0) 3 else 2, c.asks, "$tag: pages asked (landed $landed)")
            assertEquals(1 to 0, c.first(), "$tag: the reader's row stays first, at its offset")
        }
    }

    @Test
    fun `attack 4 - parked at the bottom of a detached window - exactly the pages needed below, none once attached`() {
        for (attachAfter in listOf(0, 2)) runComposeUiTest {
            val c = Conv(LazyListState(296, 0))
            c.hasEarlier = false
            c.hasLater = true
            open(c)
            var landed = 0
            var wait = 0
            repeat(300) {
                if (c.later == EarlierLoad.LOADING && ++wait >= 3) {
                    wait = 0
                    landed++
                    c.below(5)
                    if (landed == attachAfter) c.hasLater = false
                }
                mainClock.advanceTimeByFrame()
            }
            val tag = if (attachAfter == 0) "an endless window below" else "attached after $attachAfter pages"
            // Last row on screen is row 299: near the bottom while it is within 12 rows of the end.
            // 300, 305 and 310 rows ask; 315 does not.
            assertEquals(if (attachAfter == 0) 3 else 2, c.asksBelow, "$tag: pages asked below (landed $landed)")
            assertEquals(297 to 0, c.first(), "$tag: the reader's row stays first, at its offset")
        }
    }

    @Test
    fun `attack 4 - a fling to the very top walks the pages in order and never pulls the reader back`() = runComposeUiTest {
        val c = Conv(LazyListState(45, 0))
        open(c, viewport = 600)
        var wait = 0
        var landed = 0
        onNodeWithTag(HLIST).performTouchInput { swipeDown(startY = top + 5f, endY = bottom - 5f, durationMillis = 80) }
        val seqs = (1..400).map {
            if (c.load == EarlierLoad.LOADING && ++wait >= 3) { wait = 0; landed++; c.land(30) }
            mainClock.advanceTimeByFrame()
            c.first().first
        }
        assertTrue(landed >= 1, "premise: the fling reached the zone and a page landed (rows ${seqs.distinct().take(40)})")
        val back = seqs.zipWithNext().withIndex().filter { (_, p) -> p.second > p.first }.map { it.index + 2 }
        assertTrue(back.isEmpty(), "pulled back toward newer rows at frames $back: ${seqs.distinct()}")
        assertTrue(c.asks == landed || c.asks == landed + 1, "asks ${c.asks}, pages landed $landed")
    }

    // ---------------------------------------------------------------- attack 5: other paths to the symptom

    @Test
    fun `attack 5 - desktop shape - wheel up right after opening, a long page lands mid-wheel, FollowNewest on the list`() = runComposeUiTest {
        val c = Conv(LazyListState(), first = 1, last = 10)
        open(c, follow = true)
        var guard = 0
        while (c.asks == 0 && guard++ < 30) mainClock.advanceTimeByFrame()
        assertEquals(1, c.asks, "premise: a short window at its newest is near the top, the page is asked")
        assertTrue(c.atEnd(), "premise: the open put the reader at the newest row")
        onNodeWithTag(HLIST).performMouseInput { scroll(-1f) }
        mainClock.advanceTimeByFrame()
        assertTrue(c.state.isScrollInProgress, "premise: the wheel is scrolling")
        val (before, _) = c.first()
        c.land(200)
        val shown = (1..120).map { mainClock.advanceTimeByFrame(); c.first().first }
        // Neither a page further back nor a pull to the newest (FollowNewest's arrival, KeepEnd's
        // kind of scroll). The latch is not asserted: one notch from the end is inside
        // FollowNewest's 48 px tail slack, where following re-arms by design.
        assertTrue(shown.all { it in (before - 3)..before }, "from row $before the list showed rows ${shown.distinct()}")
    }
}
