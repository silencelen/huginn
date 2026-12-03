package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Follow tells history above from news below by the rows themselves (D3 fix round
 * 2). Follow.prepended reads the NET movement of the window's start between
 * two compositions; StateFlow and Compose conflate every publish between frames
 * into one. A reader FOLLOWING a short window is within three screens of its top
 * (a cold open's tail is a sliver), so the earlier pages load by themselves above
 * them while the session is live; when a page above and the tail poll's new rows
 * land in the same frame, the start moved back, the whole arrival reads as
 * history, and the new rows stay below the fold: no scroll, and no pill either
 * (the latch still says following).
 */
@OptIn(ExperimentalTestApi::class)
class FollowRowsIdentityTest {

    @Test
    fun `a following reader is taken to the newest rows when a page above and the tail's rows land in one frame`() = runComposeUiTest {
        var seqs by mutableStateOf((1..10).toList())
        var windowStart by mutableStateOf(1_000L)
        var nextOffset by mutableStateOf(9_000L)
        var follow: Follow.State? = null
        val state = LazyListState()
        setContent {
            follow = FollowNewest(listState = state, itemCount = seqs.size, revision = nextOffset, key = "s", prepends = windowStart)
            LazyColumn(Modifier.height(200.dp), state = state) {
                items(seqs.size, key = { "r${seqs[it]}" }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        waitForIdle()
        assertTrue(state.layoutInfo.visibleItemsInfo.any { it.key == "r10" }, "premise: the open lands on the newest row")
        // One frame: the automatic page lands above (rows -9..0, the start moves back)
        // and the tail poll brings the answer's three new rows below (11..13).
        seqs = (-9..13).toList()
        windowStart = 500L
        nextOffset = 9_400L
        waitForIdle()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        val shown = state.layoutInfo.visibleItemsInfo.map { it.key }
        assertTrue(
            "r13" in shown,
            "the following reader should be on the newest row r13; the list shows $shown " +
                "(following=${follow?.following}, pill: away=${follow?.away}, unseen=${follow?.unseen})",
        )
    }
}
