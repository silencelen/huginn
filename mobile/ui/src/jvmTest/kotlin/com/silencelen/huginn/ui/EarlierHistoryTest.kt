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
import com.silencelen.huginn.data.TranscriptPage
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * H1 on a real LazyColumn: a page that lands above the reader leaves the row
 * they were reading where it was, including when the page's last events merge
 * with the subagent run at the top of what was loaded (the run's key is its
 * first event, so the list's own key anchoring loses it).
 */
@OptIn(ExperimentalTestApi::class)
class EarlierHistoryTest {

    private fun ev(seq: Int, kind: String, side: Boolean = false) =
        TranscriptEvent(seq = seq, kind = kind, text = "row $seq", sidechain = side)

    /** The loaded window: a subagent run at its very top, then ordinary rows. */
    private val current = TranscriptPage(
        events = listOf(ev(1, "user", side = true), ev(2, "assistant", side = true)) +
            (3..12).map { ev(it, "assistant") },
        windowStart = 500,
    )

    /** The page before it, whose last events belong to the same run. */
    private val older = TranscriptPage(
        events = listOf(ev(1, "assistant"), ev(2, "user", side = true), ev(3, "assistant", side = true)),
        windowStart = 0,
    )

    private class Shown(val index: Int, val key: Any, val offset: Int)

    private fun ComposeUiTest.prependUnder(safetyNet: Boolean): Pair<Shown, Shown> {
        var page by mutableStateOf(current)
        val state = LazyListState()
        setContent {
            val rows = remember(page) { TranscriptGroups.group(page.events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            if (safetyNet) {
                EarlierHistory(
                    listState = state, key = "s", rows = rows, lead = 0, windowStart = page.windowStart,
                    hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                )
            }
            LazyColumn(Modifier.height(200.dp), state = state) {
                items(rows.size, key = { keys[it] }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        // The reader is 20 px into the subagent card at the top.
        runOnIdle { runBlocking { state.scrollToItem(0, 20) } }
        waitForIdle()
        val before = state.layoutInfo.visibleItemsInfo.first().let { Shown(it.index, it.key, it.offset) }
        page = prependTranscriptPage(page, older)
        waitForIdle()
        mainClock.advanceTimeByFrame()
        waitForIdle()
        val after = state.layoutInfo.visibleItemsInfo.first().let { Shown(it.index, it.key, it.offset) }
        return before to after
    }

    @Test
    fun `the premise - without the safety net the list jumps when the run merges across the seam`() = runComposeUiTest {
        val (before, after) = prependUnder(safetyNet = false)
        assertEquals("a1", before.key)
        assertNotEquals(EarlierRows.seqOfKey(before.key), -1, "sanity")
        // The merged card is row 1 now; the list stayed on row 0, a different row.
        assertTrue(after.index != 1 || after.offset != before.offset, "the list kept the place by itself: the premise no longer holds")
    }

    @Test
    fun `with the safety net the card the reader was on stays where it was`() = runComposeUiTest {
        val (before, after) = prependUnder(safetyNet = true)
        assertEquals("a1", before.key)
        assertEquals(1, after.index, "the merged card, below the page's one new row")
        assertEquals(before.offset, after.offset, "at the offset it had")
        assertEquals("a-1", after.key)
    }
}
