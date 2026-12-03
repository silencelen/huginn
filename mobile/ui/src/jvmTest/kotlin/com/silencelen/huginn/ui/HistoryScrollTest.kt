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
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The history's scrolling on a real LazyColumn with the real EarlierHistory and
 * FollowNewest (D3 fix; the first two from the hostile check of D3a/D3b): R2/R3. A ruler tap reveals a row near the top of
 * what is loaded (where a walk back or a far window always puts it: in the
 * OLDEST page). The scroll to it brings the list near the top, so the automatic
 * load asks for the next earlier page; when that page lands while the reveal is
 * still scrolling, the restore is switched off (`revealing`) and the scroll's
 * target INDEX now names a row of the new page: the person lands on the wrong
 * message.
 */
@OptIn(ExperimentalTestApi::class)
class HistoryScrollTest {

    @Test
    fun `a ruler jump lands on its row even when the next earlier page lands during the scroll`() = runComposeUiTest {
        var events by mutableStateOf((1..60).map { TranscriptEvent(seq = it, kind = "user", text = "row $it", at = 10_000L + it * 10) })
        var start by mutableStateOf(10_000L)
        var load by mutableStateOf(EarlierLoad.IDLE)
        var reveal by mutableStateOf<Reveal?>(null)
        var revealed = false
        var pages = 0
        // The reader sits at the bottom of what is loaded.
        val state = LazyListState(firstVisibleItemIndex = 56)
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
                            // One page read over the network: a frame or two.
                            delay(20)
                            val base = events.first().seq
                            events = (1..20).map { TranscriptEvent(seq = base - 21 + it, kind = "assistant", text = "older $it") } + events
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
        waitForIdle()
        assertEquals(0, pages, "premise: no page is asked for while the reader is at the bottom")
        // The tick of "row 10" is tapped; its page is already loaded.
        reveal = Reveal(at = 10_100L, preview = "row 10", id = 1)
        waitUntil(timeoutMillis = 20_000) { revealed }
        waitForIdle()
        assertTrue(pages >= 1, "premise: the scroll to the row brought the list near the top and a page was asked for")
        val first = state.layoutInfo.visibleItemsInfo.first()
        assertEquals(
            10, EarlierRows.seqOfKey(first.key),
            "the ruler asked for row 10; the list shows ${first.key} at the top (pages landed: $pages)",
        )
    }

    /**
     * R2: a reader FOLLOWING the tail. The tail poll that takes the window past
     * its ceiling also drops its oldest part (HistoryWindow.tail -> dropOldest), so
     * the page's windowStart moves FORWARD in the same update that brings the new
     * rows. Both shells pass windowStart as FollowNewest's `prepends`, which reads
     * any change there as "history landed above": no scroll to the newest and no
     * pill. The new rows sit under the fold of a reader who is following.
     */
    @Test
    fun `a following reader is still taken to the newest rows when the tail poll trims the window's oldest part`() = runComposeUiTest {
        var seqs by mutableStateOf((1..40).toList())
        var windowStart by mutableStateOf(1_000L)
        var nextOffset by mutableStateOf(9_000L)
        val state = LazyListState()
        setContent {
            FollowNewest(listState = state, itemCount = seqs.size, revision = nextOffset, key = "s", prepends = windowStart)
            LazyColumn(Modifier.height(200.dp), state = state) {
                items(seqs.size, key = { "r${seqs[it]}" }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        waitForIdle()
        assertTrue(state.layoutInfo.visibleItemsInfo.any { it.key == "r40" }, "premise: the open lands on the newest row")
        // One tail poll: five new rows, and the trim drops the oldest thirty at a seam.
        seqs = (31..45).toList()
        windowStart = 4_000L
        nextOffset = 9_500L
        waitForIdle()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        val shown = state.layoutInfo.visibleItemsInfo.map { it.key }
        assertTrue("r45" in shown, "the following reader should be on the newest row r45; the list shows $shown")
    }

    /** Pages below a detached window: asked near the bottom, and a page that lands there moves nothing on screen. */
    @Test
    fun `the bottom of a detached window loads the next page below, and it lands without moving the reader`() = runComposeUiTest {
        var seqs by mutableStateOf((1..40).toList())
        var end by mutableStateOf<Long?>(4_000L)
        var asks = 0
        val state = LazyListState()
        setContent {
            val rows = remember(seqs) { seqs.map { TranscriptGroups.Row.Single(TranscriptEvent(seq = it, kind = "assistant", text = "r$it")) } }
            FollowNewest(listState = state, itemCount = rows.size, revision = 1, key = "s", prepends = 1_000L, appends = end)
            EarlierHistory(
                listState = state, key = "s", rows = rows, lead = 0, windowStart = 1_000L,
                hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                hasLater = end != null, later = EarlierLoad.IDLE, onLoadLater = { asks++ },
            )
            LazyColumn(Modifier.height(200.dp), state = state) {
                items(rows.size, key = { "s${seqs[it]}" }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        waitForIdle()
        assertTrue(asks >= 1, "the reader sits at the bottom of a window that does not reach the tail: the next page is asked")
        val before = state.layoutInfo.visibleItemsInfo.map { it.key }
        // The page lands below: twenty rows, the window's end moves.
        seqs = (1..60).toList()
        end = 5_000L
        waitForIdle()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(before, state.layoutInfo.visibleItemsInfo.map { it.key }, "the rows on screen stay where they were")
        // Attached again: nothing more is asked below.
        val asked = asks
        end = null
        waitForIdle()
        assertEquals(asked, asks)
    }
}
